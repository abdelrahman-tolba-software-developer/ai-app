/* phonon_jni.cpp — Android JNI shim over Phonon's C ABI (native/phonon/ptts.h).
 *
 * libptts_ffi.so is a Rust build (native/phonon/build-android.sh) that is not
 * always present, so it is dlopen()ed on first use instead of linked: an APK
 * without it still installs and runs, and PhononNative.isAvailable() reports
 * false so Settings can say the natural voice is not in this build.
 *
 * Natives are registered in JNI_OnLoad against com.bonsai.chat.speech.PhononNative
 * (same pattern as llama_jni.cpp — no reflection lookups per call). */
#include <jni.h>
#include <dlfcn.h>
#include <android/log.h>

#include <cstdlib>
#include <mutex>
#include <string>

#include "ptts.h"

#define LOG_TAG "phonon_jni"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

constexpr const char * CLASS_NAME = "com/bonsai/chat/speech/PhononNative";
constexpr const char * CB_CLASS = "com/bonsai/chat/speech/PhononPcmCallback";

struct Api {
    decltype(&ptts_new) create = nullptr;
    decltype(&ptts_speak) speak = nullptr;
    decltype(&ptts_set_voice) set_voice = nullptr;
    decltype(&ptts_last_error) last_error = nullptr;
    decltype(&ptts_free) destroy = nullptr;
};

std::once_flag g_load_once;
Api g_api;
bool g_api_ok = false;
std::string g_load_error;

jmethodID g_on_pcm = nullptr;

template <typename T>
bool bind(void * lib, const char * name, T & slot) {
    slot = reinterpret_cast<T>(dlsym(lib, name));
    if (!slot) {
        g_load_error = std::string("missing symbol ") + name;
        return false;
    }
    return true;
}

void load_api() {
    // Two worker threads is what upstream recommends for one speech stream on
    // big.LITTLE phones; the default (one per core) mostly adds contention with
    // llama.cpp. Must be set before the first ptts_new.
    setenv("RAYON_NUM_THREADS", "2", 0);
    void * lib = dlopen("libptts_ffi.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        const char * err = dlerror();
        g_load_error = err ? err : "dlopen failed";
        LOGW("natural voice unavailable: %s", g_load_error.c_str());
        return;
    }
    g_api_ok = bind(lib, "ptts_new", g_api.create) &&
               bind(lib, "ptts_speak", g_api.speak) &&
               bind(lib, "ptts_set_voice", g_api.set_voice) &&
               bind(lib, "ptts_last_error", g_api.last_error) &&
               bind(lib, "ptts_free", g_api.destroy);
    if (!g_api_ok) {
        LOGW("natural voice unavailable: %s", g_load_error.c_str());
    }
}

bool api() {
    std::call_once(g_load_once, load_api);
    return g_api_ok;
}

PttsHandle * as_handle(jlong h) { return reinterpret_cast<PttsHandle *>(h); }

thread_local std::string t_error;

struct SpeakCtx {
    JNIEnv * env;
    jobject callback;
    jfloatArray scratch;
    jsize scratch_len;
};

/* Runs on the thread that called nativeSpeak (a JVM thread), so env is valid
 * without AttachCurrentThread. Returning false stops synthesis early. */
bool on_frames(const float * pcm, size_t n, void * user) {
    auto * ctx = static_cast<SpeakCtx *>(user);
    JNIEnv * env = ctx->env;
    if (static_cast<jsize>(n) > ctx->scratch_len) {
        if (ctx->scratch) env->DeleteLocalRef(ctx->scratch);
        ctx->scratch = env->NewFloatArray(static_cast<jsize>(n));
        ctx->scratch_len = static_cast<jsize>(n);
        if (!ctx->scratch) return false; // OOM: stop rather than crash
    }
    env->SetFloatArrayRegion(ctx->scratch, 0, static_cast<jsize>(n), pcm);
    jboolean keep = env->CallBooleanMethod(ctx->callback, g_on_pcm, ctx->scratch,
                                           static_cast<jint>(n));
    if (env->ExceptionCheck()) {
        // leave the exception pending; Kotlin rethrows it after nativeSpeak
        return false;
    }
    return keep == JNI_TRUE;
}

