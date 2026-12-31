package com.elad.faceblur.subs

/** tinyasr's C API (app/src/main/cpp/tinyasr_jni.c; the library is built by ci/fetch-tinyasr.sh). One thread at a time. */
object TinyAsrNative {
    init {
        System.loadLibrary("onit_tinyasr")
    }

    /** A handle to the loaded models, or 0 (the reason is in the log). */
    external fun load(asrPath: String, vadPath: String, threads: Int): Long
    external fun free(models: Long)

    /** A whole-file transcription in [lang], or 0. */
    external fun fileNew(models: Long, lang: String): Long
    external fun filePush(file: Long, samples: FloatArray)
    external fun fileFinish(file: Long)

    /** The next piece's words as UTF-8 JSON, or null (more sound needed, or all given). */
    external fun fileNext(file: Long): ByteArray?
    external fun fileFree(file: Long)
}
