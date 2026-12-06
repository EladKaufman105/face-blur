package com.elad.faceblur

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.subs.ChunkPlan
import com.elad.faceblur.subs.SubResult
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.SubtitleJobs
import com.elad.faceblur.subs.SubtitleJournal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The long-video path (docs/specs/long-video.md) on the 11 s English clip and Whisper's tiny model, with chunks of a few seconds
 * so the chunk loop, the journal and the background job all run for real: chunked equals single (in words and times), a run
 * stopped after a chunk and continued from its journal equals the uninterrupted run, and the app's job runs to the end.
 */
@RunWith(AndroidJUnit4::class)
class LongVideoTest {
    @org.junit.Before
    fun seedModels() = com.elad.faceblur.models.ModelSeed.install()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext

    private fun clip(): Uri {
        val src = File(ctx.cacheDir, "speech_en.mp4")
        inst.context.assets.open("samples/speech_en.mp4").use { i -> src.outputStream().use { i.copyTo(it) } }
        return Uri.fromFile(src)
    }

    private fun model(): File {
        val m = File(ctx.cacheDir, "ggml-tiny.bin")
        inst.context.assets.open("models/ggml-tiny.bin").use { i -> m.outputStream().use { i.copyTo(it) } }
        return m
    }

    /** Cuts at 4 s and 8 s (the clip is 11 s): three chunks, each read with 4 s of context either side. */
    private val planner: (com.elad.faceblur.subs.PcmFile, Int) -> List<ChunkPlan.Chunk> =
        { s, _ -> ChunkPlan.fromCuts(listOf(4000L, 8000L), s.durationMs) }

    private fun timed(r: SubResult) = r.lines.flatMap { it.words.orEmpty() }
    private fun text(r: SubResult) = r.lines.joinToString(" ") { it.en.ifEmpty { it.he } }
    private fun tokens(r: SubResult) = text(r).split(Regex("\\s+")).map { norm(it) }.filter { it.isNotEmpty() }
    private fun norm(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

    @Test
    fun chunkedEqualsSingle() {
        val uri = clip()
        val m = model().absolutePath
        val single = runBlocking { SubtitleEngine.run(ctx, uri, m, "en", translate = false) { _, _ -> } }
        var chunks = 0
        val chunked = runBlocking {
            SubtitleEngine.run(ctx, uri, m, "en", translate = false, planner = planner, onChunk = { _, total -> chunks = total }) { _, _ -> }
        }
        assertEquals("three chunks", 3, chunks)
        val a = tokens(single)
        val b = tokens(chunked)
        // The tiny model can hear a word differently with different context: most words equal, and the total near.
        val common = a.count { it in b }
        assertTrue("words: single $a, chunked $b", common >= a.size * 0.8 && b.size in (a.size * 4 / 5)..(a.size * 6 / 5 + 1))
        assertTrue("country in both", "country" in a && "country" in b)
        val ws = timed(single); val wc = timed(chunked)
        assertTrue("first word time", kotlin.math.abs(ws.first().startMs - wc.first().startMs) <= 600)
        assertTrue("last word time", kotlin.math.abs(ws.last().endMs - wc.last().endMs) <= 600)
        assertTrue("words in order", wc.zipWithNext().all { (x, y) -> y.startMs >= x.startMs })
    }

    @Test
    fun stoppedAfterAChunkAndContinuedEqualsUninterrupted() {
        val uri = clip()
        val m = model().absolutePath
        val whole = runBlocking { SubtitleEngine.run(ctx, uri, m, "en", translate = false, planner = planner) { _, _ -> } }
        val journal = SubtitleJournal(File(ctx.cacheDir, "lv-journal").also { it.deleteRecursively() })
        // Run 1: stopped (cancelled) as soon as the first chunk is saved.
        var key: String? = null
        runBlocking {
            val d = async(Dispatchers.Default) {
                SubtitleEngine.run(
                    ctx, uri, m, "en", translate = false, planner = planner, journal = journal,
                    onSound = { key = it.file.nameWithoutExtension },
                    onChunkSaved = { if (it >= 1) throw CancellationException("stop after the first chunk") },
                ) { _, _ -> }
            }
            try { d.await(); fail("the run should have been stopped") } catch (_: CancellationException) {}
        }
        val k = key ?: run { fail("no sound key"); return }
        val saved = journal.readChunks(k)
        assertTrue("the first chunk (not all) is in the journal: ${saved.size}", saved.size in 1..2)
        // Run 2: continues; the saved chunks are not run again.
        var runAgain = 0
        val resumed = runBlocking {
            SubtitleEngine.run(
                ctx, uri, m, "en", translate = false, planner = planner, journal = journal, resume = true,
                onChunkSaved = { runAgain++ },
            ) { _, _ -> }
        }
        assertEquals("only the missing chunks ran again", 3 - saved.size, runAgain)
        assertEquals(tokens(whole), tokens(resumed))
        assertEquals(timed(whole).map { it.startMs to it.endMs }, timed(resumed).map { it.startMs to it.endMs })
    }

    @Test
    fun theAppJobRunsToTheEndAndTheEditorCanPickItUp() {
        val uri = clip()
        val m = model().absolutePath
        val job = SubtitleJobs.start(ctx, SubtitleJobs.Request(uri, m, "en", speed = 0.6f, planner = planner)) ?: run { fail("no job"); return }
        assertTrue("it is the app's current run", SubtitleJobs.forVideo(uri) === job)
        val t0 = System.currentTimeMillis()
        while (job.running && System.currentTimeMillis() - t0 < 120_000) Thread.sleep(100)
        assertEquals("job status (error ${job.error})", SubtitleJobs.Status.DONE, job.status)
        assertEquals(3, job.chunks)
        assertTrue("country in the words", job.result!!.lines.joinToString(" ") { it.en.ifEmpty { it.he } }.lowercase().contains("country"))
        SubtitleJobs.consume(job)
        assertTrue(SubtitleJobs.forVideo(uri) == null)
    }
}
