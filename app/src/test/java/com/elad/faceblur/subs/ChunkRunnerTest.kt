package com.elad.faceblur.subs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * The chunk loop with a fake recognizer: a sound of tone bursts (one per word) is recognized window by window, and the chunked run
 * must give the same words as one pass over all of it.
 */
class ChunkRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Truth(val words: List<RawWord>)

    /** One word every 700 ms from 1 s, 400 ms long; a silence gap of 1.5 s every 20 words. Returns the sound's file and the truth. */
    private fun make(dir: File, seconds: Int): Pair<PcmFile, Truth> {
        val total = seconds * 16_000
        val x = FloatArray(total)
        val words = ArrayList<RawWord>()
        var t = 1000L
        var k = 0
        while (t + 400 < seconds * 1000L - 500) {
            words += RawWord(t, t + 400, "w$k")
            for (i in (t * 16).toInt() until ((t + 400) * 16).toInt()) x[i] = (0.3 * sin(2 * PI * 300.0 * i / 16000)).toFloat()
            k++
            t += if (k % 20 == 0) 1500 + 400 else 700
        }
        val w = PcmFile.create(dir, "sound")
        w.write(x, x.size)
        return w.finish() to Truth(words)
    }

    /** A recognizer that hears the words of [truth] that lie wholly inside the window it is handed (the plan's order tells where it is). */
    private class Fake(val truth: Truth, val starts: ArrayDeque<Long>, val lang: String = "he") {
        val langsUsed = ArrayList<String>()
        var calls = 0
        var maxSamples = Int.MAX_VALUE
        suspend fun run(samples: FloatArray, l: String, p: (Float) -> Unit): WindowResult {
            langsUsed += l
            calls++
            if (samples.size > maxSamples) throw WindowOutOfMemory()
            val a = starts.removeFirst()
            val b = a + samples.size / 16
            p(0.5f); p(1f)
            return WindowResult(truth.words.filter { it.startMs >= a && it.endMs <= b }.map { it.shifted(-a) }, if (l == "auto") lang else l)
        }
    }

    private fun texts(w: List<RawWord>) = w.map { it.text to it.startMs }

    @Test
    fun theChunkedRunGivesTheWordsOfOnePass() = runBlocking {
        val (sound, truth) = make(tmp.root, 1000)
        for (chunkSec in listOf(300, 120, 60)) {
            val plan = ChunkPlan.plan(sound.durationMs, sound.envelope(), chunkSec)
            assertTrue(plan.size > 1)
            val fake = Fake(truth, ArrayDeque(plan.map { it.readStartMs }))
            val got = ChunkRunner.run(sound, plan, "he", transcribe = fake::run)
            assertEquals("chunk $chunkSec", texts(truth.words), texts(got.words))
            assertEquals(plan.size, fake.calls)
        }
    }

    @Test
    fun aSinglePassRunIsOneCall() = runBlocking {
        val (sound, truth) = make(tmp.root, 200)
        val plan = ChunkPlan.plan(sound.durationMs, null)
        val fake = Fake(truth, ArrayDeque(listOf(0L)))
        val got = ChunkRunner.run(sound, plan, "he", transcribe = fake::run)
        assertEquals(1, fake.calls)
        assertEquals(texts(truth.words), texts(got.words))
    }

    @Test
    fun withAutoTheFirstChunkWithEnoughWordsFixesTheLanguageForTheRest() = runBlocking {
        val (sound, truth) = make(tmp.root, 900)
        val plan = ChunkPlan.plan(sound.durationMs, null, 120)
        val fake = Fake(truth, ArrayDeque(plan.map { it.readStartMs }), lang = "ar")
        var locked = ""
        val got = ChunkRunner.run(sound, plan, "auto", transcribe = fake::run, onLanguage = { locked = it })
        assertEquals("auto", fake.langsUsed[0])
        assertTrue(fake.langsUsed.drop(1).all { it == "ar" })
        assertEquals("ar", locked)
        assertEquals("ar", got.language)
    }

    @Test
    fun aChunkWithTooFewWordsDoesNotFixTheLanguage() = runBlocking {
        // A sound of two words only in the first chunk, many later: silence first.
        val dir = tmp.newFolder()
        val total = 800 * 16_000
        val x = FloatArray(total)
        val words = listOf(RawWord(1000, 1400, "a"), RawWord(2000, 2400, "b")) + (0 until 30).map { RawWord(300_000L + it * 700, 300_000L + it * 700 + 400, "c$it") }
        val w = PcmFile.create(dir, "s"); w.write(x, total)
        val sound = w.finish()
        val plan = ChunkPlan.plan(sound.durationMs, null, 120)
        val fake = Fake(Truth(words), ArrayDeque(plan.map { it.readStartMs }), lang = "he")
        ChunkRunner.run(sound, plan, "auto", transcribe = fake::run)
        // Chunks 0 and 1 (0..240 s) had two words or none: still auto. A later one with enough words locks.
        assertEquals("auto", fake.langsUsed[0])
        assertEquals("auto", fake.langsUsed[1])
        assertTrue(fake.langsUsed.last() == "he")
    }

    @Test
    fun aForcedLanguageIsPassedAsItIs() = runBlocking {
        val (sound, truth) = make(tmp.root, 700)
        val plan = ChunkPlan.plan(sound.durationMs, null, 120)
        val fake = Fake(truth, ArrayDeque(plan.map { it.readStartMs }))
        ChunkRunner.run(sound, plan, "fa", transcribe = fake::run)
        assertTrue(fake.langsUsed.all { it == "fa" })
    }

    @Test
    fun theWordsOfEachChunkAreHandedOverAsTheChunkEnds() = runBlocking {
        val (sound, truth) = make(tmp.root, 900)
        val plan = ChunkPlan.plan(sound.durationMs, null, 300)
        val fake = Fake(truth, ArrayDeque(plan.map { it.readStartMs }))
        val saved = ArrayList<Pair<ChunkPlan.Chunk, List<RawWord>>>()
        ChunkRunner.run(sound, plan, "he", transcribe = fake::run, onChunkDone = { c, w -> saved += c to w })
        assertEquals(plan.size, saved.size)
        // Each chunk's saved words are its own stretch and the lead before it (the cut is reconciled when they are joined).
        for ((c, w) in saved) assertTrue(w.all { it.startMs >= c.ownStartMs - WordMerge.LEAD_MS && it.startMs < (if (c.ownEndMs == Long.MAX_VALUE) Long.MAX_VALUE else c.ownEndMs + WordMerge.TRAIL_MS) })
        assertTrue(saved.sumOf { it.second.size } >= truth.words.size)
        // Joined, every word is there once.
        assertEquals(truth.words.size, WordMerge.merge(saved.map { (c, w) -> WordMerge.Part(c.ownStartMs, c.ownEndMs, w) }).size)
    }

    @Test
    fun aResumedRunDoesNotTranscribeTheChunksAlreadySaved() = runBlocking {
        val (sound, truth) = make(tmp.root, 900)
        val plan = ChunkPlan.plan(sound.durationMs, null, 300)
        val first = Fake(truth, ArrayDeque(plan.map { it.readStartMs }))
        val done = HashMap<Pair<Long, Long>, List<RawWord>>()
        ChunkRunner.run(sound, plan, "he", transcribe = first::run, onChunkDone = { c, w -> done[c.ownStartMs to c.ownEndMs] = w })
        // Chunks 0 and 1 are saved, 2 is not: only it runs.
        val keep = done.filterKeys { it.first < plan[2].ownStartMs }
        val second = Fake(truth, ArrayDeque(listOf(plan[2].readStartMs)))
        val got = ChunkRunner.run(sound, plan, "he", saved = keep, transcribe = second::run)
        assertEquals(1, second.calls)
        assertEquals(texts(truth.words), texts(got.words))
    }

    @Test
    fun aStopBetweenChunksKeepsTheFinishedOnes() {
        val (sound, truth) = runBlocking { make(tmp.root, 900) }
        val plan = ChunkPlan.plan(sound.durationMs, null, 300)
        val fake = Fake(truth, ArrayDeque(plan.map { it.readStartMs }))
        val saved = ArrayList<ChunkPlan.Chunk>()
        try {
            runBlocking { ChunkRunner.run(sound, plan, "he", transcribe = fake::run, onChunkDone = { c, _ -> saved += c }, isActive = { saved.size < 2 }) }
            fail("should stop")
        } catch (e: CancellationException) {
        }
        assertEquals(2, saved.size)
    }

    @Test
    fun aMemoryFailureHalvesTheChunkAndTheWordsAreTheSame() = runBlocking {
        val (sound, truth) = make(tmp.root, 1000)
        val plan = ChunkPlan.plan(sound.durationMs, sound.envelope(), 300)
        // The recognizer can take 100 s of sound at most: 300 s chunks split to 150, then 75. The windows come in the order of the
        // plan, which the runner announces when it changes (the chunks before the next one to run are done).
        var starts = ArrayDeque(plan.map { it.readStartMs })
        var ok = 0
        var newPlans = 0
        val recognizing: suspend (FloatArray, String, (Float) -> Unit) -> WindowResult = { s, l, p ->
            if (s.size > 100 * 16_000) throw WindowOutOfMemory()
            val a = starts.removeFirst()
            ok++
            p(1f)
            WindowResult(truth.words.filter { it.startMs >= a && it.endMs <= a + s.size / 16 }.map { it.shifted(-a) }, l)
        }
        val got = ChunkRunner.run(sound, plan, "he", transcribe = recognizing, onPlan = { newPlans++; starts = ArrayDeque(it.drop(ok).map { c -> c.readStartMs }) })
        assertEquals(texts(truth.words), texts(got.words))
        assertTrue(newPlans >= 2)
        assertTrue(got.chunks.all { it.ownMs <= 150_000 || it.ownEndMs == Long.MAX_VALUE })
        assertTrue(got.chunks.size > plan.size)
    }

    @Test
    fun whenEvenTheShortestChunkFailsItIsNotEnoughMemory() {
        val (sound, truth) = runBlocking { make(tmp.root, 800) }
        val plan = ChunkPlan.plan(sound.durationMs, null, 120)
        val always: suspend (FloatArray, String, (Float) -> Unit) -> WindowResult = { _, _, _ -> throw WindowOutOfMemory() }
        try {
            runBlocking { ChunkRunner.run(sound, plan, "he", transcribe = always) }
            fail("should fail")
        } catch (e: NotEnoughMemoryException) {
            assertFalse(e.message.isNullOrEmpty())
        }
    }

    @Test
    fun progressReachesOneAndNeverGoesBack() = runBlocking {
        val (sound, truth) = make(tmp.root, 900)
        val plan = ChunkPlan.plan(sound.durationMs, null, 300)
        val fake = Fake(truth, ArrayDeque(plan.map { it.readStartMs }))
        val seen = ArrayList<Float>()
        ChunkRunner.run(sound, plan, "he", transcribe = fake::run, onProgress = { seen += it })
        assertTrue(seen.zipWithNext().all { (a, b) -> b >= a - 1e-6f })
        assertEquals(1f, seen.last(), 1e-4f)
    }
}
