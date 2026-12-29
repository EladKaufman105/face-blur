package com.elad.faceblur.subs

import com.elad.faceblur.edit.Subtitles
import com.elad.faceblur.edit.TimedWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The small speech models: which file runs for which language, their word grouping, times and bleeps. */
class FastSpeechTest {
    private val he = SpeechModel.HEBREW
    private val multi = SpeechModel.MULTILINGUAL

    private fun fast(m: SpeechModel, lang: String) = SpeechVariant.of(m, SpeechTier.FAST, lang)

    @Test
    fun theFastFileGoesByTheLanguage() {
        assertEquals(SpeechVariant.HE_FAST, fast(he, "auto"))
        assertEquals(SpeechVariant.HE_FAST, fast(multi, "he"))
        assertEquals(SpeechVariant.AR_FAST, fast(multi, "ar"))
        assertEquals(SpeechVariant.FA_FAST, fast(multi, "fa"))
        for (other in listOf("auto", "en", "", "fr")) assertEquals(other, SpeechVariant.ANY_FAST, fast(multi, other))
    }

    @Test
    fun theOtherTiersAreAsBefore() {
        for (lang in listOf("auto", "he", "ar", "fa", "en")) {
            assertEquals(SpeechVariant.ANY_STANDARD, SpeechVariant.of(multi, SpeechTier.STANDARD, lang))
            assertEquals(SpeechVariant.ANY_ACCURATE, SpeechVariant.of(multi, SpeechTier.ACCURATE, lang))
            assertEquals(SpeechVariant.HE_STANDARD, SpeechVariant.of(he, SpeechTier.STANDARD, lang))
        }
    }

    @Test
    fun fastIsOnlyEverTheUsersPick() {
        val gb = 1L shl 30
        val all = SpeechVariant.entries.toList()
        for (m in SpeechModel.entries) for (lang in listOf("auto", "ar", "fa")) {
            val offered = all.filter { it.serves(m, lang) }
            assertTrue(TierDefault.pick(m, null, 12 * gb, true, offered, lang) { true }.variant.tier != SpeechTier.FAST)
            assertTrue(TierDefault.forBatch(m, 12 * gb, true) { it.tier == SpeechTier.FAST }.tier == SpeechTier.STANDARD)
            assertEquals(fast(m, lang), TierDefault.pick(m, SpeechTier.FAST, 12 * gb, true, offered, lang) { true }.variant)
        }
        // A small model alone does not make its family ready for templates and batches.
        assertFalse(TierDefault.anyReady(he) { it == SpeechVariant.HE_FAST })
        assertEquals(null, TierDefault.followLive(multi) { it == SpeechVariant.AR_FAST })
    }

    @Test
    fun eachEngineByItsFile() {
        assertEquals(EngineKind.ZIPFORMER, SpeechEngine.kindOf(java.io.File("/x/he-zipformer-encoder.int8.onnx")))
        assertEquals(EngineKind.TINYASR, SpeechEngine.kindOf(java.io.File("/x/tinyasr-ar.tzf")))
        assertEquals(EngineKind.TINYASR, SpeechEngine.kindOf(java.io.File("/x/tinyasr-fa.tzf")))
        assertEquals(EngineKind.WHISPER, SpeechEngine.kindOf(java.io.File("/x/ggml-small-q5_1.bin")))
        assertEquals(EngineKind.WHISPER, SpeechEngine.kindOf(java.io.File("/x/ggml-tiny.bin")))
        // Each has its own file name, so a journal of one engine or model never resumes under another.
        assertEquals(SpeechVariant.entries.size, SpeechVariant.entries.map { it.fileName }.toSet().size)
    }

    @Test
    fun piecesMakeWords() {
        val w = LooseTimes.groupTokens(arrayOf("▁של", "ום", " עולם", ".", "▁", "טוב"), floatArrayOf(0.5f, 0.6f, 1.2f, 1.5f, 2.0f, 2.04f))
        assertEquals(listOf("שלום", "עולם.", "טוב"), w.map { it.text })
        assertEquals(listOf(500L, 1200L, 2040L), w.map { it.startMs })
    }

    @Test
    fun aFirstPieceWithoutTheMarkStartsAWord() {
        assertEquals(listOf("אב"), LooseTimes.groupTokens(arrayOf("א", "ב"), floatArrayOf(0f, 0.1f)).map { it.text })
    }

    @Test
    fun tinyasrPiecesAreRead() {
        val out = ArrayList<RawWord>()
        TinyAsrEngine.parse("""[{"text":"سلام","start":1.00,"end":1.02},{"text":"ها","start":1.20,"end":1.30,"join":true},{"text":"دنیا","start":2.5,"end":2.5}]""", out)
        assertEquals(listOf("سلامها", "دنیا"), out.map { it.text })
        assertEquals(listOf(1000L, 2500L), out.map { it.startMs })
    }

