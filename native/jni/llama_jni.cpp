/* llama_jni.cpp — Android-only thin JNI wrapper around the bonsai_* C ABI.
 * Registers natives eagerly in JNI_OnLoad against
 * com.bonsai.chat.bridge.LlamaNative (no reflective lookup). */
#include <jni.h>

#include <string>
#include <vector>

#include "bonsai_bridge.h"

#define CLASS_NAME "com/bonsai/chat/bridge/LlamaNative"

static jmethodID g_mid_on_batch = nullptr;

struct GenCtx {
    JNIEnv * env;
    jobject callback;  /* local ref, valid for the duration of the call */
};

static JavaVM *g_vm = nullptr;

static void batch_cb(void * user, const char * utf8, int32_t len) {
    auto * ctx = static_cast<GenCtx *>(user);
    JNIEnv * env = ctx->env;
    /* generate() runs on a coroutine (already-attached) thread, but guard:
     * obtain a JNIEnv for the current thread and scope local refs. */
    JNIEnv *cur = nullptr;
    bool attached = false;
    if (g_vm->GetEnv(reinterpret_cast<void **>(&cur), JNI_VERSION_1_6) != JNI_OK) {
        if (g_vm->AttachCurrentThread(&cur, nullptr) != JNI_OK) {
            return;
        }
        attached = true;
    }
    if (cur->PushLocalFrame(16) < 0) {
        if (attached) g_vm->DetachCurrentThread();
        return;
    }
    jbyteArray arr = cur->NewByteArray(len);
    if (arr) {
        cur->SetByteArrayRegion(arr, 0, len,
                                reinterpret_cast<const jbyte *>(utf8));
        cur->CallVoidMethod(ctx->callback, g_mid_on_batch, arr);
    }
    cur->PopLocalFrame(nullptr);
    if (attached) {
        g_vm->DetachCurrentThread();
    }
    (void)env;
}

static jlong native_load(JNIEnv * env, jobject, jstring path, jint n_ctx,
                         jint n_gpu_layers, jboolean flash_attn,
                         jboolean kv_q8) {
    const char * p = env->GetStringUTFChars(path, nullptr);
    int64_t h = bonsai_load(p, n_ctx, n_gpu_layers, flash_attn ? 1 : 0,
                            kv_q8 ? 1 : 0);
    env->ReleaseStringUTFChars(path, p);
    return static_cast<jlong>(h);
}

static jstring native_apply_template(JNIEnv * env, jobject, jlong handle,
                                     jobjectArray roles,
                                     jobjectArray contents,
                                     jboolean add_gen_prompt) {
    const jsize n = env->GetArrayLength(roles);
    std::vector<std::string> role_store(static_cast<size_t>(n));
    std::vector<std::string> content_store(static_cast<size_t>(n));
    std::vector<const char *> role_ptrs(static_cast<size_t>(n));
    std::vector<const char *> content_ptrs(static_cast<size_t>(n));

    for (jsize i = 0; i < n; ++i) {
        auto role = (jstring) env->GetObjectArrayElement(roles, i);
        auto content = (jstring) env->GetObjectArrayElement(contents, i);
        const char * rs = env->GetStringUTFChars(role, nullptr);
        const char * cs = env->GetStringUTFChars(content, nullptr);
        role_store[i] = rs;
        content_store[i] = cs;
        role_ptrs[i] = role_store[i].c_str();
        content_ptrs[i] = content_store[i].c_str();
        env->ReleaseStringUTFChars(role, rs);
        env->ReleaseStringUTFChars(content, cs);
        env->DeleteLocalRef(role);
        env->DeleteLocalRef(content);
    }

    char * out = bonsai_apply_template(handle, role_ptrs.data(),
                                       content_ptrs.data(), n,
                                       add_gen_prompt ? 1 : 0);
    jstring result = nullptr;
    if (out) {
        result = env->NewStringUTF(out);
        bonsai_free_string(out);
    } else {
        result = env->NewStringUTF("");
    }
    return result;
}

static jint native_generate(JNIEnv * env, jobject, jlong handle, jstring prompt,
                            jfloat temp, jfloat top_p, jint top_k, jfloat min_p,
                            jfloat presence, jfloat repeat_pen,
                            jint repeat_last_n, jint max_tokens,
                            jobjectArray stop_tags, jobject callback) {
    const char * p = env->GetStringUTFChars(prompt, nullptr);

    const jsize ntags = env->GetArrayLength(stop_tags);
    std::vector<std::string> tag_store(static_cast<size_t>(ntags));
    std::vector<const char *> tag_ptrs(static_cast<size_t>(ntags));
    for (jsize i = 0; i < ntags; ++i) {
        auto t = (jstring) env->GetObjectArrayElement(stop_tags, i);
        const char * ts = env->GetStringUTFChars(t, nullptr);
        tag_store[i] = ts;
        tag_ptrs[i] = tag_store[i].c_str();
        env->ReleaseStringUTFChars(t, ts);
        env->DeleteLocalRef(t);
    }

    bonsai_gen_params params{};
    params.temp = temp;
    params.top_p = top_p;
    params.top_k = top_k;
    params.min_p = min_p;
    params.presence_penalty = presence;
    params.repeat_penalty = repeat_pen;
    params.repeat_last_n = repeat_last_n;
    params.max_tokens = max_tokens;
    params.stop_tags = tag_ptrs.empty() ? nullptr : tag_ptrs.data();
    params.stop_tag_count = ntags;

    GenCtx ctx{env, callback};
    const int32_t res =
        bonsai_generate(handle, p, &params, batch_cb, &ctx);

    env->ReleaseStringUTFChars(prompt, p);
    return res;
}

static void native_cancel(JNIEnv *, jobject, jlong handle) {
    bonsai_cancel(handle);
}

static void native_unload(JNIEnv *, jobject, jlong handle) {
    bonsai_unload(handle);
}

static jstring native_last_error(JNIEnv * env, jobject) {
    return env->NewStringUTF(bonsai_last_error());
}

static JNINativeMethod g_methods[] = {
    {"nativeLoad", "(Ljava/lang/String;IIZZ)J", (void *) native_load},
    {"nativeApplyTemplate",
     "(J[Ljava/lang/String;[Ljava/lang/String;Z)Ljava/lang/String;",
     (void *) native_apply_template},
    {"nativeGenerate",
     "(JLjava/lang/String;FFIFFFII[Ljava/lang/String;Lcom/bonsai/chat/"
     "bridge/GenerateCallback;)I",
     (void *) native_generate},
    {"nativeCancel", "(J)V", (void *) native_cancel},
    {"nativeUnload", "(J)V", (void *) native_unload},
    {"nativeLastError", "()Ljava/lang/String;", (void *) native_last_error},
};

JNIEXPORT jint JNI_OnLoad(JavaVM * vm, void *) {
    g_vm = vm;
    JNIEnv * env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) !=
        JNI_OK) {
        return JNI_ERR;
    }
    jclass clazz = env->FindClass(CLASS_NAME);
    if (!clazz) {
        return JNI_ERR;
    }
    jclass cb = env->FindClass("com/bonsai/chat/bridge/GenerateCallback");
    if (!cb) {
        return JNI_ERR;
    }
    g_mid_on_batch =
        env->GetMethodID(cb, "onBatch", "([B)V");
    if (!g_mid_on_batch) {
        return JNI_ERR;
    }
    if (env->RegisterNatives(clazz, g_methods,
                             sizeof(g_methods) / sizeof(g_methods[0])) != 0) {
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}
