#include <jni.h>
#include <android/log.h>
#include <exception>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "SawtFlowJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#if SAWT_HAS_TRANSCRIBE_CPP
#include "transcribe.h"
#endif

namespace {
std::mutex g_engine_mutex;
#if SAWT_HAS_TRANSCRIBE_CPP
transcribe_session* g_session = nullptr;
bool g_backends_initialized = false;
#endif
std::string g_loaded_path;
}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_dev_sawtstudio_flow_SawtNativeEngine_nativeIsCompiled(JNIEnv*, jobject) {
#if SAWT_HAS_TRANSCRIBE_CPP
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jstring JNICALL
Java_dev_sawtstudio_flow_SawtNativeEngine_nativeLoadModel(
    JNIEnv* env,
    jobject,
    jstring j_model_path,
    jint n_threads
) {
    try {
        const char* raw_path = env->GetStringUTFChars(j_model_path, nullptr);
        std::string model_path(raw_path ? raw_path : "");
        if (raw_path != nullptr) {
            env->ReleaseStringUTFChars(j_model_path, raw_path);
        }

        std::lock_guard<std::mutex> lock(g_engine_mutex);

#if SAWT_HAS_TRANSCRIBE_CPP
        if (!g_backends_initialized) {
            transcribe_init_backends_default();
            g_backends_initialized = true;
        }
        if (g_session != nullptr && g_loaded_path == model_path) {
            return env->NewStringUTF("OK");
        }
        if (g_session != nullptr) {
            transcribe_close(g_session);
            g_session = nullptr;
            g_loaded_path.clear();
        }

        transcribe_model_load_params mp;
        transcribe_model_load_params_init(&mp);

        transcribe_session_params sp;
        transcribe_session_params_init(&sp);
        sp.n_threads = n_threads > 0 ? n_threads : 4;

        transcribe_session* new_session = nullptr;
        transcribe_status st = transcribe_open(model_path.c_str(), &mp, &sp, &new_session);
        if (st != TRANSCRIBE_OK || new_session == nullptr) {
            LOGI("Primary transcribe_open failed (%d); retrying with CPU + no_mmap", st);
            transcribe_model_load_params_init(&mp);
            mp.backend = TRANSCRIBE_BACKEND_CPU;
            mp.no_mmap = true;
            new_session = nullptr;
            st = transcribe_open(model_path.c_str(), &mp, &sp, &new_session);
        }
        if (st != TRANSCRIBE_OK || new_session == nullptr) {
            const char* err = transcribe_status_string(st);
            LOGE("transcribe_open failed for %s: %s (%d)", model_path.c_str(), err, st);
            std::string msg = std::string("ERR:") + (err ? err : "open failed");
            return env->NewStringUTF(msg.c_str());
        }

        g_session = new_session;
        g_loaded_path = model_path;
        LOGI("Loaded Cohere Transcribe 2.0 GGUF on Android ARM64: %s", model_path.c_str());
        return env->NewStringUTF("OK");
#else
        return env->NewStringUTF("ERR:Native engine not linked in this build");
#endif
    } catch (const std::exception& e) {
        LOGE("C++ exception in nativeLoadModel: %s", e.what());
        std::string msg = std::string("ERR:") + e.what();
        return env->NewStringUTF(msg.c_str());
    } catch (...) {
        LOGE("Unknown C++ exception in nativeLoadModel");
        return env->NewStringUTF("ERR:Unknown native error during load");
    }
}

JNIEXPORT jstring JNICALL
Java_dev_sawtstudio_flow_SawtNativeEngine_nativeTranscribe(
    JNIEnv* env,
    jobject,
    jfloatArray j_pcm16k,
    jstring j_language,
    jboolean clean_style
) {
    try {
        std::lock_guard<std::mutex> lock(g_engine_mutex);

#if SAWT_HAS_TRANSCRIBE_CPP
        if (g_session == nullptr) {
            return env->NewStringUTF("ERR:Model not loaded");
        }

        jsize n_samples = env->GetArrayLength(j_pcm16k);
        if (n_samples < 1600) {
            return env->NewStringUTF("");
        }

        std::vector<float> pcm(static_cast<size_t>(n_samples));
        env->GetFloatArrayRegion(j_pcm16k, 0, n_samples, pcm.data());

        std::string lang;
        if (j_language != nullptr) {
            const char* raw_lang = env->GetStringUTFChars(j_language, nullptr);
            if (raw_lang != nullptr) {
                lang = raw_lang;
                env->ReleaseStringUTFChars(j_language, raw_lang);
            }
        }

        transcribe_run_params rp;
        transcribe_run_params_init(&rp);
        rp.timestamps = TRANSCRIBE_TIMESTAMPS_NONE;
        rp.transcript_style = clean_style
            ? TRANSCRIBE_TRANSCRIPT_STYLE_CLEAN
            : TRANSCRIBE_TRANSCRIPT_STYLE_VERBATIM;
        rp.language = (lang.empty() || lang == "auto") ? nullptr : lang.c_str();

        transcribe_status st = transcribe_run(g_session, pcm.data(), pcm.size(), &rp);
        if (st != TRANSCRIBE_OK && st != TRANSCRIBE_ERR_OUTPUT_TRUNCATED && st != TRANSCRIBE_ERR_OUTPUT_REPETITION) {
            const char* err = transcribe_status_string(st);
            LOGE("transcribe_run failed: %s (%d)", err, st);
            std::string msg = std::string("ERR:") + (err ? err : "run failed");
            return env->NewStringUTF(msg.c_str());
        }

        const char* txt = transcribe_full_text(g_session);
        return env->NewStringUTF(txt ? txt : "");
#else
        return env->NewStringUTF("ERR:Native engine not linked");
#endif
    } catch (const std::exception& e) {
        LOGE("C++ exception in nativeTranscribe: %s", e.what());
        std::string msg = std::string("ERR:") + e.what();
        return env->NewStringUTF(msg.c_str());
    } catch (...) {
        LOGE("Unknown C++ exception in nativeTranscribe");
        return env->NewStringUTF("ERR:Unknown native error during transcribe");
    }
}

JNIEXPORT void JNICALL
Java_dev_sawtstudio_flow_SawtNativeEngine_nativeClose(JNIEnv*, jobject) {
    try {
        std::lock_guard<std::mutex> lock(g_engine_mutex);
#if SAWT_HAS_TRANSCRIBE_CPP
        if (g_session != nullptr) {
            transcribe_close(g_session);
            g_session = nullptr;
            g_loaded_path.clear();
        }
#endif
    } catch (...) {
        LOGE("Unknown C++ exception in nativeClose");
    }
}

}  // extern "C"
