package com.elad.faceblur.subs

/** What happens to a subtitle's text around the translation model. */
object TranslationText {
    /**
     * [text] translated line by line with [line]: line breaks and empty lines stay where they were,
     * and a line without a letter (numbers, signs) is kept as it is. A line the model gives nothing
     * for throws: an empty or half translation is never passed off as one.
     */
    fun translate(text: String, line: (String) -> String): String =
        text.split('\n').joinToString("\n") { source ->
            if (source.none { it.isLetter() }) return@joinToString source
            val out = line(source.trim()).replace('\n', ' ').trim()
            if (out.isEmpty()) throw Translator.Failed("empty translation", Translator.Reason.ENGINE)
            polish(source, out)
        }

    private const val ENDS = ".!?…؟۔:;,-–—"
    private const val CLOSERS = "\"'”’»)]"
    private val ABBREVIATIONS = setOf("etc", "inc", "ltd", "jr", "sr", "co", "st")

    /**
     * The models end almost every sentence with a full stop; a subtitle whose source line has none
     * gets none. An ellipsis and an abbreviation's dot ("U.S.", "etc.") stay.
     */
    fun polish(source: String, translation: String): String {
        val last = source.trimEnd().trimEnd { it in CLOSERS }.lastOrNull()
        if (last != null && last in ENDS) return translation
        val body = translation.trimEnd { it in CLOSERS }
        val tail = translation.substring(body.length)
        if (!body.endsWith(".") || body.endsWith("..")) return translation
        val cut = body.dropLast(1)
        val word = cut.takeLastWhile { !it.isWhitespace() }
        if (word.isEmpty() || '.' in word || word.lowercase() in ABBREVIATIONS) return translation
        return cut + tail
    }
}
