package com.elad.faceblur.subs

import java.text.Normalizer

/**
 * Whether a translation mentions a bleeped word under another name: the check of a translation that showed before a bleep and
 * was not made from the masked text (see [com.elad.faceblur.edit.EditModel.autoWork]). The words to look for are the bleeped
 * words translated on their own, and those that went from a translation when it was made again without them ([lost]).
 * The web app's lib/knownwords.ts, rule for rule.
 */
object KnownWords {
    // A false alarm only brings the approve button back; a miss shows a bleeped word. So it is strict.

    /** Everything that is no letter, mark or digit ends a word, but an apostrophe or gershayim (they are written inside one). */
    private val SEPARATORS = Regex("[^\\p{L}\\p{M}\\p{N}'’\"״׳\u200B-\u200F\u2060\uFEFF\u0640]+")
    private val QUOTES = Regex("['’\"״׳]+")
    /** A hyphen or a maqaf inside a word: the word is also looked for joined. */
    private val HYPHEN = Regex("(?<=\\p{L})[\\-\u05BE\u2010\u2011](?=\\p{L})")
    private val CONTRACTION = Regex("(?:['’](?:s|ll|re|ve|d|m)|n['’]t)(?=[^\\p{L}\\p{N}]*$)", RegexOption.IGNORE_CASE)
    private val MARKS = Regex("\\p{Mn}+|[\u200B-\u200F\u2060\uFEFF\u0640]")
    /** Letters written in two ways: Arabic alef, alef maqsura and teh marbuta (ta before a suffix), Hebrew final letters, ё. */
    private val SAME_LETTER = mapOf('\u0623' to '\u0627', '\u0625' to '\u0627', '\u0622' to '\u0627', '\u0671' to '\u0627', '\u0649' to '\u064A', '\u0629' to '\u062A', 'ך' to 'כ', 'ם' to 'מ', 'ן' to 'נ', 'ף' to 'פ', 'ץ' to 'צ', 'ё' to 'е')

    /** Arabic-Indic and Persian digits as 0 to 9. */
    private fun ascii(s: String) = buildString { for (c in s) append(if (c in '\u0660'..'\u0669' || c in '\u06F0'..'\u06F9') '0' + (c.code and 0xF) else c) }

    /** A number, its digits apart by spaces, hyphens, dots, brackets or slashes. */
    private val NUMBER = Regex("[0-9](?:[\\s\\u00A0\\-.()/\u05BE\u2010-\u2015]*[0-9])*")

