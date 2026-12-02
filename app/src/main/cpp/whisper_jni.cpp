// JNI bridge to whisper.cpp for on-device subtitles (com.elad.faceblur.subs.WhisperNative).
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <new>
#include <string>
#include <vector>
#include "whisper.h"

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "FaceBlurWhisper", __VA_ARGS__)

namespace {

struct Ctx {
    whisper_context * w = nullptr;
    bool dtw = false;  // token-level DTW times are on (the model has an alignment-heads preset)
    bool flash = false;  // flash attention is on
    std::atomic<bool> cancel{false};
};

struct Call {
    JNIEnv * env;
    jobject listener;
    jmethodID onProgress;
    Ctx * c;
};

Ctx * of(jlong h) { return reinterpret_cast<Ctx *>(h); }

void on_progress(whisper_context *, whisper_state *, int progress, void * data) {
    auto * call = static_cast<Call *>(data);
    if (call->listener && call->onProgress) call->env->CallVoidMethod(call->listener, call->onProgress, progress);
}

bool on_abort(void * data) {
    return static_cast<Ctx *>(data)->cancel.load();
}

bool on_encoder_begin(whisper_context *, whisper_state *, void * data) {
    return !static_cast<Call *>(data)->c->cancel.load();
}

/**
 * The DTW alignment-heads preset of the model file, by the dims in its ggml header (not by its file name), or
 * WHISPER_AHEADS_NONE when they match none of whisper.cpp's presets: that model keeps the plain word times.
 * Header: magic, n_vocab, n_audio_ctx, n_audio_state, n_audio_head, n_audio_layer, n_text_ctx, n_text_state, n_text_head,
 * n_text_layer, n_mels, ftype (int32 each). A fine-tune (ivrit.ai's) has the dims of the model it came from.
 */
whisper_alignment_heads_preset dtw_preset(const char * path) {
    FILE * f = fopen(path, "rb");
    if (!f) return WHISPER_AHEADS_NONE;
    int32_t h[12];
    size_t n = fread(h, sizeof(int32_t), 12, f);
    fclose(f);
    if (n != 12 || static_cast<uint32_t>(h[0]) != 0x67676d6cu) return WHISPER_AHEADS_NONE;
    const int vocab = h[1], state = h[3], a_head = h[4], a_layer = h[5], t_state = h[7], t_head = h[8], t_layer = h[9], mels = h[10];
    // Every Whisper has 64 dims per head (n_text_head matches the preset's heads: 20 for 1280).
    if (state != t_state || a_head != t_head || t_head * 64 != state) return WHISPER_AHEADS_NONE;
    const bool en = vocab == 51864, multi = vocab == 51865;
    if (state == 1280 && a_layer == 32) {
        if (vocab == 51866 && mels == 128) return t_layer == 4 ? WHISPER_AHEADS_LARGE_V3_TURBO : t_layer == 32 ? WHISPER_AHEADS_LARGE_V3 : WHISPER_AHEADS_NONE;
        if (multi && mels == 80 && t_layer == 32) return WHISPER_AHEADS_LARGE_V2;
        return WHISPER_AHEADS_NONE;
    }
    if (mels != 80 || a_layer != t_layer || !(en || multi)) return WHISPER_AHEADS_NONE;
    if (state == 384 && a_layer == 4) return en ? WHISPER_AHEADS_TINY_EN : WHISPER_AHEADS_TINY;
    if (state == 512 && a_layer == 6) return en ? WHISPER_AHEADS_BASE_EN : WHISPER_AHEADS_BASE;
    if (state == 768 && a_layer == 12) return en ? WHISPER_AHEADS_SMALL_EN : WHISPER_AHEADS_SMALL;
    if (state == 1024 && a_layer == 24) return en ? WHISPER_AHEADS_MEDIUM_EN : WHISPER_AHEADS_MEDIUM;
    return WHISPER_AHEADS_NONE;
}

}  // namespace

