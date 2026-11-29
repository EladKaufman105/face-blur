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

    @Test
    fun aDtwSpanThatDisagreesWithTheRecognizersWordIsNotTrusted() {
        // Overlap of at least 30% of the shorter span: DTW stands.
        assertEquals(900L to 1500L, DtwSpan.checked(900L to 1500L, 1000L to 1400L, 800L to 1400L).let { it.start to it.end })
        assertEquals(1250L to 1900L, DtwSpan.checked(1250L to 1900L, 1000L to 1400L, 800L to 1400L).let { it.start to it.end })
        // Less (here none): the union of both.
        DtwSpan.checked(1450L to 1900L, 1000L to 1400L, 800L to 1400L).let { assertEquals(800L to 1900L, it.start to it.end); check(!it.trusted) }
        assertEquals(500L to 1400L, DtwSpan.checked(500L to 700L, 1000L to 1400L, 900L to 1400L).let { it.start to it.end })
    }

    private fun model() = com.elad.faceblur.edit.EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())

    private fun loaded(words: List<TimedWord>): com.elad.faceblur.edit.EditModel {
        val c = com.elad.faceblur.edit.Cue(1, 500, 4000, "aa bb cc", "", src = "he", words = words)
        val m = model()
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(c), emptyList(), 1, 2, emptyList(), emptyList()))
        return m
    }

    @Test
    fun aWordBleepedByItsDtwSpanIsBleepedMaskedAndTogglesOff() {
        // The recognizer's time 1000-1400, the DTW span 1450-1900 (not trusted at load, but stored so here).
        val m = loaded(listOf(TimedWord(1000, 1400, 1000, 1400, 1000, 1400, 1450, 1900, true), TimedWord(2000, 2400), TimedWord(2500, 2900)))
        check(m.toggleBleep(1, 0)) { "on" }
        check(m.bleepedWords(m.cues[0]) == setOf(0)) { "${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        check(!m.maskedSentence(m.cues[0], true).contains("aa")) { m.maskedSentence(m.cues[0], true) }
        assertEquals(1, Subtitles.bleepedWordCount(m.cues, m.bleeps.map { longArrayOf(it.key, it.value) }))
        check(!m.toggleBleep(1, 0)) { "off" }
        check(m.bleeps.isEmpty()) { "${m.bleeps}" }
        check(m.bleepedWords(m.cues[0]).isEmpty())
    }

    @Test
    fun aCollapsedRepairedWordWithADtwSpanToggles() {
        // Collapsed (2000-2040 mended from 2000-2000) with a DTW span over the whole word.
        val m = loaded(listOf(TimedWord(1000, 1400), TimedWord(2000, 2040, 2000, 2000, 2000, 2040, 1900, 2350, true), TimedWord(2500, 2900)))
        check(m.toggleBleep(1, 1))
        check(m.bleepedWords(m.cues[0]) == setOf(1)) { "${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        check(m.bleeps.firstKey() == 1900L && m.bleeps.firstEntry().value == 2350L) { "${m.bleeps}" }
        check(!m.toggleBleep(1, 1))
        check(m.bleeps.isEmpty())
    }

    @Test
    fun unbleepingADtwWordLeavesTheOtherBleepedWordWhole() {
        val m = loaded(listOf(TimedWord(1000, 1400, 1000, 1400, 1000, 1400, 900, 1500, true), TimedWord(1450, 1900, 1450, 1900, 1450, 1900, 1400, 2000, true), TimedWord(2500, 2900)))
        check(m.toggleBleep(1, 0)); check(m.toggleBleep(1, 1))
        check(!m.toggleBleep(1, 1))
        check(m.bleepedWords(m.cues[0]) == setOf(0)) { "${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        check(m.bleeps.firstKey() == 900L && m.bleeps.firstEntry().value >= 1500L && m.bleeps.lastEntry().value <= 1500L) { "${m.bleeps}" }
    }

    @Test
    fun aSingleWordBleepOnTheVectorMasksOnlyThatWord() {
        val a = vectors().getJSONArray("cases").getJSONObject(0).getJSONArray("words")
        val ws = (0 until a.length()).map { a.getJSONObject(it) }
        val spans = DtwSpan.spans(ws.map { DtwSpan.Word(it.getLong("first"), it.getLong("last"), it.getLong("comma")) })
        // One cue, one ASCII word per vector word; the recognizer's own span for each is its marked time (or DTW's when unmarked).
        val timed = ws.mapIndexed { k, w ->
            val (s, e) = spans[k]!!
            val ms = if (w.has("mark_start")) w.getLong("mark_start") else ws[k - 1].getLong("mark_end")
            val me = if (w.has("mark_end")) w.getLong("mark_end") else ws[k + 1].getLong("mark_start")
            val ch = DtwSpan.checked(s to e, ms to me, minOf(s, ms) to maxOf(e, me))
            check(ch.trusted) { "word $k not trusted" }
            TimedWord(ms, me, ms, me, ms, me, ch.start, ch.end, ch.trusted)
        }
        val text = ws.indices.joinToString(" ") { "w$it" }
        var extra = 0
        for (k in ws.indices) {
            val c = com.elad.faceblur.edit.Cue(1, 0, 20000, text, "", src = "he", words = timed)
            val m = model()
            m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(c), emptyList(), 1, 2, emptyList(), emptyList()))
            // The word's own bleep covers its judged span fully.
            val (bs, be) = Subtitles.bleepSpanMs(c, k)
            check(Subtitles.bleepCovers(java.util.TreeMap(mapOf(bs to be)), bs, be, 100)) { "word $k" }
            check(m.toggleBleep(1, k)) { "word $k on" }
            val got = m.bleepedWords(m.cues[0])
            extra += got.size - 1
            check(got == setOf(k)) { "word $k: bleeped $got" }
            check(Subtitles.bleepedWordCount(m.cues, m.bleeps.map { longArrayOf(it.key, it.value) }) == 1) { "word $k: count" }
            check(m.maskedSentence(m.cues[0], true).split(" ").count { it.contains("w") } == ws.size - 1) { "word $k: masked ${m.maskedSentence(m.cues[0], true)}" }
            check(!m.toggleBleep(1, k)) { "word $k off" }
            check(m.bleepedWords(m.cues[0]).isEmpty() && m.bleeps.isEmpty()) { "word $k: ${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        }
        println("dtwspan: single-word bleeps on the 17 vector words: $extra extra words masked")
        assertEquals(0, extra)
    }

    @Test
    fun anOldBleepGrowsToTheDtwSpanWhenTheSubtitlesAreMadeAgain() {
        // Old bleep over the recognizer's time 1000-1400; the re-run has DTW 1230-1530 for the word (57% of it was covered).
        val m = model()
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(com.elad.faceblur.edit.Cue(1, 500, 4000, "aa bb", "", src = "he", words = listOf(TimedWord(1000, 1400), TimedWord(2000, 2400)))), listOf(longArrayOf(1000, 1400)), 1, 2, emptyList(), emptyList()))
        check(m.bleepedWords(m.cues[0]) == setOf(0)) { "before ${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        m.setSentences(listOf(com.elad.faceblur.edit.NewCue(500, 4000, "aa bb", "", "he", listOf(TimedWord(1000, 1400, 1000, 1400, 1000, 1400, 1230, 1530, true), TimedWord(2000, 2400)))))
        check(m.bleepedWords(m.cues[0]) == setOf(0)) { "${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        check(!m.maskedSentence(m.cues[0], true).contains("aa") && m.maskedSentence(m.cues[0], true).contains("bb")) { m.maskedSentence(m.cues[0], true) }
        check(m.bleeps.size == 1 && m.bleeps.firstKey() <= 1000L && m.bleeps.firstEntry().value >= 1530L) { "${m.bleeps}" }
        // Toggling the word off takes out the whole bleep, the old part too.
        check(!m.toggleBleep(m.cues[0].id, 0)); check(m.bleeps.isEmpty())
    }

    @Test
    fun everyVectorWordBleepedWithOldSpansIsStillOnlyThemselvesAfterADtwRerun() {
        val a = vectors().getJSONArray("cases").getJSONObject(0).getJSONArray("words")
        val ws = (0 until a.length()).map { a.getJSONObject(it) }
        val spans = DtwSpan.spans(ws.map { DtwSpan.Word(it.getLong("first"), it.getLong("last"), it.getLong("comma")) })
        val text = ws.indices.joinToString(" ") { "w$it" }
        // The recognizer's own time of each word (its mark; an unmarked word: its DTW span, never ending before it starts).
        // (an unmarked word: the gap between its marked neighbours)
        val own = ws.mapIndexed { k, w -> if (w.has("mark_start")) w.getLong("mark_start") to w.getLong("mark_end") else ws[k - 1].getLong("mark_end") to ws[k + 1].getLong("mark_start") }
        own.forEachIndexed { k, (s, e) -> check(e > s) { "word $k own span $s..$e" } }
        val dtwWords = ws.indices.map { k ->
            val (s, e) = spans[k]!!
            val ch = DtwSpan.checked(s to e, own[k], minOf(s, own[k].first) to maxOf(e, own[k].second))
            TimedWord(own[k].first, own[k].second, own[k].first, own[k].second, own[k].first, own[k].second, ch.start, ch.end, ch.trusted)
        }
        var extra = 0
        for (k in ws.indices) {
            val old = ws.indices.map { TimedWord(own[it].first, own[it].second) }
            val m = model()
            m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(com.elad.faceblur.edit.Cue(1, 0, 20000, text, "", src = "he", words = old)), listOf(longArrayOf(own[k].first, own[k].second)), 1, 2, emptyList(), emptyList()))
            check(m.bleepedWords(m.cues[0]) == setOf(k)) { "word $k before: ${m.bleepedWords(m.cues[0])}" }
            m.setSentences(listOf(com.elad.faceblur.edit.NewCue(0, 20000, text, "", "he", dtwWords)))
            val got = m.bleepedWords(m.cues[0])
            extra += got.size - 1
            check(k in got) { "word $k lost its bleep: $got" }
            check(got == setOf(k)) { "word $k: bleeped $got" }
            check(m.bleeps.firstKey() <= own[k].first && m.bleeps.lastEntry().value >= own[k].second) { "less sound: ${m.bleeps}" }
        }
        println("dtwspan: old-span bleeps on the 17 vector words, then a DTW re-run: $extra extra words masked")
        assertEquals(0, extra)
    }

    @Test
    fun aDtwRerunOverDtwBleepsMayGrowTheNextWordButNothingIsUnmasked() {
        // Accepted over-bleep: word 1's whisper time 1100-1300 sits inside word 0's bleep, so it grows to its DTW span 1400-1900 (privacy-safe: more sound, more masked).
        val m = model()
        val words = listOf(TimedWord(1000, 1400, 1000, 1400, 1000, 1400, 900, 1500, true), TimedWord(1100, 1300, 1100, 1300, 1100, 1300, 1400, 1900, true))
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(com.elad.faceblur.edit.Cue(1, 500, 4000, "aa bb", "", src = "he", words = words)), listOf(longArrayOf(900, 1500)), 1, 2, emptyList(), emptyList()))
        m.setSentences(listOf(com.elad.faceblur.edit.NewCue(500, 4000, "aa bb", "", "he", words)))
        check(m.bleeps.firstKey() == 900L && m.bleeps.lastEntry().value >= 1500L) { "never less sound: ${m.bleeps}" }
        check(0 in m.bleepedWords(m.cues[0])) { "word 0 stays masked: ${m.bleepedWords(m.cues[0])}" }
    }

    @Test
    fun aShortWhisperTimeWithALongDtwSpanIsGrownMaskedAndBleepedAfterARerun() {
        // Whisper 1000-1200 (200 ms), trusted DTW 800-1400 (600 ms; 200 of 200 overlap): the old bleep covers a third of the DTW span.
        val m = model()
        val old = listOf(TimedWord(1000, 1200), TimedWord(2000, 2400))
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(com.elad.faceblur.edit.Cue(1, 500, 4000, "aa bb", "", src = "he", words = old)), listOf(longArrayOf(1000, 1200)), 1, 2, emptyList(), emptyList()))
        m.setSentences(listOf(com.elad.faceblur.edit.NewCue(500, 4000, "aa bb", "", "he", listOf(TimedWord(1000, 1200, 1000, 1200, 1000, 1200, 800, 1400, true), TimedWord(2000, 2400)))))
        check(m.bleepedWords(m.cues[0]) == setOf(0)) { "${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        check(!m.maskedSentence(m.cues[0], true).contains("aa") && m.maskedSentence(m.cues[0], true).contains("bb"))
        check(m.bleeps.firstKey() <= 800L && m.bleeps.lastEntry().value >= 1400L) { "${m.bleeps}" }
    }

    @Test
    fun unbleepingKeepsOnlyTheWordsCountedAsBleeped() {
        // Word 1's span is only partly under word 0's bleep (not counted as bleeped), so un-bleeping word 0 leaves no bleep behind for it.
        val m = model()
        val words = listOf(TimedWord(1000, 1400, 1000, 1400, 1000, 1400, 900, 1500, true), TimedWord(1450, 1900, 1450, 1900, 1450, 1900, 1200, 2000, true))
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(com.elad.faceblur.edit.Cue(1, 500, 4000, "aa bb", "", src = "he", words = words)), emptyList(), 1, 2, emptyList(), emptyList()))
        check(m.toggleBleep(1, 0))
        check(m.bleepedWords(m.cues[0]) == setOf(0))
        check(!m.toggleBleep(1, 0))
        check(m.bleeps.isEmpty()) { "${m.bleeps}" }
    }
}
