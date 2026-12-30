package com.elad.faceblur.subs

import com.elad.faceblur.edit.CutMap
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.gen.CueConst
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A word the speech recognizer heard (the recording's word list): its text as it was said, and when. */
class SpokenWord(val text: String, val t: TimedWord)

/**
 * Which words of a subtitle its text still says, for masking and for cutting: the port of the web app's `alignCue`, `analyse`,
 * `maskCue`, `maskWarning`, `orphansOf` and `goneTokens` (web/src/lib/subtitles.ts). Pure; shared vectors:
 * shared/vectors/subs/align.json (run by AlignVectorsTest here and tests/alignvec.cjs on the web). A subtitle keeps its own word
 * indices ([com.elad.faceblur.edit.Cue.wi], into the recording's word list); which words are bleeped goes by those, never by time.
 */
object Align {
    /** A token of a subtitle's text and where it starts. */
    class Tok(val t: String, val i: Int)

    fun tokensOf(text: String): List<Tok> = TOKEN.findAll(text).map { Tok(it.value, it.range.first) }.toList()

    /** JavaScript's `\s` exactly (not Kotlin's ASCII-only one, nor Java's Unicode one, which counts U+0085 and not U+FEFF): the web tokenizes by it. */
    const val WS = "\\t\\n\\u000B\\u000C\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

    private val TOKEN = Regex("[^$WS]+")

    private fun isLetter(cp: Int) = when (Character.getType(cp).toByte()) {
        Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER, Character.OTHER_LETTER -> true
        else -> false
    }

    private fun isNumber(cp: Int) = when (Character.getType(cp).toByte()) {
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

    private fun isMark(cp: Int) = when (Character.getType(cp).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }

    /** A letter, digit or mark (\p{L}, \p{N}, \p{M}): what a word is made of. */
    private fun isWordCp(cp: Int) = isLetter(cp) || isNumber(cp) || isMark(cp)

    /** Whether [cp] is dropped from a word before comparing: zero-width and direction marks, Hebrew points, Arabic diacritics, tatweel. */
    private fun dropped(cp: Int) = cp == 0xAD || cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp in 0x2060..0x2064 || cp == 0xFEFF ||
        cp in 0x0591..0x05BD || cp == 0x05BF || cp == 0x05C1 || cp == 0x05C2 || cp == 0x05C4 || cp == 0x05C5 || cp == 0x05C7 ||
        cp in 0x064B..0x065F || cp == 0x0670 || cp == 0x0640

    /** A word as compared: NFC, no zero-width marks, no Hebrew points or Arabic diacritics, the punctuation around it gone, lower case. */
    fun normWord(w: String): String {
        if (w.length > 64) return normWordOf(w)
        val memo = if (legacyMode.get()) normMemoLegacy else normMemo
        memo[w]?.let { return it }
        val r = normWordOf(w)
        if (memo.size > 20_000) memo.clear()
        memo[w] = r
        return r
    }

    /** While true (on this thread), [normWord] drops the quote after the prefix letters as develop did ([PREFIX_QUOTE_LEGACY]); see [analyse]. */
    private val legacyMode = ThreadLocal.withInitial { false }

    private inline fun <T> inLegacy(f: () -> T): T {
        val was = legacyMode.get()
        legacyMode.set(true)
        try { return f() } finally { legacyMode.set(was) }
    }

    private fun normWordLegacy(w: String): String = inLegacy { normWord(w) }

    private val normMemoLegacy = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** What [normWord] worked out before (the same words are compared again and again). */
    private val normMemo = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun normWordOf(w: String): String {
        val n = Normalizer.normalize(w, Normalizer.Form.NFC)
        val cps = n.codePoints().toArray().filter { !dropped(it) }
        var a = 0
        var b = cps.size
        while (a < b && !isWordCp(cps[a])) a++
        while (b > a && !isWordCp(cps[b - 1])) b--
        val sb = StringBuilder()
        for (k in a until b) sb.appendCodePoint(cps[k])
        // One to three quote marks after the prefix letters of a word ("ל\"רוני\"", "ל''רוני", "ל(\"רוני", "ל'Danny") are part of how it was typed, not of the word ("צה\"ל" stays; neither does a possessive: "שלמה's").
        return foldRussian(sb.toString().lowercase(java.util.Locale.ROOT).replace(if (legacyMode.get()) PREFIX_QUOTE_LEGACY else PREFIX_QUOTE, "$1"))
    }

    /** Russian is typed with or without ё and stress marks: a bleeped word stays hidden either way. Only words with Cyrillic letters change (the web's foldRussian). */
    private fun foldRussian(w: String): String {
        if (w.none { it in '\u0400'..'\u052F' }) return w
        val out = StringBuilder(w.length)
        for (c in w) when (c) {
            '\u0300', '\u0301' -> {}
            '\u0450', '\u0451' -> out.append('\u0435')
            '\u045D' -> out.append('\u0438')
            else -> out.append(c)
        }
        return out.toString()
    }

    private val PREFIX_QUOTE = Regex("^([\u05D5\u05D1\u05DB\u05DC\u05DE\u05E9\u05D4]{1,5})[\"\u05F4\u201C\u201D'\u05F3\u2018\u2019\u201E\u00AB\u00BB(\\[{<\u2039\u201A`\u00B4\u2032\u201B\uFF02\uFF07]{1,3}(?=\\p{L})(?![sS]$)")

    /** develop's rule: one mark, a Hebrew letter after it. [analyse] also judges every subtitle by it: a text normalised the new way must not lose what the old way saw. */
    private val PREFIX_QUOTE_LEGACY = Regex("^([\u05D5\u05D1\u05DB\u05DC\u05DE\u05E9\u05D4]{1,4})[\"\u05F4\u201C\u201D'\u05F3\u2018\u2019\u201E\u00AB\u00BB(](?=[\u05D0-\u05EA])")

    private const val HEBREW_PREFIX = "ובכלמשה"

    private fun isHebrewStart(s: String) = s.isNotEmpty() && s[0].code in 0x0590..0x05FF

    /** The forms of a token that count as a bleeped word: itself, and without one or two Hebrew prefix letters (ו, ה, ב, כ, ל, מ, ש). */
    private fun forms(norm: String): List<String> {
        val out = arrayListOf(norm)
        if (isHebrewStart(norm)) {
            if (norm.length > 2 && HEBREW_PREFIX.contains(norm[0])) out += norm.substring(1)
            if (norm.length > 3 && HEBREW_PREFIX.contains(norm[0]) && HEBREW_PREFIX.contains(norm[1])) out += norm.substring(2)
        }
        return out
    }

    /** [forms] with up to five prefix letters off ("וכשלרון"), for the exact text of a bleeped word. */
    private fun hitForms(norm: String): List<String> {
        val out = ArrayList(forms(norm))
        if (isHebrewStart(norm)) {
            var k = 2
            while (k < 5 && norm.length > k + 2 && (0..k).all { HEBREW_PREFIX.contains(norm[it]) }) { k++; out += norm.substring(k) }
        }
        return out
    }

    private val DASHES = Regex("[-־]+")

    private fun parts(norm: String): List<String> = norm.split(DASHES).map { normWord(it) }

    /** What a token must match to count as a bleeped word of [text]: its normalized text (a word with no letters: itself). */
    fun keyOf(text: String): String = normWord(text).ifEmpty { "raw:" + text.trim() }

    /** Whether [token] is a bleeped word with the [keys]: itself or a part of it joined with a hyphen or a maqaf, with the Hebrew prefix forms. */
    private fun hit(token: String, keys: Set<String>): Boolean = hitN(normWord(token), token, keys)

    private fun hitN(n: String, token: String, keys: Set<String>): Boolean {
        if (n == "") return keys.contains("raw:" + token.trim())
        return (listOf(n) + parts(n).filter { it.isNotEmpty() }).any { p -> hitForms(p).any { f -> keys.contains(f) } }
    }

    /** A number, its digits apart by spaces, hyphens, dots, brackets or slashes (the web's `numbersOf`, character for character). */
    private val NUMBER = Regex("[0-9](?:[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200F\\u2028\\u2029\\u202F\\u205F\\u2060\\u3000\\uFEFF\\-.()/\\u05BE\\u2010-\\u2015]*[0-9])*")

    /** The numbers of [text], Arabic-Indic and Persian digits as 0 to 9, without what keeps their digits apart. */
    private fun numbersOf(text: String): List<String> {
        val ascii = buildString { for (c in text) append(if (c in '\u0660'..'\u0669' || c in '\u06F0'..'\u06F9') '0' + (c.code and 0xF) else c) }
        return NUMBER.findAll(ascii).map { m -> m.value.filter { it in '0'..'9' } }.toList()
    }

    /** Whether [text] says one of the [bleeped] words of [words] as it is (with a Hebrew prefix too): the web's `says`. */
    fun says(text: String, words: List<SpokenWord>, bleeped: Set<Int>): Boolean {
        fun now(): Boolean {
            val keys = bleeped.mapNotNull { words.getOrNull(it) }.mapTo(HashSet()) { keyOf(it.text) }
            if (keys.isEmpty()) return false
            // A number said with its digits apart ("050-1234567") is the same number.
            val bare = keys.map { numbersOf(it).joinToString("") }.filter { it.length >= 4 }
            return tokensOf(text).any { hit(it.t, keys) } || (bare.isNotEmpty() && numbersOf(text).any { n -> bare.any { it in n } })
        }
        return now() || inLegacy { now() }
    }

    /** Whether [a] looks like a respelling of [b]: not the same, and they start alike (3 letters, or the shorter one whole). */
    private fun near(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty() || a == b) return false
        val n = min(3, min(a.length, b.length))
        return a.substring(0, n) == b.substring(0, n)
    }

    private fun alignNear(a: String, b: String) = min(a.length, b.length) >= 3 && near(a, b)

    private class TokInfo(val key: String, val forms: Set<String>, val norm: String, val parts: List<String>)
    private class WInfo(val key: String, val norm: String)

    private fun pairScore(t: TokInfo, w: WInfo): Int {
        if (t.key == w.key) return 3
        if (t.forms.contains(w.key)) return 2
        return if (w.norm.isNotEmpty() && (listOf(t.norm) + t.parts).any { p -> p.isNotEmpty() && alignNear(p, w.norm) }) 1 else 0
    }

    /** The edit distance of [a] and [b] where swapping two letters next to each other costs one (optimal string alignment). */
    private fun editDistance(a: String, b: String): Int {
        val x = a.codePoints().toArray()
        val y = b.codePoints().toArray()
        var prev2 = IntArray(y.size + 1)
        var prev = IntArray(y.size + 1) { it }
        for (i in 1..x.size) {
            val cur = IntArray(y.size + 1)
            cur[0] = i
            for (j in 1..y.size) {
                var v = min(min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
                if (i > 1 && j > 1 && x[i - 1] == y[j - 2] && x[i - 2] == y[j - 1]) v = min(v, prev2[j - 2] + 1)
                cur[j] = v
            }
            prev2 = prev
            prev = cur
        }
        return prev[y.size]
    }

    /** Whether [token] looks like a respelling of the word with the normalized text [w]. */
    private fun looksLike(token: String, w: String): Boolean = looksLikeN(normWord(token), w)

    private fun looksLikeN(n: String, w: String): Boolean {
        if (w.isEmpty()) return false
        return (if (n.indexOf('-') < 0 && n.indexOf('־') < 0) listOf(n) else listOf(n) + parts(n)).any { p -> partLooksLike(p, w) }
    }

    /** A possessive "'s" at the end of a word, with any of the apostrophe-like marks ' \u2019 \u2018 ` \u00B4 \u2032 \u201B \uFF02 \uFF07. */
    private val POSSESSIVE = Regex("['\u2019\u2018`\u00B4\u2032\u201B\uFF02\uFF07]s$")
    /** develop's possessive, used in legacy mode so the old run judges exactly as before. */
    private val POSSESSIVE_LEGACY = Regex("['\u2019]s$")
    private fun possessive() = if (legacyMode.get()) POSSESSIVE_LEGACY else POSSESSIVE
    /** Any quote, bracket or possessive mark of the old or the new rule: a text with none of them is normalised the same either way. */
    private val QUOTE_ANY = Regex("[\"\u05F4\u201C\u201D'\u05F3\u2018\u2019\u201E\u00AB\u00BB(\\[{<\u2039\u201A`\u00B4\u2032\u201B\uFF02\uFF07]")

    /**
     * [partLooksLike0] for the part and the word, each with and without its Hebrew prefix letters ([forms]: "ודניי" for "דני"), and for the part
     * without a possessive "'s" ("phimor's" for "pimor").
     */
    private fun partLooksLike(p: String, w: String): Boolean {
        val wf = longForms(w)
        if (formsLookLike(longForms(p), wf)) return true
        val q = p.replace(possessive(), "")
        return q != p && (q == w || formsLookLike(longForms(q), wf))
    }

    /** [forms], without the prefix-less ones under 3 letters (a two-letter rest is any word: "בי" of "אבי"). */
    private fun longForms(norm: String): List<String> {
        val fs = ArrayList(forms(norm))
        // Three prefix letters ("וכשדאני"): the rest too.
        if (norm.length > 4 && isHebrewStart(norm) && (0..2).all { HEBREW_PREFIX.contains(norm[it]) }) {
            fs += norm.substring(3)
            if (norm.length > 6 && HEBREW_PREFIX.contains(norm[3])) {
                fs += norm.substring(4)
                if (norm.length > 7 && HEBREW_PREFIX.contains(norm[4])) fs += norm.substring(5)
            }
        }
        return if (fs.size == 1) fs else fs.filterIndexed { i, f -> i == 0 || f.length >= 3 }
    }

    /** A Hebrew word with its final letters (ך ם ן ף ץ) as the regular ones: "רון" and "רוני" are alike up to the suffix. */
    private fun fold(s: String): String {
        if (s.none { it in "ךםןףץ" }) return s
        return s.map { when (it) { 'ך' -> 'כ'; 'ם' -> 'מ'; 'ן' -> 'נ'; 'ף' -> 'פ'; 'ץ' -> 'צ'; else -> it } }.joinToString("")
    }

    /** The first of each list is the text as it is (judged as before); a prefix-less form is judged tighter (one letter off at most): a short rest is near many words. */
    private fun formsLookLike(ps: List<String>, ws: List<String>): Boolean {
        for (i in ps.indices) for (j in ws.indices) if (partLooksLike0(ps[i], ws[j], i > 0 || j > 0)) return true
        return false
    }

    /**
     * Whether the normalized token or part [n] is a word heard as is: itself, without a Hebrew prefix, or without a possessive "'s". A text
     * that is a bleeped one, or has a prefix-less form that is ([keys]), is heard only as it is: another prefix-less form of it may be a word heard, while it is the bleeped one.
     */
    private fun isHeard(n: String, heard: Set<String>, keys: Set<String>): Boolean {
        if (heard.isEmpty()) return false
        val q = n.replace(possessive(), "")
        return heardAs(n, heard, keys) || (q != n && heardAs(q, heard, keys))
    }

    private fun heardAs(x: String, heard: Set<String>, keys: Set<String>): Boolean =
        x in heard || forms(x).let { fs -> fs.none { it in keys } && fs.any { it in heard } }

    private fun partLooksLike0(p0: String, w0: String, tight: Boolean = false): Boolean {
        val p = fold(p0)
        val w = fold(w0)
        if (near(p, w) && (w.length > 1 || p.length <= 2)) return true
        if (p.length < 2 || w.length < 2) return false
        val lim = if (w.length >= 4 && !tight) 2 else 1
        return abs(p.codePointCount(0, p.length) - w.codePointCount(0, w.length)) <= lim && editDistance(p, w) <= lim
    }

    private fun tokenInfo(token: String): TokInfo {
        val norm = normWord(token)
        val fs = LinkedHashSet<String>()
        if (norm == "") fs += "raw:" + token.trim()
        else for (p in listOf(norm) + parts(norm).filter { it.isNotEmpty() }) fs += forms(p)
        return TokInfo(keyOf(token), fs, norm, parts(norm).filter { it.isNotEmpty() && it != norm })
    }

    /** The one alignment of a subtitle's tokens to its words (see [alignCue]). */
    class Alignment(
        /** The tokens are the words one for one and each says its word: the text is as said. */
        val exact: Boolean,
        /** The word (its place in the subtitle's list) each token goes with, or -1: a token the user added. */
        val tok: IntArray,
        /** The token each word goes with, or -1: the user took it out, or respelled it beyond telling. */
        val word: IntArray,
        /** A word with no token while a token it may have been respelled to is left over: that token (by the word's place). */
        val near: Map<Int, Int>,
        /** The words whose token is only a near respelling or a stretch pairing. */
        val weak: Set<Int>,
        /** The words whose token is a prefix or maqaf form of the word's text, not the text itself. */
        val form: Set<Int>,
    )

    /**
     * The one alignment of a subtitle's [tokens] to its words [of] (indices into [words]), for masking and for cutting alike
     * (the web's `alignCue`). Exact when every token says its own word (then by place). Otherwise the best order-keeping match of the
     * texts: the same text before a prefix or maqaf form before a near respelling, equal words in the order they come. Then
     * out-of-order matches of the same text, then respellings in place where as many tokens as words are left over (anchored). A word
     * with no token is "taken out", unless a token that no word has looks like it ([Alignment.near]). [loose] false (a subtitle with no
     * words of its own): only the same text or a prefix form is a match.
     */
    fun alignCue(tokens: List<String>, of: List<Int>, words: List<SpokenWord>, loose: Boolean = true): Alignment {
        val n = tokens.size
        val m = of.size
        val tok = IntArray(n) { -1 }
        val word = IntArray(m) { -1 }
        val near = LinkedHashMap<Int, Int>()
        val weak = LinkedHashSet<Int>()
        val form = LinkedHashSet<Int>()
        val wi = of.map { k -> words.getOrNull(k)?.let { WInfo(keyOf(it.text), normWord(it.text)) } }
        if (n == m && wi.indices.all { p -> wi[p] != null && wi[p]!!.key == keyOf(tokens[p]) }) {
            for (p in 0 until n) { tok[p] = p; word[p] = p }
            return Alignment(true, tok, word, near, weak, form)
        }
        val ti = tokens.map { tokenInfo(it) }
        val f = Array(n + 1) { IntArray(m + 1) }
        val sc = Array(n) { i ->
            IntArray(m) { j ->
                val w = wi[j]
                if (w == null) 0 else {
                    val s = pairScore(ti[i], w)
                    if (loose) s else if (s >= 2) s else 0
                }
            }
        }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) f[i][j] = max(max(f[i + 1][j], f[i][j + 1]), if (sc[i][j] > 0) f[i + 1][j + 1] + sc[i][j] else 0)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            if (sc[i][j] > 0 && f[i][j] == f[i + 1][j + 1] + sc[i][j]) {
                tok[i] = j; word[j] = i
                if (sc[i][j] == 1) weak += j
                if (sc[i][j] == 2) form += j
                i++; j++
            } else if (f[i][j] == f[i + 1][j]) i++
            else j++
        }
        val mono = (0 until n).filter { tok[it] >= 0 }
        val monoWord = mono.map { tok[it] }
        // A word still without a token whose text is in one that no word has (the text was reordered): out of order, the same text first.
        for (minScore in intArrayOf(3, 2)) {
            for (q in 0 until m) {
                val w = wi[q]
                if (word[q] >= 0 || w == null) continue
                val x = (0 until n).firstOrNull { tok[it] < 0 && pairScore(ti[it], w) == minScore } ?: -1
                if (x >= 0) { tok[x] = q; word[q] = x; if (minScore == 2) form += q }
            }
        }
        // A stretch between two matches where as many tokens as words are left over: each was respelled in place (the first with the first).
        val anchors = listOf(-1) + mono + listOf(n)
        for (a in 0 until anchors.size - 1) {
            val i0 = anchors[a] + 1
            val i1 = anchors[a + 1]
            val j0 = if (a == 0) 0 else monoWord[a - 1] + 1
            val j1 = if (a + 2 == anchors.size) m else monoWord[a]
            val ts = (i0 until i1).filter { tok[it] < 0 }
            val ws = (j0 until j1).filter { word[it] < 0 && wi[it] != null }
            if (loose && ts.isNotEmpty() && ts.size == ws.size) ts.forEachIndexed { x, ti2 -> tok[ti2] = ws[x]; word[ws[x]] = ti2; weak += ws[x] }
        }
        val taken = HashSet<Int>()
        for (q in 0 until m) {
            val w = wi[q]
            if (!loose || word[q] >= 0 || w == null) continue
            val x = (0 until n).firstOrNull { tok[it] < 0 && it !in taken && w.norm.isNotEmpty() && ti[it].norm != "" && pairScore(ti[it], w) == 1 } ?: -1
            if (x >= 0) { taken += x; near[q] = x }
        }
        return Alignment(false, tok, word, near, weak, form)
    }

    /** The bleeped words that no subtitle holds (a subtitle was deleted): they are still said. [owned]: the words some subtitle holds. */
    fun orphansOf(owned: Set<Int>, bleeped: Set<Int>): List<Int> = bleeped.filter { it !in owned }.sorted()

    // A retime ("Start here", "End here", a dragged edge) keeps a subtitle's words, so it can hold one that is no longer said while it is on
    // screen. Another subtitle that is on screen while such a word is said must mask it or ask, as for a word that no subtitle holds. The
    // holder keeps the word and is judged as before: all of this only adds masking and warnings (the web's `Orphans.off` and `wordsSaidUnder`).

    /**
     * Whether [w] is said while a subtitle shown from [startMs] to [endMs] is on screen: [CueConst.CUE_SAID_MIN_MS] of it, from its start to
     * its end, or more is in that time. The one rule for finding such a word ([offScreen], [wordsSaidUnder]) and judging it ([analyseOnce]).
     */
    fun saidDuring(w: SpokenWord, startMs: Long, endMs: Long): Boolean =
        min(max(w.t.endMs, w.t.startMs + 80), endMs) - max(w.t.startMs, startMs) >= CueConst.CUE_SAID_MIN_MS

    /** The bleeped words that only subtitles off screen hold: not said while any holder is on screen. */
    fun offScreen(lines: List<Part>, bleeped: Set<Int>, words: List<SpokenWord>): List<Int> {
        if (bleeped.isEmpty()) return emptyList()
        val held = HashSet<Int>()
        val shown = HashSet<Int>()
        for (c in lines) for (k in c.wi) if (k in bleeped && words.getOrNull(k) != null) {
            held += k
            if (saidDuring(words[k], c.startMs, c.endMs)) shown += k
        }
        return held.filter { it !in shown }.sorted()
    }

    /** While [k] (an index into the words) is said from [fromMs] to [toMs], a line on screen may have to speak for it (see [overDrawn]). */
    data class Over(val k: Int, val fromMs: Long, val toMs: Long)

    private fun shared(startMs: Long, endMs: Long, fromMs: Long, toMs: Long) = min(endMs, toMs) - max(startMs, fromMs) >= CueConst.CUE_SAID_MIN_MS

    /** Whether a part of [fromMs]..[toMs] is not under any of [above]. */
    private fun shows(fromMs: Long, toMs: Long, above: List<Part>): Boolean {
        var at = fromMs
        for (c in above.filter { it.startMs < toMs && it.endMs > fromMs }.sortedBy { it.startMs }) {
            if (c.startMs - at >= CueConst.CUE_SAID_MIN_MS) return true
            at = max(at, c.endMs)
        }
        return toMs - at >= CueConst.CUE_SAID_MIN_MS
    }

    /**
     * Where lines overlap, only the first of [lines] (in the order they are drawn from) that has the time is on screen, so a holder's time
     * does not say that it shows (the web's `Orphans.over`). The stretches of bleeped words that the other lines are judged for because of
     * it: the part of a word's time that a holder shares with a line that does not hold it, and the whole word when every holder that has
     * it in its time is hidden while it is said. Empty when no lines overlap. [offScreen] stays as it is: this is judged besides it.
     */
    fun overDrawn(lines: List<Part>, bleeped: Set<Int>, words: List<SpokenWord>): List<Over> {
        if (bleeped.isEmpty()) return emptyList()
        var end = Long.MIN_VALUE
        if (lines.sortedBy { it.startMs }.none { c -> (c.startMs < end).also { end = max(end, c.endMs) } }) return emptyList()
        val over = LinkedHashSet<Over>()
        val held = LinkedHashMap<Int, Boolean>() // (a word some holder has the time of -> some holder is drawn while it is said)
        lines.forEachIndexed { i, c ->
            for (k in c.wi) {
                val w = words.getOrNull(k)?.t ?: continue
                if (k !in bleeped || !saidDuring(words[k], c.startMs, c.endMs)) continue
                val from = max(w.startMs, c.startMs)
                val to = min(max(w.endMs, w.startMs + 80), c.endMs)
                if (lines.any { k !in it.wi && shared(it.startMs, it.endMs, from, to) }) over += Over(k, from, to)
                held[k] = held[k] == true || shows(from, to, lines.subList(0, i))
            }
        }
        for ((k, drawn) in held) if (!drawn) words[k].t.let { over += Over(k, it.startMs, max(it.endMs, it.startMs + 80)) }
        return over.toList()
    }

    /** Whether [tokens] are the words [wi] as said, one for one: a line of the recognizer that nothing was typed into. */
    private fun asSaid(tokens: List<Tok>, wi: List<Int>, words: List<SpokenWord>): Boolean =
        wi.isNotEmpty() && tokens.size == wi.size && wi.indices.all { p -> words.getOrNull(wi[p])?.let { keyOf(it.text) == keyOf(tokens[p].t) } == true }

    /**
     * The words that a subtitle is also judged for, besides what [orphans] gives by their start: those said while it is on screen that it does
     * not hold, of the ones held only off screen ([off], see [offScreen]) and of those no subtitle holds that began before it appeared. None
     * for a line that shows its own words as said and is still around them ([aroundItsWords]): it says nothing new, and a recognizer's line
     * may leave before a short last word of its own, so the next such line is not asked about. Once retimed off its words it is judged like
     * any typed line.
     */
    private fun wordsSaidUnder(text: String, wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, orphans: List<Int>, off: List<Int>): List<Int> {
        fun under(k: Int) = words.getOrNull(k) != null && k !in wi && saidDuring(words[k], startMs, endMs)
        val more = off.filter(::under) + orphans.filter { under(it) && words[it].t.startMs < startMs - 10 }
        return if (more.isNotEmpty() && asSaid(tokensOf(text), wi, words) && aroundItsWords(wi, startMs, endMs, words)) emptyList() else more
    }

    /**
     * Whether a subtitle at [startMs]..[endMs] still sits around its own words [wi] as a recognizer's line can: it starts before its first
     * word ends, and reaches at most [CueConst.CUE_TAIL_MAX_MS] past them, earlier or later. A line as said that does not was retimed.
     * (Not asked: that it ends after its last word starts. A recognizer's line may leave before that.)
     */
    private fun aroundItsWords(wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>): Boolean {
        val own = wi.map { words[it].t }
        val ends = own.map { max(it.endMs, it.startMs + 80) }
        return startMs >= own.minOf { it.startMs } - CueConst.CUE_TAIL_MAX_MS && startMs <= ends.min() && endMs <= ends.max() + CueConst.CUE_TAIL_MAX_MS
    }

    /**
     * What the recording says of the bleeped words, worked out once for all subtitles: the keys and normalized texts of the bleeped
     * words, and the texts said unbleeped and not cut out ("heard": a token that is one of them is a word heard as is).
     */
    class Said(val keys: Set<String>, val norms: Set<String>, val heard: Set<String>, /** The same worked out as develop normalised quotes; null when no word's text is normalised differently. */ val legacy: Said? = null) {
        override fun equals(other: Any?) = other is Said && keys == other.keys && norms == other.norms && heard == other.heard && legacy == other.legacy
        override fun hashCode() = keys.hashCode()
        companion object { val EMPTY = Said(emptySet(), emptySet(), emptySet()) }
    }

    /** The [Said] of [words] with the [bleeped] ones; [cut] says which words are (mostly) cut out of the video. */
    fun saidOf(words: List<SpokenWord>, bleeped: Set<Int>, cut: (Int) -> Boolean = { false }): Said {
        val now = saidNow(words, bleeped, cut)
        if (legacyMode.get() || words.none { normWord(it.text) != normWordLegacy(it.text) }) return now
        return Said(now.keys, now.norms, now.heard, inLegacy { saidNow(words, bleeped, cut) })
    }

    private fun saidNow(words: List<SpokenWord>, bleeped: Set<Int>, cut: (Int) -> Boolean): Said {
        val keys = HashSet<String>()
        val norms = LinkedHashSet<String>()
        for (k in bleeped) {
            val w = words.getOrNull(k) ?: continue
            keys += keyOf(w.text)
            normWord(w.text).let { if (it.isNotEmpty()) norms += it }
        }
        val heard = HashSet<String>()
        for (k in words.indices) if (k !in bleeped && !cut(k)) heard += normWord(words[k].text)
        return Said(keys, norms, heard)
    }

    /** What [analyse] found: the tokens masked, whether a bleeped word may show, and the tokens that go with a sound-bleeped word. */
    class Analysis(val tokens: List<Tok>, val masked: Set<Int>, val warn: Boolean, val sound: Set<Int>)

    private val NONE = Analysis(emptyList(), emptySet(), false, emptySet())

    /**
     * Which tokens of a subtitle ([text], its words [wi], shown from [startMs] to [endMs]) are masked, and whether a bleeped word may
     * show (the web's `analyse`). [bleeped]: the recording's bleeped words (indices into [words]); [orphans]: those in no subtitle:
     * the ones that start inside the subtitle's time count as its own, by text. [off]: see [offScreen].
     */
    fun analyse(text: String, wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, bleeped: Set<Int>, orphans: List<Int>, said: Said? = null, off: List<Int> = emptyList(), over: List<Over> = emptyList()): Analysis {
        var r = analyseReach(text, wi, startMs, endMs, words, bleeped, orphans, said)
        // Again with [more], counted as said in the line's time: what either run masks is masked, and either run's warning is the warning, so
        // they only ever add.
        fun add(more: List<Int>) {
            val x = analyseReach(text, wi, startMs, endMs, words, bleeped, (orphans + more).distinct(), said, more.toSet())
            r = Analysis(r.tokens, r.masked + x.masked, r.warn || x.warn, r.sound + x.sound)
        }
        val more = wordsSaidUnder(text, wi, startMs, endMs, words, orphans, off)
        if (more.isNotEmpty()) add(more)
        // Words under this line whose holder overlaps it or is hidden ([overDrawn]); also for an untouched line, as it is drawn over another.
        val under = over.filter { it.k !in wi && words.getOrNull(it.k) != null && shared(startMs, endMs, it.fromMs, it.toMs) }.map { it.k }.distinct()
        if (under.any { it !in more }) add((more + under).distinct())
        return r
    }

    private fun analyseReach(text: String, wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, bleeped: Set<Int>, orphans: List<Int>, said: Said?, during: Set<Int> = emptySet()): Analysis {
        val sd = said ?: if (bleeped.isEmpty()) Said.EMPTY else saidOf(words, bleeped)
        var r = analyseBoth(text, wi, startMs, endMs, words, bleeped, orphans, sd, during = during)
        // Again over the time the line's words say it covers: from CUE_ORPHAN_LEAD_MS before its first own word to CUE_ORPHAN_REACH_MS past the
        // later of its end and its last own word's. A line appears and leaves apart from its words, so its display time alone says too little of
        // which words were said under it. What either run masks is masked, and either run's warning is the warning, but the second run does not
        // warn on a line whose every token is, exactly, an unbleeped word the line holds (nothing was typed into it). A line that starts and ends
        // exactly with its own words is taken as it is; one with no word of its own already takes every bleeped word of the video as said in it.
        val own = wi.filter { words.getOrNull(it) != null }
        if (own.isEmpty()) return r
        // Every token is, exactly, an unbleeped word the line holds, in their order: nothing was typed into it.
        val al = alignCue(r.tokens.map { it.t }, wi, words)
        val asSaid = r.tokens.isNotEmpty() && r.tokens.indices.all { p ->
            val q = al.tok[p]
            q >= 0 && (p == 0 || q > al.tok[p - 1]) && wi[q] !in bleeped && words.getOrNull(wi[q])?.let { keyOf(r.tokens[p].t) == keyOf(it.text) } == true
        }
        // A line may hold words that do not start in its own time (one said across its start, or past its end): a token typed into it must
        // not pass as one of those, so the line is also judged as holding only the words that do, the bleeped ones among the others as
        // words no subtitle holds.
        val inTime = own.filter { words[it].t.startMs >= startMs - 10 && words[it].t.startMs < endMs + 10 }
        // (Only for words said partly in its time, or up to 1 s past its end: one a retime left wholly behind is the line's as before.)
        val rest = own.filter { it !in inTime }
        val across = rest.all {
            val w = words[it].t
            (w.startMs < startMs && w.endMs > startMs) || (inTime.isNotEmpty() && w.startMs >= endMs && w.startMs < endMs + 1000)
        }
        // (Not needed for a text that is the line's own words, all of them, at least one said in its time: an untouched line.)
        val untouched = asSaid && inTime.isNotEmpty() && (r.tokens.size == own.size || r.tokens.indices.all { wi[al.tok[it]] in inTime })
        if (rest.isNotEmpty() && across && !untouched) {
            val out = rest.filter { it in bleeped }
            val x = analyseBoth(text, inTime, startMs, endMs, words, bleeped, orphans + out, sd, during = during)
            r = Analysis(r.tokens, r.masked + x.masked, r.warn || x.warn, r.sound + x.sound)
        }
        if (orphans.isEmpty()) return r
        val first = own.minOf { words[it].t.startMs }
        val last = own.maxOf { words[it].t.endMs }
        if (abs(startMs - first) <= 1 && abs(endMs - last) <= 1) return r
        val lo = min(startMs, first - CueConst.CUE_ORPHAN_LEAD_MS)
        val hi = max(endMs, last) + CueConst.CUE_ORPHAN_REACH_MS
        fun inside(a: Long, b: Long) = orphans.count { k -> words.getOrNull(k) != null && k !in own && words[k].t.startMs >= a - 10 && words[k].t.startMs < b + 10 }
        if (inside(lo, hi) == inside(startMs, endMs)) return r
        val w = analyseBoth(text, wi, lo, hi, words, bleeped, orphans, sd, stretched = true, during = during)
        var masked = r.masked + w.masked
        var sound = r.sound + w.sound
        var warn = r.warn || (!asSaid && w.warn)
        // Bleeped words no subtitle holds, said after the line left but soon after its own words: it may have been typed for them too, so it is
        // also judged as holding them.
        val after = orphans.filter { k -> words.getOrNull(k) != null && k !in own && words[k].t.startMs >= endMs - 10 && words[k].t.startMs < last + CueConst.CUE_ORPHAN_LEAD_MS }
        if (!asSaid && after.isNotEmpty()) {
            // (With every word between its own and them, so that a word for a word still lines up.)
            val more = wi.toMutableList()
            for (k in own.max() + 1..after.max()) if (words.getOrNull(k) != null && hasLetters(words[k].text) && k !in more) more += k
            val x = analyseBoth(text, more, lo, hi, words, bleeped, orphans, sd, stretched = true, during = during)
            masked = masked + x.masked
            sound = sound + x.sound
            warn = warn || x.warn
        }
        return Analysis(r.tokens, masked, warn, sound)
    }

    // (Internal for AlignModelFuzzTest: a line judged over its own shown time only.)
    internal fun analyseBoth(text: String, wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, bleeped: Set<Int>, orphans: List<Int>, sd: Said, stretched: Boolean = false, during: Set<Int> = emptySet()): Analysis {
        val r = analyseOnce(text, wi, startMs, endMs, words, bleeped, orphans, sd, stretched, during)
        if (sd.keys.isEmpty()) return r
        // Skipped only when nothing in the raw text can be normalised differently (part-agnostic: the parts of a hyphen or maqaf word are normalised on their own).
        // (Tested on the NFC form, as [normWord] works on it: U+1FEF and U+1FFD become ` and \u00B4.)
        if (sd.legacy == null && !QUOTE_ANY.containsMatchIn(Normalizer.normalize(text, Normalizer.Form.NFC))) return r
        // Again as develop normalised quotes: what either run masks is masked, and either run's warning is the warning.
        val l = inLegacy { analyseOnce(text, wi, startMs, endMs, words, bleeped, orphans, sd.legacy ?: sd, stretched, during) }
        return Analysis(r.tokens, r.masked + l.masked, r.warn || l.warn, r.sound + l.sound)
    }

    private fun analyseOnce(text: String, wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, bleeped: Set<Int>, orphans: List<Int>, sd: Said, stretched: Boolean, during: Set<Int>): Analysis {
        val tokens = tokensOf(text)
        val masked = LinkedHashSet<Int>()
        val sound = LinkedHashSet<Int>()
        val mine = wi.filter { it in bleeped && words.getOrNull(it) != null }
        fun starts(k: Int) = words[k].t.startMs >= startMs - 10 && words[k].t.startMs < endMs + 10
        val orph = orphans.filter { k -> words.getOrNull(k) != null && k !in wi && (starts(k) || k in during) }
        // A bleeped word that no subtitle holds, said in none of this one's words and outside its time: a token it was typed as (one that goes with none of its words) is hidden too.
        val far = orphans.filter { k -> words.getOrNull(k) != null && k !in wi && k !in orph }
        // A subtitle with no word of its own (made by hand, or imported): any bleeped word of the video may have been typed into it, in time or not.
        val any = if (wi.any { words.getOrNull(it) != null }) emptyList() else bleeped.filter { words.getOrNull(it) != null }.sorted()
        // Every bleeped word of the video, typed into any subtitle: a token that says one is hidden, unless it is exactly the text of its own unbleeped word (a prefix of it or another spelling is not).
        val allKeys = sd.keys
        val allNorm = sd.norms
        val ns = if (allKeys.isEmpty()) emptyList() else tokens.map { normWord(it.t) }
        val typed = allKeys.isNotEmpty() && tokens.indices.any { hitN(ns[it], tokens[it].t, allKeys) || allNorm.any { w -> looksLikeN(ns[it], w) } }
        if (mine.isEmpty() && orph.isEmpty() && far.isEmpty() && any.isEmpty() && !typed) return Analysis(tokens, masked, false, sound)
        // The texts said in the recording, not bleeped and not cut out: a token that is one of them is a word heard as is, not a respelling to warn for.
        val heard = sd.heard
        var warn = false
        if (mine.isNotEmpty()) {
            val al = alignCue(tokens.map { it.t }, wi, words)
            if (al.exact) {
                // The text as the words were said (one token for each word): masked by place.
                wi.forEachIndexed { p, k -> if (k in bleeped) { masked += p; sound += p } }
            } else {
                val keys = mine.map { keyOf(words[it].text) }.toSet()
                tokens.forEachIndexed { p, x -> if (hit(x.t, keys)) masked += p }
                // The same count, every token with a word and only bleeped words respelled in place: they are as good as said.
                // (Only when each one's text is near the word's: an unrelated word in a bleeped word's place is not as good as said.)
                val inPlace = tokens.size == wi.size && al.tok.indices.all { al.tok[it] == it } && al.weak.all { q -> wi[q] in bleeped }
                wi.forEachIndexed { q, k ->
                    if (k !in bleeped || words.getOrNull(k) == null) return@forEachIndexed
                    if (al.word[q] >= 0) {
                        masked += al.word[q]
                        sound += al.word[q]
                        if (q in al.weak && !inPlace) warn = true
                        // Aligned by a prefix form while a word of the subtitle has no token: that token may be the other word's, and this word's lost.
                        if (q in al.form && al.word.any { it < 0 }) warn = true
                    } else {
                        // Taken out, or respelled beyond telling: said, and a token nobody has that looks like it is hidden.
                        warn = true
                        val w = normWord(words[k].text)
                        tokens.forEachIndexed { p, x -> if (al.tok[p] < 0 && looksLike(x.t, w)) masked += p }
                    }
                }
                // A bleeped word with a namesake among the unbleeped words, and a token that is none of the words: which of the two was typed over can't be told.
                // (The namesake may also be the neighbour's, said within 1 s of the line: a line typed by hand can hold its text.)
                val mineKeys = mine.mapTo(HashSet()) { keyOf(words[it].text) }
                val twin = words.indices.any { j -> j !in bleeped && (j in wi || (words[j].t.endMs > startMs - 1000 && words[j].t.startMs < endMs + 1000)) && keyOf(words[j].text) in mineKeys }
                if (twin && tokens.indices.any { al.tok[it] < 0 || al.tok[it] in al.weak }) warn = true
                // The count changed and a bleeped word's text is in fewer tokens than the words that said it.
                if (tokens.size != wi.size) {
                    for (key in keys) {
                        val said = (wi + orph).count { words.getOrNull(it) != null && keyOf(words[it].text) == key }
                        val found = tokens.count { hit(it.t, setOf(key)) }
                        if (found < said) warn = true
                    }
                }
                // A token joined with a hyphen or a maqaf that holds a part no word of the subtitle says and that looks like a bleeped word.
                val bn2 = mine.map { normWord(words[it].text) }.filter { it.isNotEmpty() }
                val said = wi.filter { words.getOrNull(it) != null }.flatMap { forms(normWord(words[it].text)) }.toSet()
                for (x in tokens) {
                    val ps = parts(normWord(x.t)).filter { it.isNotEmpty() }
                    if (ps.size > 1 && ps.any { p -> !forms(p).any { f -> f in said } && p !in said && bn2.any { w -> looksLike(p, w) } }) warn = true
                }
                // A token that looks like a bleeped word but is not hidden (it goes with another word, or is new): it may be that word, moved.
                val bn = bn2
                tokens.forEachIndexed { p, x ->
                    if (p !in masked && !(al.tok[p] >= 0 && al.tok[p] !in al.weak) && bn.any { w -> looksLike(x.t, w) }) warn = true
                }
            }
        }
        if (far.isNotEmpty()) {
            val keys = far.map { keyOf(words[it].text) }.toSet()
            val al = if (wi.isNotEmpty()) alignCue(tokens.map { it.t }, wi, words) else null
            tokens.forEachIndexed { p, x -> if ((al == null || al.tok[p] < 0 || al.tok[p] in al.weak) && hit(x.t, keys)) masked += p }
            // A token that goes with none of the subtitle's words and looks like one of them, but is not hidden: that word, deleted and typed again with another spelling.
            val fn = far.map { normWord(words[it].text) }.filter { it.isNotEmpty() }
            tokens.forEachIndexed { p, x -> if (p !in masked && (al == null || al.tok[p] < 0 || al.tok[p] in al.weak) && !isHeard(normWord(x.t), heard, allKeys) && fn.any { w -> looksLike(x.t, w) }) warn = true }
        }
        if (any.isNotEmpty()) {
            // Every token that says a bleeped word is hidden; one that only looks like one of them warns.
            val keys = any.map { keyOf(words[it].text) }.toSet()
            tokens.forEachIndexed { p, x -> if (hit(x.t, keys)) masked += p }
            val bn = any.map { normWord(words[it].text) }.filter { it.isNotEmpty() }
            tokens.forEachIndexed { p, x -> if (p !in masked && !isHeard(normWord(x.t), heard, allKeys) && bn.any { w -> looksLike(x.t, w) }) warn = true }
        }
        if (orph.isNotEmpty()) {
            val keys = orph.map { keyOf(words[it].text) }.toSet()
            tokens.forEachIndexed { p, x -> if (hit(x.t, keys)) masked += p }
            // (Over a stretched time, and for a word counted from [during], a token that is, exactly, an unbleeped word of the line's own does not
            // stand for that word's namesake.)
            val al = if ((stretched || during.isNotEmpty()) && wi.any { words.getOrNull(it) != null }) alignCue(tokens.map { it.t }, wi, words) else null
            fun ownWord(p: Int): Boolean {
                val q = al?.tok?.get(p) ?: -1
                return q >= 0 && wi[q] !in bleeped && words.getOrNull(wi[q])?.let { keyOf(tokens[p].t) == keyOf(it.text) } == true
            }
            val noHit = { k: Int -> tokens.indices.none { p -> !((stretched || k in during) && ownWord(p)) && hit(tokens[p].t, setOf(keyOf(words[k].text))) } }
            if (orph.any(noHit)) warn = true
            // (A word counted from [during] typed as it was does not stand for a second spelling of it beside it: a token that is nobody's asks.)
            if (orph.any { it in during } && tokens.indices.any { p -> p !in masked && !ownWord(p) && normWord(tokens[p].t).isNotEmpty() && !isHeard(normWord(tokens[p].t), heard, allKeys) }) warn = true
        }
        if (typed && any.isEmpty()) {
            val al = if (wi.any { words.getOrNull(it) != null }) alignCue(tokens.map { it.t }, wi, words) else null
            tokens.forEachIndexed { p, x ->
                if (p in masked) return@forEachIndexed
                // The text of the unbleeped word of its own that the token goes with strongly (none: it is new, or only near).
                val own = if (al != null && al.tok[p] >= 0 && al.tok[p] !in al.weak && wi[al.tok[p]] !in bleeped) words.getOrNull(wi[al.tok[p]])?.let { keyOf(it.text) } else null
                if (own == null) {
                    if (hitN(ns[p], x.t, allKeys)) masked += p
                    else if (!isHeard(ns[p], heard, allKeys) && allNorm.any { w -> looksLikeN(ns[p], w) }) warn = true
                } else {
                    // A token that is joined (hyphen, maqaf) holds, besides its own word, a part of another: that part is judged the same way.
                    for (part in parts(ns[p])) {
                        if (part.isEmpty()) continue
                        val fs = forms(part)
                        if (part == own) continue
                        if (fs.any { it in allKeys }) masked += p
                        else if (!isHeard(part, heard, allKeys) && allNorm.any { w -> partLooksLike(part, w) }) warn = true
                    }
                }
            }
        }
        if (tokens.isEmpty()) warn = false
        return Analysis(tokens, masked, warn, sound)
    }

    /** [text] with the tokens [masked] as ****, the punctuation around them kept (always 4 stars, so the length doesn't hint at the word). */
    fun maskText(text: String, masked: Set<Int>): String {
        if (masked.isEmpty()) return text
        var p = -1
        return TOKEN.replace(text) { m ->
            if (++p !in masked) m.value
            else {
                val tok = m.value
                // (A token with no letter or digit, a mark does not count, is hidden whole; else the marks and letters at its ends are replaced, the punctuation kept.)
                if (tok.codePoints().noneMatch { isLetter(it) || isNumber(it) }) "****"
                else {
                    var a = 0
                    while (a < tok.length && !isWordCp(tok.codePointAt(a))) a += Character.charCount(tok.codePointAt(a))
                    var b = tok.length
                    while (b > a && !isWordCp(tok.codePointBefore(b))) b -= Character.charCount(tok.codePointBefore(b))
                    tok.substring(0, a) + "****" + tok.substring(b)
                }
            }
        }
    }

    /** The subtitle's text as the video shows it: its bleeped words as ****. */
    fun maskCue(text: String, wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, bleeped: Set<Int>, orphans: List<Int>, off: List<Int> = emptyList()): String {
        if (bleeped.isEmpty()) return text
        return maskText(text, analyse(text, wi, startMs, endMs, words, bleeped, orphans, off = off).masked)
    }

    /** Whether a bleeped word of the subtitle is in none of its tokens and the text no longer fits its words: it may show. */
    fun maskWarning(text: String, wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, bleeped: Set<Int>, orphans: List<Int>, off: List<Int> = emptyList()): Boolean =
        bleeped.isNotEmpty() && analyse(text, wi, startMs, endMs, words, bleeped, orphans, off = off).warn

    /** The words with no subtitle yet that start inside [startMs, endMs] (what a subtitle made by hand there holds). */
    fun unownedIn(owned: Set<Int>, words: List<SpokenWord>, startMs: Long, endMs: Long): List<Int> =
        words.indices.filter { k -> k !in owned && words[k].t.startMs >= startMs - 10 && words[k].t.startMs < endMs && hasLetters(words[k].text) }

    /** Whether [t] is spoken text (not a noise tag such as [music] or a mark with no letter). */
    fun hasLetters(t: String): Boolean {
        val s = t.trim()
        if (s.isEmpty() || (s.startsWith("[") && s.endsWith("]")) || (s.startsWith("(") && s.endsWith(")"))) return false
        return s.codePoints().anyMatch { isLetter(it) || isNumber(it) }
    }

    /**
     * Which part (0 until bounds.size - 1) each word of [wi] goes to when the text is cut into parts at the token [bounds] (0, ...,
     * token count): the part that holds the token the word is aligned to ([alignCue], so a text with its words moved still gives each
     * word to the part with its token), a word only near-respelled to the part with that token, and a word with no token to the part
     * of the next token with its text (the one before, when none).
     */
    fun splitWi(tokens: List<Tok>, wi: List<Int>, words: List<SpokenWord>, bounds: IntArray): List<List<Int>> {
        val k = bounds.size - 1
        val out = List(k) { ArrayList<Int>() }
        fun partOf(i: Int): Int { var p = 0; while (p + 1 < k && bounds[p + 1] <= i) p++; return p }
        val known = wi.filter { words.getOrNull(it) != null }
        val al = if (known.size == wi.size && wi.isNotEmpty()) alignCue(tokens.map { it.t }, wi, words, true) else null
        var cursor = 0
        var side = 0
        wi.forEachIndexed { q, w ->
            val at = al?.let { if (it.word[q] >= 0) it.word[q] else (it.near[q] ?: -1) } ?: -1
            if (at >= 0) {
                side = partOf(at)
                cursor = at + 1
            } else if (al == null && tokens.size == wi.size) {
                side = partOf(q)
            } else {
                val key = words.getOrNull(w)?.let { keyOf(it.text) }
                var i = cursor
                while (key != null && i < tokens.size && keyOf(tokens[i].t) != key) i++
                if (key != null && i < tokens.size) { cursor = i + 1; side = partOf(i) }
            }
            out[side] += w
        }
        return out
    }

    /** A subtitle as the analysis sees it: its text, its words, its time. */
    class Part(val text: String, val wi: List<Int>, val startMs: Long, val endMs: Long)

    /**
     * Whether [after] (the text of [before] cut or joined differently, in order) hides every token [before] hid and does not warn,
     * and [before] did not warn either: otherwise the words could not tell where they went, and a bleeped word may show.
     */
    fun keepsMask(before: List<Part>, after: List<Part>, words: List<SpokenWord>, bleeped: Set<Int>, orphans: List<Int>, said: Said? = null, off: List<Int> = emptyList(), over: List<Over> = emptyList()): Boolean {
        if (bleeped.isEmpty() && orphans.isEmpty()) return true
        val sd = if (said != null) said else saidOf(words, bleeped)
        fun scan(list: List<Part>): Pair<Set<Int>, Boolean> {
            val m = HashSet<Int>()
            var at = 0
            var warn = false
            for (c in list) {
                val r = analyse(c.text, c.wi, c.startMs, c.endMs, words, bleeped, orphans, sd, off, over)
                for (p in r.masked) m += at + p
                if (r.warn) warn = true
                at += r.tokens.size
            }
            return m to warn
        }
        val (was, wasWarn) = scan(before)
        val (now, nowWarn) = scan(after)
        // A run that warns stays whole (the warning is about the words of the run as a whole, which pieces could no longer tell).
        return !wasWarn && now.containsAll(was) && !nowWarn
    }

    /** The split of one subtitle into two (the web's `splitCue`): refused when the subtitle or a half warns, or a half masks less than the whole did. */
    fun splitAllowed(whole: Part, a: Part, b: Part, words: List<SpokenWord>, bleeped: Set<Int>, orphans: List<Int>, said: Said? = null, off: List<Int> = emptyList(), over: List<Over> = emptyList()): Boolean {
        if (bleeped.isEmpty()) return true
        val sd = said ?: saidOf(words, bleeped)
        val was = analyse(whole.text, whole.wi, whole.startMs, whole.endMs, words, bleeped, orphans, sd, off, over)
        val h1 = analyse(a.text, a.wi, a.startMs, a.endMs, words, bleeped, orphans, sd, off, over)
        val h2 = analyse(b.text, b.wi, b.startMs, b.endMs, words, bleeped, orphans, sd, off, over)
        val n1 = h1.tokens.size
        return !(was.warn || h1.warn || h2.warn || was.masked.any { p -> !(if (p < n1) p in h1.masked else (p - n1) in h2.masked) })
    }

    // ------------------------------------------------------------------ cutting

    /** A spoken word's stretch as the recognizer gave it, for cutting: a mended time could cut part of the word before. */
    private fun wordSpan(w: SpokenWord): Pair<Long, Long> = w.t.rawStartMs to max(w.t.rawEndMs, w.t.rawStartMs + 80)

    private fun covers(cuts: CutMap, a: Long, b: Long): Boolean = b > a && ((b - a) * 1000 - cuts.keptUs(a * 1000, b * 1000)) * 2 >= (b - a) * 1000

    /** Which tokens are cut out of the video (indices) and which of the subtitle's words went with them. */
    class Gone(val gone: Set<Int>, val goneWi: Set<Int>)

    /**
     * [goneTokens], or null when no cut touches the subtitle: neither its time nor the span of any of its words.
     */
    fun cutTokens(toks: List<String>, wi: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, cuts: CutMap): Gone? {
        if (cuts.isEmpty) return null
        var lo = startMs
        var hi = endMs
        for (k in wi) if (words.getOrNull(k) != null) { val (a, b) = wordSpan(words[k]); lo = min(lo, a); hi = max(hi, b) }
        if (cuts.keptUs(lo * 1000, hi * 1000) >= (hi - lo) * 1000) return null
        return goneTokens(toks, wi, startMs, endMs, words, cuts)
    }

    /**
     * Which of [toks] (the words of a subtitle's text) are cut out of the video, and which of the subtitle's words went with them.
     * The tokens are aligned to the words by [alignCue] (the same alignment that masks): a token aligned to a cut word goes; a cut
     * word the user already removed from the text is ignored; one that may have been respelled takes its near-respelling token
     * with it; no token aligned to an uncut word ever goes. With no word of its own the recognized words inside its time stand in
     * for them (the web's `goneTokens`).
     */
    private fun goneTokens(toks: List<String>, wiAll: List<Int>, startMs: Long, endMs: Long, words: List<SpokenWord>, cuts: CutMap): Gone {
        val gone = LinkedHashSet<Int>()
        val goneWi = LinkedHashSet<Int>()
        val none = Gone(gone, goneWi)
        val wi = wiAll.filter { words.getOrNull(it) != null }
        val own = wi.isNotEmpty()
        if (toks.isEmpty()) {
            for (k in wi) { val (a, b) = wordSpan(words[k]); if (covers(cuts, a, b)) goneWi += k }
            return none
        }
        var of = wi
        if (!own) {
            of = words.indices.filter { k ->
                val (ra, rb) = wordSpan(words[k])
                val mid = (ra + rb) / 2
                mid >= startMs && mid < endMs && hasLetters(words[k].text)
            }
        }
        if (of.isNotEmpty()) {
            val al = alignCue(toks, of, words, own)
            // An imported subtitle whose text shares no word (or prefix form of one) with those said may be in another language: kept as it is.
            if (!own && !al.exact && !al.tok.indices.any { al.tok[it] >= 0 && al.tok[it] !in al.weak }) return none
            of.forEachIndexed { q, k ->
                val (a, b) = wordSpan(words[k])
                if (!covers(cuts, a, b)) return@forEachIndexed
                val p = if (al.word[q] >= 0) al.word[q] else (al.near[q] ?: -1)
                if (p >= 0) gone += p
                if (own) goneWi += k
            }
            return none
        }
        val total = toks.sumOf { it.length + 1 }
        var at = startMs.toDouble()
        toks.forEachIndexed { i, w ->
            val len = ((w.length + 1).toDouble() / total) * (endMs - startMs)
            val a = at.toLong()
            val b = (at + len).toLong()
            if (len > 0 && cuts.keptUs(a * 1000, b * 1000) < len * 1000 * 0.1) gone += i
            at += len
        }
        return none
    }

    /** A subtitle's text with the tokens [gone] taken out (the text between the remaining tokens as it was); null: nothing is left. */
    fun dropTokens(text: String, gone: Set<Int>): String? {
        val bt = tokensOf(text)
        val keep = bt.indices.filter { it !in gone }
        if (keep.isEmpty()) return null
        val sb = StringBuilder()
        keep.forEachIndexed { j, i ->
            if (j > 0) sb.append(text, if (i > 0) bt[i - 1].i + bt[i - 1].t.length else 0, bt[i].i)
            sb.append(bt[i].t)
        }
        return sb.toString()
    }
}
