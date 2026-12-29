package com.elad.faceblur.subs

import com.elad.faceblur.edit.CutMap
import com.elad.faceblur.edit.TimedWord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToLong

/**
 * Masking an edited subtitle, as the web app does it: the shared vectors (shared/vectors/subs/align.json; the web's tests/alignvec.cjs
 * runs the same file), so both platforms are proven to mask the same text and to warn in the same cases.
 */
class AlignVectorsTest {
    private fun vectors(name: String = "align"): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/subs/$name.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/subs/$name.json not found")
    }

    private fun ints(a: JSONArray): List<Int> = (0 until a.length()).map { a.getInt(it) }

    private fun ms(x: Double) = (x * 1000).roundToLong()

    @Test
    fun everyVectorMasksAndWarnsAsTheWebDoes() {
        checkMasks("align", atLeast = 30)
    }

    /** Russian, in its own file (iOS reads align.json): ё and stress marks are written or not, in any case. */
    @Test
    fun russianVectorsMaskAndWarnAsTheWebDoes() {
        checkMasks("align_ru", atLeast = 14)
    }

    private fun checkMasks(name: String, atLeast: Int) {
        val cases = vectors(name).getJSONArray("cases")
        assertTrue(cases.length() >= atLeast)
        val bad = ArrayList<String>()
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val wa = c.getJSONArray("words")
            val words = (0 until wa.length()).map { k ->
                val w = wa.getJSONObject(k)
                SpokenWord(w.getString("text"), TimedWord(ms(w.getDouble("start")), ms(w.getDouble("end"))))
            }
            val cue = c.getJSONObject("cue")
            val wi = if (cue.isNull("wi")) emptyList() else ints(cue.getJSONArray("wi"))
            val bleeped = ints(c.getJSONArray("bleeped")).toSet()
            val owned = HashSet<Int>(wi)
            if (c.has("others")) owned += ints(c.getJSONArray("others"))
            val orphans = Align.orphansOf(owned, bleeped)
            val text = cue.getString("text")
            val s = ms(cue.getDouble("start"))
            val e = ms(cue.getDouble("end"))
            val masked = Align.maskCue(text, wi, s, e, words, bleeped, orphans)
            val warn = Align.maskWarning(text, wi, s, e, words, bleeped, orphans)
            if (masked != c.getString("masked") || warn != c.getBoolean("warn")) bad += "${c.getString("name")}: got \"$masked\" warn=$warn, want \"${c.getString("masked")}\" warn=${c.getBoolean("warn")}"
        }
        assertEquals(bad.joinToString("\n"), 0, bad.size)
    }

    private fun wordsOf(wa: JSONArray) = (0 until wa.length()).map { k ->
        val w = wa.getJSONObject(k)
        SpokenWord(w.getString("text"), TimedWord(ms(w.getDouble("start")), ms(w.getDouble("end"))))
    }

    @Test
    fun everySplitGivesTheWordsToThePartsAsTheWebDoes() {
        val cases = vectors("split").getJSONArray("cases")
        assertTrue(cases.length() >= 50)
        val bad = ArrayList<String>()
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val words = wordsOf(c.getJSONArray("words"))
            val cue = c.getJSONObject("cue")
            val wi = ints(cue.getJSONArray("wi"))
            val text = cue.getString("text")
            val toks = Align.tokensOf(text)
            val bounds = ints(c.getJSONArray("bounds")).toIntArray()
            val got = Align.splitWi(toks, wi, words, bounds)
            val want = (0 until c.getJSONArray("wi").length()).map { ints(c.getJSONArray("wi").getJSONArray(it)) }
            if (got != want) bad += "${c.getString("name")}: got $got, want $want"
            if (c.has("allowed")) {
                val bleeped = ints(c.getJSONArray("bleeped")).toSet()
                val orphans = Align.orphansOf(wi.toSet(), bleeped)
                val s = ms(cue.getDouble("start"))
                val e = ms(cue.getDouble("end"))
                fun txt(a: Int, b: Int) = text.substring(toks[a].i, if (b < toks.size) toks[b].i else text.length).trim()
                // The halves' times as the web's splitCue cuts them: where the second half's first word starts, else by the texts' lengths.
                val textA = txt(0, bounds[1])
                val textB = txt(bounds[1], toks.size)
                val next = got[1].map { words[it].t.startMs }.firstOrNull { it > s && it < e }
                val t = (next ?: (s + ((e - s) * textA.length.toDouble() / (textA.length + textB.length)).toLong())).coerceIn(s + 200, e - 200)
                val a = Align.Part(textA, got[0], s, t)
                val b = Align.Part(textB, got[1], t, e)
                val ok = Align.splitAllowed(Align.Part(text, wi, s, e), a, b, words, bleeped, orphans)
                if (ok != c.getBoolean("allowed")) bad += "${c.getString("name")}: allowed $ok, want ${c.getBoolean("allowed")}"
            }
        }
        assertEquals(bad.joinToString("\n"), 0, bad.size)
    }

    @Test
    fun everyCutTakesOutWhatTheWebTakesOut() {
        val cases = vectors("cut").getJSONArray("cases")
        assertTrue(cases.length() >= 50)
        val bad = ArrayList<String>()
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val words = wordsOf(c.getJSONArray("words"))
            val cue = c.getJSONObject("cue")
            val wi = if (cue.isNull("wi")) emptyList() else ints(cue.getJSONArray("wi"))
            val text = cue.getString("text")
            val s = ms(cue.getDouble("start"))
            val e = ms(cue.getDouble("end"))
            val ra = c.getJSONArray("cuts")
            val cuts = CutMap((0 until ra.length()).map { longArrayOf(ms(ra.getJSONArray(it).getDouble(0)), ms(ra.getJSONArray(it).getDouble(1))) })
            val toks = Align.tokensOf(text).map { it.t }
            val g = Align.cutTokens(toks, wi, s, e, words, cuts)
            val gotText = if (g == null || g.gone.isEmpty()) text else Align.dropTokens(text, g.gone)
            val gotWi = if (cue.isNull("wi")) null else if (g == null) wi else wi.filter { it !in g.goneWi }
            val wantText = if (c.isNull("text")) null else c.getString("text")
            val wantWi = if (c.isNull("wiAfter")) null else ints(c.getJSONArray("wiAfter"))
            if (gotText != wantText || (wantWi != null && gotWi != wantWi)) bad += "${c.getString("name")}: got \"$gotText\" $gotWi, want \"$wantText\" $wantWi"
        }
        assertEquals(bad.joinToString("\n"), 0, bad.size)
    }
}
