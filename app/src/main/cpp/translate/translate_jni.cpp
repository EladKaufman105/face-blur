// The translation engine for com.elad.faceblur.subs.TranslateNative: Bergamot's blocking service,
// so everything runs on the calling thread. No C++ exception leaves a function here: it becomes a
// Java RuntimeException (Marian would abort the process on an error; it is told to throw instead).
// Nothing here logs the texts.
#include <jni.h>

#include <exception>
#include <memory>
#include <string>
#include <vector>

#include "common/logging.h"
#include "translator/parser.h"
#include "translator/response.h"
#include "translator/response_options.h"
#include "translator/service.h"

namespace {

using marian::bergamot::BlockingService;
using marian::bergamot::ResponseOptions;
using marian::bergamot::TranslationModel;

// One direction, or two through English. The models are freed with it.
struct Engine {
    BlockingService service{BlockingService::Config{}};
    std::shared_ptr<TranslationModel> first;
    std::shared_ptr<TranslationModel> second;
};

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

std::shared_ptr<TranslationModel> load(JNIEnv *env, jbyteArray config) {
    auto options = marian::bergamot::parseOptionsFromString(bytes(env, config), /*validate=*/true);
    return std::make_shared<TranslationModel>(options);
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_elad_faceblur_subs_TranslateNative_open(JNIEnv *env, jobject, jbyteArray first, jbyteArray second) {
    try {
        marian::setThrowExceptionOnAbort(true);
        auto engine = std::make_unique<Engine>();
        engine->first = load(env, first);
        if (second) engine->second = load(env, second);
        return reinterpret_cast<jlong>(engine.release());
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
        auto *engine = reinterpret_cast<Engine *>(handle);
        std::vector<std::string> sources{bytes(env, text)};
        std::vector<ResponseOptions> options(1);
        auto responses = engine->second
                             ? engine->service.pivotMultiple(engine->first, engine->second, std::move(sources), options)
                             : engine->service.translateMultiple(engine->first, std::move(sources), options);
        const std::string &out = responses.at(0).target.text;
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
        delete reinterpret_cast<Engine *>(handle);
    } catch (...) {
        fail(env, "translation engine");
    }
}
