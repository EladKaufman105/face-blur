// JNI for com.elad.faceblur.subs.TranslateNative (the engine: engine.h). No C++ exception leaves a
// function here: it becomes a Java RuntimeException. Nothing here logs the texts.
#include <jni.h>

#include <exception>
#include <memory>
#include <string>

#include "engine.h"

namespace {

void fail(JNIEnv *env, const char *what) {
    if (env->ExceptionCheck()) return;
    jclass c = env->FindClass("java/lang/RuntimeException");
    if (c) env->ThrowNew(c, what);
}

// Bytes, not Java's modified UTF-8: emoji stay as they are.
std::string bytes(JNIEnv *env, jbyteArray a) {
    std::string s(static_cast<size_t>(env->GetArrayLength(a)), '\0');
    if (!s.empty()) env->GetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_elad_faceblur_subs_TranslateNative_open(JNIEnv *env, jobject, jbyteArray first, jbyteArray second) {
    try {
        const std::string firstConfig = bytes(env, first);
        const std::string secondConfig = second ? bytes(env, second) : std::string();
        return reinterpret_cast<jlong>(new onit::Engine(firstConfig, second ? &secondConfig : nullptr));
    } catch (const std::exception &e) {
        fail(env, e.what());
    } catch (...) {
        fail(env, "translation engine");
    }
    return 0;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_elad_faceblur_subs_TranslateNative_translate(JNIEnv *env, jobject, jlong handle, jbyteArray text) {
    try {
        const std::string out = reinterpret_cast<onit::Engine *>(handle)->translate(bytes(env, text));
        jbyteArray result = env->NewByteArray(static_cast<jsize>(out.size()));
        if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte *>(out.data()));
        return result;
    } catch (const std::exception &e) {
        fail(env, e.what());
    } catch (...) {
        fail(env, "translation engine");
    }
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_elad_faceblur_subs_TranslateNative_close(JNIEnv *env, jobject, jlong handle) {
    try {
        delete reinterpret_cast<onit::Engine *>(handle);
    } catch (...) {
        fail(env, "translation engine");
    }
}
