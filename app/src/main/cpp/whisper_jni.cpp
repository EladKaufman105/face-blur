// JNI bridge to whisper.cpp for on-device subtitles (com.elad.faceblur.subs.WhisperNative).
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <new>
#include <string>
#include <vector>
#include "whisper.h"
#ifdef ONIT_CPU_VARIANTS
#include <dlfcn.h>
#include <sys/auxv.h>
#include "ggml-backend.h"
#endif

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

// whisper.cpp's log goes through ONE callback, installed once when the library loads (JNI_OnLoad). While a thread is inside timingsLog, t_capture points to its own
// string and the lines it logs are appended there; any other line (this thread's other lines, every other thread's) goes to stderr as before.
// Nothing global is swapped or shared, so a subtitle job logging during a speed test is safe.
thread_local std::string * t_capture = nullptr;

void log_callback(enum ggml_log_level level, const char * text, void *) {
    if (!text) return;
    if (t_capture) { t_capture->append(text); return; }
    (void) level;
    fputs(text, stderr);  // what whisper.cpp's default callback does
}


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

#ifdef ONIT_CPU_VARIANTS
// ---- CPU kernels chosen at run time (arm64) -------------------------------------------------------------------------------
// ggml's CPU backend is built several times (see CMakeLists.txt), one library each, next to this one. The best one this phone can
// run is loaded before the first model. Every step that fails (a file missing, a library that does not load, a phone without the
// features) goes on to the next, down to the baseline (armv8.0_1, any arm64 phone); the phone's own hardware capabilities are read
// first (getauxval), so a library built for features the phone lacks is never even opened.
namespace {

// The hardware capability bits (linux/hwcap.h, asm/hwcap.h): the NDK headers may not define them all.
constexpr unsigned long kHwFphp = 1ul << 9, kHwAsimdhp = 1ul << 10, kHwAsimddp = 1ul << 20;
constexpr unsigned long kHwAtomics = 1ul << 8, kHwLrcpc = 1ul << 15, kHwIlrcpc = 1ul << 26;  // LSE atomics (armv8.1), ldapr (8.3) and ldapur (8.4): the compiler may use them in the 8.6 and 9.0 builds
constexpr unsigned long kHw2Sve2 = 1ul << 1, kHw2I8mm = 1ul << 13;

struct Variant {
    const char * name;  // libggml-cpu-<name>.so
    bool dot, fp16, i8mm, sve2;
    bool by_default;    // the default choice may be this one; the others only when the speed test asks for it
};

// Best first. armv9.0_1 (SVE2) is not a default until a phone's speed test shows it faster than armv8.6_1.
const Variant kVariants[] = {
    {"android_armv9.0_1", true, true, true, true, false},
    {"android_armv8.6_1", true, true, true, false, true},
    {"android_armv8.2_2", true, true, false, false, true},
    {"android_armv8.0_1", false, false, false, false, true},
};

std::mutex g_mu;
bool g_ready = false;
std::string g_dir;
std::string g_current;  // the loaded variant's name, "" when none
const Variant * g_default = nullptr;  // the kernels the app chose (the best this phone can run): what everything but the speed test uses
bool g_restore_pending = false;       // the speed test left other kernels loaded while a model was alive: back to g_default when none is
int g_live = 0;         // models loaded (or loading) now: while there are any, the kernels' library must stay mapped

std::string dir_of_self() {
    Dl_info info;
    if (dladdr(reinterpret_cast<void *>(&dir_of_self), &info) && info.dli_fname) {
        std::string f = info.dli_fname;
        auto k = f.rfind('/');
        if (k != std::string::npos) return f.substr(0, k);
    }
    return "";
}

bool phone_can_run(const Variant & v) {
    const unsigned long h1 = getauxval(AT_HWCAP), h2 = getauxval(AT_HWCAP2);
    if (v.dot && !(h1 & kHwAsimddp)) return false;
    if (v.fp16 && !((h1 & kHwFphp) && (h1 & kHwAsimdhp))) return false;
    if (v.i8mm && !(h2 & kHw2I8mm)) return false;
    // The 8.6 and 9.0 builds may also use LSE atomics, ldapr and ldapur: every i8mm phone has them, so this only guards against a phone that reports i8mm alone.
    if (v.i8mm && !((h1 & kHwAtomics) && (h1 & kHwLrcpc) && (h1 & kHwIlrcpc))) return false;
    if (v.sve2 && !(h2 & kHw2Sve2)) return false;
    return true;
}

std::string path_of(const Variant & v) { return g_dir + "/libggml-cpu-" + v.name + ".so"; }

// Whether the library is there, loads and says (ggml's own check of the phone's features, a second look after ours) that it can run.
bool library_ok(const Variant & v) {
    if (!phone_can_run(v)) return false;
    void * h = dlopen(path_of(v).c_str(), RTLD_LAZY | RTLD_LOCAL);
    if (!h) { LOG("cpu variant %s: not loadable: %s", v.name, dlerror()); return false; }
    auto score = reinterpret_cast<int (*)()>(dlsym(h, "ggml_backend_score"));
    const int s = score ? score() : 0;
    dlclose(h);
    return s > 0;
}

bool load_variant(const Variant & v) {
    if (!library_ok(v)) return false;
    if (ggml_backend_reg_t old = ggml_backend_reg_by_name("CPU")) ggml_backend_unload(old);
    g_current.clear();
    if (!ggml_backend_load(path_of(v).c_str())) { LOG("cpu variant %s: ggml could not load it", v.name); return false; }
    g_current = v.name;
    LOG("cpu variant: %s", v.name);
    return true;
}

bool load_default() {
    for (const Variant & v : kVariants) {
        if (v.by_default && load_variant(v)) { if (!g_default) g_default = &v; return true; }
    }
    LOG("no ggml CPU variant could be loaded");
    return false;
}

// With g_mu held: the default kernels back, when the speed test asked for that and no model is alive now.
void restore_if_pending() {
    if (!g_restore_pending || g_live > 0) return;
    g_restore_pending = false;
    if (g_default && g_current != g_default->name && !load_variant(*g_default)) load_default();
}

void ensure_backends() {
    std::lock_guard<std::mutex> lock(g_mu);
    if (g_ready) return;
    g_ready = true;
    g_dir = dir_of_self();
    load_default();
}

}  // namespace
#endif  // ONIT_CPU_VARIANTS

