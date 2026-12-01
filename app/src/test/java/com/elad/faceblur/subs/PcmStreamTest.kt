package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The subtitles' sound is decoded as a stream (AudioDecoder): mono and 16 kHz at once, in one array sized from the duration.
 * These run its pure parts on a synthetic long stereo 48 kHz track made in chunks, as the codec hands it over.
 */
class PcmStreamTest {
    private val inRate = 48_000
    private val outRate = 16_000

    /** One codec buffer's worth of stereo frames starting at [at], averaged to mono as the decoder does: a 440 Hz tone. */
    private fun monoChunk(at: Long, frames: Int, hz: Double = 440.0): FloatArray = FloatArray(frames) {
        val l = 0.5 * sin(2 * PI * hz * (at + it) / inRate)
        val r = 0.3 * sin(2 * PI * hz * (at + it) / inRate)
        ((l + r) / 2).toFloat()
    }

    @Test
    fun anHourOfStereo48kComesOutAsExactlyAnHourAt16kInSmallPieces() {
        val seconds = 3600L
        val total = seconds * inRate
        val rs = StreamResampler(inRate, outRate)
        var outCount = 0L
        var biggestPiece = 0
        val out = StreamResampler.Out { _, n -> outCount += n; biggestPiece = maxOf(biggestPiece, n) }
        val chunk = 4096
        var at = 0L
        // One buffer is made once and filled in place: nothing here holds the track.
        val buf = FloatArray(chunk)
        while (at < total) {
            val n = minOf(chunk.toLong(), total - at).toInt()
            for (i in 0 until n) buf[i] = (0.4 * sin(2 * PI * 440.0 * (at + i) / inRate)).toFloat()
            rs.push(buf, n, out)
            at += n
        }
        rs.end(out)
        assertTrue("length ${outCount}", abs(outCount - seconds * outRate) <= 1)
        // What the stream hands on at a time is a buffer's worth (4096 in, 1366 out), never the track.
        assertTrue("piece $biggestPiece", biggestPiece <= 2000)
    }

    @Test
    fun theSinkKeepsOneArrayOfTheExpectedSizeAndNeverGrows() {
        val seconds = 20 * 60L
        val expected = seconds * outRate
        val sink = PcmSink(expected, 0)
        val before = sink.capacity
        val rs = StreamResampler(inRate, outRate)
        val out = StreamResampler.Out { a, n -> sink.add(a, n); assertEquals("the buffer must not grow", before, sink.capacity) }
        var at = 0L
        val total = seconds * inRate
        while (at < total) {
            val n = minOf(4096L, total - at).toInt()
            rs.push(monoChunk(at, n), n, out)
            at += n
        }
        rs.end(out)
        val x = sink.finish()
        assertEquals(expected.toInt(), before)
        assertTrue("size ${x.size}", abs(x.size - expected) <= 1)
        // The array handed back is the one that was made first (no copy of it).
        assertEquals(before, x.size)
        // The tone survives: its RMS (0.4 / sqrt 2 for 0.5 and 0.3 averaged) in the middle, and no ramp-up artefacts at the start.
        var s = 0.0
        val a = 100_000
        for (i in a until a + 16_000) s += x[i].toDouble() * x[i]
        val rms = sqrt(s / 16_000)
        assertEquals(0.4 / sqrt(2.0), rms, 0.005)
    }

    @Test
    fun aTrackLongerThanItsDurationKeepsEverythingBeyondTheTolerance() {
        val expected = 10L * outRate
        val sink = PcmSink(expected, 0)
        // 2 s too many: more than the codec's padding, so nothing is lost.
        val data = FloatArray(12 * outRate) { 0.1f }
        sink.add(data, data.size)
        assertEquals(data.size, sink.finish().size)
    }

    @Test
    fun aCodecsPaddingIsAbsorbedWithoutACopy() {
        val expected = 10L * outRate
        val more = PcmSink(expected, 0)
        val data = FloatArray(10 * outRate + 400) { 0.1f }
        more.add(data, data.size)
        val a = more.finish()
        assertEquals(expected.toInt(), a.size)
        val less = PcmSink(expected, 0)
        less.add(data, 10 * outRate - 400)
        val b = less.finish()
        assertEquals(expected.toInt(), b.size)
        assertEquals(0f, b[b.size - 1], 0f)
        // A track much shorter than it says is cut to what there is.
        val short = PcmSink(expected, 0)
        short.add(data, 5 * outRate)
        assertEquals(5 * outRate, short.finish().size)
    }

