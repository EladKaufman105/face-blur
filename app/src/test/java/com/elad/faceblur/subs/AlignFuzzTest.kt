package com.elad.faceblur.subs

import com.elad.faceblur.edit.CutMap
import com.elad.faceblur.edit.TimedWord
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Cutting and masking share one alignment of a subtitle's tokens to its words (the port of the web's tests/cutfuzz.cjs, with the same
 * properties). Random subtitles (words with zero-length ones; up to three edits of the text each: a word added or added again, taken out,
 * respelled near / far / with a prefix / in case / in quotes, two swapped, one moved, punctuation, two joined with a maqaf, the text
 * cleared), random cuts and bleeps. Every token knows the word it came from. Per case:
 *  - the export pipeline (the masking decided on the whole raw subtitle, the cut words taken out of it, never masked again) keeps exactly
 *    the tokens the preview shows, and hides what the preview hides;
 *  - no token of a cut word survives, and no token of an uncut word is dropped (not checked for a far respelling, a joined token or an
 *    added one, which no alignment can tell from a new word; nor for equal words, whose tokens are the same text);
 *  - no token that comes from a bleeped word shows unmasked unless the RAW subtitle warns (what blocks the export);
 *  - the words list holds the words that stay.
 * Seeded and fast.
 */
class AlignFuzzTest {
    private class Tk(var t: String, var ks: List<Int>, var kind: String)

    private var seed = 20261127L
    private fun rnd(): Double {
        seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL
        return seed.toDouble() / 4294967296.0
    }
    private fun <T> pick(a: List<T>): T = a[(rnd() * a.size).toInt()]
    private fun ms(x: Double) = (x * 1000).roundToLong()

    private val vocab = listOf("john", "dani", "said", "hi", "the", "a", "כלב", "לב", "דני", "שלום", "בית", "ספר", "מה", "אמר", "محمد", "كلب", "يا", "تعال", "um", "אמ", "kate", "tree")

    private fun respell(t: String, kind: String): String {
        val he = t.any { it in 'א'..'ת' }
        val ar = t.any { it in 'ء'..'ي' }
        return when (kind) {
            "near" -> t + (if (he) "י" else if (ar) "ي" else "y")
            "far" -> t.substring(0, 1) + (if (he) "א" else if (ar) "ا" else "h") + t.substring(1)
            "prefix" -> (if (he) "ו" else "") + t
            "case" -> t.uppercase()
            else -> "\"$t\","
        }
    }

