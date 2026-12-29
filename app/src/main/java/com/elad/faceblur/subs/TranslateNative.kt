package com.elad.faceblur.subs

/**
 * The translation engine (Bergamot on Marian, cpp/translate/translate_jni.cpp). Texts and settings
 * cross as UTF-8 bytes; a failure in the engine is thrown as a RuntimeException.
 */
object TranslateNative {
    init {
        System.loadLibrary("onit_translate")
    }

    /** Loads the model of [first] settings and, for a pair that goes through English, of [second]. */
    external fun open(first: ByteArray, second: ByteArray?): Long

    external fun translate(handle: Long, text: ByteArray): ByteArray

    external fun close(handle: Long)

    /** For tests: SIGSEGV's, SIGFPE's and std::terminate's handlers, and how many signal handlers are the engine library's. */
    external fun crashHandlers(): LongArray
}