    @Test
    fun startsAreCorrectedByTheEnginesConstant() {
        val w = listOf(RawWord(100, 100, "א"), RawWord(1000, 1000, "ב"))
        assertEquals(listOf(0L, 800L), LooseTimes.correct(w, EngineKind.ZIPFORMER).map { it.startMs })
        assertEquals(listOf(280L, 1180L), LooseTimes.correct(w, EngineKind.TINYASR).map { it.startMs })
    }

    /** 20 ms frames: sound where [loud] says (ms), quiet elsewhere. */
    private fun envelope(totalMs: Long, vararg loud: LongRange) = FloatArray((totalMs / 20).toInt()) { i ->
        if (loud.any { i * 20L in it }) -20f else -70f
    }

    @Test
    fun endsComeFromTheNextWordAndTheSound() {
        val env = envelope(6000, 1000L until 2500L, 4000L until 4600L)
        val w = LooseTimes.withEnds(listOf(RawWord(1000, 1000, "א"), RawWord(1500, 1500, "ב"), RawWord(4000, 4000, "ג")), env, 6000)
        assertEquals("up to the next word", 1500L, w[0].endMs)
        assertEquals("up to where the sound goes quiet", 2500L, w[1].endMs)
        assertEquals("the last one by the sound", 4600L, w[2].endMs)
        val none = LooseTimes.withEnds(listOf(RawWord(1000, 1000, "א"), RawWord(1500, 1500, "ב")), null, 60_000)
        assertEquals(1500L, none[0].endMs)
        assertEquals(3000L, none[1].endMs)
    }

    @Test
    fun aBleepAlwaysReachesFromBeforeTheWordPastTheNextOne() {
        val r = Random(7)
        repeat(3000) {
            var at = r.nextLong(0, 2000)
            val starts = List(r.nextInt(1, 30)) { at.also { at += if (r.nextInt(5) == 0) r.nextLong(0, 90) else r.nextLong(20, 4000) } }
            val duration = starts.last() + r.nextLong(0, 5000)
            val env = if (r.nextBoolean()) null else FloatArray((duration / 20).toInt() + 1) { if (r.nextInt(3) == 0) -70f else -20f }
            val spans = LooseTimes.bleepSpans(starts, env, duration)
            for (i in starts.indices) {
                val (from, to) = spans[i]
                assertTrue(from <= maxOf(0L, starts[i] - LooseTimes.BLEEP_BEFORE_MS))
                assertTrue(to >= starts[i] + LooseTimes.BLEEP_MIN_MS)
                starts.getOrNull(i + 1)?.let { next -> assertTrue("word $i of $starts", to >= next) }
            }
        }
    }

    /** What [SubtitleEngine] makes of a small model's word: never less than today's rule, and kept by every copy of the word. */
    @Test
    fun aLooseWordsBleepIsNeverLessThanTodaysRule() {
        val plain = TimedWord(1000, 1040, 900, 1300, 950, 1500)
        val today = Subtitles.bleepSpanMsOf(plain)
        val loose = plain.asLoose(1200, 1250)
        val span = Subtitles.bleepSpanMsOf(loose)
        assertTrue(span.first <= today.first && span.second >= today.second)
        assertTrue(loose.loose)
        assertFalse(plain.loose)
        val wide = Subtitles.bleepSpanMsOf(plain.asLoose(500, 2200))
        assertEquals(500L to 2200L, wide)
        // Cutting goes by the word's own times, not the bleep's.
        assertEquals(900L, loose.rawStartMs)
        assertEquals(1300L, loose.rawEndMs)
    }

    @get:org.junit.Rule
    val tmp = org.junit.rules.TemporaryFolder()

