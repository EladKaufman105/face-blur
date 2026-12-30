package com.elad.faceblur.subs

import java.text.Normalizer

/**
 * Whether a translation mentions a bleeped word under another name: the check of a translation that showed before a bleep and
 * was not made from the masked text (see [com.elad.faceblur.edit.EditModel.autoWork]). The words to look for are the bleeped
 * words translated on their own, and those that went from a translation when it was made again without them ([lost]).
 * The web app's lib/knownwords.ts, rule for rule.
 */
object KnownWords {
    private val SEPARATORS = Regex("[\\s\\-\u05BE/\\\\,.;:!?…\"“”„«»()\\[\\]{}]+")
    private val POSSESSIVE = Regex("['’](?:s|S)?(?=[^\\p{L}\\p{N}]*$)")
    private val MARKS = Regex("\\p{Mn}+|[\u200B-\u200F\u2060\uFEFF\u0640]")

    /** Function words: they go and come with any rephrasing, so a lost one says nothing. */
    private val STOP = setOf(
        "a", "an", "the", "of", "to", "in", "on", "at", "for", "and", "or", "but", "with", "from", "by", "is", "are", "was", "were", "be", "been", "being",
        "am", "i", "you", "he", "she", "it", "we", "they", "me", "him", "her", "us", "them", "my", "your", "his", "its", "our", "their", "this", "that", "these",
        "those", "will", "would", "can", "could", "shall", "should", "may", "might", "must", "do", "does", "did", "have", "has", "had", "not", "no", "so", "as",
        "if", "than", "then", "there", "here", "what", "who", "how", "when", "where", "why",
        "של", "את", "על", "אל", "עם", "או", "גם", "כי", "לא", "כן", "זה", "זאת", "הוא", "היא", "הם", "הן", "אני", "אתה", "אנחנו", "לו", "לה", "לי", "לך", "מה",
        "מי", "איך", "איפה", "למה", "כבר", "רק", "עוד", "היה", "היו", "יהיה",
        "في", "من", "على", "إلى", "الى", "عن", "مع", "هذا", "هذه", "ذلك", "هو", "هي", "أن", "إن", "ان", "لا", "ما", "و", "أو", "او", "ثم", "قد", "كان",
        "и", "в", "на", "с", "к", "у", "о", "по", "за", "из", "от", "до", "не", "что", "это", "он", "она", "они", "я", "ты", "мы", "вы", "как", "где", "когда",
        "уже", "еще", "был", "была", "будет", "а", "но", "или", "же", "ли", "бы",
    )

    private fun fold(token: String): String {
        val bare = token.replace(POSSESSIVE, "")
        val plain = Normalizer.normalize(bare, Normalizer.Form.NFD).replace(MARKS, "")
        return Normalizer.normalize(plain, Normalizer.Form.NFC).filter { it.isLetterOrDigit() }.lowercase().replace('ё', 'е')
    }

    private class Word(val raw: String, val folded: String)

    private fun words(text: String) = text.split(SEPARATORS).mapNotNull { raw -> fold(raw).takeIf { it.isNotEmpty() }?.let { Word(raw, it) } }

    /** [w] and what it is without the prefixes Hebrew and Arabic write onto a word. */
    private fun forms(w: String): List<String> {
        val out = arrayListOf(w)
        if (w.firstOrNull()?.let { it in 'א'..'ת' } == true) {
            var k = 0
            while (k < 3 && k < w.length - 2 && w[k] in "והבלמשכ") out += w.substring(++k)
        } else if (w.firstOrNull()?.let { it in '\u0621'..'\u064A' } == true) {
            for (p in listOf("وال", "بال", "كال", "فال", "ال", "لل", "و", "ف", "ب", "ل", "ك")) if (w.startsWith(p) && w.length - p.length >= 2) out += w.substring(p.length)
        }
        return out
    }

    /** A capitalized Latin name by its consonants: "Danny" and "Dani" are one name. */
    private fun skeleton(w: Word): String? {
        if (w.raw.firstOrNull { it.isLetter() }?.isUpperCase() != true || w.folded.length < 3 || w.folded.any { it !in 'a'..'z' }) return null
        val s = StringBuilder().append(w.folded[0])
        for (ch in w.folded.drop(1)) if (ch !in "aeiouy" && ch != s.last()) s.append(ch)
        return s.toString().takeIf { it.length >= 2 }
    }

    private fun same(a: Word, b: Word): Boolean {
        val x = forms(a.folded)
        val y = forms(b.folded)
        // By stem for words of 4 letters and more (either may be the longer form), exactly for shorter ones.
        if (x.any { p -> y.any { q -> p == q || (q.length >= 4 && p.startsWith(q)) || (p.length >= 4 && q.startsWith(p)) } }) return true
        val s = skeleton(a)
        return s != null && s == skeleton(b)
    }

    /** The words of [translations] worth looking for (function words left out, unless there is nothing else). */
    fun of(translations: List<String>): List<String> = translations.flatMap { t ->
        val all = words(t)
        all.filter { it.folded !in STOP }.ifEmpty { all }.map { it.raw }
    }

    /** The words of [before] that [after] no longer has. */
    fun lost(before: String, after: String): List<String> {
        val left = words(after).groupingBy { it.folded }.eachCount().toMutableMap()
        return words(before).filter { w ->
            val n = left[w.folded] ?: 0
            if (n > 0) left[w.folded] = n - 1
            n == 0 && w.folded !in STOP
        }.map { it.raw }
    }

    /** Whether [translation] has one of the [known] words. */
    fun mentions(translation: String, known: Collection<String>): Boolean {
        val look = known.flatMap(::words)
        return look.isNotEmpty() && words(translation).any { t -> look.any { same(t, it) } }
    }
}
