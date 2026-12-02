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
    external fun free(handle: Long)
    external fun cancel(handle: Long)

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

    /** As [transcribe] for a sound kept as 16-bit samples (widened to floats in the native copy, so the Java heap holds half). */
    external fun transcribe16(
        handle: Long,
        pcm: ShortArray,
        lang: String,
        threads: Int,
        maxLen: Int,
        prompt: String?,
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
