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

    private val mb = 1L shl 20

    /** What the app asks before it decodes [minutes] of sound to 16 kHz mono: the exact size of the one array it makes. */
    private fun fits(minutes: Int, bytesEach: Int, heapMb: Long, usedMb: Long, garbageMb: Long = 0): Boolean {
        var used = usedMb + garbageMb
        return HeapCheck.canHold(minutes * 60L * 16_000 * bytesEach, heapMb * mb, { used * mb }, { used = usedMb })
    }

    @Test
    fun aThirtyMinuteVideoFitsA512MbHeapWith200MbUsedAsFloatsAndAsShorts() {
        assertTrue(fits(30, 4, 512, 200))
        assertTrue(fits(30, 2, 512, 200))
        // The old rule (60% of the free heap, 4 bytes a sample) already refused 15 minutes in a 256 MB heap with 200 MB used.
        assertTrue(fits(15, 2, 256, 150))
    }

    @Test
    fun anHourFitsAsShortsWhereTheHeapHasRoom() {
        assertTrue(fits(60, 2, 512, 300))
        assertTrue(fits(60, 4, 512, 200))
        assertFalse(fits(60, 4, 512, 300))
        assertTrue(fits(60, 2, 256, 100))
    }

    @Test
    fun garbageNotYetCollectedDoesNotRefuse() {
        // 30 minutes as shorts (55 MB) in a 256 MB heap: 230 MB look used, but 150 MB of it is garbage.
        assertTrue(fits(30, 2, 256, 80, garbageMb = 150))
        // The same with no garbage to collect is a real refusal.
        assertFalse(fits(30, 2, 256, 230))
    }

    @Test
    fun theMemoryCheckCollectsOnlyWhenTheFirstLookSaysNo() {
        var collected = 0
        assertTrue(HeapCheck.canHold(10 * mb, 512 * mb, { 100 * mb }, { collected++ }))
        assertEquals(0, collected)
        assertFalse(HeapCheck.canHold(600 * mb, 512 * mb, { 100 * mb }, { collected++ }))
        assertEquals(1, collected)
    }

    @Test
    fun theNeedIsTheOutputsSizeWhateverTheTracksRateAndChannelsAre() {
        // 30 minutes: 28.8 million samples, 55 MB as 16-bit and 110 MB as floats (a 48 kHz stereo track is not counted at its own size).
        val frames = 30L * 60 * 16_000
        assertEquals(57_600_000L, frames * 2)
        assertEquals(115_200_000L, frames * 4)
        assertEquals(230_400_000L, 60L * 60 * 16_000 * 4)
    }

    @Test
    fun aBlockOfUnknownLengthIsAskedForBeforeItIsMade() {
        val asked = ArrayList<Long>()
        val sink = PcmSink(0, 0, guard = { asked += it; asked.size < 2 })
        val chunk = FloatArray(PcmSink.BLOCK)
        sink.add(chunk, chunk.size)
        assertEquals(listOf(PcmSink.BLOCK * 4L), asked)
        try {
            sink.add(chunk, 1)
            org.junit.Assert.fail("the second block was refused")
        } catch (e: AudioDecoder.TooLongException) {
            assertEquals(2, asked.size)
        }
        val s16 = ShortSink(0, 0, guard = { false })
        try {
            s16.add(chunk, 1)
            org.junit.Assert.fail("the first block was refused")
        } catch (e: AudioDecoder.TooLongException) {
        }
    }

    @Test
    fun theJoinOfBlocksIsAskedForToo() {
        var allow = true
        val sink = PcmSink(0, 0, guard = { allow })
        sink.add(FloatArray(1000), 1000)
        allow = false
        try {
            sink.finish()
            org.junit.Assert.fail("the join was refused")
        } catch (e: AudioDecoder.TooLongException) {
        }
    }

    @Test
    fun aShortSoundIsResampledIntoOneArrayOfItsOwnSizeWithNoSpill() {
        val x = FloatArray(44_100) { (0.5 * sin(2 * PI * 440.0 * it / 44_100)).toFloat() }
        val y = StreamResampler.resample(x, 44_100, 16_000)
        // Compared with the unsized sink (blocks joined at the end): the same samples.
        val ref = PcmSink(0, 0)
        val rs = StreamResampler(44_100, 16_000)
        val o = StreamResampler.Out { a, n -> ref.add(a, n) }
        rs.push(x, x.size, o)
        rs.end(o)
        val z = ref.finish()
        assertEquals(z.size, y.size)
        for (i in z.indices) assertEquals(z[i], y[i], 0f)
    }

    /** A click at [atSec] in a mono 48 kHz track, run through the stream into [sink] in odd-sized pieces. */
    private fun clickInto(sink: SampleSink, atSec: Double, seconds: Int) {
        val rs = StreamResampler(inRate, outRate)
        val out = StreamResampler.Out { a, n -> sink.add(a, n) }
        val clickAt = Math.round(atSec * inRate)
        val total = seconds.toLong() * inRate
        var at = 0L
        var size = 3000
        while (at < total) {
            val n = minOf(size.toLong(), total - at).toInt()
            val b = FloatArray(n)
            if (clickAt in at until at + n) b[(clickAt - at).toInt()] = 0.8f
            rs.push(b, n, out)
            at += n
            size = size * 3 % 5000 + 1000
        }
        rs.end(out)
    }

    private fun peak(x: FloatArray): Int = x.indices.maxByOrNull { abs(x[it]) }!!
    private fun peak(x: ShortArray): Int = x.indices.maxByOrNull { abs(x[it].toInt()) }!!

    @Test
    fun aClickIsAtTheSameSampleWhetherTheTrackIsKeptAsFloatsOrAsShorts() {
        // 100 s, expected as the container states it; the click is at 61.234 s, as a bleep or a word start would be.
        val seconds = 100
        val expected = seconds * 16_000L
        val f = PcmSink(expected, 0)
        val s = ShortSink(expected, 0)
        clickInto(f, 61.234, seconds)
        clickInto(s, 61.234, seconds)
        val fa = f.finish()
        val sa = s.finish()
        assertEquals(fa.size, sa.size)
        assertEquals(peak(fa), peak(sa))
        // The click lands where it should: 61.234 s at 16 kHz, within the filter's own delay of a sample.
        assertTrue("peak ${peak(sa)}", abs(Math.round(61.234 * 16_000).toInt() - peak(sa)) <= 1)
        // Every sample is the float one to within 16-bit rounding, and the sound has the same level.
        var worst = 0f
        val back = Pcm16(sa).floats()
        for (i in fa.indices) worst = maxOf(worst, abs(fa[i] - back[i]))
        assertTrue("worst $worst", worst <= 1f / 32768)
    }

    @Test
    fun aShortSinkWithTheSizeOffByAPaddingKeepsTheTimes() {
        // The container says 9.95 s but the codec made 10 s: the click at 3 s is still at sample 48000; the extra tail is dropped.
        val expected = 10 * 16_000L - 800
        val s = ShortSink(expected, 0)
        clickInto(s, 3.0, 10)
        val sa = s.finish()
        assertEquals(expected.toInt(), sa.size)
        assertTrue("peak ${peak(sa)}", abs(48_000 - peak(sa)) <= 1)
    }

    @Test
    fun theShortsAreHalfTheFloatsAndKeepTheSamplesAtTheirIndexes() {
        val seconds = 60 * 30
        assertEquals(2, java.lang.Short.BYTES)
        val s = ShortSink(seconds * 16_000L, 0)
        assertEquals(seconds * 16_000, s.capacity)
        assertEquals(seconds * 16_000L * 2, s.capacity * 2L)
        val one = floatArrayOf(0.5f, -0.5f, 1.5f, -1.5f)
        s.add(one, 4)
        val d = s.finish()
        assertEquals(16384, d[0].toInt())
        assertEquals(-16384, d[1].toInt())
        // Out of range is clamped, not wrapped.
        assertEquals(32767, d[2].toInt())
        assertEquals(-32768, d[3].toInt())
    }
}