    private fun model() = com.elad.faceblur.edit.EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())

    @Test
    fun theMarkAndTheBleepSurviveSavingReopeningEditingAndUndo() {
        val words = listOf(
            TimedWord(1000, 1500).asLoose(700, 1750),
            TimedWord(1500, 1540).asLoose(1200, 3250),
            TimedWord(3000, 3600).asLoose(2700, 4100),
        )
        val m = model()
        m.setSentences(listOf(com.elad.faceblur.edit.NewCue(900, 3700, "אחת שתיים שלוש", "", "he", words)))
        assertTrue(m.toggleBleepWord(1))
        val bleeps = m.bleeps.toMap()
        assertTrue(bleeps.entries.any { it.key <= 1200 && it.value >= 3250 })

        fun reopened(from: com.elad.faceblur.edit.EditModel): com.elad.faceblur.edit.EditModel {
            val f = tmp.newFile()
            com.elad.faceblur.project.ProjectStore.writeEdits(f, from.exportState())
            return model().also { it.restore(com.elad.faceblur.project.ProjectStore.readEdits(f)) }
        }
        val again = reopened(m)
        assertEquals(bleeps, again.bleeps.toMap())
        fun checkWords(x: com.elad.faceblur.edit.EditModel) {
            assertEquals(3, x.words.size)
            assertTrue(x.words.all { it.t.loose })
            assertEquals(words.map { Subtitles.bleepSpanMsOf(it) }, x.words.map { Subtitles.bleepSpanMsOf(it.t) })
            assertTrue(x.cues.flatMap { it.words.orEmpty() }.all { it.loose })
        }
        checkWords(again)
        // The line's text edited and the edit undone: the words keep their mark and span.
        again.editCueTexts(again.cues[0].id, "אחת שתיים שלוש ארבע", "")
        assertEquals(bleeps, again.bleeps.toMap())
        assertTrue(again.words.all { it.t.loose })
        assertTrue(again.undo())
        checkWords(again)
        // Off and on again covers the same.
        assertFalse(again.toggleBleepWord(1))
        assertTrue(again.toggleBleepWord(1))
        assertEquals(bleeps, again.bleeps.toMap())
        checkWords(reopened(again))
    }

    /** A wide bleep reaches into its neighbours: they must not look bleeped while part of them is heard. */
    @Test
    fun aNeighboursWideBleepDoesNotMakeALooseWordLookBleeped() {
        val starts = listOf(1000L, 1400L, 1700L, 2100L)
        val spans = LooseTimes.bleepSpans(starts, null, 2600)
        val words = starts.mapIndexed { i, s -> TimedWord(s, starts.getOrElse(i + 1) { 2600L }).asLoose(spans[i].first, spans[i].second) }
        val m = model()
        m.setSentences(listOf(com.elad.faceblur.edit.NewCue(900, 2700, "אחת שתיים שלוש ארבע", "", "he", words)))
        fun bleeped() = m.words.indices.filter { Subtitles.judgeCoversWord(m.bleeps, m.words[it].t) }
        assertTrue(m.toggleBleepWord(0))
        // Word 1 (1400-1700) is under it up to 1650, most of its time, and is still heard.
        assertTrue(m.bleeps.any { it.key <= 700 && it.value == 1650L })
        assertEquals(listOf(0), bleeped())
        // A tap on it bleeps it whole, and taking the first off leaves it whole.
        assertTrue(m.toggleBleepWord(1))
        assertEquals(listOf(0, 1), bleeped())
        assertFalse(m.toggleBleepWord(0))
        assertEquals(listOf(1), bleeped())
        assertTrue(Subtitles.bleepSpanMsOf(m.words[1].t).let { (a, b) -> m.bleeps.any { it.key <= a && it.value >= b } })
    }

    /** Made again with a small model: a word bleeped before stays bleeped, and out of the text, over music and whatever its new times. */
    @Test
    fun aWordBleepedBeforeStaysBleepedWhenMadeAgainFast() {
        // Said at 1000-1400, the next word at 2100, no quiet between them (music): the small model's word seems to last until then.
        for (off in listOf(-250L, -100L, 0L, 50L, 100L, 250L)) {
            val m = model()
            val text = "אחת שתיים שלוש"
            m.setSentences(listOf(com.elad.faceblur.edit.NewCue(100, 2700, text, "", "he", listOf(TimedWord(200, 500), TimedWord(1000, 1400).withDtw(900, 1510, true), TimedWord(2100, 2500)))))
            assertTrue(m.toggleBleepWord(1))
            val starts = listOf(200L, 1000L + off, 2100L)
            val spans = LooseTimes.bleepSpans(starts, null, 2700)
            val again = starts.mapIndexed { i, s -> TimedWord(s, starts.getOrElse(i + 1) { 2700L }).asLoose(spans[i].first, spans[i].second) }
            m.setSentences(listOf(com.elad.faceblur.edit.NewCue(100, 2700, text, "", "he", again)))
            assertTrue("off by $off", Subtitles.judgeCoversWord(m.bleeps, m.words[1].t))
            assertTrue("still bleeped where it was", m.bleeps.any { it.key <= 900 && it.value >= 1510 })
        }
        // A very short word of a project with no DTW times: a bleep of 80 ms.
        for (off in listOf(-250L, 0L, 100L)) {
            val m = model()
            val text = "אחת לא שלוש"
            m.setSentences(listOf(com.elad.faceblur.edit.NewCue(100, 2700, text, "", "he", listOf(TimedWord(200, 500), TimedWord(1000, 1080), TimedWord(2100, 2500)))))
            assertTrue(m.toggleBleepWord(1))
            val starts = listOf(200L, 1000L + off, 2100L)
            val spans = LooseTimes.bleepSpans(starts, null, 2700)
            val again = starts.mapIndexed { i, s -> TimedWord(s, starts.getOrElse(i + 1) { 2700L }).asLoose(spans[i].first, spans[i].second) }
            m.setSentences(listOf(com.elad.faceblur.edit.NewCue(100, 2700, text, "", "he", again)))
            assertTrue("a short bleep, off by $off", Subtitles.judgeCoversWord(m.bleeps, m.words[1].t))
        }
    }
}
