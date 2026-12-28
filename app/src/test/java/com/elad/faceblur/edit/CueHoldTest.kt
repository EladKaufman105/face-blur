package com.elad.faceblur.edit

import com.elad.faceblur.subs.SubtitleEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TreeMap

/**
 * Subtitles appear a little before the speech starts and leave a little before it ends ([CueHold]), and never touch a bleep: the cue's start
 * and end are display only, the words keep the times they were given, and a bleep is made from those. The web app runs the same vectors
 * (shared/vectors/subs/cues.json, tests/cuehold.cjs).
 */
class CueHoldTest {
    private fun w(a: Long, b: Long, t: String) = Triple(a, b, t)

    /** The 20 ms dB envelope of a sound that speaks in [speech] (ms ranges) and is quiet elsewhere. */
    private fun env(totalMs: Long, vararg speech: LongRange): FloatArray =
        FloatArray((totalMs / 20).toInt()) { i -> if (speech.any { (i * 20L) in it }) -20f else -60f }

    private fun thrOf(db: FloatArray) = SilenceFinder.quietBelow(db)

    /** What sentences() made before the hold: a cue ends at its last word's end (at least 0.8 s), never over the next one. */
    private fun legacyEnd(start: Long, lastEnd: Long, next: Long?) = maxOf(minOf(maxOf(lastEnd, start + 800), next ?: Long.MAX_VALUE), start + 200)

    // ---- leaving and appearing

    @Test
    fun aCloseNextCueIsWaitedFor() {
        // The next cue appears 0.25 s or less after this one would leave: no blink.
        assertEquals(3100L, CueHold.leaves(2000, 3000, 3100))
        assertEquals(3210L, CueHold.leaves(2000, 3000, 3210))
    }

    @Test
    fun aFarNextCueIsNotWaitedFor() {
        // A longer pause: the screen goes blank just before the speech ends.
        assertEquals(2960L, CueHold.leaves(2000, 3000, 3211))
        assertEquals(2960L, CueHold.leaves(2000, 3000, 9000))
        assertEquals(2960L, CueHold.leaves(2000, 3000, null))
    }

    @Test
    fun aShortCueStaysAtLeastItsMinimum() {
        assertEquals(2800L, CueHold.leaves(2000, 2100, null))
        // But never past the next cue.
        assertEquals(2500L, CueHold.leaves(2000, 2100, 2500))
    }

    @Test
    fun overlappingWordsEndBeforeTheNextStarts() {
        assertEquals(3000L, CueHold.leaves(2000, 3200, 3000))
        // The cap is last: whatever the floor, never past the next cue.
        assertEquals(2100L, CueHold.leaves(2000, 2050, 2100))
        assertEquals(2010L, CueHold.leaves(2000, 2050, 2010))
    }

    @Test
    fun aCueAppearsJustBeforeItsSpeechAndAfterTheOneBefore() {
        assertEquals(900L, CueHold.appears(1000))
        assertEquals(0L, CueHold.appears(40))
        // The one before appeared at 950 and its word started 300 ms earlier: at least 100 ms apart.
        assertEquals(1050L, CueHold.appears(1000, 950, 300))
        // Words 30 ms apart: the least there is, 40 ms.
        assertEquals(990L, CueHold.appears(1000, 950, 30))
        // Never at the same moment, even for words given the same start: no subtitle of no length.
        assertEquals(990L, CueHold.appears(1000, 950, 0))
    }

    // ---- where the speech starts

    @Test
    fun aWordThatStartsLateIsFoundFromTheSound() {
        // Speech 3.5 s to 4.5 s, silence before (from 2.9 s): the recognizer's first word starts 0.5 s late.
        val db = env(8000, 0L..2900L, 3500L..4500L)
        assertEquals(3500L, CueHold.speechOnset(db, thrOf(db), 4000, 4500, 2900))
    }

    @Test
    fun aWordGivenInSilenceStartsWithItsSpeech() {
        val db = env(8000, 500L..1500L, 3000L..4500L)
        // 0.9 s early: forward to the speech.
        assertEquals(3000L, CueHold.speechOnset(db, thrOf(db), 2100, 3900, 1500))
        // Never past the word's end: then the word's own time, a little early.
        assertEquals(2050L, CueHold.speechOnset(db, thrOf(db), 2100, 2500, 1500))
    }