    private fun toks(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test
    fun cuttingAndMaskingAgreeOnRandomEdits() {
        val errors = ArrayList<String>()
        fun bad(m: String, info: String) { if (errors.size < 5) System.err.println("ERROR $m $info"); errors += m }
        val cases = 4000
        for (it in 0 until cases) {
            val dups = it % 4 == 3
            val n = 1 + (rnd() * 6).toInt()
            val pool = vocab.toMutableList()
            val words = ArrayList<SpokenWord>()
            var t = 0.0
            for (i in 0 until n) {
                val d = if (rnd() < 0.15) 0.0 else 0.1 + rnd() * 0.4
                val text = " " + if (dups) pick(vocab) else pool.removeAt((rnd() * pool.size).toInt())
                words += SpokenWord(text, TimedWord(ms(t), ms(t + d)))
                t += d + 0.05 + rnd() * 0.3
            }
            val wi = words.indices.toList()
            var tk = wi.map { k -> Tk(words[k].text.trim(), listOf(k), "same") }.toMutableList()
            val edits = ArrayList<String>()
            for (e in 0 until (rnd() * 4).toInt()) {
                val m = pick(listOf("insert", "insertDup", "delete", "respell", "swap", "move", "punct", "maqaf", "clear"))
                edits += m
                if (m == "insert") tk.add((rnd() * (tk.size + 1)).toInt(), Tk("zq$it", emptyList(), "new"))
                if (m == "insertDup") tk.add((rnd() * (tk.size + 1)).toInt(), Tk(pick(vocab), emptyList(), "new"))
                if (m == "delete" && tk.isNotEmpty()) tk.removeAt((rnd() * tk.size).toInt())
                if (m == "respell" && tk.isNotEmpty()) {
                    val i = (rnd() * tk.size).toInt()
                    val kind = pick(listOf("near", "far", "prefix", "case", "quote"))
                    tk[i] = Tk(respell(tk[i].t, kind), tk[i].ks, if (tk[i].kind == "same") kind else "mixed")
                }
                if (m == "swap" && tk.size > 1) { val i = (rnd() * (tk.size - 1)).toInt(); val x = tk[i]; tk[i] = tk[i + 1]; tk[i + 1] = x }
                if (m == "move" && tk.size > 1) { val x = tk.removeAt((rnd() * tk.size).toInt()); tk.add((rnd() * (tk.size + 1)).toInt(), x) }
                if (m == "punct" && tk.isNotEmpty()) { val i = (rnd() * tk.size).toInt(); tk[i] = Tk(tk[i].t + pick(listOf(",", ".", "?", "!", "…")), tk[i].ks, tk[i].kind) }
                if (m == "maqaf" && tk.size > 1) {
                    val i = (rnd() * (tk.size - 1)).toInt()
                    val j = Tk(tk[i].t + "־" + tk[i + 1].t, tk[i].ks + tk[i + 1].ks, "join")
                    tk.removeAt(i); tk.removeAt(i); tk.add(i, j)
                }
                if (m == "clear") tk = ArrayList()
            }
            val text = tk.joinToString(if (rnd() < 0.2) "\n" else " ") { it.t }
            val endMs = max(words[n - 1].t.endMs, 800L)
            val bleeped = wi.filter { rnd() < 0.35 }.toSet()
            val cutRanges = ArrayList<LongArray>()
            if (rnd() < 0.7) for (i in 0 until 1 + (rnd() * 2).toInt()) {
                val w = pick(words).t
                val a = w.rawStartMs
                val b = max(w.rawEndMs, w.rawStartMs + 80)
                cutRanges += if (rnd() < 0.7) longArrayOf(a, b) else longArrayOf(a - 50, b - 10 + ms(rnd() * 0.1))
            }
            val cm = CutMap(cutRanges)
            val info = "it=$it edits=$edits text=$text words=${words.map { it.text.trim() + if (it.t.endMs == it.t.startMs) "(0)" else "" }} cuts=${cutRanges.map { it.toList() }} bleeped=$bleeped"
            fun span(k: Int): Pair<Long, Long> = words[k].t.rawStartMs to max(words[k].t.rawEndMs, words[k].t.rawStartMs + 80)
            fun isCut(k: Int): Boolean {
                val (a, b) = span(k)
                return b > a && ((b - a) * 1000 - cm.keptUs(a * 1000, b * 1000)) * 2 >= (b - a) * 1000
            }
            fun keyCount(k: Int) = words.count { Align.normWord(it.text) == Align.normWord(words[k].text) }
            val orph = Align.orphansOf(wi.toSet(), bleeped)
            val tokens = tk.map { it.t }
            val analysis = Align.analyse(text, wi, 0, endMs, words, bleeped, orph)
            val preview = toks(Align.maskText(text, analysis.masked))
            val rawWarn = analysis.warn
            // the export pipeline of the editor
            val g = Align.cutTokens(toks(text), wi, 0, endMs, words, cm)
            val gone = g?.gone ?: emptySet()
            val masked = Align.maskText(text, analysis.masked)
            val outText: String? = if (gone.isEmpty()) masked else Align.dropTokens(masked, gone)
            val goneWi = g?.goneWi ?: emptySet()
            val outWi = wi.filter { k -> k !in goneWi }
            val keep = toks(text).indices.filter { i -> i !in gone }
            if (tk.isEmpty()) {
                val want = wi.filter { !isCut(it) }
                if (outText == null || outWi != want) bad("a cleared subtitle did not leave its cut words out of wi", "$info out=$outWi")
                continue
            }
            if (keep.isEmpty()) { if (outText != null) bad("a subtitle with no token left stayed", info); continue }
            if (outText == null) { bad("the subtitle vanished with tokens left", info); continue }
            // the export keeps the preview's tokens (masked as the preview shows them) at the places that stay
            if (toks(outText) != keep.map { preview[it] }) bad("the export is not the preview with the cut words out", "$info out=$outText preview=${preview.joinToString(" ")}")
            if (!toks(outText).withIndex().all { (p, x) -> x == preview[keep[p]] }) continue
            val joined = tk.any { it.kind == "join" || it.ks.size > 1 }
            tk.forEachIndexed { i, x ->
                val k = if (x.ks.size == 1) x.ks[0] else -1
                // (Not for a far or mixed respelling or a joined token, which no alignment tells from a new word; not for a respelled word of under three
                // letters, nor for equal words (another word, or a token the user added, says the same), whose tokens are the same text.)
                val nx = Align.normWord(x.t)
                val sameText = tk.count { y -> Align.normWord(y.t) == nx || (Align.normWord(y.t).length >= 2 && Align.normWord(y.t).take(3) == nx.take(3)) } > 1 || (k >= 0 && keyCount(k) > 1)
                val tiny = k >= 0 && Align.normWord(words[k].text).length < 3 && x.kind != "same" && x.kind != "case" && x.kind != "quote"
                val checks = k >= 0 && !joined && x.kind != "far" && x.kind != "mixed" && !sameText && !tiny
                if (checks && isCut(k) && i !in gone) bad("a cut word survives", "$info out=$outText")
                if (checks && !isCut(k) && i in gone) bad("a word that was not cut lost its token", "$info out=$outText")
            }
            // no cut word is left in the words that stay
            if (outWi.any { isCut(it) && it in goneWi }) bad("a cut word is left in wi", "$info wi=$outWi")
            // privacy: what comes from a bleeped word never shows unmasked unless the raw subtitle warns
            if (!rawWarn) keep.forEachIndexed { p, i ->
                val x = tk[i]
                if (dups && x.ks.any { keyCount(it) > 1 }) return@forEachIndexed
                if (x.ks.any { it in bleeped } && !toks(outText)[p].contains("****")) bad("a bleeped word shows in the export with no warning", "$info out=$outText")
            }
        }
        assertEquals("${errors.size} errors in $cases cases: ${errors.take(5)}", 0, errors.size)
    }
}