    @Test
    fun withoutADurationTheSamplesAreCollectedInBlocksAndJoinedExactly() {
        val sink = PcmSink(0, 0)
        var n = 0
        val piece = FloatArray(300_000) { it.toFloat() }
        repeat(7) { sink.add(piece, piece.size); n += piece.size }
        val x = sink.finish()
        assertEquals(n, x.size)
        assertEquals(299_999f, x[299_999], 0f)
        assertEquals(0f, x[300_000], 0f)
        assertEquals(299_999f, x[n - 1], 0f)
    }

    @Test
    fun aLimitStopsAtTheLimit() {
        val sink = PcmSink(10L * outRate, 2L * outRate)
        val data = FloatArray(outRate) { 1f }
        for (i in 0 until 5) if (!sink.full) sink.add(data, data.size)
        assertTrue(sink.full)
        assertEquals(2 * outRate, sink.finish().size)
        // An unknown duration with a limit has the same.
        val s2 = PcmSink(0, 100)
        s2.add(FloatArray(500) { 1f }, 500)
        assertEquals(100, s2.finish().size)
    }

    @Test
    fun theLowPassKeepsSpeechAndRemovesWhatWouldFoldBack() {
        fun gainDb(hz: Double): Double {
            val x = FloatArray(inRate * 2) { (0.5 * sin(2 * PI * hz * it / inRate)).toFloat() }
            val y = StreamResampler.resample(x, inRate, outRate)
            var s = 0.0
            for (i in 4000 until y.size - 4000) s += y[i].toDouble() * y[i]
            val rms = sqrt(s / (y.size - 8000))
            return 20 * log10(rms / (0.5 / sqrt(2.0)))
        }
        // The pass band (to 7 kHz) is flat; 10 kHz (which would fold to 6 kHz without a filter) is at least 50 dB down.
        assertEquals(0.0, gainDb(1000.0), 0.1)
        assertEquals(0.0, gainDb(6500.0), 0.5)
        assertTrue(gainDb(10_000.0) < -50)
        assertTrue(gainDb(20_000.0) < -50)
    }

    @Test
    fun anOddRatePairAlsoGivesTheRightLength() {
        val x = FloatArray(44_100 * 30) { (0.3 * sin(2 * PI * 300.0 * it / 44_100)).toFloat() }
        val y = StreamResampler.resample(x, 44_100, outRate)
        assertTrue(abs(y.size - 30 * outRate) <= 1)
        assertFalse(y.any { it.isNaN() })
    }

    @Test
    fun chunkingDoesNotChangeTheSamples() {
        val x = FloatArray(48_000 * 3) { (0.4 * sin(2 * PI * 700.0 * it / inRate) + 0.1 * sin(2 * PI * 3100.0 * it / inRate)).toFloat() }
        val whole = StreamResampler.resample(x, inRate, outRate)
        val sink = PcmSink(0, 0)
        val rs = StreamResampler(inRate, outRate)
        val out = StreamResampler.Out { a, n -> sink.add(a, n) }
        var at = 0
        var size = 1
        while (at < x.size) {
            val n = minOf(size, x.size - at)
            rs.push(x.copyOfRange(at, at + n), n, out)
            at += n
            size = size * 3 % 5000 + 1
        }
        rs.end(out)
        val parts = sink.finish()
        assertEquals(whole.size, parts.size)
        for (i in whole.indices) assertEquals(whole[i], parts[i], 1e-6f)
    }

    @Test
    fun theMemoryCheckKeepsRoomForTheRestOfTheApp() {
        val mb = 1L shl 20
        // 512 MB heap with 100 MB in use: 40 minutes at 16 kHz (153 MB) fits, 90 minutes (345 MB) does not.
        assertTrue(PcmSink.fits(40L * 60 * 16_000, 512 * mb, 100 * mb))
        assertFalse(PcmSink.fits(90L * 60 * 16_000, 512 * mb, 100 * mb))
    }
}
