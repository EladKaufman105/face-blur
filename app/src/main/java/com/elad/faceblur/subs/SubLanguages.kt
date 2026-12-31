package com.elad.faceblur.subs

/**
 * The languages of the subtitles (pure, no Android): what the multilingual Whisper can be forced
 * to, what the translator handles, and how a text's language and direction are read from its
 * letters. The web app has the same four (`web/src/lib/subtitles.ts`, `translate.ts`).
 *
 * A subtitle keeps two texts, the spoken one and its translation, in the two slots `he` and `en`
 * of [com.elad.faceblur.edit.Cue]. The spoken text of Hebrew, Arabic and Russian speech sits in
 * the `he` slot (its `src` says which language); English speech sits in the `en` slot. The other
 * slot is the translation, in whatever language was chosen: the language of a text is read from
 * its letters, not from the slot.
 *
 * Persian ([OLD_PERSIAN]) is not offered any more. Subtitles and translations made with it are
 * still shown, edited and exported; it is never translated from or into, and "fa" as a chosen
 * language is as no choice.
 */
object SubLanguages {
    const val HEBREW = "he"
    const val ENGLISH = "en"
    const val ARABIC = "ar"
    const val RUSSIAN = "ru"
    /** Persian: kept only for what older versions made. */
    const val OLD_PERSIAN = "fa"
    const val AUTO = "auto"

    /** A translation switched on with no language picked: nothing is translated, and it is said. (No target at all, null or "", is the old automatic of what an older version saved.) */
    const val NONE = "none"

    /** The languages translation works between. */
    val TRANSLATION = listOf(HEBREW, ENGLISH, ARABIC, RUSSIAN)

    /** The languages a speech can be forced to for the multilingual model, in the web's order. */
    val SPEECH = listOf(AUTO, HEBREW, ARABIC, ENGLISH, RUSSIAN)

    /** The code Whisper is given for a person's pick: a known language, else "auto" (detect). */
    fun speechCode(pick: String?): String = if (pick != null && pick in SPEECH) pick else AUTO

    /** Languages written right to left. */
    fun isRtl(lang: String) = lang == HEBREW || lang == ARABIC || lang == OLD_PERSIAN

    /** Whether speech in [lang] is held in a subtitle's `he` slot (English's is in `en`; unknown, "": either). */
    fun inHeSlot(lang: String) = lang == HEBREW || lang == ARABIC || lang == RUSSIAN || lang == OLD_PERSIAN

    /**
     * Whether a sentence whose spoken language is [src] ("" if unknown) and whose spoken text is [text] may be translated:
     * not Persian. An unknown Arabic-script sentence goes with its document ([persianDocument]), not with its own few words.
     */
    fun translatesFrom(src: String, text: String, persianDocument: Boolean) =
        src != OLD_PERSIAN && !(src.isEmpty() && persianDocument && scriptLang(text).let { it == ARABIC || it == OLD_PERSIAN })

    /**
     * Whether the Arabic-script text whose language isn't known is Persian, judged over all of it: [srcs] and [texts] are the
     * document's, one per sentence. A document whose speech is known to be Persian and not Arabic is, and one whose speech is
     * Arabic and not Persian is not; else its words of unknown language say.
     */
    fun persianDocument(srcs: List<String>, texts: List<String>): Boolean {
        if (OLD_PERSIAN in srcs && ARABIC !in srcs) return true
        if (ARABIC in srcs && OLD_PERSIAN !in srcs) return false
        return isPersianText(texts.indices.filter { srcs.getOrNull(it).isNullOrEmpty() }.joinToString(" ") { texts[it] })
    }

    /** Whether [lang] is one of the translation languages. */
    fun translatable(lang: String) = lang in TRANSLATION

    /**
     * What a subtitle is translated into: [pick] (a translation language other than [from]) or,
     * when there is none, English for Hebrew, Arabic and Russian and Hebrew for English.
     */
    fun target(from: String, pick: String?): String =
        if (pick != null && translatable(pick) && pick != from) pick else if (from == ENGLISH) HEBREW else ENGLISH

    private fun isHebrewLetter(c: Char) = c in 'א'..'ת'
    /** An Arabic-script letter: assigned letters of the Arabic blocks only (not the BOM at the end of Presentation Forms-B, non-characters, symbols or digits). */
    private fun isArabicLetter(c: Char) = Character.isLetter(c) && (
        c in '\u0620'..'\u064A' || c in '\u066E'..'\u06D3' || c in '\u06FA'..'\u06FF' || c in '\u0750'..'\u077F' ||
            c in '\u08A0'..'\u08FF' || c in '\uFB50'..'\uFBB1' || c in '\uFBD3'..'\uFD3D' || c in '\uFD50'..'\uFD8F' ||
            c in '\uFD92'..'\uFDC7' || c in '\uFDF0'..'\uFDFB' || c in '\uFE70'..'\uFE74' || c in '\uFE76'..'\uFEFC'
        )
    private fun isLatinLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
    /** A Cyrillic letter (the Cyrillic block and its supplement; not their combining marks or signs). */
    private fun isCyrillicLetter(c: Char) = c in '\u0400'..'\u052F' && Character.isLetter(c)