// mode: 0 = what the app always did (DTW when the model has a preset, flash attention otherwise); 1 = flash attention on, no DTW;
// 2 = DTW on when the model has a preset, flash attention off. Only the speed test asks for 1 and 2 (the same choices, forced).
static jlong init_with(JNIEnv * env, jstring path, int mode) {
#ifdef ONIT_CPU_VARIANTS
    ensure_backends();
    {
        // Counted before the model loads, so the speed test cannot swap the kernels (unmap their library) under it.
        std::lock_guard<std::mutex> lock(g_mu);
        // A new model never starts on the speed test's kernels.
        restore_if_pending();
        if (g_current.empty()) { LOG("no CPU kernels loaded: no model"); return 0; }
        g_live++;
    }
#endif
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
    if (!w) {
#ifdef ONIT_CPU_VARIANTS
        std::lock_guard<std::mutex> lock(g_mu);
        g_live--;
        // The speed test may have left a restore waiting for this model to go: it is gone now.
        restore_if_pending();
#endif
        return 0;
    }
    auto * c = new Ctx();
    c->w = w;
    c->dtw = dtw_on;
    c->flash = cp.flash_attn;
    LOG("model loaded (dtw preset %d, on %d, flash %d)", (int) preset, (int) dtw_on, (int) cp.flash_attn);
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

/** The library is loaded: whisper's log goes to [log_callback] from now on (once, before any thread can log). */
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *, void *) {
    whisper_log_set(log_callback, nullptr);
    return JNI_VERSION_1_6;
}

/**
 * whisper.cpp's timing lines of the calls since the last reset (the text of whisper_print_timings: totals and run counts), then the timings
 * are reset. whisper_get_timings is not used: it returns per-run averages (and the counts are private), so the totals could not be told.
 * The text is caught by the log callback into this thread's own buffer for the call (see log_callback).
 */
JNIEXPORT jstring JNICALL
Java_com_elad_faceblur_subs_WhisperNative_timingsLog(JNIEnv * env, jobject, jlong h) {
    Ctx * c = of(h);
    if (!c) return env->NewStringUTF("");
    std::string text;
    t_capture = &text;
    whisper_print_timings(c->w);
    t_capture = nullptr;
    whisper_reset_timings(c->w);
    return env->NewStringUTF(text.c_str());
}

/** The CPU features whisper.cpp / ggml were built for and found (its system-info line). */
JNIEXPORT jstring JNICALL
Java_com_elad_faceblur_subs_WhisperNative_systemInfo(JNIEnv * env, jobject) {
#ifdef ONIT_CPU_VARIANTS
    ensure_backends();
    std::lock_guard<std::mutex> lock(g_mu);  // not while the kernels are being swapped
#endif
    return env->NewStringUTF(whisper_print_system_info());
}

