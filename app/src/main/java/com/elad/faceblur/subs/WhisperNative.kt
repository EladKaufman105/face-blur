package com.elad.faceblur.subs

/** whisper.cpp through JNI (app/src/main/cpp/whisper_jni.cpp). Handles are native pointers. */
object WhisperNative {
    init {
        System.loadLibrary("faceblur_whisper")
    }

    fun interface Listener {
        /** 0..100, called on the transcribing thread. */
        fun onProgress(percent: Int)
    }

    external fun init(modelPath: String): Long
    /** For the speed test: [mode] 1 = flash attention on and no word timing, 2 = word timing on (if the model allows) and flash attention off. */
    external fun initMode(modelPath: String, mode: Int): Long
    external fun free(handle: Long)

    /**
     * whisper.cpp's timing lines since the last call (and the timings are reset), as it prints them: "decode time = 12345.67 ms / 380 runs (...)".
     * Read it with [WhisperTimings.parse]. (`whisper_get_timings` gives per-run averages, not totals.)
     */
    external fun timingsLog(handle: Long): String

    /** whisper.cpp's list of the CPU features it was built for and found. */
    external fun systemInfo(): String
    external fun cancel(handle: Long)

    /** The CPU kernels in use: ggml's variant ("android_armv8.6_1"), "none" when no library could be loaded, "built in" on x86_64. */
    external fun cpuVariant(): String

    /** The CPU kernels this phone can run (the library is there and loads, the phone has the features), best first. Empty on x86_64. */
    external fun cpuVariants(): Array<String>

    /** The kernels the app chose (the best this phone can run), whatever the speed test has loaded. */
    external fun defaultCpuVariant(): String

    /** The speed test is done: the default kernels come back now, or when the last model is freed. */
    external fun restoreDefaultCpuVariant()

    /** Loads the named CPU kernels for the models loaded from now on. Only with no model loaded. False: it could not (the default is back). For the speed test. */
    external fun selectCpuVariant(name: String): Boolean

    /** @return 0 ok, 1 cancelled, -3 out of memory, < 0 error. */
    external fun transcribe(
        handle: Long,
        pcm: FloatArray,
        lang: String,
        threads: Int,
        maxLen: Int,
        prompt: String?,
        listener: Listener?,
    ): Int

    /** [transcribe] with the beam size (1 = greedy) and an audio context (0 = whisper's own). For the speed test. */
    external fun transcribeOpts(
        handle: Long,
        pcm: FloatArray,
        lang: String,
        threads: Int,
        maxLen: Int,
        prompt: String?,
        beam: Int,
        audioCtx: Int,
        listener: Listener?,
    ): Int

    external fun segments(handle: Long): Int
    external fun segmentStart(handle: Long, i: Int): Long
    external fun segmentEnd(handle: Long, i: Int): Long
    external fun segmentText(handle: Long, i: Int): ByteArray
    external fun language(handle: Long): String

    /**
     * Whether token-level DTW times are on for the loaded model (it has a known alignment-heads preset: the dims of its header
     * match one). Without them the tokens' [tokenDtw] are all -1 and word times are whisper.cpp's own.
     */
    external fun hasDtw(handle: Long): Boolean

    /** The number of tokens of segment [i] (a word, with max length 1). */
    external fun tokenCount(handle: Long, i: Int): Int

    /** Token [k] of segment [i]: its DTW time in milliseconds, or -1 (a special token, or no DTW). */
    external fun tokenDtw(handle: Long, i: Int, k: Int): Long

    /** Token [k] of segment [i] as UTF-8 bytes. */
    external fun tokenText(handle: Long, i: Int, k: Int): ByteArray
}