    fun numbersOf(text: String): List<String> = NUMBER.findAll(ascii(text)).map { m -> m.value.filter { it in '0'..'9' } }.toList()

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
        val bare = ascii(token).replace(CONTRACTION, "")
        val plain = Normalizer.normalize(bare, Normalizer.Form.NFD).replace(MARKS, "")
        val lower = Normalizer.normalize(plain, Normalizer.Form.NFC).lowercase()
        return buildString { for (c in lower) if (c.isLetterOrDigit()) append(SAME_LETTER[c] ?: c) }
    }

    private class Word(val raw: String, val folded: String)

    private fun word(raw: String): Word? = fold(raw).takeIf { it.isNotEmpty() }?.let { Word(raw, it) }

    private fun words(text: String) = text.split(SEPARATORS).mapNotNull(::word)

    /** Every way a word of [text] may be read: as written, its parts around a quote, and joined over a hyphen. */
    private fun readings(text: String): List<Word> = (text.split(SEPARATORS) + text.replace(HYPHEN, "").split(SEPARATORS))
        .flatMap { t -> listOf(t) + if (QUOTES.containsMatchIn(t)) t.split(QUOTES).filter { it.length >= 2 } else emptyList() }
        .mapNotNull(::word)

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

    /** Endings by script (as folded): a word without one is its stem. */
    private val ENDINGS: List<Pair<CharRange, List<String>>> = listOf(
        'a'..'z' to listOf("s", "es", "ies", "y", "ed", "ing", "e"),
        'а'..'я' to listOf("а", "я", "у", "ю", "е", "и", "ы", "о", "ь", "й", "ой", "ей", "ом", "ем", "ов", "ев", "ам", "ям", "ах", "ях", "ами", "ями", "ий", "ый", "ая", "ого", "его"),
        'א'..'ת' to listOf("ה", "ת", "י", "כ", "ות", "ימ", "ינ"),
        '\u0621'..'\u064A' to listOf("ت", "ه", "ك", "ي", "ات", "ون", "ين", "ان", "ها", "هم", "نا", "تنا", "ته", "تها"),
    )
    private val DOUBLED = Regex("(\\p{L})\\1+")

    /** [w], what it is without an ending (two letters stay), and each with its doubled letters single. */
    private fun stems(w: String): Set<String> {
        val out = arrayListOf(w)
        val endings = ENDINGS.firstOrNull { w.firstOrNull()?.let { c -> c in it.first } == true }?.second.orEmpty()
        for (e in endings) if (w.endsWith(e) && w.length - e.length >= 2) out += w.dropLast(e.length)
        return (out + out.map { it.replace(DOUBLED, "$1") }).toSet()
    }

    /**
     * Words of 3 letters and more are one when, with or without their prefixes, they share a stem or start alike (3 letters, or all
     * but the last 2 of the shorter one). Shorter words: exactly.
     */
    private fun alike(p: String, q: String): Boolean {
        if (p == q) return true
        if (p.length < 3 || q.length < 3) return false
        var n = 0
        while (n < p.length && n < q.length && p[n] == q[n]) n++
        // (An English ending is short: "cat" is not "category". Hebrew, Arabic and Russian endings can be long.)
        if (n >= maxOf(3, minOf(p.length, q.length) - 2) && (p[0] !in 'a'..'z' || maxOf(p.length, q.length) - n <= 4)) return true
        val other = stems(q)
        return stems(p).any { it.length >= 2 && it in other }
    }

    /** A capitalized Latin name by its consonants: "Danny" and "Dani" are one name. */
    private fun skeleton(w: Word): String? {
        if (w.raw.firstOrNull { it.isLetter() }?.isUpperCase() != true || w.folded.length < 3 || w.folded.any { it !in 'a'..'z' }) return null
        val s = StringBuilder().append(w.folded[0])
        for (ch in w.folded.drop(1)) if (ch !in "aeiouy" && ch != s.last()) s.append(ch)
        return s.toString().takeIf { it.length >= 2 }
    }

    private fun same(a: Word, b: Word): Boolean {
        // A function word of a sentence is no other form of a name: only itself.
        if (a.folded in STOP) return a.folded == b.folded
        val y = forms(b.folded)
        if (forms(a.folded).any { p -> y.any { q -> alike(p, q) } }) return true
        val s = skeleton(a)
        return s != null && s == skeleton(b)
    }

    /** The words of [translations] worth looking for (function words left out, unless there is nothing else). */
    fun of(translations: List<String>): List<String> = translations.flatMap { t ->
        val all = words(t)
        // A number too, as one: "050-1234567".
        all.filter { it.folded !in STOP }.ifEmpty { all }.map { it.raw } + numbersOf(t)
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
        // Numbers by their digits, however they are written apart (3 digits and more also inside a longer number).
        val numbers = numbersOf(translation)
        val digits = known.map(::ascii).filter { k -> k.isNotEmpty() && k.all { it in '0'..'9' } }
        if (digits.any { d -> numbers.any { n -> n == d || (d.length >= 3 && d in n) } }) return true
        return look.isNotEmpty() && readings(translation).any { t -> look.any { same(t, it) } }
    }

    private fun inScript(c: Char, to: String) = when (to) {
        "he" -> c in '\u0590'..'\u05FF'
        "ar" -> c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F'
        "ru" -> c in '\u0400'..'\u04FF'
        "en" -> Character.UnicodeScript.of(c.code) == Character.UnicodeScript.LATIN
        else -> false
    }

    /**
     * Whether [answer] can be taken for the translation of the word [source] into [to]: it has letters, all of them of that
     * language's script, and it is not the word as it was. If not, the check has not passed.
     */
    fun usableAnswer(answer: String, source: String, to: String): Boolean {
        val letters = answer.filter { it.isLetter() }
        return letters.isNotEmpty() && letters.all { inScript(it, to) } && fold(answer) != fold(source)
    }
}
