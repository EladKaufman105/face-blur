// JNI for com.elad.faceblur.subs.TranslateNative (the engine: engine.h). No C++ exception leaves a
// function here: it becomes a Java RuntimeException (std::bad_alloc: OutOfMemoryError). Nothing
// here logs the texts.
#include <dlfcn.h>
#include <jni.h>

#include <csignal>
#include <exception>
#include <memory>
#include <new>
#include <string>

#include "engine.h"

namespace {

void raise(JNIEnv *env, const char *type, const char *what) {
    if (env->ExceptionCheck()) return;
    jclass c = env->FindClass(type);
    if (c) env->ThrowNew(c, what);
}

void fail(JNIEnv *env, const char *what) { raise(env, "java/lang/RuntimeException", what); }

// Not a RuntimeException: that is one line the engine refused, and the run would go on line by line.
void noMemory(JNIEnv *env) { raise(env, "java/lang/OutOfMemoryError", "translation engine"); }

// Bytes, not Java's modified UTF-8: emoji stay as they are.
std::string bytes(JNIEnv *env, jbyteArray a) {
    std::string s(static_cast<size_t>(env->GetArrayLength(a)), '\0');
    if (!s.empty()) env->GetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

}  // namespace

// For the test that translating leaves the process's crash handling alone: the SIGSEGV and SIGFPE
// handlers, std::terminate's, and how many of the two signal handlers live in this library.
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_elad_faceblur_subs_TranslateNative_crashHandlers(JNIEnv *env, jobject) {
    jlong out[4] = {0, 0, reinterpret_cast<jlong>(std::get_terminate()), 0};
    Dl_info own{};
    dladdr(reinterpret_cast<const void *>(&Java_com_elad_faceblur_subs_TranslateNative_crashHandlers), &own);
    const int signals[2] = {SIGSEGV, SIGFPE};
    for (int i = 0; i < 2; i++) {
        struct sigaction action {};
        sigaction(signals[i], nullptr, &action);
        out[i] = reinterpret_cast<jlong>(action.sa_sigaction);
        Dl_info info{};
        if (dladdr(reinterpret_cast<const void *>(action.sa_sigaction), &info) && info.dli_fbase == own.dli_fbase) out[3]++;
    }
    jlongArray result = env->NewLongArray(4);
    if (result) env->SetLongArrayRegion(result, 0, 4, out);
    return result;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_elad_faceblur_subs_TranslateNative_open(JNIEnv *env, jobject, jbyteArray first, jbyteArray second) {
    try {
        const std::string firstConfig = bytes(env, first);
        const std::string secondConfig = second ? bytes(env, second) : std::string();
        return reinterpret_cast<jlong>(new onit::Engine(firstConfig, second ? &secondConfig : nullptr));
    } catch (const std::bad_alloc &) {
        noMemory(env);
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
    } catch (const std::bad_alloc &) {
        noMemory(env);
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
