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
#include <string>
#include <vector>
#include <sys/stat.h>
#include <sys/system_properties.h>

#include "llama.h"
#include "ggml-backend.h"

#define LOG_TAG "muse_llama"
#define LOGi(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGe(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGw(...) __android_log_print(ANDROID_LOG_WARN,  LOG_TAG, __VA_ARGS__)

static llama_model   * g_model   = nullptr;
static llama_context * g_ctx     = nullptr;
static bool           g_inited  = false;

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

    g_ctx = llama_init_from_model(g_model, ctxParams);
    if (!g_ctx) {
        LOGe("nativeLoadModel: failed to create context");
        llama_model_free(g_model);
        g_model = nullptr;
        return -4;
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

extern "C"
JNIEXPORT void JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeUnload(
        JNIEnv *, jobject) {
    if (g_ctx)     { llama_free(g_ctx);          g_ctx     = nullptr; }
    if (g_model)   { llama_model_free(g_model);  g_model   = nullptr; }
    if (g_inited)  { llama_backend_free();       g_inited  = false; }
    LOGi("nativeUnload: done");
}