    @Test
    fun aWordIsNotPulledToTheBoundWithoutAPause() {
        // The sound is loud all the way back: it can't tell, so the word's own time (a little early), not 600 ms before it.
        val db = env(8000, 0L..8000L)
        assertEquals(3950L, CueHold.speechOnset(db, thrOf(db), 4000, 4500, 0))
        // With no sound at all too.
        assertEquals(3950L, CueHold.speechOnset(null, 0f, 4000, 4500, 0))
    }

    @Test
    fun aStopConsonantIsNotAPause() {
        // Two quiet steps at 3.80-3.84: the speech goes on through them, back to 3.5 s. Three are a pause.
        val dip = env(8000, 3500L..3799L, 3840L..4500L)
        assertEquals(3500L, CueHold.speechOnset(dip, -40f, 4000, 4500, 0))
        val pause = env(8000, 3500L..3779L, 3840L..4500L)
        assertEquals(3840L, CueHold.speechOnset(pause, -40f, 4000, 4500, 0))
    }

    // ---- where it ends

    @Test
    fun theEndOfTheSpeechIsTakenFromTheSound() {
        // The speech goes on to 1.7 s (a single quiet step at 1.4 s is a dip).
        val db = env(8000, 0L..1399L, 1420L..1699L, 3000L..6000L)
        val thr = thrOf(db)
        assertEquals(1700L, CueHold.speechEnd(db, thr, 600, 1000, null))
        // The recognizer ends late, in the pause: back to the speech.
        assertEquals(1700L, CueHold.speechEnd(db, thr, 600, 2200, 3000))
        // Speech all the way to the next cue's: one runs into the other.
        val on = env(8000, 0L..8000L)
        assertEquals(1340L, CueHold.speechEnd(on, thrOf(on), 600, 1000, 1300))
        // No pause within reach and nothing next: the word's end.
        assertEquals(5000L, CueHold.speechEnd(on, thrOf(on), 4000, 5000, null))
        // No sound: a little past the word's end.
        assertEquals(1100L, CueHold.speechEnd(null, 0f, 600, 1000, null))
    }

    @Test
    fun theOwnersExamples() {
        // Speech 0-2.9 s, 3.5-6 s, 19.9-21.7 s and from 22.3 s; the recognizer's times are off by up to half a second.
        val ws = listOf(
            w(0, 500, "a"), w(600, 1200, "b"), w(1300, 2900, "c"),
            w(4000, 4500, "d"), w(4600, 5200, "e"), w(5300, 6000, "f."),
            w(20000, 21000, "g"),
            w(22500, 23000, "h"),
        )
        val db = env(25000, 0L..2899L, 3500L..5999L, 19900L..21699L, 22300L..24999L)
        val s = SubtitleEngine.sentences(ws, db)
        assertEquals(4, s.size)
        // Each appears 0.1 s before its speech.
        assertEquals(listOf(3400L, 19800L, 22200L), s.drop(1).map { it.startMs })
        // And leaves just before it ends: the pause is blank (the first word's sound is loud back to 0, so it keeps its own time).
        assertEquals(2860L, s[0].endMs)
        assertEquals(5960L, s[1].endMs)
        assertEquals(21660L, s[2].endMs)
        for (i in 0 until s.size - 1) assertTrue(s[i].endMs <= s[i + 1].startMs)
    }

