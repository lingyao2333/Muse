// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// muse_llama_jni.cpp — Muse 本地推理 JNI 桥(v0.4.0 API 完全适配版)
// Phase F 实装
//
// v0.4.0 API 关键要点(踩坑后):
//   - llama_context_params 不能用 default 工厂,直接 struct 构造
//   - llama_tokenize(vocab, str, str_len, tokens, n_max, add_special, parse_special) 7 参
//   - llama_batch_get_one(tokens[], n) 一次返回 batch(无 add/clear 单函数)
//   - llama_token_to_piece(vocab, tok, buf, size, lstrip, special) 6 参
//   - llama_sampler_chain_init + add + sample + accept

#include <android/log.h>
#include <jni.h>
#include <dlfcn.h>
#include <cstdint>
#include <cstring>
#include <chrono>
#include <string>
#include <vector>
#include <sys/stat.h>
#include <sys/system_properties.h>

#include "llama.h"
#include "ggml-backend.h"
#include "chat.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define LOG_TAG "muse_llama"
#define LOGi(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGe(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGw(...) __android_log_print(ANDROID_LOG_WARN,  LOG_TAG, __VA_ARGS__)

static llama_model   * g_model   = nullptr;
static llama_context * g_ctx     = nullptr;
static bool           g_inited  = false;

// 重建 context 时要复用同一套 params(见 reset_context_after_mtmd)
static llama_context_params g_ctx_params = llama_context_default_params();

/**
 * mtmd(视觉 / ASR)推理结束后把 context 整个重建。
 *
 * 为什么要重建而不是 llama_memory_clear:模型是 hybrid 架构(注意力 + recurrent
 * 状态),投影器与音频/图像编码器已经把 KV 和 recurrent 缓冲写脏,而
 * llama_memory_clear(mem, true) 清不干净。实测后果是**紧接着的 prefill
 * llama_decode 无限自转** —— CPU 占满(326%)、无任何日志、不返回,UI 上表现为
 * 发完消息永远等不到回复。
 *
 * 实锤记录(2026-10-12,x86_64 emulator,qwen35-0.8b + mmproj):
 *   multimodal: 557 chars generated, 总计=35732ms
 *   nativeComplete: tokenized 158 prompt tokens      <-- 之后无一行日志,3 分钟不出结果
 * nativeComplete 自己的生成循环有 512 次上限,所以卡的是 prefill 那一次 decode。
 *
 * 重建只换 KV/recurrent 缓冲,模型权重(g_model)不动,投影器 g_mtmd 也与
 * context 无绑定(mtmd 的 eval 接口每次显式传 lctx),所以开销只是一次
 * buffer 分配,量级在毫秒到百毫秒。
 */
static void reset_context_after_mtmd() {
    if (!g_model || !g_ctx) return;
    using clk = std::chrono::steady_clock;
    auto t0 = clk::now();
    llama_free(g_ctx);
    g_ctx = llama_init_from_model(g_model, g_ctx_params);
    if (!g_ctx) {
        LOGe("reset_context_after_mtmd: 重建 context 失败,上下文已无法使用");
        return;
    }
    auto ms = (long long) std::chrono::duration_cast<std::chrono::milliseconds>(clk::now() - t0).count();
    LOGi("reset_context_after_mtmd: context 重建完成 %lldms(n_ctx=%u)", ms, (unsigned) llama_n_ctx(g_ctx));
}

// 多模态投影器(mtmd):语音 ASR / 图片 VLM 共用。
// 与主模型是**两个独立 GGUF** —— 主模型 g_model,投影器 g_mtmd。
// 装在 g_model 上的语音模型(如 Qwen3-ASR)本身就是完整 causal LM,
// mtmd 只提供音频 → embedding 的前端。
static mtmd_context * g_mtmd = nullptr;

// 模型自带的 chat template(来自 GGUF 的 tokenizer.chat_template)。
// 用于通用渲染 prompt —— 不再靠文件名猜模板家族。
static common_chat_templates_ptr g_tmpls = nullptr;

// decode 的物理 batch 上限:v0.4.0 llama_context::decode 对 n_tokens > n_batch
// 直接 GGML_ABORT,所以 prefill 必须按此分块;生成预算也要避开 n_batch
static constexpr int kNBatch = 512;