// mode: 0 = what the app always did (DTW when the model has a preset, flash attention otherwise); 1 = flash attention on, no DTW;
// 2 = DTW on when the model has a preset, flash attention off. Only the speed test asks for 1 and 2 (the same choices, forced).
static jlong init_with(JNIEnv * env, jstring path, int mode) {
    const char * p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    // Token-level DTW times (the bleep span of a word is built from them) need flash attention off, which costs speed:
    // used only when the model's dims match a preset, else flash attention as before and the plain word times.
    const whisper_alignment_heads_preset preset = mode == 1 ? WHISPER_AHEADS_NONE : dtw_preset(p);
    const bool dtw = preset != WHISPER_AHEADS_NONE;
    // DTW is experimental in whisper.cpp (a failed WHISPER_ASSERT can abort the process).
    cp.flash_attn = !dtw;
    cp.dtw_token_timestamps = dtw;
    cp.dtw_aheads_preset = preset;
    whisper_context * w = whisper_init_from_file_with_params(p, cp);
    bool dtw_on = dtw && w;
    if (!w && dtw) {
        // The model must load whatever DTW does: again without it, flash attention back on.
        cp.flash_attn = true;
        cp.dtw_token_timestamps = false;
        cp.dtw_aheads_preset = WHISPER_AHEADS_NONE;
        w = whisper_init_from_file_with_params(p, cp);
        LOG("DTW init failed, loaded without it: %s", w ? "ok" : "failed");
    }
    env->ReleaseStringUTFChars(path, p);
    if (!w) return 0;
    auto * c = new Ctx();
    c->w = w;
    c->dtw = dtw_on;
    c->flash = cp.flash_attn;
    LOG("model loaded (dtw preset %d, on %d, flash %d): %s", (int) preset, (int) dtw_on, (int) cp.flash_attn, whisper_print_system_info());
    return reinterpret_cast<jlong>(c);
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_elad_faceblur_subs_WhisperNative_init(JNIEnv * env, jobject, jstring path) {
    return init_with(env, path, 0);
}

/** For the speed test: mode 1 = flash attention on and no DTW, 2 = DTW on (when the model allows it) and flash attention off. */
JNIEXPORT jlong JNICALL
Java_com_elad_faceblur_subs_WhisperNative_initMode(JNIEnv * env, jobject, jstring path, jint mode) {
    return init_with(env, path, mode == 1 ? 1 : 2);
}

/** whisper.cpp's own timings of the calls since the last reset, in ms: sample, encode, decode, batch decode, prompt. */
JNIEXPORT jfloatArray JNICALL
Java_com_elad_faceblur_subs_WhisperNative_timings(JNIEnv * env, jobject, jlong h) {
    jfloatArray out = env->NewFloatArray(5);
    Ctx * c = of(h);
    if (!c || !out) return out;
    whisper_timings * t = whisper_get_timings(c->w);
    if (t) {
        float v[5] = {t->sample_ms, t->encode_ms, t->decode_ms, t->batchd_ms, t->prompt_ms};
        env->SetFloatArrayRegion(out, 0, 5, v);
    }
    whisper_reset_timings(c->w);
    return out;
}

/** The CPU features whisper.cpp / ggml were built for and found (its system-info line). */
JNIEXPORT jstring JNICALL
Java_com_elad_faceblur_subs_WhisperNative_systemInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF(whisper_print_system_info());
}

JNIEXPORT void JNICALL
Java_com_elad_faceblur_subs_WhisperNative_free(JNIEnv *, jobject, jlong h) {
    Ctx * c = of(h);
    if (!c) return;
    whisper_free(c->w);
    delete c;
}

JNIEXPORT void JNICALL
Java_com_elad_faceblur_subs_WhisperNative_cancel(JNIEnv *, jobject, jlong h) {
    if (Ctx * c = of(h)) c->cancel.store(true);
}

/**
 * Transcribes 16 kHz mono PCM. @param lang "he", "en" or "auto". @param maxLen max characters
 * per segment (0 = whisper's own segments). Returns 0 on success, 1 if cancelled, <0 on error.
 */
JNIEXPORT jint JNICALL
Java_com_elad_faceblur_subs_WhisperNative_transcribeOpts(
        JNIEnv * env, jobject, jlong h, jfloatArray pcm, jstring lang, jint threads, jint maxLen,
        jstring prompt, jint beam, jint audioCtx, jobject listener);

JNIEXPORT jint JNICALL
Java_com_elad_faceblur_subs_WhisperNative_transcribe(
        JNIEnv * env, jobject self, jlong h, jfloatArray pcm, jstring lang, jint threads, jint maxLen,
        jstring prompt, jobject listener) {
    return Java_com_elad_faceblur_subs_WhisperNative_transcribeOpts(env, self, h, pcm, lang, threads, maxLen, prompt, 3, 0, listener);
}