    private fun vectors(): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/subs/cues.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/subs/cues.json not found")
    }

    @Test
    fun theSharedVectorsGiveTheSameTimesAsTheWeb() {
        val cases = vectors().getJSONArray("cases")
        assertTrue(cases.length() >= 18)
        val bad = ArrayList<String>()
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val wa = c.getJSONArray("words")
            val ws = (0 until wa.length()).map { wa.getJSONArray(it).let { x -> w(x.getLong(0), x.getLong(1), x.getString(2)) } }
            val db = if (c.optBoolean("noEnvelope")) null else {
                val speech = c.getJSONArray("speech")
                env(c.getLong("totalMs"), *Array(speech.length()) { speech.getJSONArray(it).let { x -> x.getLong(0) until x.getLong(1) } })
            }
            val sentences = SubtitleEngine.sentences(ws, db, if (c.has("duration")) c.getLong("duration") else null)
            val perCue = c.optInt("maxWords")
            val got = sentences.flatMapIndexed { i, s ->
                if (perCue == 0) listOf(s.startMs to s.endMs) else {
                    val cue = Cue(1, s.startMs, s.endMs, s.text, "", 1, "he", s.words)
                    val soundEnd = if (c.has("duration")) c.getLong("duration") else null
                    Subtitles.split(cue, SplitRule(words = perCue), 1, null, db, null, sentences.getOrNull(i + 1)?.startMs, soundEnd) { 0 }.map { it.startMs to it.endMs }
                }
            }
            val ca = c.getJSONArray("cues")
            val want = (0 until ca.length()).map { ca.getJSONArray(it).let { x -> x.getLong(0) to x.getLong(1) } }
            if (got != want) bad += "${c.getString("name")}: got $got, want $want"
        }
        assertEquals(bad.joinToString("\n"), 0, bad.size)
    }

    @Test
    fun sentencesWithoutAnEnvelopeGoByTheWords() {
        val ws = listOf(w(100, 400, "a."), w(1000, 1400, "b."))
        val s = SubtitleEngine.sentences(ws)
        // 0.15 s before the word.
        assertEquals(listOf(0L, 850L), s.map { it.startMs })
        // 0.8 s on screen at least, then the next is close: it stays until it appears.
        assertEquals(850L, s[0].endMs)
        assertEquals(1650L, s[1].endMs)
    }

    @Test
    fun anEmptyEnvelopeIsAsNone() {
        val ws = listOf(w(0, 400, "a."), w(1000, 1400, "b."))
        assertEquals(SubtitleEngine.sentences(ws).map { it.startMs }, SubtitleEngine.sentences(ws, FloatArray(0)).map { it.startMs })
    }

    @Test
    fun overlappingWordsNeverOverlapTheCues() {
        val ws = listOf(w(0, 1500, "a."), w(1000, 2000, "b."), w(1900, 2600, "c."))
        val s = SubtitleEngine.sentences(ws, env(4000, 0L..4000L))
        assertEquals(listOf(0L, 850L, 1750L), s.map { it.startMs })
        for (i in 0 until s.size - 1) assertTrue(s[i].endMs <= s[i + 1].startMs)
    }

    @Test
    fun theWordsKeepTheirTimes() {
        val ws = listOf(w(0, 500, "a"), w(600, 1200, "b."), w(4000, 4500, "c"), w(4600, 5200, "d."))
        val db = env(8000, 0L..1200L, 3500L..5200L)
        val s = SubtitleEngine.sentences(ws, db)
        assertEquals(listOf(0L to 500L, 600L to 1200L), s[0].words.map { it.startMs to it.endMs })
        assertEquals(listOf(4000L to 4500L, 4600L to 5200L), s[1].words.map { it.startMs to it.endMs })
        // The cue starts earlier than its first word.
        assertEquals(3400L, s[1].startMs)
        assertTrue(s[1].startMs < s[1].words[0].startMs)
    }

    // ---- pieces of a sentence (words per subtitle)

    private fun cueOf(vararg t: Pair<Long, Long>, text: String): Cue =
        Cue(1, t.first().first, t.last().second + 700, text, "", 1, "he", t.map { TimedWord(it.first, it.second) })

    @Test
    fun piecesStayUntilTheNextStartsWhenTheyAreClose() {
        val c = cueOf(0L to 500L, 1100L to 1600L, 2000L to 2500L, 4000L to 4500L, text = "a b c d")
        val p = Subtitles.splitAt(c, intArrayOf(0, 1, 2, 3, 4), 1) { 0 }
        // No sound: each later piece appears 0.15 s before its word.
        assertEquals(listOf(950L, 1850L, 3850L), p.drop(1).map { it.startMs })
        // a: the next appears soon after 0.8 s. b: 0.8 s reaches the next. c: a long pause, so it leaves after its 0.8 s.
        assertEquals(listOf(950L, 1850L, 2650L), p.take(3).map { it.endMs })
        // The last piece keeps the cue's end.
        assertEquals(c.endMs, p.last().endMs)
        assertEquals(c.startMs, p.first().startMs)
        for (i in 0 until p.size - 1) assertTrue(p[i].endMs <= p[i + 1].startMs)
    }

    @Test
    fun piecesOfARegroupedSentenceFollowTheSoundWhenItIsThere() {
        val c = cueOf(0L to 500L, 1100L to 1600L, text = "a b")
        // The speech under the first piece goes on to 0.8 s and starts again at 1.0 s, 0.1 s before the second word is given.
        val db = env(4000, 0L..799L, 1000L..2000L)
        val p = Subtitles.splitAt(c, intArrayOf(0, 1, 2), 1, null, db) { 0 }
        assertEquals(900L, p[1].startMs)
        assertEquals(900L, p[0].endMs)
        assertEquals(0L, p[0].startMs)
        // Without the sound: from the words' times.
        val q = Subtitles.splitAt(c, intArrayOf(0, 1, 2), 1) { 0 }
        assertEquals(950L, q[1].startMs)
        assertEquals(950L, q[0].endMs)
        // A split by hand starts exactly at its word.
        val h = Subtitles.splitAt(c, intArrayOf(0, 1, 2), 1, byHand = true) { 0 }
        assertEquals(1100L, h[1].startMs)
        assertEquals(800L, h[0].endMs)
    }

    @Test
    fun oneWordPiecesOfShortWordsNeverOverlap() {
        // One word per subtitle, words of 100 ms one after the other: each piece ends before the next starts.
        val t = (0 until 6).map { it * 100L to it * 100L + 100L }.toTypedArray()
        val c = Cue(1, 0, 600, "a b c d e f", "", 1, "he", t.map { TimedWord(it.first, it.second) })
        val p = Subtitles.splitAt(c, intArrayOf(0, 1, 2, 3, 4, 5, 6), 1) { 0 }
        for (i in 0 until p.size - 1) assertTrue("${p[i].endMs} > ${p[i + 1].startMs}", p[i].endMs <= p[i + 1].startMs)
        for (x in p) assertTrue(x.endMs > x.startMs)
        // With the sound too.
        val q = Subtitles.splitAt(c, intArrayOf(0, 1, 2, 3, 4, 5, 6), 1, null, env(800, 0L..800L)) { 0 }
        for (i in 0 until q.size - 1) assertTrue(q[i].endMs <= q[i + 1].startMs)
    }

    @Test
    fun theLastCueNeverOutlastsTheSound() {
        val ws = listOf(w(0, 400, "a."), w(1000, 1900, "b."))
        // The sound ends at 1.5 s: the last cue (which would stay to 1.96 s) ends there.
        assertEquals(1500L, SubtitleEngine.sentences(ws, null, 1500).last().endMs)
        assertEquals(1960L, SubtitleEngine.sentences(ws, null, 9000).last().endMs)
    }

    @Test
    fun emptyPiecesGoIntoTheNextOneAndPiecesNeverStartEarlier() {
        val c = cueOf(0L to 500L, 600L to 900L, 1000L to 1500L, text = "a b c")
        // Bounds 0,1,1,3: the middle piece has no word.
        val p = Subtitles.splitAt(c, intArrayOf(0, 1, 1, 3), 1) { 0 }
        assertEquals(listOf("a", "b c"), p.map { it.he })
        // Words that overlap in time: the second starts before the first (800 -> 300): its piece starts no earlier than the one before.
        val o = Cue(1, 0, 2000, "a b c", "", 1, "he", listOf(TimedWord(800, 1200), TimedWord(300, 1300), TimedWord(1400, 1800)))
        val q = Subtitles.splitAt(o, intArrayOf(0, 1, 2, 3), 1) { 0 }
        for (i in 0 until q.size - 1) assertTrue(q[i].startMs <= q[i + 1].startMs)
        for (x in q) assertTrue(x.endMs >= x.startMs)
        // The last piece ends where the next subtitle starts, with no 100 ms floor over it; with none after it, it stays its 0.8 s,
        // though not past the end of the sound.
        val d = Cue(1, 0, 150, "a b", "", 1, "he", listOf(TimedWord(0, 100), TimedWord(100, 150)))
        assertEquals(150L, Subtitles.splitAt(d, intArrayOf(0, 1, 2), 1, nextStart = 150) { 0 }.last().endMs)
        val r = Subtitles.splitAt(d, intArrayOf(0, 1, 2), 1) { 0 }
        assertEquals(r.last().startMs + 800, r.last().endMs)
        assertEquals(500L, Subtitles.splitAt(d, intArrayOf(0, 1, 2), 1, soundEnd = 500) { 0 }.last().endMs)
    }

    @Test
    fun aCueEdgeCanBeMovedOnACueShorterThan100ms() {
        val m = model()
        m.setSentences(listOf(NewCue(0, 80, "", "hi", "en", null)))
        val id = m.cues[0].id
        // No exception (the range was 0..-20), and the start stays at 0.
        m.setCueEdge(id, true, 50)
        assertEquals(0L, m.cue(id)!!.startMs)
        m.setCueEdge(id, false, 10)
        assertEquals(100L, m.cue(id)!!.endMs)
    }

    @Test
    fun theSplitRegroupingWithTheSoundIsTheSameFromAThresholdGivenOrNot() {
        val ws = listOf(TimedWord(0, 400), TimedWord(500, 900), TimedWord(2500, 2900), TimedWord(3000, 3400))
        val db = env(5000, 0L..1000L, 2400L..3500L)
        val thr = SilenceFinder.quietBelow(db)
        fun cuesOf(giveThr: Boolean): List<Pair<Long, Long>> {
            val m = model()
            m.setSentences(listOf(NewCue(0, 3900, "a b c d", "", "he", ws)))
            // The sync path: no sound, the words' times.
            if (!giveThr) m.regroup(SplitRule(words = 1)) else m.regroup(SplitRule(words = 1), true, db, thr)
            return m.cues.map { it.startMs to it.endMs }
        }
        val plain = cuesOf(false)
        assertEquals(4, plain.size)
        for (i in 0 until plain.size - 1) assertTrue(plain[i].second <= plain[i + 1].first)
        val withSound = cuesOf(true)
        assertEquals(4, withSound.size)
        for (i in 0 until withSound.size - 1) assertTrue(withSound[i].second <= withSound[i + 1].first)
        // The same as when regroup works the threshold out itself.
        val m = model()
        m.setSentences(listOf(NewCue(0, 3900, "a b c d", "", "he", ws)))
        m.regroup(SplitRule(words = 1), true, db)
        assertEquals(withSound, m.cues.map { it.startMs to it.endMs })
    }

    @Test
    fun aSecondRegroupingCancelsTheFirst() {
        kotlinx.coroutines.runBlocking {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            val job = LatestJob(scope)
            val firstStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val firstCancelled = kotlinx.coroutines.CompletableDeferred<Boolean>()
            val release = kotlinx.coroutines.CompletableDeferred<Unit>()
            val done = java.util.Collections.synchronizedList(ArrayList<String>())
            job.launch {
                try { firstStarted.complete(Unit); release.await(); done += "first" } catch (e: kotlinx.coroutines.CancellationException) { firstCancelled.complete(true); throw e }
            }
            firstStarted.await()
            assertTrue(job.active)
            val secondDone = kotlinx.coroutines.CompletableDeferred<Unit>()
            job.launch { done += "second"; secondDone.complete(Unit) }
            assertTrue(firstCancelled.await())
            secondDone.await()
            release.complete(Unit)
            assertEquals(listOf("second"), done.toList())
            // cancel() stops a running one and it is no longer busy.
            val third = kotlinx.coroutines.CompletableDeferred<Unit>()
            job.launch { third.await() }
            assertTrue(job.active)
            job.cancel()
            assertFalse(job.active)
            scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        }
    }

    // ---- hand-made and hand-edited cues keep their times

    @Test
    fun aCueNotSplitKeepsItsExactTimes() {
        val c = Cue(7, 1234, 2345, "שלום עולם", "", 7, "he", listOf(TimedWord(1300, 1700), TimedWord(1800, 2100)))
        val p = Subtitles.splitAt(c, intArrayOf(0, 2), 7) { 8 }
        assertEquals(1, p.size)
        assertEquals(1234L, p[0].startMs)
        assertEquals(2345L, p[0].endMs)
    }

    private fun model(): EditModel {
        val n = 10
        return EditModel(LongArray(n) { it * 333_333L }, IntArray(0), FloatArray(n * 2), 16f / 9f, emptyMap(), 30f, emptyList())
    }

    @Test
    fun editedAndImportedCuesKeepTheirExactTimes() {
        val m = model()
        m.importCues(listOf(NewCue(1000, 1700, "", "one", "en", null), NewCue(1800, 2400, "", "two", "en", null)))
        assertEquals(listOf(1000L to 1700L, 1800L to 2400L), m.cues.map { it.startMs to it.endMs })
        m.setCues(listOf(Triple(500L, 900L, "x" to ""), Triple(3000L, 3100L, "y" to "")))
        assertEquals(listOf(500L to 900L, 3000L to 3100L), m.cues.map { it.startMs to it.endMs })
        // A cue's edge moved by hand stays where it was put (the hold is made with the cues, not when they are shown).
        m.setSentences(listOf(NewCue(0, 3000, "שלום עולם", "", "he", listOf(TimedWord(0, 500), TimedWord(600, 1200)))))
        val id = m.cues[0].id
        m.setCueEdge(id, false, 1300)
        assertEquals(1300L, m.cue(id)!!.endMs)
        assertEquals(0L, m.cue(id)!!.startMs)
    }

    // ---- words per subtitle: none of no length, none out of order, none over the next

    @Test
    fun noPieceOrSentenceHasNoLengthOrRunsIntoTheNext() {
        val random = java.util.Random(5)
        fun rnd() = random.nextDouble()
        repeat(4000) { r ->
            var t = if (rnd() < 0.3) 0L else (rnd() * 1000).toLong()
            val ws = (0 until 1 + random.nextInt(12)).map { i ->
                if (i > 0) t += if (rnd() < 0.5) 0L else if (rnd() < 0.7) (rnd() * 200).toLong() else 300 + (rnd() * 1500).toLong()
                val len = if (rnd() < 0.1) 0L else if (rnd() < 0.3) 20 + (rnd() * 100).toLong() else 150 + (rnd() * 500).toLong()
                w(t, t + len, "w$i" + if (rnd() < 0.25) "." else "").also { t += len }
            }
            val total = (t * if (rnd() < 0.2) 0.6 else 1.0).toLong() + 1000
            val db = if (rnd() < 0.3) null else env(total, *ws.filter { rnd() < 0.9 }.map { (it.first - 100 + (rnd() * 200).toLong()) until (it.second - 100 + (rnd() * 200).toLong()) }.toTypedArray())
            val m = model()
            m.setSentences(SubtitleEngine.sentences(ws, db).map { NewCue(it.startMs, it.endMs, "", it.text, "en", it.words) })
            fun check(what: String) {
                val c = m.cues
                for (i in c.indices) assertTrue("$what, run $r, words $ws: ${c.map { it.startMs to it.endMs }}", c[i].endMs > c[i].startMs && (i == 0 || c[i].startMs >= c[i - 1].endMs))
            }
            check("sentences")
            for (rule in listOf(SplitRule(words = 1), SplitRule(words = 1 + random.nextInt(3)), SplitRule(chars = 8), SplitRule(), SplitRule(words = 2))) {
                m.regroup(rule, true, db)
                check("regroup $rule")
            }
        }
    }

    @Test
    fun theLastWordSplitOffByHandIsShown() {
        // No pause before the next sentence: the first subtitle leaves before its last word starts.
        val ws = listOf(w(500, 800, "We"), w(800, 1200, "want"), w(1200, 1350, "to"), w(1350, 1460, "go."), w(1460, 1800, "Then"), w(1800, 2300, "stop."))
        for (db in listOf(null, env(4000, 500L..2299L))) {
            val m = model()
            m.setSentences(SubtitleEngine.sentences(ws, db).map { NewCue(it.startMs, it.endMs, "", it.text, "en", it.words) })
            val end = m.cues[0].endMs
            assertTrue(end <= 1350)
            assertTrue(m.splitCueAtWord(m.cues[0].id, 3) >= 0)
            assertEquals(listOf("We want to", "go.", "Then stop."), m.cues.map { it.en })
            assertEquals(listOf(end - 200, end), listOf(m.cues[1].startMs, m.cues[1].endMs))
            assertEquals(end - 200, m.cues[0].endMs)
        }
    }

    @Test
    fun aSplitByHandNeverMakesASubtitleOfNoLengthOrOverTheNext() {
        val random = java.util.Random(6)
        fun rnd() = random.nextDouble()
        repeat(3000) { r ->
            var t = (rnd() * 1000).toLong()
            val ws = (0 until 4 + random.nextInt(9)).map { i ->
                if (i > 0 && rnd() < 0.3) t += (rnd() * 900).toLong()
                val len = 60 + (rnd() * 500).toLong()
                w(t, t + len, "w$i" + if (rnd() < 0.25) "." else "").also { t += len }
            }
            val db = if (rnd() < 0.3) null else env(t + 1000, *ws.map { (it.first - 100 + (rnd() * 200).toLong()) until (it.second - 100 + (rnd() * 200).toLong()) }.toTypedArray())
            val m = model()
            m.setSentences(SubtitleEngine.sentences(ws, db).map { NewCue(it.startMs, it.endMs, "", it.text, "en", it.words) })
            m.regroup(SplitRule(words = random.nextInt(5)), true, db)
            val whole = m.cues.filter { it.words!!.size > 1 }.let { if (it.isEmpty()) return@repeat else it[random.nextInt(it.size)] }
            val k = 1 + random.nextInt(whole.words!!.size - 1)
            assertTrue(m.splitCueAtWord(whole.id, k) >= 0)
            val c = m.cues
            for (i in c.indices) assertTrue("run $r, split at $k, words $ws: ${c.map { it.startMs to it.endMs }}", c[i].endMs > c[i].startMs && (i == 0 || c[i].startMs >= c[i - 1].endMs))
        }
    }

    // ---- effects that show words one by one

    @Test
    fun theSharedRevealVectorsGiveTheSameTimesAsTheWeb() {
        val cases = vectors().getJSONArray("reveal")
        assertTrue(cases.length() >= 8)
        for (n in 0 until cases.length()) {
            val c = cases.getJSONObject(n)
            val wa = c.getJSONArray("words")
            val times = (0 until wa.length()).map { wa.getJSONArray(it).let { x -> x.getLong(0) to x.getLong(1) } }
            val cue = c.getJSONArray("cue")
            val got = CueHold.revealStarts(LongArray(times.size) { times[it].first * 1000 }, times.maxOf { it.second } * 1000, cue.getLong(0) * 1000, cue.getLong(1) * 1000)
            val want = c.getJSONArray("out")
            assertEquals(c.getString("name"), (0 until want.length()).map { want.getLong(it) }, got.map { Math.round(it / 1000.0) })
        }
    }

    @Test
    fun everyWordShowsInsideItsSubtitleAndKeepsItsTime() {
        val ws = (0 until 9).map { w(1000 + it * 250L, if (it == 8) 3080L else 1250 + it * 250L, "w$it" + if (it == 8) "." else "") }
        val db = env(5000, 1000L..3079L)
        val s = SubtitleEngine.sentences(ws, db, 5000)
        for (perCue in listOf(0, 1, 3)) {
            val cues = s.flatMap { x ->
                val cue = Cue(1, x.startMs, x.endMs, "", x.text, 1, "en", x.words)
                if (perCue == 0) listOf(cue) else Subtitles.split(cue, SplitRule(words = perCue), 1, null, db, null, null, 5000) { 0 }
            }
            for (c in cues) {
                val shown = c.blockTimes(SubLang.ORIGINAL, false).single()!!
                // The first word shows with the subtitle, each after the one before, all inside it: never a blank, every word drawn.
                assertEquals(c.startMs * 1000, shown.first())
                for (i in 1 until shown.size) assertTrue(shown[i] > shown[i - 1])
                assertTrue(shown.last() < c.endMs * 1000)
                // The words keep the times they were given.
                assertEquals(c.words!!.map { it.startMs }, c.words!!.map { ws.first { w -> w.second == it.endMs }.first })
            }
        }
    }

    // ---- privacy: bleeps are made from the words' times, never the cue's

    /** A recognized sentence list as the engine makes it: the cue times differ between [hold] on and off, the words' do not. */
    private fun cues(hold: Boolean): List<NewCue> {
        val raw = listOf(
            w(0, 500, "שלום"), w(600, 1200, "דני"), w(1300, 2900, "אמר"),
            w(4000, 4500, "לשרון"), w(4600, 5200, "ולרון"), w(5300, 6000, "בבית."),
            w(20000, 21000, "תודה"), w(22500, 23000, "רבה"),
        )
        val db = env(25000, 0L..2900L, 3500L..6000L, 19900L..21700L, 22300L..25000L)
        var k = 0
        return SubtitleEngine.sentences(raw, if (hold) db else null).map { s ->
            // Each word gets a DTW stretch that reaches beyond its recognizer time on both sides, so the bleep span is the DTW one.
            val ws = s.words.map { x -> x.withDtw(maxOf(0L, x.startMs - 70), x.endMs + 90, true) }
            val text = raw.subList(k, k + ws.size).joinToString(" ") { it.third }
            k += ws.size
            if (hold) NewCue(s.startMs, s.endMs, text, "", "he", ws)
            else NewCue(s.words.first().startMs, legacyEnd(s.words.first().startMs, s.words.last().endMs, null), text, "", "he", ws)
        }
    }

    private fun bleepsAfter(hold: Boolean): Pair<TreeMap<Long, Long>, List<Pair<Long, Long>>> {
        val m = model()
        m.setSentences(cues(hold))
        for (c in m.cues) for (i in Subtitles.words(c.srcText).indices) if (i % 2 == 0) m.toggleBleep(c.id, i)
        val spans = m.cues.flatMap { c -> c.words!!.map { Subtitles.bleepSpanMsOf(it) } }
        return TreeMap(m.bleeps) to spans
    }

    @Test
    fun bleepSpansAreIdenticalWithAndWithoutTheHold() {
        val (a, sa) = bleepsAfter(false)
        val (b, sb) = bleepsAfter(true)
        assertFalse(a.isEmpty())
        assertEquals(a, b)
        assertEquals(sa, sb)
        // The cues did change (the rule is on), so the test compares something.
        val on = model().also { it.setSentences(cues(true)) }.cues.map { it.startMs to it.endMs }
        val off = model().also { it.setSentences(cues(false)) }.cues.map { it.startMs to it.endMs }
        assertTrue(on != off)
    }

    @Test
    fun theHoldNeverChangesAWord() {
        val ws = listOf(w(0, 500, "a"), w(600, 1200, "b."), w(4000, 4500, "c"), w(4600, 5200, "d."))
        val db = env(8000, 0L..1200L, 3500L..5200L)
        val withHold = SubtitleEngine.sentences(ws, db).flatMap { it.words }
        val none = SubtitleEngine.sentences(ws).flatMap { it.words }
        assertEquals(none.map { listOf(it.startMs, it.endMs, it.rawStartMs, it.rawEndMs, it.fwdStartMs, it.fwdEndMs) }, withHold.map { listOf(it.startMs, it.endMs, it.rawStartMs, it.rawEndMs, it.fwdStartMs, it.fwdEndMs) })
        assertEquals(ws.map { it.first to it.second }, withHold.map { it.startMs to it.endMs })
    }
}
