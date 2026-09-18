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
#include <cstring>
#include <string>
#include <vector>

#include "llama.h"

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
    ggml_backend_load_all();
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
    LOGi("nativeLoadModel: loading '%s' (n_ctx=%d, n_threads=%d)", modelPath, nCtx, nThreads);
    g_model = llama_model_load_from_file(modelPath, modelParams);
    env->ReleaseStringUTFChars(jModelPath, modelPath);
    if (!g_model) {
        LOGe("nativeLoadModel: failed to load model");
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