/** The CPU kernels in use: the variant's name ("android_armv8.6_1"), "none" when no variant could be loaded, "built in" on x86_64 (one static build). */
JNIEXPORT jstring JNICALL
Java_com_elad_faceblur_subs_WhisperNative_cpuVariant(JNIEnv * env, jobject) {
#ifdef ONIT_CPU_VARIANTS
    ensure_backends();
    std::lock_guard<std::mutex> lock(g_mu);
    return env->NewStringUTF(g_current.empty() ? "none" : g_current.c_str());
#else
    return env->NewStringUTF("built in");
#endif
}

/** The variants this phone can run (library present and loadable, the phone's features enough), best first. Empty on x86_64. For the speed test. */
JNIEXPORT jobjectArray JNICALL
Java_com_elad_faceblur_subs_WhisperNative_cpuVariants(JNIEnv * env, jobject) {
    std::vector<std::string> names;
#ifdef ONIT_CPU_VARIANTS
    ensure_backends();
    std::lock_guard<std::mutex> lock(g_mu);
    for (const Variant & v : kVariants) {
        if (library_ok(v)) names.emplace_back(v.name);
    }
#endif
    jclass str = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(names.size()), str, nullptr);
    for (size_t i = 0; i < names.size(); i++) env->SetObjectArrayElement(out, static_cast<jsize>(i), env->NewStringUTF(names[i].c_str()));
    return out;
}

/** Loads the named variant for the next models. False: it could not, or a model is loaded now (the kernels in use stay); the speed test frees each model first. */
JNIEXPORT jboolean JNICALL
Java_com_elad_faceblur_subs_WhisperNative_selectCpuVariant(JNIEnv * env, jobject, jstring name) {
#ifdef ONIT_CPU_VARIANTS
    ensure_backends();
    const char * n = env->GetStringUTFChars(name, nullptr);
    const std::string want = n ? n : "";
    if (n) env->ReleaseStringUTFChars(name, n);
    std::lock_guard<std::mutex> lock(g_mu);
    // A new choice of the speed test replaces a restore that was waiting from the last one (it would swap the kernels back at the next model).
    if (want == g_current) { g_restore_pending = false; return JNI_TRUE; }
    // Swapping unmaps the library of the kernels in use: never while a model (or a run on one) is alive.
    if (g_live > 0) { LOG("cpu variant %s: not loaded, a model is in use", want.c_str()); return JNI_FALSE; }
    for (const Variant & v : kVariants) {
        if (want == v.name) {
            if (load_variant(v)) { g_restore_pending = false; return JNI_TRUE; }
            if (g_current.empty()) load_default();
            return JNI_FALSE;
        }
    }
#endif
    return JNI_FALSE;
}

/** The speed test is done: the kernels the app chose are back now, or as soon as the last model is freed (a run it left behind may still hold the others). */
JNIEXPORT void JNICALL
Java_com_elad_faceblur_subs_WhisperNative_restoreDefaultCpuVariant(JNIEnv *, jobject) {
#ifdef ONIT_CPU_VARIANTS
    ensure_backends();
    std::lock_guard<std::mutex> lock(g_mu);
    g_restore_pending = true;
    restore_if_pending();
#endif
}

/** The kernels the app chose, whatever is loaded now ("none" / "built in" as [cpuVariant]). */
JNIEXPORT jstring JNICALL
Java_com_elad_faceblur_subs_WhisperNative_defaultCpuVariant(JNIEnv * env, jobject) {
#ifdef ONIT_CPU_VARIANTS
    ensure_backends();
    std::lock_guard<std::mutex> lock(g_mu);
    return env->NewStringUTF(g_default ? g_default->name : "none");
#else
    return env->NewStringUTF("built in");
#endif
}

JNIEXPORT void JNICALL
Java_com_elad_faceblur_subs_WhisperNative_free(JNIEnv *, jobject, jlong h) {
    Ctx * c = of(h);
    if (!c) return;
    whisper_free(c->w);
    delete c;
#ifdef ONIT_CPU_VARIANTS
    std::lock_guard<std::mutex> lock(g_mu);
    if (g_live > 0) g_live--;
    restore_if_pending();
#endif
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
    // The flag is not reset here: a cancel that came before this call starts (the watcher can be quicker than the native call) must stop it.
    // It is cleared when a call returns (below), so the next call on this context starts clean.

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
    if (c->cancel.exchange(false)) return 1;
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
