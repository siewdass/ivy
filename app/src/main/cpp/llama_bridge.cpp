#include <jni.h>
#include <android/log.h>

#include <string>
#include <vector>

#include "llama.h"

#define TAG "NexusLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

struct Session {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;

    ~Session() {
        if (ctx) llama_free(ctx);
        if (model) llama_model_free(model);
    }
};

static std::string to_string(JNIEnv * env, jstring s) {
    if (s == nullptr) return {};
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string out(c == nullptr ? "" : c);
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_nexus_voice_local_Llama_nativeLoad(JNIEnv * env, jclass, jstring jpath, jint threads) {
    const std::string path = to_string(env, jpath);
    llama_backend_init();

    auto * s = new Session();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    s->model = llama_model_load_from_file(path.c_str(), mp);
    if (s->model == nullptr) {
        LOGI("no pude cargar %s", path.c_str());
        delete s;
        return 0;
    }
    s->vocab = llama_model_get_vocab(s->model);

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 512;
    cp.n_batch = 256;
    cp.n_ubatch = 256;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    s->ctx = llama_init_from_model(s->model, cp);
    if (s->ctx == nullptr) {
        delete s;
        return 0;
    }
    LOGI("modelo cargado (%s)", path.c_str());
    return reinterpret_cast<jlong>(s);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nexus_voice_local_Llama_nativeGenerate(
        JNIEnv * env, jclass, jlong handle, jstring jprompt, jstring jgrammar, jint n_predict) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (s == nullptr) return env->NewStringUTF("");

    const std::string text = to_string(env, jprompt);
    const std::string grammar = to_string(env, jgrammar);

    const int needed = -llama_tokenize(
        s->vocab, text.c_str(), (int) text.size(), nullptr, 0, true, true);
    if (needed <= 0) return env->NewStringUTF("");
    std::vector<llama_token> tokens(needed);
    if (llama_tokenize(s->vocab, text.c_str(), (int) text.size(),
                       tokens.data(), needed, true, true) < 0) {
        return env->NewStringUTF("");
    }

    llama_memory_clear(llama_get_memory(s->ctx), true);

    for (int i = 0; i < needed; i += 128) {
        const int n = needed - i < 128 ? needed - i : 128;
        if (llama_decode(s->ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) {
            return env->NewStringUTF("");
        }
    }

    llama_sampler * chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!grammar.empty()) {
        llama_sampler * g = llama_sampler_init_grammar(s->vocab, grammar.c_str(), "root");
        // gen wants greedy: any temperature would fight the grammar
        if (g != nullptr) llama_sampler_chain_add(chain, g);
    }
    llama_sampler_chain_add(chain, llama_sampler_init_greedy());

    std::string out;
    for (int i = 0; i < n_predict; i++) {
        const llama_token id = llama_sampler_sample(chain, s->ctx, -1);
        if (llama_vocab_is_eog(s->vocab, id)) break;
        char buf[256];
        const int n = llama_token_to_piece(s->vocab, id, buf, sizeof(buf), 0, true);
        if (n > 0) out.append(buf, n);
        if (llama_decode(s->ctx, llama_batch_get_one(const_cast<llama_token *>(&id), 1)) != 0) break;
    }
    llama_sampler_free(chain);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_nexus_voice_local_Llama_nativeFree(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Session *>(handle);
}
