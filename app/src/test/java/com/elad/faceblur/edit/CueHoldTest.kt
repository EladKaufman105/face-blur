package com.elad.faceblur.edit

import com.elad.faceblur.subs.SubtitleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TreeMap

/**
 * Subtitles stay on screen through the speech's short pauses ([CueHold]) and never touch a bleep: the cue's start and end are display only,
 * the words keep the times they were given, and a bleep is made from those (the numbers below are the owner's clip: a 71 s Hebrew voiceover
 * whose subtitles left the screen blank for 1.0 to 1.5 s where the speech paused for 0.3 to 0.5 s).
 */
class CueHoldTest {
    private fun w(a: Long, b: Long, t: String) = Triple(a, b, t)

    /** The 20 ms dB envelope of a sound that speaks in [speech] (ms ranges) and is quiet elsewhere. */
    private fun env(totalMs: Long, vararg speech: LongRange): FloatArray =
        FloatArray((totalMs / 20).toInt()) { i -> if (speech.any { (i * 20L) in it }) -20f else -60f }

    /** What sentences() made before: a cue ends at its last word's end (at least 0.8 s), never over the next one. */
    private fun legacyEnds(ws: List<Triple<Long, Long, String>>, groups: List<IntRange>) = groups.mapIndexed { i, g ->
        val a = ws[g.first].first
        val next = groups.getOrNull(i + 1)?.let { ws[it.first].first } ?: Long.MAX_VALUE
        maxOf(minOf(maxOf(ws[g.last].second, a + 800), next), a + 200)
    }

    // ---- end

    @Test
    fun aCloseNextCueIsWaitedFor() {
        // The next cue starts 0.4 s after the last word: the screen is never blank in a pause that short.
        assertEquals(3400L, CueHold.end(2000, 3000, 3400))
        // 0.99 s: still closed.
        assertEquals(3990L, CueHold.end(2000, 3000, 3990))
    }

    @Test
    fun aFarNextCueIsNotWaitedFor() {
        // A gap of 1 s or more is a real pause: half a second past the last word.
        assertEquals(3500L, CueHold.end(2000, 3000, 4000))
        assertEquals(3500L, CueHold.end(2000, 3000, 9000))
    }

    @Test
    fun theLastCueStaysHalfASecondPastItsLastWord() {
        assertEquals(3500L, CueHold.end(2000, 3000, null))
    }

    @Test
    fun aShortCueStaysAtLeastEightHundredMsButNotOverTheNextOne() {
        // One short word (100 ms) at the end: 0.8 s on screen.
        assertEquals(2800L, CueHold.end(2000, 2100, null))
        // The next cue comes after 0.5 s: not past it.
        assertEquals(2500L, CueHold.end(2000, 2100, 2500))
    }

    @Test
    fun cueEndsNeverPassTheNextStartWhenTheWordsOverlap() {
        // The next word starts before this one ends (overlapping times): it ends where the next starts (at least 200 ms).
        assertEquals(3000L, CueHold.end(2000, 3200, 3000))
        // A next start under 200 ms after: the cap is last, the cue does not keep a 200 ms floor over the next one.
        assertEquals(2100L, CueHold.end(2000, 2050, 2100))
        assertEquals(2010L, CueHold.end(2000, 2050, 2010))
    }

    // ---- start

    @Test
    fun aCueStartsWhereTheSoundStartsWhenItsFirstWordIsLate() {
        // Owner's clip, example 2: speech to 2.9, silence 3.0-3.4, speech again from 3.5, the first word is given at 4.0.
        val db = env(6000, 0L..2900L, 3500L..6000L)
        val thr = SilenceFinder.quietBelow(db)
        assertEquals(3500L, CueHold.start(db, thr, 4000, 2900))
    }

    @Test
    fun aCueNeverStartsBeforeThePreviousWordEnded() {
        // The sound is loud all the way (no pause): the cue starts at most where the last word before ended.
        val db = env(6000, 0L..6000L)
        val thr = SilenceFinder.quietBelow(db) // a flat sound: nothing is quiet, whatever the level
        assertEquals(3700L, CueHold.start(db, thr, 4000, 3700))
    }

