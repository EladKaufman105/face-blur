// The app's calls into tinyasr (Apache-2.0, https://github.com/dkaraush/tinyasr): see TinyAsrNative.kt.
#include <android/log.h>
#include <jni.h>
#include <stdint.h>
#include <string.h>

#include "tinyasr.h"

#define FN(name) Java_com_elad_faceblur_subs_TinyAsrNative_##name

JNIEXPORT jlong JNICALL FN(load)(JNIEnv *env, jobject self, jstring asr, jstring vad, jint threads) {
    (void) self;
    const char *a = (*env)->GetStringUTFChars(env, asr, NULL);
    const char *v = (*env)->GetStringUTFChars(env, vad, NULL);
    char err[512] = "";
    tinyasr_models *m = (a && v) ? tinyasr_load_file(a, v, err, sizeof err) : NULL;
    if (a) (*env)->ReleaseStringUTFChars(env, asr, a);
    if (v) (*env)->ReleaseStringUTFChars(env, vad, v);
    if (!m) {
        __android_log_print(ANDROID_LOG_ERROR, "ONIT", "tinyasr: %s", err);
        return 0;
    }
    tinyasr_set_threads(m, threads > 0 ? (uint32_t) threads : 1);
    return (jlong) (intptr_t) m;
}

JNIEXPORT void JNICALL FN(free)(JNIEnv *env, jobject self, jlong m) {
    (void) env; (void) self;
    tinyasr_free((tinyasr_models *) (intptr_t) m);
}

JNIEXPORT jlong JNICALL FN(fileNew)(JNIEnv *env, jobject self, jlong m, jstring lang) {
    (void) self;
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    if (!l) return 0;
    char err[512] = "";
    tinyasr_file *f = tinyasr_file_new((const tinyasr_models *) (intptr_t) m, l, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    if (!f) __android_log_print(ANDROID_LOG_ERROR, "ONIT", "tinyasr: %s", err);
    return (jlong) (intptr_t) f;
}

JNIEXPORT void JNICALL FN(filePush)(JNIEnv *env, jobject self, jlong f, jfloatArray samples) {
    (void) self;
    jsize n = (*env)->GetArrayLength(env, samples);
    jfloat *p = (*env)->GetFloatArrayElements(env, samples, NULL);
    if (!p) return;
    tinyasr_file_push((tinyasr_file *) (intptr_t) f, p, (size_t) n);
    (*env)->ReleaseFloatArrayElements(env, samples, p, JNI_ABORT);
}

JNIEXPORT void JNICALL FN(fileFinish)(JNIEnv *env, jobject self, jlong f) {
    (void) env; (void) self;
    tinyasr_file_finish((tinyasr_file *) (intptr_t) f);
}

// UTF-8 bytes, not a jstring: JNI strings are "modified UTF-8".
JNIEXPORT jbyteArray JNICALL FN(fileNext)(JNIEnv *env, jobject self, jlong f) {
    (void) self;
    const char *j = tinyasr_file_next((tinyasr_file *) (intptr_t) f);
    if (!j) return NULL;
    jsize n = (jsize) strlen(j);
    jbyteArray out = (*env)->NewByteArray(env, n);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, n, (const jbyte *) j);
    return out;
}

JNIEXPORT void JNICALL FN(fileFree)(JNIEnv *env, jobject self, jlong f) {
    (void) env; (void) self;
    tinyasr_file_free((tinyasr_file *) (intptr_t) f);
}
