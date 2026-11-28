package com.elad.faceblur.subs

import com.elad.faceblur.edit.Subtitles
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.gen.BleepConst
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * A bleep over a word covers the word, by the token-level DTW times (the rule of [DtwSpan]). The vectors are shared with the web
 * app's tests/dtwspan.cjs (shared/vectors/words/dtw.json: the DTW times and the owner's by-ear marks of 16 words, numbers only).
 */
class DtwSpanTest {
    private fun vectors(): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/words/dtw.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/words/dtw.json not found")
    }

    @Test
    fun theRuleCoversEveryMarkedWord() {
        val pad = Math.round(BleepConst.BLEEP_PAD_S * 1000)
        val c = vectors().getJSONArray("cases").getJSONObject(0)
        val a = c.getJSONArray("words")
        val ws = (0 until a.length()).map { a.getJSONObject(it) }
        val spans = DtwSpan.spans(ws.map { DtwSpan.Word(it.getLong("first"), it.getLong("last"), it.getLong("comma")) })
        var n = 0
        var over = 0L
        var spill = 0L
        ws.forEachIndexed { k, w ->
            check(w.getBoolean("ends_comma") == (w.getLong("comma") >= 0)) { "word ${w.getInt("i")}: ends_comma and comma disagree" }
            if (!w.has("mark_start")) return@forEachIndexed
            n++
            val (s, e) = spans[k]!!
            val x = s - pad
            val y = e + pad
            val ms = w.getLong("mark_start")
            val me = w.getLong("mark_end")
            check(x <= ms && y >= me) { "word ${w.getInt("i")}: the bleep $x..$y does not cover the word $ms..$me" }
            over += max(0, ms - x) + max(0, y - me)
            ws.forEachIndexed { j, o -> if (j != k && o.has("mark_start")) spill += max(0L, min(y, o.getLong("mark_end")) - max(x, o.getLong("mark_start"))) }
        }
        assertEquals(16, n)
        println("dtwspan: $n/$n marked words covered; mean over-coverage ${over / n} ms, mean spill into the marked neighbours ${spill / n} ms (with the $pad ms pad)")
    }

    @Test
    fun theRuleItself() {
        fun end(first: Long, last: Long, comma: Long, next: Long?) =
            DtwSpan.spans(listOfNotNull(DtwSpan.Word(first, last, comma), next?.let { DtwSpan.Word(it, it) }))[0]!!.second
        assertEquals(1200 + BleepConst.DTW_TAIL_MS.toLong(), end(1000, 1200, -1, null))
        assertEquals(1400L, end(1000, 1200, 1400, null))
        assertEquals(1200 + BleepConst.DTW_MIN_TAIL_MS.toLong(), end(1000, 1200, -1, 1250))
        assertEquals(1200 + BleepConst.DTW_TAIL_MS.toLong(), end(1000, 1200, -1, 1600))
        assertEquals(1000L - BleepConst.DTW_LEAD_MS, DtwSpan.spans(listOf(DtwSpan.Word(1000, 1200)))[0]!!.first)
        // a word near the start of the audio does not start before 0
        assertEquals(0L, DtwSpan.spans(listOf(DtwSpan.Word(100, 300)))[0]!!.first)
        // a word without DTW times has no span, and the word before it is not capped by it
        val got = DtwSpan.spans(listOf(DtwSpan.Word(1000, 1200), null, DtwSpan.Word(1300, 1400)))
        assertEquals(1200 + BleepConst.DTW_TAIL_MS.toLong(), got[0]!!.second)
        assertNull(got[1])
    }

    @Test
    fun tokensMakeAWord() {
        // " a" " b" "," then a special token without a time: the comma ends the word; the letters give first and last.
        val w = DtwSpan.word(listOf(" א" to 100L, "ב" to 140L, "," to 190L, "[_TT_1]" to -1L))!!
        assertEquals(100L, w.first); assertEquals(140L, w.last); assertEquals(190L, w.comma)
        // a . ? ! token is never used
        val p = DtwSpan.word(listOf(" א" to 100L, "ב" to 140L, "." to 600L))!!
        assertEquals(140L, p.last); assertEquals(-1L, p.comma)
        // half of a letter's bytes (U+FFFD) counts as a letter; no letter, no word
        assertEquals(100L, DtwSpan.word(listOf("�" to 100L, "�" to 120L))!!.first)
        assertNull(DtwSpan.word(listOf("," to 100L)))
    }

    @Test
    fun aBleepCoversTheDtwSpanAndAWordWithoutOneItsTimesAsBefore() {
        val dtw = TimedWord(1000, 1100, 900, 1050, 1000, 1100, 700, 1400)
        assertEquals(700L to 1400L, Subtitles.bleepSpanMsOf(dtw))
        val plain = TimedWord(1000, 1100, 900, 1050, 1000, 1100)
        assertEquals(900L to 1100L, Subtitles.bleepSpanMsOf(plain))
        assertEquals(700L to 1400L, Subtitles.bleepSpanMsOf(plain.withDtw(700, 1400)))
    }
}