    @Test
    fun aCueStartsAtMostSixHundredMsEarly() {
        val db = env(8000, 0L..8000L)
        assertEquals(3400L, CueHold.start(db, -80f, 4000, 0))
    }

    @Test
    fun aCueWhoseWordStartsRightAfterQuietKeepsItsStart() {
        val db = env(6000, 0L..2900L, 4000L..6000L)
        val thr = SilenceFinder.quietBelow(db)
        assertEquals(4000L, CueHold.start(db, thr, 4000, 2900))
        // No envelope (it could not be read): the first word's start.
        assertEquals(4000L, CueHold.start(null, 0f, 4000, 2900))
    }

    @Test
    fun aTinyDipInTheSoundIsNotAPause() {
        val db = env(6000, 0L..2900L, 3500L..3700L, 3740L..6000L) // one quiet step at 3720
        val thr = SilenceFinder.quietBelow(db)
        assertEquals(3500L, CueHold.start(db, thr, 4000, 2900))
    }

    @Test
    fun theTailFollowsTheSpeechAfterTheLastWord() {
        val db = env(10000, 0L..1700L, 5000L..9000L)
        val thr = SilenceFinder.quietBelow(db)
        // The word ends at 1.0 s, the speech goes on to 1.7 s (the step after is 1720).
        assertEquals(1720L, CueHold.speechEnd(db, thr, 1000, null))
        // Not past the next cue's start.
        assertEquals(1300L, CueHold.speechEnd(db, thr, 1000, 1300))
        // Quiet where the word ends: nothing to follow.
        assertEquals(3000L, CueHold.speechEnd(db, thr, 3000, null))
        // At most TAIL_MAX_MS past the word, however long the speech goes on.
        assertEquals(6000L, CueHold.speechEnd(db, thr, 5000, null))
        // No envelope: the word's end.
        assertEquals(1000L, CueHold.speechEnd(null, 0f, 1000, null))
        // The cue ends half a second past the speech, or at the next cue when that is close.
        assertEquals(2220L, CueHold.end(0, 1000, null, db, thr))
        assertEquals(2000L, CueHold.end(0, 1000, 2000, db, thr))
    }

    // ---- sentences: the owner's two examples, gaps before and after

    @Test
    fun theOwnersExamplesHaveNoBlankGapAnyMore() {
        // Example 2: a cue ends at 2.9, silence 3.0-3.4, speech 3.5, the next cue's first word is given at 4.0.
        // Example 1: a cue's last word ends at 21.0 (speech goes on to 21.7), silence 21.8-22.2, speech from 22.3, the next first word at 22.5.
        val ws = listOf(
            w(0, 500, "a"), w(600, 1200, "b"), w(1300, 2900, "c"),
            w(4000, 4500, "d"), w(4600, 5200, "e"), w(5300, 6000, "f."),
            w(20000, 21000, "g"),
            w(22500, 23000, "h"),
        )
        val db = env(25000, 0L..2900L, 3500L..6000L, 19900L..21700L, 22300L..25000L)
        val groups = listOf(0..2, 3..5, 6..6, 7..7)
        val old = legacyEnds(ws, groups)
        // Words 5 -> 6 are 14 s apart: one pause makes a new sentence; the first three words end at 2.9 and "d" follows 1.1 s later (> 0.7 s).
        val s = SubtitleEngine.sentences(ws, db)
        assertEquals(4, s.size)
        // Example 2: the cue starts at 3.5 and the one before stays until then: no blank.
        assertEquals(3500L, s[1].startMs)
        assertEquals(3500L, s[0].endMs)
        assertEquals(2900L, old[0]) // before: ended at 2.9, the next started at 4.0: a 1.1 s blank.
        // Example 1: "g" ends at 21.0 but the speech goes on to 21.7, then silence, speech again from 22.3 (the next word is given at 22.5):
        // the cue stays at least until the speech under it has ended, and (the next cue being 0.6 s after that) until the next starts.
        assertEquals(22300L, s[3].startMs)
        assertTrue(s[2].endMs >= 21700L)
        assertEquals(22300L, s[2].endMs)
        assertEquals(21000L, old[2]) // before: gone at 21.0, 1.5 s blank.
        // No overlap, ever.
        for (i in 0 until s.size - 1) assertTrue(s[i].endMs <= s[i + 1].startMs)
        // Blank time between cues: before and after.
        // Only the gaps under 2 s (the longer ones are real silence between the speech).
        fun blank(starts: List<Long>, ends: List<Long>) = (0 until starts.size - 1).sumOf { (starts[it + 1] - ends[it]).takeIf { g -> g in 1..1999 } ?: 0L }
        val before = blank(groups.map { ws[it.first].first }, old)
        val after = blank(s.map { it.startMs }, s.map { it.endMs })
        println("blank between cues: before $before ms, after $after ms")
        assertTrue(after < before)
    }