/** The same with the beam size (1 = greedy) and an audio context (0 = whisper's own; a smaller one for a window of under 30 s). For the speed test. */
JNIEXPORT jint JNICALL
Java_com_elad_faceblur_subs_WhisperNative_transcribeOpts(
        JNIEnv * env, jobject, jlong h, jfloatArray pcm, jstring lang, jint threads, jint maxLen,
        jstring prompt, jint beam, jint audioCtx, jobject listener) {
    Ctx * c = of(h);
    if (!c) return -1;
    c->cancel.store(false);

    const char * l = env->GetStringUTFChars(lang, nullptr);
    std::string language(l);
    env->ReleaseStringUTFChars(lang, l);
    std::string initial;
    if (prompt) {
        const char * s = env->GetStringUTFChars(prompt, nullptr);
        initial = s;
        env->ReleaseStringUTFChars(prompt, s);
    }

    whisper_full_params wp = whisper_full_default_params(beam > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    if (beam > 1) wp.beam_search.beam_size = beam;
    if (audioCtx > 0) wp.audio_ctx = audioCtx;
    wp.n_threads = threads;
    wp.language = language.c_str();
    wp.detect_language = false;
    wp.translate = false;
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_special = false;
    wp.print_timestamps = false;
    wp.no_context = true;  // like whisper-cli: no repetition loops carried across windows
    if (maxLen > 0) {
        wp.token_timestamps = true;
        wp.max_len = maxLen;
        wp.split_on_word = true;
    }
    if (!initial.empty()) wp.initial_prompt = initial.c_str();

    Call call{env, listener, nullptr, c};
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        call.onProgress = env->GetMethodID(cls, "onProgress", "(I)V");
    }
    wp.progress_callback = on_progress;
    wp.progress_callback_user_data = &call;
    wp.encoder_begin_callback = on_encoder_begin;
    wp.encoder_begin_callback_user_data = &call;
    wp.abort_callback = on_abort;
    wp.abort_callback_user_data = c;

    jsize n = env->GetArrayLength(pcm);
    std::vector<float> samples;
    try {
        samples.resize(n);
    } catch (const std::bad_alloc &) {
        return -3;  // not enough memory for the copy: the caller says the video is too long
    }
    env->GetFloatArrayRegion(pcm, 0, n, samples.data());

    int r = whisper_full(c->w, wp, samples.data(), (int) samples.size());
    if (c->cancel.load()) return 1;
    return r == 0 ? 0 : -2;
}

JNIEXPORT jint JNICALL
Java_com_elad_faceblur_subs_WhisperNative_segments(JNIEnv *, jobject, jlong h) {
    Ctx * c = of(h);
    return c ? whisper_full_n_segments(c->w) : 0;
}

/** Segment start / end in milliseconds. */
JNIEXPORT jlong JNICALL
Java_com_elad_faceblur_subs_WhisperNative_segmentStart(JNIEnv *, jobject, jlong h, jint i) {
    return whisper_full_get_segment_t0(of(h)->w, i) * 10;
}

JNIEXPORT jlong JNICALL
Java_com_elad_faceblur_subs_WhisperNative_segmentEnd(JNIEnv *, jobject, jlong h, jint i) {
    return whisper_full_get_segment_t1(of(h)->w, i) * 10;
}

/** Segment text as UTF-8 bytes (decoded on the Kotlin side). */
JNIEXPORT jbyteArray JNICALL
Java_com_elad_faceblur_subs_WhisperNative_segmentText(JNIEnv * env, jobject, jlong h, jint i) {
    const char * t = whisper_full_get_segment_text(of(h)->w, i);
    jsize len = t ? (jsize) strlen(t) : 0;
    jbyteArray out = env->NewByteArray(len);
    if (len > 0) env->SetByteArrayRegion(out, 0, len, reinterpret_cast<const jbyte *>(t));
    return out;
}

/** Whether token-level DTW times are on for the loaded model. */
JNIEXPORT jboolean JNICALL
Java_com_elad_faceblur_subs_WhisperNative_hasDtw(JNIEnv *, jobject, jlong h) {
    Ctx * c = of(h);
    return c && c->dtw;
}

JNIEXPORT jint JNICALL
Java_com_elad_faceblur_subs_WhisperNative_tokenCount(JNIEnv *, jobject, jlong h, jint i) {
    Ctx * c = of(h);
    return c ? whisper_full_n_tokens(c->w, i) : 0;
}

/** Token k of segment i: its DTW time in milliseconds (whisper.cpp gives centiseconds), -1 for a special token or without DTW. */
JNIEXPORT jlong JNICALL
Java_com_elad_faceblur_subs_WhisperNative_tokenDtw(JNIEnv *, jobject, jlong h, jint i, jint k) {
    Ctx * c = of(h);
    if (!c || !c->dtw) return -1;
    const whisper_token_data d = whisper_full_get_token_data(c->w, i, k);
    return d.t_dtw >= 0 ? (jlong) d.t_dtw * 10 : -1;
}

/** Token k of segment i as UTF-8 bytes (decoded on the Kotlin side). */
JNIEXPORT jbyteArray JNICALL
Java_com_elad_faceblur_subs_WhisperNative_tokenText(JNIEnv * env, jobject, jlong h, jint i, jint k) {
    Ctx * c = of(h);
    const char * t = c ? whisper_full_get_token_text(c->w, i, k) : nullptr;
    jsize len = t ? (jsize) strlen(t) : 0;
    jbyteArray out = env->NewByteArray(len);
    if (len > 0) env->SetByteArrayRegion(out, 0, len, reinterpret_cast<const jbyte *>(t));
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_elad_faceblur_subs_WhisperNative_language(JNIEnv * env, jobject, jlong h) {
    int id = whisper_full_lang_id(of(h)->w);
    const char * s = id >= 0 ? whisper_lang_str(id) : "";
    return env->NewStringUTF(s ? s : "");
}

}  // extern "C"
