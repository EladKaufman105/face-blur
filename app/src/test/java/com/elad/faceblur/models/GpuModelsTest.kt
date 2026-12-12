package com.elad.faceblur.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The GPU models downloaded on demand: no file -> the CPU; the file there and right -> the GPU may take over. */
class GpuModelsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = ByteArray(2000) { (it * 7).toByte() }
    private val sha = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun model(w: Int, h: Int) = GpuModel(w, h, ModelFile("retinaface-mv2-${w}x$h.tflite", "https://example.com/x", bytes.size.toLong(), sha))

    private class Sync : (Runnable) -> Unit {
        val queued = ArrayList<Runnable>()
        override fun invoke(r: Runnable) { queued += r }
        fun runAll() { queued.toList().also { queued.clear() }.forEach { it.run() } }
    }

    private fun gpu(allow: () -> Boolean = { true }, fetch: (ModelFile, File, File) -> Unit = { _, part, dest -> part.writeBytes(bytes); part.renameTo(dest) }, run: Sync = Sync()) =
        Triple(GpuModels(tmp.root, listOf(model(960, 544), model(480, 832)), { allow() }, fetch, run), run, fetch)

    @Test
    fun withoutTheFileThereIsNoModelAndNothingBlocks() {
        val (m, _, _) = gpu()
        assertNull(m.file(960, 544))
        assertFalse(m.known(1280, 700))
        assertTrue(m.known(960, 544))
        assertNull(m.file(1280, 700))
    }

    @Test
    fun aRequestDownloadsInTheBackgroundAndThenTheModelIsThere() {
        val (m, run, _) = gpu()
        assertTrue(m.request(480, 832))
        // The download is queued, not done: the caller went on (on the CPU).
        assertNull(m.file(480, 832))
        assertTrue(m.fetching)
        run.runAll()
        assertNotNull(m.file(480, 832))
        assertFalse(m.fetching)
    }

    @Test
    fun aShapeIsRequestedOnce() {
        var fetched = 0
        val run = Sync()
        val (m, _, _) = gpu(fetch = { _, part, dest -> fetched++; part.writeBytes(bytes); part.renameTo(dest) }, run = run)
        repeat(5) { m.request(960, 544) }
        run.runAll()
        repeat(5) { m.request(960, 544) }
        run.runAll()
        assertEquals(1, fetched)
    }

    @Test
    fun theUsersRuleDecidesAndNothingIsAskedOrQueuedWhenItSaysNot() {
        var allowed = false
        val (m, run, _) = gpu(allow = { allowed })
        assertTrue(m.request(960, 544))
        assertTrue(run.queued.isEmpty())
        assertFalse(m.fetching)
        // Later (Wi-Fi came): the next frame's request starts it.
        allowed = true
        m.request(960, 544)
        assertEquals(1, run.queued.size)
    }

    @Test
    fun aFailedDownloadLeavesTheCpuAndIsNotRetriedInAHotLoop() {
        var fetched = 0
        val run = Sync()
        val (m, _, _) = gpu(fetch = { _, _, _ -> fetched++; throw IOException("no network") }, run = run)
        m.request(960, 544)
        run.runAll()
        assertNull(m.file(960, 544))
        assertFalse(m.fetching)
        repeat(3) { m.request(960, 544) }
        run.runAll()
        assertEquals(1, fetched)
    }

    @Test
    fun aFileFromEarlierIsUsedOnlyIfItIsTheRegistrys() {
        val good = File(tmp.root, "retinaface-mv2-960x544.tflite").apply { writeBytes(bytes) }
        val (m, _, _) = gpu()
        assertEquals(good, m.file(960, 544))
        // A file of the right name and the wrong content is deleted, never run.
        val bad = File(tmp.root, "retinaface-mv2-480x832.tflite").apply { writeBytes(ByteArray(2000) { 1 }) }
        assertNull(m.file(480, 832))
        assertFalse(bad.exists())
    }

    @Test
    fun anUnknownShapeIsNeverRequested() {
        val (m, run, _) = gpu()
        assertFalse(m.request(1280, 700))
        assertTrue(run.queued.isEmpty())
    }
}