extern "C"
JNIEXPORT void JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeInit(
        JNIEnv *, jobject) {
    if (g_inited) return;

    // v0.4.0 的 ggml_backend_load_all_from_path 内部会调 load_best("cpu")
    // (ggml-backend-reg.cpp:599):枚举 <dir>/libggml-cpu-*.so,逐个 dlopen 并调
    // 其导出的 ggml_backend_score() 按运行时 CPU 特征评分,选最高分注册。
    // 不要手工 dlopen 固定 variant:alderlake variant 编译了 VEX 编码 AVX-VNNI
    // kernel,在 AMD Zen4 host 的 emulator 上执行即 SIGILL(ggml_gemv_q4_K_8x8_q8_K,
    // 实测 2026-09-25)。评分机制会自动选 Zen4 上正确的 zen4/skylakex variant。
    // Android 上 APK 的 .so 经 useLegacyPackaging 解压到 nativeLibraryDir,但 ggml
    // 默认 search path(可执行目录/cwd)不含它 —— 必须显式传 lib 目录;用 dladdr
    // 从本 .so 自身路径推导,免改 Kotlin 签名传 Context。
    // 调试旋钮:adb shell setprop debug.muse.cpu_variant haswell 可强制指定 variant
    // (emulator WHPX 上 zen4 variant 疑似静默数值错误时用来对比验证)
    char forced[PROP_VALUE_MAX] = {0};
    __system_property_get("debug.muse.cpu_variant", forced);
    if (forced[0] != '\0') {
        std::string soName = std::string("libggml-cpu-") + forced + ".so";
        void * h = dlopen(soName.c_str(), RTLD_NOW | RTLD_LOCAL);
        LOGi("nativeInit: forced variant %s dlopen=%p", forced, h);
        if (h != nullptr) {
            auto dl_init = (ggml_backend_reg_t (*)()) dlsym(h, "ggml_backend_init");
            if (dl_init != nullptr) {
                ggml_backend_reg_t reg = dl_init();
                if (reg != nullptr) {
                    ggml_backend_register(reg);
                    LOGi("nativeInit: forced CPU backend registered");
                }
            }
            ggml_backend_load_all();
            LOGi("nativeInit: ggml_backend_reg_count() = %zu", ggml_backend_reg_count());
            llama_backend_init();
            g_inited = true;
            LOGi("nativeInit: backend ready (forced)");
            return;
        }
        LOGw("nativeInit: forced variant failed, falling back to score-based selection");
    }

    Dl_info self{};
    if (dladdr((void *) &Java_com_muse_llama_MuseLlamaRuntime_nativeInit, &self) != 0 &&
        self.dli_fname != nullptr) {
        std::string selfPath(self.dli_fname);
        const size_t slash = selfPath.find_last_of('/');
        const std::string libDir =
                (slash == std::string::npos) ? std::string(".") : selfPath.substr(0, slash);
        LOGi("nativeInit: loading backends from %s", libDir.c_str());
        ggml_backend_load_all_from_path(libDir.c_str());
    } else {
        LOGw("nativeInit: dladdr failed, fallback ggml_backend_load_all()");
        ggml_backend_load_all();
    }
    LOGi("nativeInit: ggml_backend_reg_count() = %zu", ggml_backend_reg_count());
    llama_backend_init();
    g_inited = true;
    LOGi("nativeInit: backend ready");
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeLoadModel(
        JNIEnv *env, jobject, jstring jModelPath, jint nCtx, jint nThreads) {
    if (!g_inited) return -1;
    if (g_model) return -2;
    const char *modelPath = env->GetStringUTFChars(jModelPath, nullptr);

    // 1. 加载模型
    llama_model_params modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;  // Sprint 44:emulator 无 GPU,强制 CPU only
    // Sprint 46 debug: AUTO 模式让 llama.cpp 自适应(emulator 上 NONE+OFF OOM,MMAP+ON 仍 fail 探其他原因)
    modelParams.lazy_mode = LLAMA_LAZY_MODE_AUTO;
    modelParams.load_mode = LLAMA_LOAD_MODE_AUTO;
    // 调试旋钮:adb shell setprop debug.muse.load_mode none|mmap|mlock
    // (emulator WHPX 上 mmap 疑似读到坏页 → 输出乱码,force none 全量读入对比)
    char lm[PROP_VALUE_MAX] = {0};
    __system_property_get("debug.muse.load_mode", lm);
    if (strcmp(lm, "none") == 0)       { modelParams.load_mode = LLAMA_LOAD_MODE_NONE; modelParams.lazy_mode = LLAMA_LAZY_MODE_OFF; }
    else if (strcmp(lm, "mmap") == 0)  { modelParams.load_mode = LLAMA_LOAD_MODE_MMAP; }
    else if (strcmp(lm, "mlock") == 0) { modelParams.load_mode = LLAMA_LOAD_MODE_MLOCK; modelParams.lazy_mode = LLAMA_LAZY_MODE_OFF; }
    LOGi("nativeLoadModel: loading '%s' (n_ctx=%d, n_threads=%d, n_gpu_layers=%d, load_mode=%d, lazy=%d)",
         modelPath, nCtx, nThreads, modelParams.n_gpu_layers, modelParams.load_mode, modelParams.lazy_mode);

    // Sprint 44 加 progress_callback 看 llama.cpp v0.4.0 加载卡在哪
    unsigned cur_percentage = 0;
    modelParams.progress_callback = [](float progress, void * ctx) -> bool {
        unsigned * cur_p = (unsigned *) ctx;
        unsigned percentage = (unsigned) (100 * progress);
        if (percentage > *cur_p) {
            *cur_p = percentage;
            LOGi("nativeLoadModel: loading progress %u%%", percentage);
        }
        return true;
    };
    modelParams.progress_callback_user_data = &cur_percentage;

    // Sprint 44:用 path 接口,但 lazy_mode=OFF 让所有 tensor 全 readup(emulator 上
    // mmap 不稳定);use_extra_bufts=false 用 default buffer。
    // 注意:modelPath 在函数最后才 Release,中间所有 logger 都能用

    // Sprint 44 debug:先 stat + 尝试直接读
    {
        struct stat st;
        int rc = stat(modelPath, &st);
        LOGi("nativeLoadModel: pre-gguf stat('%s') rc=%d errno=%d size=%ld", modelPath, rc, errno, rc == 0 ? (long)st.st_size : -1);
        FILE * tf = fopen(modelPath, "rb");
        if (tf) {
            char buf[16] = {};
            size_t nr = fread(buf, 1, 16, tf);
            LOGi("nativeLoadModel: pre-gguf fread first 16 bytes: %zu (%.4s %.4s %.4s %.4s)",
                 nr, buf, buf+4, buf+8, buf+12);
            fclose(tf);
        } else {
            LOGe("nativeLoadModel: pre-gguf fopen failed errno=%d %s", errno, strerror(errno));
        }
    }

    // Sprint 46: 系统内存 probe(emulator 上 ~1.5GB available 是关键约束)
    {
        FILE * mf = fopen("/proc/self/status", "r");
        if (mf) {
            char line[256];
            long vm_hwm = 0, vm_rss = 0;
            while (fgets(line, sizeof(line), mf)) {
                if (sscanf(line, "VmHWM: %ld kB", &vm_hwm) == 1) continue;
                if (sscanf(line, "VmRSS: %ld kB", &vm_rss) == 1) continue;
            }
            fclose(mf);
            LOGi("nativeLoadModel: pre-load mem probe VmHWM=%ld kB (%.1f MB) VmRSS=%ld kB (%.1f MB)",
                 vm_hwm, vm_hwm/1024.0, vm_rss, vm_rss/1024.0);
        }
    }

    g_model = nullptr;
    try {
        g_model = llama_model_load_from_file(modelPath, modelParams);
    } catch (const std::exception & ex) {
        LOGe("nativeLoadModel: llama_model_load_from_file threw: %s", ex.what());
        return -9;
    }

    // fclose(model_file);  // 不用 file 接口,无 fclose
    // 注意:ReleaseStringUTFChars 移到函数最末尾
    if (!g_model) {
        LOGe("nativeLoadModel: failed to load model '%s' (errno=%d %s, path_len=%d)",
             modelPath, errno, strerror(errno), (int)strlen(modelPath));
        env->ReleaseStringUTFChars(jModelPath, modelPath);
        return -3;
    }

    // 2. 构造 context params —— 必须用 default factory 再覆盖!
    // Sprint 49 排查乱码总根因:此前 memset 清零构造,导致
    //   yarn_ext_factor 0(应为 -1)→ 强制启用 YaRN 且 factor=0 → 位置编码全坏 → 任何模型输出确定性乱码
    //   n_ubatch=0 / n_seq_max=0 / type_k,v=F32(应 F16)等一连串错误默认值
    // "v0.4.0 无 default factory"的 Sprint 44 注释是错的,llama_context_default_params() 一直存在(llama.h:474)
    llama_context_params ctxParams = llama_context_default_params();
    ctxParams.n_ctx = nCtx > 0 ? nCtx : 2048;
    ctxParams.n_threads = nThreads > 0 ? nThreads : 4;
    // 调试旋钮:adb shell setprop debug.muse.n_threads 1(单线程对比,排查 OpenMP/DL 并行 bug)
    char nt[PROP_VALUE_MAX] = {0};
    __system_property_get("debug.muse.n_threads", nt);
    if (nt[0] != '\0') ctxParams.n_threads = atoi(nt);
    ctxParams.n_batch = kNBatch;

    g_ctx_params = ctxParams;   // reset_context_after_mtmd 要复用
    g_ctx = llama_init_from_model(g_model, ctxParams);
    if (!g_ctx) {
        LOGe("nativeLoadModel: failed to create context");
        llama_model_free(g_model);
        g_model = nullptr;
        return -4;
    }


    // 3. 载入模型自带的 chat template(GGUF 的 tokenizer.chat_template)
    //    用于通用 prompt 渲染。渲染不出(无 template / 解析失败)不算加载失败,
    //    调用方会退回按文件名兜底的模板。
    g_tmpls = nullptr;
    try {
        g_tmpls = common_chat_templates_init(g_model, "");
    } catch (const std::exception & ex) {
        LOGw("nativeLoadModel: chat template init failed: %s", ex.what());
    }
    if (g_tmpls) {
        bool has_thinking = common_chat_templates_support_enable_thinking(g_tmpls.get());
        LOGi("nativeLoadModel: chat template ready, supports_thinking=%d", (int) has_thinking);
    } else {
        LOGw("nativeLoadModel: no usable chat template; caller must fall back");
    }

    env->ReleaseStringUTFChars(jModelPath, modelPath);
    LOGi("nativeLoadModel: success");
    return 0;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeComplete(
        JNIEnv *env, jobject, jstring jPrompt, jint maxTokens, jfloat temperature,
        jboolean addSpecial) {
    if (!g_ctx || !g_model) {
        LOGe("nativeComplete: model not loaded");
        return env->NewStringUTF("");
    }

    const char *prompt = env->GetStringUTFChars(jPrompt, nullptr);
    const size_t promptLen = strlen(prompt);
    LOGi("nativeComplete: prompt_len=%zu", promptLen);

    // 1. Tokenize(v0.4.0 7 参;返回值 < 0 = 需要 -n 个 token 的缓冲区,扩容重试)
    int maxTokensToGen = maxTokens > 0 ? maxTokens : 512;
    std::vector<llama_token> promptTokens(maxTokensToGen);
    int nTokens = llama_tokenize(
        llama_model_get_vocab(g_model),
        prompt,
        (int32_t)promptLen,
        promptTokens.data(),
        (int32_t)promptTokens.size(),
        /*add_special=*/ addSpecial == JNI_TRUE,
        /*parse_special=*/ true
    );
    if (nTokens < 0) {
        promptTokens.resize((size_t)(-nTokens));
        nTokens = llama_tokenize(
            llama_model_get_vocab(g_model),
            prompt,
            (int32_t)promptLen,
            promptTokens.data(),
            (int32_t)promptTokens.size(),
            addSpecial == JNI_TRUE, true
        );
    }
    env->ReleaseStringUTFChars(jPrompt, prompt);
    if (nTokens < 0) {
        LOGe("nativeComplete: tokenization failed (nTokens=%d)", nTokens);
        return env->NewStringUTF("");
    }
    promptTokens.resize(nTokens);
    LOGi("nativeComplete: tokenized %d prompt tokens", nTokens);

    // 1.5 complete() 语义 = 无状态单轮:清 KV cache(多轮由上层拼 prompt),
    //     并把 prompt 截到 n_ctx - maxTokensToGen 以内(记忆回写会让 prompt 逐轮变长)
    if (llama_memory_t mem = llama_get_memory(g_ctx)) {
        llama_memory_clear(mem, true);
    }
    // Sprint 51:每次调用构建采样链,temperature 参数真正生效
    // (原实现全局链固定 temp=0.7,complete(temperature) 一直被忽略;
    //  固定种子 42 保证同 prompt 结果可复现)
    // Sprint 56 反复读双保险,必须在 top_k/top_p 之前对 logits 生效:
    //   1. penalties:repeat 1.1 / n_prev 64 —— 压高频 token 重复
    //   2. DRY(dry_multiplier 0.8 / base 1.75 / allowed 2):专治"带变化元素的
    //      序列复读"(实测 tinyllama 数数循环 "1. 12+34=46 / 2. 12+34 是 46 / …",
    //      行首数字递增让 penalties 窗口内 token 持续变化,repeat penalty 失效)。
    //      seq_breakers 故意不含 "\n" —— 跨行复读恰是要惩罚的模式
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    const char * dryBreakers[] = {".", ":", "!", "?", "\"", "*"};
    llama_sampler_chain_add(smpl, llama_sampler_init_dry(
        llama_model_get_vocab(g_model), 0.8f, 1.75f, 2, 64, dryBreakers, 6));
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
        llama_n_vocab(llama_model_get_vocab(g_model)), 64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(42));
    const int nCtx = (int) llama_n_ctx(g_ctx);
    // prompt 预算:n_ctx 要给生成留位;超过部分保尾(保住最近上下文),首 token 恢复 BOS
    const int maxPrompt = nCtx - maxTokensToGen - 8;
    if (nTokens > maxPrompt) {
        LOGw("nativeComplete: prompt %d tokens > budget %d, keeping tail", nTokens, maxPrompt);
        promptTokens.erase(promptTokens.begin(), promptTokens.begin() + (nTokens - maxPrompt));
        promptTokens[0] = llama_vocab_bos(llama_model_get_vocab(g_model));
        nTokens = maxPrompt;
    }

    // 2. Prefill:分块喂入,每块 <= n_batch(v0.4.0 对 n_tokens > n_batch 直接
    //    GGML_ABORT 而不是返回错误,839 token 一次喂入实测 abort;
    //    logits 保持 nullptr —— decode 自动只给每块最后一个 token 标记 logits,
    //    中间块多余的一次 logits 物化无害,最终块的末位正是采样所需)。
    //    无 pos 数组时 decode 按 memory 当前位置顺序编排,分块间自然衔接。
    int pos = 0;
    while (pos < nTokens) {
        const int chunk = (kNBatch < nTokens - pos) ? kNBatch : (nTokens - pos);
        llama_batch part = llama_batch_get_one(promptTokens.data() + pos, chunk);
        if (llama_decode(g_ctx, part) != 0) {
            LOGe("nativeComplete: prefill decode failed at %d/%d", pos + chunk, nTokens);
            // 注意:llama_batch_get_one 返回的 batch 无需 free(它是栈分配)
            return env->NewStringUTF("");
        }
        pos += chunk;
    }

    // 3. 生成循环(单 token batch;同时不超过 n_ctx 余量)
    std::string output;
    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    int nCur = nTokens;
    const int genBudget = (nCtx - nTokens > maxTokensToGen) ? maxTokensToGen : (nCtx - nTokens);
    for (int i = 0; i < genBudget; i++) {
        llama_token newToken = llama_sampler_sample(smpl, g_ctx, -1);
        llama_sampler_accept(smpl, newToken);

        if (llama_vocab_is_eog(vocab, newToken)) {
            LOGi("nativeComplete: EOG at gen %d (token id %d)", i, (int) newToken);
            break;
        }

        // token -> string(v0.4.0 6 参)
        char buf[256];
        int n = llama_token_to_piece(
            vocab,
            newToken,
            buf,
            sizeof(buf),
            /*lstrip=*/ (i == 0) ? 1 : 0,
            /*special=*/ false
        );
        if (n > 0) {
            output.append(buf, n);
        }

        // 喂下一 token(单 token batch;logits==nullptr 时 decode 自动标记该 token)
        llama_token singleTok = newToken;
        llama_batch next = llama_batch_get_one(&singleTok, 1);
        if (llama_decode(g_ctx, next) != 0) {
            LOGe("nativeComplete: decode failed at gen %d", i);
            break;
        }
        nCur++;
    }

    llama_sampler_free(smpl);
    LOGi("nativeComplete: generated %zu chars", output.size());
    // NewStringUTF 要求 Modified UTF-8,4 字节 UTF-8(emoji 等)会 abort;
    // 这里手工 UTF-8 -> UTF-16(非法字节替换为 U+FFFD),再用 NewString 返回
    std::vector<jchar> u16;
    u16.reserve(output.size());
    const unsigned char * p = (const unsigned char *) output.data();
    const unsigned char * end = p + output.size();
    while (p < end) {
        const unsigned char c = *p;
        int len = 0;
        uint32_t cp = 0;
        if (c < 0x80)              { cp = c;          len = 1; }
        else if ((c & 0xE0) == 0xC0) { cp = c & 0x1F; len = 2; }
        else if ((c & 0xF0) == 0xE0) { cp = c & 0x0F; len = 3; }
        else if ((c & 0xF8) == 0xF0) { cp = c & 0x07; len = 4; }
        else { u16.push_back(0xFFFD); p += 1; continue; }
        if (p + len > end) { u16.push_back(0xFFFD); break; }
        bool ok = true;
        for (int k = 1; k < len; k++) {
            if ((p[k] & 0xC0) != 0x80) { ok = false; break; }
            cp = (cp << 6) | (p[k] & 0x3F);
        }
        if (!ok || (len == 2 && cp < 0x80) || (len == 3 && cp < 0x800) ||
            (len == 4 && cp < 0x10000) || (cp >= 0xD800 && cp <= 0xDFFF) || cp > 0x10FFFF) {
            u16.push_back(0xFFFD);
            p += 1;
            continue;
        }
        if (cp >= 0x10000) {
            const uint32_t v = cp - 0x10000;
            u16.push_back((jchar)(0xD800 | (v >> 10)));
            u16.push_back((jchar)(0xDC00 | (v & 0x3FF)));
        } else {
            u16.push_back((jchar) cp);
        }
        p += len;
    }
    return env->NewString(u16.data(), (jsize) u16.size());
}

// ============================================================================
// 通用 chat template 渲染
//
// 为什么放 native:Kotlin 侧没法跑 jinja,而每个模型家族的 generation prompt
// 与 think 约定都不同(Qwen3.5 是 assistant\n<think>…、MiniCPM 是 <用户>…<AI>)。
// 手写 if/else 只能覆盖见过的家族,新模型一换就错。让 llama.cpp 用模型自带的
// tokenizer.chat_template 渲染,才是与模型无关的做法。
// ============================================================================

static common_chat_params muse_render(const std::string & sysMsg,
                                       const std::string & userMsg,
                                       bool enableThinking,
                                       bool * outSupportsThinking) {
    common_chat_templates_inputs in;
    if (!sysMsg.empty()) {
        common_chat_msg s;
        s.role = "system";
        s.content = sysMsg;
        in.messages.push_back(s);
    }
    common_chat_msg u;
    u.role = "user";
    u.content = userMsg;
    in.messages.push_back(u);

    in.add_generation_prompt = true;
    in.use_jinja = true;
    // false = 端侧要低延迟:强制直答,不要把 token 预算烧在思考上。
    // 该字段只有模板本身声明了 enable_thinking 时才有意义,否则被忽略。
    in.enable_thinking = enableThinking;
    in.reasoning_format = enableThinking
        ? COMMON_REASONING_FORMAT_DEEPSEEK
        : COMMON_REASONING_FORMAT_NONE;

    common_chat_params p = common_chat_templates_apply(g_tmpls.get(), in);
    if (outSupportsThinking) *outSupportsThinking = p.supports_thinking;
    return p;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeSupportsThinking(
        JNIEnv *, jobject) {
    if (!g_tmpls) return JNI_FALSE;
    return common_chat_templates_support_enable_thinking(g_tmpls.get())
        ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeRenderChat(
        JNIEnv * env, jobject, jstring jSys, jstring jUser) {
    if (!g_tmpls) return env->NewStringUTF("");
    const char * sys = jSys ? env->GetStringUTFChars(jSys, nullptr) : nullptr;
    const char * usr = jUser ? env->GetStringUTFChars(jUser, nullptr) : nullptr;
    std::string s = sys ? sys : "";
    std::string u = usr ? usr : "";
    if (sys) env->ReleaseStringUTFChars(jSys, sys);
    if (usr) env->ReleaseStringUTFChars(jUser, usr);

    common_chat_params p;
    try {
        p = muse_render(s, u, /*enableThinking=*/false, nullptr);
    } catch (const std::exception & ex) {
        LOGe("nativeRenderChat: render failed: %s", ex.what());
        return env->NewStringUTF("");
    }
    return env->NewStringUTF(p.prompt.c_str());
}

/** 思考块标签,供 Kotlin 侧从生成结果里剥离 <think>…</think>。 */
extern "C"
JNIEXPORT jobjectArray JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeThinkingTags(
        JNIEnv * env, jobject) {
    jclass sc = env->FindClass("java/lang/String");
    std::vector<std::string> tags;
    if (g_tmpls) {
        bool st = false;
        common_chat_params p = muse_render("s", "u", /*enableThinking=*/true, &st);
        if (!p.thinking_start_tag.empty()) tags.push_back(p.thinking_start_tag);
        for (const auto & t : p.thinking_end_tags) tags.push_back(t);
    }
    jobjectArray arr = env->NewObjectArray((jsize) tags.size(), sc, nullptr);
    for (jsize i = 0; i < (jsize) tags.size(); i++) {
        jstring s = env->NewStringUTF(tags[i].c_str());
        env->SetObjectArrayElement(arr, i, s);
        env->DeleteLocalRef(s);
    }
    return arr;
}


// ============================================================================
// 多模态投影器 + 本地语音转写
//
// 语音走本地的理由(2026-10-10 实测):ASR 音频编码只要 200–320ms,而图片编码要
// 19 秒。语音转写在本地做既快又不外传音频,是隐私与延迟双赢的档位。
//
// 依赖两个 GGUF:
//   g_model —— Qwen3-ASR-0.6B 等,本身是完整 causal LM
//   g_mtmd  —— 对应的 mmproj 投影器,把音频波形压成 embedding
// ============================================================================

static std::string jstr_to_utf16(JNIEnv * env, jstring j) {
    if (!j) return {};
    const char * s = env->GetStringUTFChars(j, nullptr);
    std::string out = s ? s : "";
    if (s) env->ReleaseStringUTFChars(j, s);
    return out;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeLoadProjector(
        JNIEnv * env, jobject, jstring jPath) {
    if (!g_model) return -1;
    const std::string path = jstr_to_utf16(env, jPath);
    if (g_mtmd) { mtmd_free(g_mtmd); g_mtmd = nullptr; }

    mtmd_context_params p = mtmd_context_params_default();
    p.n_threads     = 4;
    p.use_gpu       = false;      // 端侧纯 CPU,与 muse_llama 一致(移动端不上 GPU)
    p.print_timings = true;
    p.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

    g_mtmd = mtmd_init_from_file(path.c_str(), g_model, p);
    if (!g_mtmd) {
        LOGe("nativeLoadProjector: failed to load '%s'", path.c_str());
        return -2;
    }
    LOGi("nativeLoadProjector: ok (%s)", path.c_str());
    return 0;
}

/**
 * 通用多模态生成:图片 / 音频走同一条 mtmd 通路。
 *
 * mtmd_helper_bitmap_init_from_file 按文件 magic bytes 自动识别图片还是音频,
 * 所以这里不区分类型,只区分"用户的指令文本"。
 */
static std::string muse_multimodal_generate(const std::string & mediaPath,
                                            const std::string & userPrompt,
                                            int maxTokens) {
    if (!g_model || !g_ctx || !g_mtmd) return "";

    // åå£ä¹è¦éå»ºä¸æ¬¡:ä¸ä¸è½®ææ¬çæä¼å¨ context éæ³¨å backend sampler,
    // è llama_context::decode å¨ has_samplers ä¸ºçæ¶ä¼æ ¸éª
    // n_outputs_max_per_seq ââ ä¸å¼  1080x1920 å¾æå¼æ 2000+ token,
    // ç¬¬äºæ¬¡è§è§è°ç¨å°±æ¯è¿ä¹è¢« decode() return -1 ææç
    // (å®é´:ç¬¬ä¸æ¬¡ multimodal eval_rc=0,ç¬¬äºæ¬¡ eval_rc=-1,ç¼ç åªè± 20ms å°±éåº)ã
    // åªå¨å¤å©æåºå£éå»ºä¿®ä¸äºè¿ä¸ªé®é¢,ä¸¤å¤´é½è¦ã
    reset_context_after_mtmd();

    auto t0 = std::chrono::steady_clock::now();

    // 1) 解码媒体 → mtmd bitmap(音频仅支持 wav/mp3/flac;AAC 不支持,故采集层输出 WAV)
    mtmd_helper_init_opt opt = mtmd_helper_init_opt_default();
    auto t_pre = std::chrono::steady_clock::now();
    mtmd_helper_bitmap_wrapper res =
        mtmd_helper_bitmap_init_from_file(g_mtmd, mediaPath.c_str(), false, opt);
    auto t_after_pre = std::chrono::steady_clock::now();
    if (!res.bitmap) {
        LOGe("multimodal: cannot decode media '%s'", mediaPath.c_str());
        return "";
    }

    // 2) 组 chunk:指令文本 + 音频。顺序很重要 —— 指令在前,音频在后。
    //    Qwen3-ASR 对指令敏感,换成别的提示词会改变输出风格。
    // 用 mtmd_tokenize_from_parts 显式 interleave,而不是 mtmd_tokenize:
    // 后者要求文本里带 media marker,这里我们自己排好 [指令文本, 音频],不依赖标记。
    // 顺序要紧:指令在前、音频在后,和 mtmd-cli 的行为一致。
    // ① 先用模型自带的 chat template 渲染用户消息。
    //    这一步不能省:裸 prompt 直接喂 ASR 模型会立刻 EOG(实测 0 字符)——
    //    模型靠模板知道"这是一段音频,现在该转写"。这也正是我们把模板
    //    通用化(g_tmpls)之后可以直接复用的地方。
    const std::string & kPrompt = userPrompt;
    // 注意用 common_chat_format_single 而不是 common_chat_templates_apply:
    // 只有前者会在消息里插入 media marker(<|media|>),mtmd_tokenize_from_parts
    // 依赖它把音频切进去。apply() 只出纯文本,切不出 marker(实测报
    // "chat template produced no media marker")。
    const std::string marker = mtmd_default_marker();
    std::string formatted;
    if (g_tmpls) {
        // media marker 由我们自己放进消息内容:部分模型(如 Qwen3-ASR)的 chat template
        // 不含 <__media__> 占位符,靠模板插不出来。放进 content 后模板会原样渲染,
        // 下面的 split 就能找到并把音频 bitmap 插到正确位置。
        common_chat_msg m;
        m.role = "user";
        m.content = std::string(mtmd_default_marker()) + "\n" + kPrompt;
        std::vector<common_chat_msg> empty_hist;
        formatted = common_chat_format_single(g_tmpls.get(), empty_hist, m,
                                              /*add_ass=*/true, /*use_jinja=*/false);
    } else {
        formatted = std::string(kPrompt);
    }

    // ② 按 media marker 切开,再把音频 bitmap 插回原位(与 mtmd-cli 同策略)
    std::vector<std::string> segments;
    size_t start = 0, foundAt = 0;
    while ((foundAt = formatted.find(marker, start)) != std::string::npos) {
        segments.push_back(formatted.substr(start, foundAt - start));
        start = foundAt + marker.size();
    }
    segments.push_back(formatted.substr(start));
    if (segments.size() < 2) {
        LOGe("multimodal: chat template produced no media marker");
        mtmd_bitmap_free(res.bitmap);
        return "";
    }

    std::vector<mtmd_input_text> texts(segments.size());
    std::vector<mtmd_input_part>  parts;
    parts.reserve(segments.size() * 2);
    const mtmd_bitmap * bitmaps[1] = { res.bitmap };
    size_t bi = 0;
    for (size_t i = 0; i < segments.size(); i++) {
        texts[i] = { segments[i].data(), segments[i].size(), false, true };
        parts.push_back({ &texts[i], nullptr });
        if (bi < 1) { parts.push_back({ nullptr, bitmaps[bi++] }); }
    }
    std::vector<const mtmd_input_part *> parts_ptr;
    for (const auto & pp : parts) parts_ptr.push_back(&pp);

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    int rc = mtmd_tokenize_from_parts(g_mtmd, chunks, parts_ptr.data(), parts_ptr.size(),
                                      /*add_bos=*/true);
    if (rc != 0) {
        LOGe("multimodal: mtmd_tokenize_from_parts failed rc=%d", rc);
        mtmd_input_chunks_free(chunks);
        mtmd_bitmap_free(res.bitmap);
        return "";
    }

    // 3) 前向:音频走投影器,文本走普通 decode
    llama_pos new_past = 0;
    const int n_batch = kNBatch;
    rc = mtmd_helper_eval_chunks(g_mtmd, g_ctx, chunks, 0, 0, n_batch, true, &new_past);
    // eval 失败必须显式报出来 —— 之前这里静默返回空串,40 秒白跑也不知道原因
    auto t_after_eval = std::chrono::steady_clock::now();
    using clk = std::chrono::steady_clock;
    auto ms = [](clk::time_point a, clk::time_point b) -> long long {
        return (long long) std::chrono::duration_cast<std::chrono::milliseconds>(b - a).count();
    };
    LOGi("multimodal: tokens=%zu n_pos=%lld n_ctx=%d eval_rc=%d | 预处理=%lldms 编码=%lldms",
         mtmd_helper_get_n_tokens(chunks), (long long) new_past,
         (int) llama_n_ctx(g_ctx), rc, ms(t0, t_after_pre), ms(t_after_pre, t_after_eval));
    if (rc != 0) {
        LOGe("multimodal: eval_chunks 失败 rc=%d(可能图片 token 超出 ctx)", rc);
    }

    // 4) 采样到 EOG
    std::string out;
    llama_pos pos = new_past;
    if (rc == 0) {
        const llama_vocab * vocab = llama_model_get_vocab(g_model);
        const int budget = maxTokens > 0 ? maxTokens : 256;
        llama_sampler * smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
        // ctx budget: audio embeds already occupy KV slots; without a guard,
        // find_slot overruns and segfaults (observed in llama_kv_cache::find_slot).
        const llama_pos ctxRoom = (llama_pos) llama_n_ctx(g_ctx) - new_past - 8;
        llama_token oneTok = 0;
        for (int i = 0; i < budget && i < ctxRoom; i++) {
        
            llama_token id = llama_sampler_sample(smpl, g_ctx, -1);
            llama_sampler_accept(smpl, id);
            if (llama_vocab_is_eog(vocab, id)) break;
            char buf[256];
            const int n = llama_token_to_piece(vocab, id, buf, sizeof(buf),
                                               (i == 0) ? 1 : 0, false);
            if (n > 0) out.append(buf, n);
            oneTok = id;
            llama_decode(g_ctx, llama_batch_get_one(&oneTok, 1));
            pos++;
        }
        llama_sampler_free(smpl);
                auto t_done = std::chrono::steady_clock::now();
        LOGi("multimodal: %d chars generated, 生成=%lldms, 总计=%lldms",
             (int) out.size(), ms(t_after_eval, t_done), ms(t0, t_done));
    }

    mtmd_input_chunks_free(chunks);
    mtmd_bitmap_free(res.bitmap);

    // 出口必须重建:视觉和 ASR 共用本函数,两者都会留下脏的 hybrid memory。
    // 语音路径尤其依赖它 —— ASR 转写之后还要过一次 LLM 变成对话回答。
    reset_context_after_mtmd();

    return out;
}

// 语音转写入口(ASR 专用固定提示词)
extern "C"
JNIEXPORT jstring JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeTranscribe(
        JNIEnv * env, jobject, jstring jAudioPath, jint jMaxTokens) {
    const std::string path = jstr_to_utf16(env, jAudioPath);
    const std::string out = muse_multimodal_generate(
        path, "请把这段音频转写成文字。", jMaxTokens > 0 ? jMaxTokens : 256);
    return env->NewStringUTF(out.c_str());
}

// 图片问答入口:带用户自己的问题
extern "C"
JNIEXPORT jstring JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeDescribeImage(
        JNIEnv * env, jobject, jstring jImagePath, jstring jPrompt, jint jMaxTokens) {
    const std::string path = jstr_to_utf16(env, jImagePath);
    std::string q = jstr_to_utf16(env, jPrompt);
    if (q.empty()) q = "请详细描述这张图片的内容。";
    const std::string out = muse_multimodal_generate(path, q, jMaxTokens > 0 ? jMaxTokens : 128);
    return env->NewStringUTF(out.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeUnload(
        JNIEnv *, jobject) {
    if (g_mtmd)  { mtmd_free(g_mtmd);  g_mtmd  = nullptr; }
    g_tmpls.reset();
    if (g_ctx)     { llama_free(g_ctx);          g_ctx     = nullptr; }
    if (g_model)   { llama_model_free(g_model);  g_model   = nullptr; }
    if (g_inited)  { llama_backend_free();       g_inited  = false; }
    LOGi("nativeUnload: done");
}