    @Test
    fun sentencesWithoutAnEnvelopeStartAtTheirFirstWord() {
        val ws = listOf(w(0, 400, "a."), w(1000, 1400, "b."))
        val s = SubtitleEngine.sentences(ws)
        assertEquals(listOf(0L, 1000L), s.map { it.startMs })
        // 0.6 s after the last word: the next cue is close, so the first stays until it starts.
        assertEquals(1000L, s[0].endMs)
        // The last cue: 0.8 s on screen at least (0.4 s word + 0.5 s = 0.9 s).
        assertEquals(1900L, s[1].endMs)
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
        assertEquals(listOf(0L, 1000L, 1900L), s.map { it.startMs })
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
        assertEquals(3500L, s[1].startMs)
        assertTrue(s[1].startMs < s[1].words[0].startMs)
    }

    // ---- pieces of a sentence (words per subtitle)

    private fun cueOf(vararg t: Pair<Long, Long>, text: String): Cue =
        Cue(1, t.first().first, t.last().second + 700, text, "", 1, "he", t.map { TimedWord(it.first, it.second) })

    @Test
    fun piecesStayUntilTheNextStartsWhenTheyAreClose() {
        val c = cueOf(0L to 500L, 1100L to 1600L, 2000L to 2500L, 4000L to 4500L, text = "a b c d")
        val p = Subtitles.splitAt(c, intArrayOf(0, 1, 2, 3, 4), 1) { 0 }
        // a: next starts at 1100 (0.6 s after its end): until 1100. b: until 2000. c: next at 4000, 1.5 s after: 2500 + 500.
        assertEquals(listOf(1100L, 2000L, 3000L), p.take(3).map { it.endMs })
        // The last piece keeps the cue's end.
        assertEquals(c.endMs, p.last().endMs)
        assertEquals(c.startMs, p.first().startMs)
        for (i in 0 until p.size - 1) assertTrue(p[i].endMs <= p[i + 1].startMs)
    }

    @Test
    fun piecesOfARegroupedSentenceFollowTheSoundWhenItIsThere() {
        val c = cueOf(0L to 500L, 1100L to 1600L, text = "a b")
        // The speech under the first piece goes on to 0.8 s and starts again at 1.0 s, 0.1 s before the second word is given.
        val db = env(4000, 0L..800L, 1000L..2000L)
        val p = Subtitles.splitAt(c, intArrayOf(0, 1, 2), 1, null, db) { 0 }
        assertEquals(1000L, p[1].startMs)
        assertEquals(1000L, p[0].endMs)
        assertEquals(0L, p[0].startMs)
        // Without the sound: as before, from the words' times.
        val q = Subtitles.splitAt(c, intArrayOf(0, 1, 2), 1) { 0 }
        assertEquals(1100L, q[1].startMs)
        assertEquals(1100L, q[0].endMs)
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
        // The sound ends at 2.0 s: the last cue (1.9 + 0.5 s) ends there.
        assertEquals(2000L, SubtitleEngine.sentences(ws, null, 2000).last().endMs)
        assertEquals(2400L, SubtitleEngine.sentences(ws, null, 9000).last().endMs)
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
        // The last piece ends where the cue ends, with no 100 ms floor over the next cue.
        val d = Cue(1, 0, 150, "a b", "", 1, "he", listOf(TimedWord(0, 100), TimedWord(100, 150)))
        val r = Subtitles.splitAt(d, intArrayOf(0, 1, 2), 1) { 0 }
        assertEquals(150L, r.last().endMs)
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
            else NewCue(s.words.first().startMs, maxOf(s.words.last().endMs, s.words.first().startMs + 800), text, "", "he", ws)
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
        // The cues did change (the hold is on), so the test compares something.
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
