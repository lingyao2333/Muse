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
#include <cstring>
#include <string>
#include <vector>
#include <sys/stat.h>

#include "llama.h"
#include "ggml-backend.h"

#define LOG_TAG "muse_llama"
#define LOGi(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGe(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGw(...) __android_log_print(ANDROID_LOG_WARN,  LOG_TAG, __VA_ARGS__)

static llama_model   * g_model   = nullptr;
static llama_context * g_ctx     = nullptr;
static llama_sampler * g_sampler = nullptr;
static bool           g_inited  = false;

extern "C"
JNIEXPORT void JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeInit(
        JNIEnv *, jobject) {
    if (g_inited) return;

    // Sprint 44: 强制 dlopen GGML CPU backend shared lib(per-variant 名称)。
    // llama.cpp v0.4.0 GGML_CPU_ALL_VARIANTS 输出多个 variant:
    //   - arm64-v8a: libggml-cpu-android_armv8*.so
    //   - x86_64:    libggml-cpu-<微架构名>.so(alderlake/haswell/sandybridge/x64 等)
    // 挑当前 ABI 匹配的加载,调 ggml_backend_cpu_init 注册 backend。
    // 否则 llama_model_load_from_file 会抛 "no backends are loaded"。
    const char * candidates[] = {
        // arm64-v8a(真机主流)
        "libggml-cpu-android_armv9.2_2.so",   // ARMv9.2
        "libggml-cpu-android_armv9.0_1.so",   // ARMv9.0
        "libggml-cpu-android_armv8.6_1.so",   // Cortex-A55/A76
        "libggml-cpu-android_armv8.2_2.so",   // Cortex-A77
        "libggml-cpu-android_armv8.2_1.so",   // Cortex-A76
        "libggml-cpu-android_armv8.0_1.so",   // ARMv8.0
        // x86_64(模拟器主流)
        "libggml-cpu-alderlake.so",            // Intel 12 代
        "libggml-cpu-cannonlake.so",
        "libggml-cpu-cascadelake.so",
        "libggml-cpu-icelake.so",
        "libggml-cpu-haswell.so",              // 经典 x86_64
        "libggml-cpu-x64.so",                  // 通用 x86_64
        "libggml-cpu-skylakex.so",
        "libggml-cpu-sapphirerapids.so",
        "libggml-cpu-cooperlake.so",
        "libggml-cpu-sandybridge.so",
        "libggml-cpu-ivybridge.so",
        "libggml-cpu-piledriver.so",
        "libggml-cpu-sse42.so",
        "libggml-cpu-zen4.so",
        "libggml-cpu.so",                      // generic
        nullptr,
    };
    void * cpu_handle = nullptr;
    for (int i = 0; candidates[i] != nullptr; i++) {
        cpu_handle = dlopen(candidates[i], RTLD_NOW | RTLD_GLOBAL);
        if (cpu_handle != nullptr) {
            LOGi("nativeInit: dlopen %s success", candidates[i]);
            break;
        }
    }
    if (cpu_handle != nullptr) {
        // Sprint 46: GGML_BACKEND_DL=ON 模式下,CPU backend .so 导出的是 ggml_backend_init()
        // (不是 ggml_backend_cpu_init())。GGML_BACKEND_DL_IMPL 宏在 dl-impl 上下文把
        // ggml_backend_cpu_reg 包成 ggml_backend_init 供 ggml_backend_load_best() 动态加载。
        // 但 ggml_backend_load_all() 内部 load_best 列表(cuda/vulkan/...) 不包含 "cpu",
        // 所以必须手动调 ggml_backend_init() 让 CPU backend 注册到全局 reg 表,
        // 否则 llama_model_load_from_file 在 "ggml_backend_reg_count() == 0" 检查失败
        // 返 nullptr("no backends are loaded")。
        // 同时保留 ggml_backend_cpu_init() 调用以触发 ggml_cpu_init() 的 CPU feature detect。
        using cpu_init_fn = void (*)();
        auto cpu_init = (cpu_init_fn) dlsym(cpu_handle, "ggml_backend_cpu_init");
        if (cpu_init != nullptr) {
            cpu_init();
            LOGi("nativeInit: ggml_backend_cpu_init() called (CPU feature detect done)");
        } else {
            LOGw("nativeInit: ggml_backend_cpu_init symbol not found");
        }
        auto dl_init = (ggml_backend_reg_t (*)()) dlsym(cpu_handle, "ggml_backend_init");
        if (dl_init != nullptr) {
            ggml_backend_reg_t reg = dl_init();
            if (reg != nullptr) {
                ggml_backend_register(reg);
                LOGi("nativeInit: ggml_backend_init() registered (CPU backend now in reg table)");
            } else {
                LOGw("nativeInit: ggml_backend_init() returned NULL");
            }
        } else {
            LOGw("nativeInit: ggml_backend_init symbol not found (static .so build?)");
        }
    } else {
        LOGw("nativeInit: no libggml-cpu-android_* variant loaded");
    }

    ggml_backend_load_all();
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
    LOGi("nativeLoadModel: loading '%s' (n_ctx=%d, n_threads=%d, n_gpu_layers=%d, load_mode=%d/AUTO, lazy=%d/AUTO)",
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

    // 2. 构造 context params(v0.4.0 无 default factory,直接填字段)
    llama_context_params ctxParams;
    std::memset(&ctxParams, 0, sizeof(ctxParams));
    ctxParams.n_ctx = nCtx > 0 ? nCtx : 2048;
    ctxParams.n_threads = nThreads > 0 ? nThreads : 4;
    ctxParams.n_batch = 512;

    g_ctx = llama_init_from_model(g_model, ctxParams);
    if (!g_ctx) {
        LOGe("nativeLoadModel: failed to create context");
        llama_model_free(g_model);
        g_model = nullptr;
        return -4;
    }

    // 3. 构造 sampler chain(v0.4.0 唯一合法方式)
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    g_sampler = llama_sampler_chain_init(sparams);
    if (!g_sampler) {
        LOGe("nativeLoadModel: failed to init sampler chain");
        llama_free(g_ctx);
        g_ctx = nullptr;
        llama_model_free(g_model);
        g_model = nullptr;
        return -5;
    }
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(g_sampler, llama_sampler_init_dist(42));

    env->ReleaseStringUTFChars(jModelPath, modelPath);
    LOGi("nativeLoadModel: success");
    return 0;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeComplete(
        JNIEnv *env, jobject, jstring jPrompt, jint maxTokens, jfloat temperature) {
    if (!g_ctx || !g_model || !g_sampler) {
        LOGe("nativeComplete: model not loaded");
        return env->NewStringUTF("");
    }

    const char *prompt = env->GetStringUTFChars(jPrompt, nullptr);
    const size_t promptLen = strlen(prompt);
    LOGi("nativeComplete: prompt_len=%zu", promptLen);

    // 1. Tokenize(v0.4.0 7 参)
    int maxTokensToGen = maxTokens > 0 ? maxTokens : 512;
    std::vector<llama_token> promptTokens(maxTokensToGen);
    int nTokens = llama_tokenize(
        llama_model_get_vocab(g_model),
        prompt,
        (int32_t)promptLen,
        promptTokens.data(),
        (int32_t)promptTokens.size(),
        /*add_special=*/ true,
        /*parse_special=*/ true
    );
    env->ReleaseStringUTFChars(jPrompt, prompt);
    if (nTokens < 0) {
        LOGe("nativeComplete: tokenization failed (nTokens=%d)", nTokens);
        return env->NewStringUTF("");
    }
    if (nTokens > (int)promptTokens.size()) {
        LOGw("nativeComplete: prompt too long (%d > %d), truncating", nTokens, (int)promptTokens.size());
        nTokens = (int)promptTokens.size();
    }
    promptTokens.resize(nTokens);
    LOGi("nativeComplete: tokenized %d prompt tokens", nTokens);

    // 2. Prefill(用 llama_batch_get_one 一次生成 batch)
    llama_batch prefill = llama_batch_get_one(promptTokens.data(), nTokens);
    prefill.logits[nTokens - 1] = true;  // 最后位置采样
    if (llama_decode(g_ctx, prefill) != 0) {
        LOGe("nativeComplete: prefill decode failed");
        // 注意:llama_batch_get_one 返回的 batch 无需 free(它是栈分配)
        return env->NewStringUTF("");
    }

    // 3. 生成循环
    std::string output;
    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    int nCur = nTokens;
    for (int i = 0; i < maxTokensToGen; i++) {
        llama_token newToken = llama_sampler_sample(g_sampler, g_ctx, -1);
        llama_sampler_accept(g_sampler, newToken);

        if (llama_vocab_is_eog(vocab, newToken)) {
            LOGi("nativeComplete: EOG at gen %d", i);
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

        // 喂下一 token(单 token batch)
        llama_token singleTok = newToken;
        llama_batch next = llama_batch_get_one(&singleTok, 1);
        next.logits[0] = true;
        if (llama_decode(g_ctx, next) != 0) {
            LOGe("nativeComplete: decode failed at gen %d", i);
            break;
        }
        nCur++;
    }

    LOGi("nativeComplete: generated %zu chars", output.size());
    return env->NewStringUTF(output.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_muse_llama_MuseLlamaRuntime_nativeUnload(
        JNIEnv *, jobject) {
    if (g_sampler) { llama_sampler_free(g_sampler); g_sampler = nullptr; }
    if (g_ctx)     { llama_free(g_ctx);          g_ctx     = nullptr; }
    if (g_model)   { llama_model_free(g_model);  g_model   = nullptr; }
    if (g_inited)  { llama_backend_free();       g_inited  = false; }
    LOGi("nativeUnload: done");
}
