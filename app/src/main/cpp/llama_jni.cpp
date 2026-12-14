#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "LlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct Session {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    std::string chat_template;
    std::atomic<bool> stop{false};
    std::mutex mutex;
};

std::atomic<bool> g_backend_initialized{false};

void ensure_backend() {
    if (!g_backend_initialized.exchange(true)) {
        llama_backend_init();
    }
}

Session * as_session(jlong handle) {
    return reinterpret_cast<Session *>(handle);
}

std::vector<llama_token> tokenize(const llama_vocab * vocab, const std::string & text, bool add_special) {
    int32_t n = -llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), nullptr, 0, add_special, true);
    if (n <= 0) {
        return {};
    }
    std::vector<llama_token> tokens(n);
    int32_t written = llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), tokens.data(), n, add_special, true);
    if (written < 0) {
        return {};
    }
    tokens.resize(written);
    return tokens;
}

std::string token_to_piece(const llama_vocab * vocab, llama_token token) {
    char buf[256];
    int32_t n = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, true);
    if (n >= 0) {
        return std::string(buf, n);
    }
    std::vector<char> big(-n);
    int32_t m = llama_token_to_piece(vocab, token, big.data(), (int32_t) big.size(), 0, true);
    if (m <= 0) {
        return std::string();
    }
    return std::string(big.data(), m);
}

