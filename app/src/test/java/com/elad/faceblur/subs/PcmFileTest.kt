package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/** The decoded sound in a file (PcmFile): what is written is what is read, the envelope is the one a direct computation gives, and a file that is not whole is never used. */
class PcmFileTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Samples that survive the 16-bit file exactly. */
    private fun tone(n: Int, seed: Int = 1): FloatArray = FloatArray(n) {
        val v = 0.4 * sin(2 * PI * 440.0 * it / 16000) * (1 + sin(2 * PI * it / 40000.0 + seed)) / 2 + 0.05 * sin(it * 0.37 + seed)
        Math.round(v * 32768).coerceIn(-32768, 32767) / 32768f
    }

    private fun write(dir: File, key: String, x: FloatArray, piece: Int = 7919): PcmFile {
        val w = PcmFile.create(dir, key)
        var at = 0
        while (at < x.size) {
            val n = minOf(piece, x.size - at)
            w.write(x.copyOfRange(at, at + n), n)
            at += n
        }
        return w.finish()
    }

    @Test
    fun whatIsWrittenIsWhatIsReadAtAnyWindow() {
        val x = tone(100_003)
        val f = write(tmp.root, "a", x)
        assertEquals(x.size.toLong(), f.frames)
        assertEquals(16_000, f.rate)
        for ((s, c) in listOf(0L to 100_003, 0L to 1, 12_345L to 40_000, 99_000L to 5_000, 100_003L to 10, 200_000L to 10)) {
            val got = f.read(s, c)
            val a = s.toInt().coerceAtMost(x.size)
            val want = x.copyOfRange(a, minOf(x.size, a + c))
            assertEquals("window $s+$c", want.size, got.size)
            for (i in want.indices) assertEquals(want[i], got[i], 0f)
        }
        // A reopened file is the same.
        val again = PcmFile.open(tmp.root, "a")
        assertNotNull(again)
        assertEquals(f.frames, again!!.frames)
    }

    @Test
    fun readMsMatchesReadAndClamps() {
        val x = tone(48_000)
        val f = write(tmp.root, "b", x)
        val got = f.readMs(500, 1500)
        assertEquals(16_000, got.size)
        assertEquals(x[8000], got[0], 0f)
        assertEquals(0, f.readMs(5000, 6000).size)
        assertEquals(8000, f.readMs(-100, 500).size)
    }

    @Test
    fun blocksCoverEverySampleOnceInOrder() {
        val x = tone(70_001)
        val f = write(tmp.root, "c", x)
        var next = 0L
        var count = 0L
        f.blocks(4096) { start, data, n ->
            assertEquals(next, start)
            for (i in 0 until n) assertEquals(x[(start + i).toInt()], data[i], 0f)
            next = start + n; count += n
        }
        assertEquals(x.size.toLong(), count)
    }

    /** The silence finder's own envelope formula on the samples. */
    private fun directEnvelope(x: FloatArray): FloatArray {
        val step = 320
        val n = x.size / step
        return FloatArray(n) { i ->
            var s = 0.0
            for (j in i * step until (i + 1) * step) s += x[j].toDouble() * x[j]
            (10 * log10(max(s / step, 1e-10))).toFloat()
        }
    }

    @Test
    fun theEnvelopeEqualsADirectComputation() {
        // Written in odd pieces, so a step is cut across writes.
        val x = tone(160_000 + 123)
        val f = write(tmp.root, "d", x, piece = 1009)
        val want = directEnvelope(x)
        val got = f.envelope()
        assertEquals(want.size, got.size)
        assertEquals(0, want.indices.count { want[it] != got[it] })
        // Silence is the floor, as in the finder.
        val z = write(tmp.root, "z", FloatArray(3200))
        assertTrue(z.envelope().all { abs(it - -100f) < 1e-3 })
    }

    @Test
    fun aFileWhoseWriterWasKilledIsRejectedAndDeleted() {
        val w = PcmFile.create(tmp.root, "k")
        w.write(tone(50_000), 50_000)
        // No finish(): the header says it is not complete.
        assertNull(PcmFile.open(tmp.root, "k"))
        assertFalse(PcmFile.fileOf(tmp.root, "k").exists())
    }

    @Test
    fun aWrongFrameCountOrALostEnvelopeIsRejected() {
        write(tmp.root, "t", tone(40_000))
        // Cut the data short: the header's count no longer matches the length.
        RandomAccessFile(PcmFile.fileOf(tmp.root, "t"), "rw").use { it.setLength(PcmFile.HEADER + 30_000) }
        assertNull(PcmFile.open(tmp.root, "t"))
        assertFalse(PcmFile.fileOf(tmp.root, "t").exists())
        write(tmp.root, "u", tone(40_000))
        File(tmp.root, "u.env").delete()
        assertNull(PcmFile.open(tmp.root, "u"))
        write(tmp.root, "v", tone(40_000))
        File(tmp.root, "v.env").appendBytes(byteArrayOf(1, 2, 3, 4))
        assertNull(PcmFile.open(tmp.root, "v"))
    }

    @Test
    fun aWrongRateOrAnOtherKeyIsNotFound() {
        write(tmp.root, "r", tone(20_000))
        assertNull(PcmFile.open(tmp.root, "other"))
        assertNull(PcmFile.open(tmp.root, "r", rate = 22_050))
    }

    @Test
    fun theKeyChangesWithTheVideo() {
        val a = PcmFile.keyOf("content://v/1", 1000, 5, 60_000_000)
        assertEquals(a, PcmFile.keyOf("content://v/1", 1000, 5, 60_000_000))
        assertTrue(a != PcmFile.keyOf("content://v/2", 1000, 5, 60_000_000))
        assertTrue(a != PcmFile.keyOf("content://v/1", 1001, 5, 60_000_000))
        assertTrue(a != PcmFile.keyOf("content://v/1", 1000, 6, 60_000_000))
        assertTrue(a != PcmFile.keyOf("content://v/1", 1000, 5, 60_000_001))
    }

    @Test
    fun anAbortedWriteLeavesNothing() {
        val w = PcmFile.create(tmp.root, "x")
        w.write(tone(10_000), 10_000)
        w.abort()
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test
    fun theDiskNeedIsOnePointFiveTimesTheFile() {
        val hour = 3600L * 16_000
        val need = PcmFile.bytesFor(hour)
        assertTrue(need in 115_000_000L..116_500_000L)
        assertTrue(PcmFile.enoughSpace(need * 3 / 2, hour))
        assertFalse(PcmFile.enoughSpace(need * 3 / 2 - 1, hour))
    }

    @Test
    fun sweepKeepsTheCurrentFileAndRemovesOldOnes() {
        write(tmp.root, "keep", tone(16_000)).also { }
        write(tmp.root, "old", tone(16_000))
        write(tmp.root, "new", tone(16_000))
        val now = System.currentTimeMillis()
        PcmFile.fileOf(tmp.root, "old").setLastModified(now - 10_000)
        PcmFile.fileOf(tmp.root, "keep").setLastModified(now - 10_000)
        PcmFile.sweep(tmp.root, "keep", maxAgeMs = 5_000, maxBytes = Long.MAX_VALUE, now = now)
        assertTrue(PcmFile.fileOf(tmp.root, "keep").exists())
        assertFalse(PcmFile.fileOf(tmp.root, "old").exists())
        assertFalse(File(tmp.root, "old.env").exists())
        assertTrue(PcmFile.fileOf(tmp.root, "new").exists())
        // Over the size cap: the oldest of the rest goes.
        write(tmp.root, "n2", tone(16_000))
        PcmFile.fileOf(tmp.root, "new").setLastModified(now - 1000)
        PcmFile.sweep(tmp.root, "keep", maxAgeMs = 60_000, maxBytes = 40_000, now = now)
        assertFalse(PcmFile.fileOf(tmp.root, "new").exists())
        assertTrue(PcmFile.fileOf(tmp.root, "keep").exists())
    }

    @Test
    fun sweepKeepingLeavesEverySoundInUse_alsoOverTheSizeCap() {
        for (k in listOf("run", "editor", "other")) write(tmp.root, k, tone(16_000))
        val now = System.currentTimeMillis()
        PcmFile.fileOf(tmp.root, "run").setLastModified(now - 3_000_000)
        PcmFile.fileOf(tmp.root, "editor").setLastModified(now - 2_000_000)
        PcmFile.sweepKeeping(tmp.root, setOf("run", "editor"), maxAgeMs = 60_000_000, maxBytes = 0, now = now)
        assertTrue(PcmFile.fileOf(tmp.root, "run").exists())
        assertTrue(PcmFile.fileOf(tmp.root, "editor").exists())
        assertFalse(PcmFile.fileOf(tmp.root, "other").exists())
    }

    @Test
    fun twoWritersOfOneKeyNeverTouchEachOthersFile() {
        // One decode is half written when another opens, writes and finishes the same key: neither deletes the other's file.
        val slow = PcmFile.create(tmp.root, "same")
        slow.write(tone(20_000), 20_000)
        assertNull(PcmFile.open(tmp.root, "same")) // nothing whole yet, and the open must not touch the slow writer's file
        val fast = PcmFile.create(tmp.root, "same")
        fast.write(tone(30_000, 2), 30_000)
        val done = fast.finish()
        assertEquals(30_000L, done.frames)
        slow.write(tone(20_000), 20_000) // still writing, not failed
        val second = slow.finish() // replaces the whole file with its own whole file
        assertEquals(40_000L, second.frames)
        val got = PcmFile.open(tmp.root, "same")!!
        assertEquals(40_000L, got.frames)
        assertEquals(40_000, got.read(0, 100_000).size)
        assertEquals(0, tmp.root.listFiles()!!.count { it.name.endsWith(".tmp") })
    }

    @Test
    fun anAbortOfOneWriterLeavesTheWholeFileOfTheSameKey() {
        write(tmp.root, "k2", tone(16_000))
        val w = PcmFile.create(tmp.root, "k2")
        w.write(tone(1000), 1000)
        w.abort()
        assertEquals(16_000L, PcmFile.open(tmp.root, "k2")!!.frames)
    }

    @Test
    fun sweepSkipsFreshTemporaryFilesAndRemovesStaleOnes() {
        val w = PcmFile.create(tmp.root, "run")
        w.write(tone(10_000), 10_000)
        val now = System.currentTimeMillis()
        val tmps = tmp.root.listFiles()!!.filter { it.name.endsWith(".tmp") }
        assertTrue(tmps.isNotEmpty())
        PcmFile.sweep(tmp.root, null, maxAgeMs = 1, maxBytes = 0, now = now)
        assertTrue("a running decode's file stays", tmps.all { it.exists() })
        PcmFile.sweep(tmp.root, null, maxAgeMs = 1, maxBytes = 0, now = now + PcmFile.TMP_STALE_MS + 60_000)
        assertTrue("a dead decode's file goes", tmps.none { it.exists() })
        w.abort()
    }

    @Test
    fun removeDeletesTheSoundAndItsEnvelope() {
        write(tmp.root, "gone", tone(16_000))
        PcmFile.remove(tmp.root, "gone")
        assertEquals(0, tmp.root.listFiles()!!.size)
    }
}