jboolean native_is_available(JNIEnv *, jclass) { return api() ? JNI_TRUE : JNI_FALSE; }

jlong native_load(JNIEnv * env, jclass, jstring dir, jstring lang) {
    if (!api()) {
        t_error = g_load_error;
        return 0;
    }
    const char * d = env->GetStringUTFChars(dir, nullptr);
    const char * l = env->GetStringUTFChars(lang, nullptr);
    PttsHandle * h = g_api.create(d, PTTS_UNIT_CPU, l);
    if (!h) {
        const char * err = g_api.last_error(nullptr);
        t_error = err ? err : "ptts_new failed";
    }
    env->ReleaseStringUTFChars(dir, d);
    env->ReleaseStringUTFChars(lang, l);
    return reinterpret_cast<jlong>(h);
}

jboolean native_speak(JNIEnv * env, jclass, jlong handle, jstring text, jobject callback) {
    if (!api() || handle == 0) return JNI_FALSE;
    const char * t = env->GetStringUTFChars(text, nullptr);
    SpeakCtx ctx{env, callback, nullptr, 0};
    PttsResult result{};
    bool ok = g_api.speak(as_handle(handle), t, on_frames, &ctx, &result);
    env->ReleaseStringUTFChars(text, t);
    if (ctx.scratch) env->DeleteLocalRef(ctx.scratch);
    if (!ok) {
        const char * err = g_api.last_error(as_handle(handle));
        t_error = err ? err : "ptts_speak failed";
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

jboolean native_set_voice(JNIEnv * env, jclass, jlong handle, jstring name) {
    if (!api() || handle == 0) return JNI_FALSE;
    const char * n = env->GetStringUTFChars(name, nullptr);
    bool ok = g_api.set_voice(as_handle(handle), n);
    env->ReleaseStringUTFChars(name, n);
    return ok ? JNI_TRUE : JNI_FALSE;
}

void native_free(JNIEnv *, jclass, jlong handle) {
    if (api() && handle != 0) g_api.destroy(as_handle(handle));
}

jstring native_last_error(JNIEnv * env, jclass) {
    return env->NewStringUTF(t_error.c_str());
}

const JNINativeMethod g_methods[] = {
    {"nativeIsAvailable", "()Z", reinterpret_cast<void *>(native_is_available)},
    {"nativeLoad", "(Ljava/lang/String;Ljava/lang/String;)J", reinterpret_cast<void *>(native_load)},
    {"nativeSpeak", "(JLjava/lang/String;Lcom/bonsai/chat/speech/PhononPcmCallback;)Z",
     reinterpret_cast<void *>(native_speak)},
    {"nativeSetVoice", "(JLjava/lang/String;)Z", reinterpret_cast<void *>(native_set_voice)},
    {"nativeFree", "(J)V", reinterpret_cast<void *>(native_free)},
    {"nativeLastError", "()Ljava/lang/String;", reinterpret_cast<void *>(native_last_error)},
};

}  // namespace

JNIEXPORT jint JNI_OnLoad(JavaVM * vm, void *) {
    JNIEnv * env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass clazz = env->FindClass(CLASS_NAME);
    if (!clazz) return JNI_ERR;
    jclass cb = env->FindClass(CB_CLASS);
    if (!cb) return JNI_ERR;
    g_on_pcm = env->GetMethodID(cb, "onPcm", "([FI)Z");
    if (!g_on_pcm) return JNI_ERR;
    if (env->RegisterNatives(clazz, g_methods,
                             static_cast<jint>(sizeof(g_methods) / sizeof(g_methods[0]))) != 0) {
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}