std::string apply_template(Session * s, std::vector<llama_chat_message> & chat, bool add_assistant) {
    const char * primary = s->chat_template.c_str();
    int32_t len = llama_chat_apply_template(primary, chat.data(), chat.size(), add_assistant, nullptr, 0);
    if (len < 0) {
        len = llama_chat_apply_template("chatml", chat.data(), chat.size(), add_assistant, nullptr, 0);
    }
    if (len < 0) {
        return std::string();
    }
    std::vector<char> buf(len + 1, '\0');
    int32_t written = llama_chat_apply_template(primary, chat.data(), chat.size(), add_assistant, buf.data(), (int32_t) buf.size());
    if (written < 0) {
        written = llama_chat_apply_template("chatml", chat.data(), chat.size(), add_assistant, buf.data(), (int32_t) buf.size());
    }
    if (written < 0) {
        return std::string();
    }
    return std::string(buf.data(), written);
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_isSupported(JNIEnv *, jclass) {
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_backendInit(JNIEnv *, jclass) {
    ensure_backend();
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_loadModel(JNIEnv * env, jclass, jstring jpath, jint n_ctx, jint n_threads, jint n_gpu_layers) {
    ensure_backend();

    const char * path = env->GetStringUTFChars(jpath, nullptr);
    std::string model_path(path);
    env->ReleaseStringUTFChars(jpath, path);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = n_gpu_layers;

    llama_model * model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (model == nullptr) {
        LOGE("failed to load model: %s", model_path.c_str());
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) (n_ctx > 0 ? n_ctx : 2048);
    cparams.n_threads = n_threads;
    cparams.n_threads_batch = n_threads;

    llama_context * ctx = llama_init_from_model(model, cparams);
    if (ctx == nullptr) {
        LOGE("failed to create context");
        llama_model_free(model);
        return 0;
    }

    auto * session = new Session();
    session->model = model;
    session->ctx = ctx;
    session->vocab = llama_model_get_vocab(model);

    const char * tmpl = llama_model_chat_template(model, nullptr);
    session->chat_template = tmpl != nullptr ? tmpl : "chatml";

    LOGI("model loaded: n_params=%lld n_ctx_train=%d",
         (long long) llama_model_n_params(model),
         (int) llama_model_n_ctx_train(model));

    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_applyChatTemplate(JNIEnv * env, jclass, jlong handle, jobjectArray roles, jobjectArray contents, jboolean add_assistant) {
    Session * s = as_session(handle);
    if (s == nullptr) {
        return env->NewStringUTF("");
    }

    jsize n = env->GetArrayLength(roles);
    std::vector<std::string> role_store(n);
    std::vector<std::string> content_store(n);
    for (jsize i = 0; i < n; ++i) {
        jstring jr = (jstring) env->GetObjectArrayElement(roles, i);
        jstring jc = (jstring) env->GetObjectArrayElement(contents, i);
        const char * r = jr != nullptr ? env->GetStringUTFChars(jr, nullptr) : "";
        const char * c = jc != nullptr ? env->GetStringUTFChars(jc, nullptr) : "";
        role_store[i] = r != nullptr ? r : "";
        content_store[i] = c != nullptr ? c : "";
        if (jr != nullptr) {
            env->ReleaseStringUTFChars(jr, r);
            env->DeleteLocalRef(jr);
        }
        if (jc != nullptr) {
            env->ReleaseStringUTFChars(jc, c);
            env->DeleteLocalRef(jc);
        }
    }

    std::vector<llama_chat_message> chat(n);
    for (jsize i = 0; i < n; ++i) {
        chat[i].role = role_store[i].c_str();
        chat[i].content = content_store[i].c_str();
    }

    std::string out = apply_template(s, chat, add_assistant == JNI_TRUE);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_generate(JNIEnv * env, jclass, jlong handle, jstring jprompt, jint max_tokens, jfloat temperature, jint top_k, jfloat top_p, jfloat min_p, jobject callback) {
    Session * s = as_session(handle);
    if (s == nullptr) {
        return;
    }

    std::lock_guard<std::mutex> lock(s->mutex);
    s->stop.store(false);

    const char * prompt = env->GetStringUTFChars(jprompt, nullptr);
    std::string prompt_str(prompt);
    env->ReleaseStringUTFChars(jprompt, prompt);

    llama_memory_clear(llama_get_memory(s->ctx), true);

    std::vector<llama_token> tokens = tokenize(s->vocab, prompt_str, true);
    if (tokens.empty()) {
        LOGE("tokenize produced no tokens");
        return;
    }

    if (llama_decode(s->ctx, llama_batch_get_one(tokens.data(), (int32_t) tokens.size())) != 0) {
        LOGE("prompt decode failed");
        return;
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_min_p(min_p, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    jmethodID method = nullptr;
    jclass cls = nullptr;
    if (callback != nullptr) {
        cls = env->GetObjectClass(callback);
        method = env->GetMethodID(cls, "onToken", "(Ljava/lang/String;)Z");
    }

    for (int32_t i = 0; i < max_tokens; ++i) {
        if (s->stop.load()) {
            break;
        }

        llama_token id = llama_sampler_sample(smpl, s->ctx, -1);
        if (llama_vocab_is_eog(s->vocab, id)) {
            break;
        }
        llama_sampler_accept(smpl, id);

        std::string piece = token_to_piece(s->vocab, id);
        if (!piece.empty() && callback != nullptr && method != nullptr) {
            jstring jpiece = env->NewStringUTF(piece.c_str());
            jboolean keep = env->CallBooleanMethod(callback, method, jpiece);
            env->DeleteLocalRef(jpiece);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                break;
            }
            if (keep == JNI_FALSE) {
                break;
            }
        }

        if (llama_decode(s->ctx, llama_batch_get_one(&id, 1)) != 0) {
            break;
        }
    }

    llama_sampler_free(smpl);
    if (cls != nullptr) {
        env->DeleteLocalRef(cls);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_stop(JNIEnv *, jclass, jlong handle) {
    Session * s = as_session(handle);
    if (s != nullptr) {
        s->stop.store(true);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_freeModel(JNIEnv *, jclass, jlong handle) {
    Session * s = as_session(handle);
    if (s == nullptr) {
        return;
    }
    s->stop.store(true);
    std::lock_guard<std::mutex> lock(s->mutex);
    if (s->ctx != nullptr) {
        llama_free(s->ctx);
    }
    if (s->model != nullptr) {
        llama_model_free(s->model);
    }
    delete s;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_modelInfo(JNIEnv * env, jclass, jlong handle) {
    Session * s = as_session(handle);
    jlongArray arr = env->NewLongArray(3);
    if (s == nullptr) {
        return arr;
    }
    jlong vals[3];
    vals[0] = (jlong) llama_model_n_params(s->model);
    vals[1] = (jlong) llama_model_n_ctx_train(s->model);
    vals[2] = (jlong) llama_model_size(s->model);
    env->SetLongArrayRegion(arr, 0, 3, vals);
    return arr;
}