    /**
     * Letters Arabic does not have (پ چ ژ گ; it writes them only in borrowed words). ک and ی are not among them: many
     * keyboards type Arabic with them instead of ك and ي.
     */
    private const val PERSIAN_LETTERS = "پچژگ"
    /** Common words of Persian that Arabic does not have (with ی and ک). */
    private val PERSIAN_WORDS = setOf(
        "را", "است", "برای", "نیست", "هست", "خیلی", "که", "از", "شما", "خوب", "باید", "شده", "شود", "کنیم", "کنید", "آنها", "اینجا", "امروز", "هستم",
        "دیگر", "دارد", "چه", "چون", "اگر",
    )
    /**
     * More common words of Persian, for text written without half spaces. Arabic (mostly its dialects, or without hamzas)
     * has words written the same, so one of them alone says nothing.
     */
    private val PERSIAN_LOOKALIKES = setOf(
        "در", "به", "این", "آن", "با", "یک", "می", "ها", "های", "بود", "کرد", "هم", "هر", "تا", "اما",
    )
    /** Common words of Arabic that Persian does not have (with ی for ي and ى). */
    private val ARABIC_WORDS = setOf(
        "فی", "علی", "الی", "إلی", "هذا", "هذه", "ذلک", "الذی", "التی", "انا", "أنا", "انت", "أنت", "هو", "هی", "مع", "عن", "لکن", "کیف", "مرحبا", "شکرا", "نعم",
    )
    private val ARABIC_MARKS = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val ARABIC_WORD = Regex("[\\u0620-\\u064A\\u066E-\\u06D3\\u200C]+")

    /**
     * Whether the Arabic-script words of [text] are Persian: a clear share of them carries Persian evidence (a letter or a common
     * word, a half space) and more than carry Arabic evidence. One borrowed word with گ or پ in Arabic does not make it Persian,
     * and neither does one word Arabic also has.
     */
    fun isPersianText(text: String): Boolean {
        var total = 0
        var persian = 0
        var arabic = 0
        var sure = false
        val lookalikes = HashSet<String>()
        for (m in ARABIC_WORD.findAll(text.replace(ARABIC_MARKS, ""))) {
            val w = m.value.trim('\u200C')
            if (w.isEmpty()) continue
            total++
            val n = w.replace('\u064A', '\u06CC').replace('\u0649', '\u06CC').replace('\u0643', '\u06A9')
            when {
                // ة, أ and إ, and the article.
                w.any { it == '\u0629' || it == '\u0623' || it == '\u0625' } || n in ARABIC_WORDS ||
                    (w.length > 3 && (w.startsWith("ال") || w.startsWith("وال")) && w != "الان") -> arabic++
                w.any { it in PERSIAN_LETTERS || it == '\u200C' } || n in PERSIAN_WORDS -> { persian++; sure = true }
                n in PERSIAN_LOOKALIKES -> { persian++; lookalikes += n }
            }
        }
        return persian > arabic && persian * 10 >= total && (persian >= 2 || persian * 2 >= total) &&
            (sure || lookalikes.size >= 2)
    }

    /**
     * "he", "ar", "fa", "ru" or "en" by which script most of the letters are in (Arabic script is Persian
     * when [isPersianText] says so, so it is never translated as Arabic; Cyrillic is taken as
     * Russian); "" for text without letters of these scripts.
     */
    fun scriptLang(text: String): String {
        var heb = 0
        var ara = 0
        var lat = 0
        var cyr = 0
        for (ch in text) {
            when {
                isHebrewLetter(ch) -> heb++
                isArabicLetter(ch) -> ara++
                isCyrillicLetter(ch) -> cyr++
                isLatinLetter(ch) -> lat++
            }
        }
        return when {
            heb == 0 && ara == 0 && cyr == 0 && lat == 0 -> ""
            heb >= ara && heb >= cyr && heb >= lat -> HEBREW
            ara >= cyr && ara >= lat -> if (isPersianText(text)) OLD_PERSIAN else ARABIC
            cyr >= lat -> RUSSIAN
            else -> ENGLISH
        }
    }

    /** Whether [text] starts with a right-to-left letter (the first letter decides, as on the web). */
    fun isRtlText(text: String): Boolean {
        for (ch in text) {
            if (isHebrewLetter(ch) || isArabicLetter(ch)) return true
            if (isLatinLetter(ch) || isCyrillicLetter(ch)) return false
        }
        return false
    }

    private fun keepsWord(c: Char) = c.isLetterOrDigit() || Character.getType(c).let {
        it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() || it == Character.ENCLOSING_MARK.toInt()
    }

    /** Whether [word] ends a sentence: . ? ! … and the Arabic question mark and full stop. */
    fun endsSentence(word: String): Boolean = word.trimEnd().lastOrNull()?.let { it in ".?!…؟۔" } == true

    /** A word with its letters kept as they are: marks count as part of the word. */
    fun isWordChar(c: Char) = keepsWord(c)
}
