package com.elad.faceblur.subs

/** The words of the last [WhisperNative.transcribe] call on a handle (one segment per word), as [RawWord]s relative to the window. */
object WhisperWords {
    fun collect(h: Long, lang: String): WindowResult {
        val hasDtw = WhisperNative.hasDtw(h)
        val words = ArrayList<RawWord>()
        for (i in 0 until WhisperNative.segments(h)) {
            val text = String(WhisperNative.segmentText(h, i), Charsets.UTF_8).trim()
            if (text.isEmpty() || isNoise(text)) continue
            val d = if (!hasDtw) null else DtwSpan.word(List(WhisperNative.tokenCount(h, i)) { k ->
                String(WhisperNative.tokenText(h, i, k), Charsets.UTF_8) to WhisperNative.tokenDtw(h, i, k)
            })
            words += RawWord(WhisperNative.segmentStart(h, i), WhisperNative.segmentEnd(h, i), text, d)
        }
        return WindowResult(words, WhisperNative.language(h).ifEmpty { lang })
    }

    /** Whisper's non-speech markers: [Music], (applause), ♪… */
    fun isNoise(t: String) =
        (t.startsWith("[") && t.endsWith("]")) || (t.startsWith("(") && t.endsWith(")")) || t.all { !it.isLetterOrDigit() }
}
