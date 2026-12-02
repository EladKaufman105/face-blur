package com.elad.faceblur.subs

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Decodes a video's audio track to 16 kHz mono float PCM, as Whisper wants it.
 *
 * The decode is a stream: each decoded buffer is averaged to mono and resampled to [outRate] at once, and goes into one array that
 * was sized from the track's duration. So the memory is the result and a few small buffers, and never the track at its own rate
 * (48 kHz stereo is 11.5 MB a minute as floats, and the growing list doubled it). The result is 3.8 MB a minute as floats (230 MB
 * for an hour) or 1.9 MB a minute as 16-bit ([decode16]: what the subtitles and the speakers use, 115 MB for an hour).
 */
object AudioDecoder {
    const val RATE = 16_000

    /** The sound is too long to hold in memory on this device (or the device ran out while decoding it). */
    class TooLongException(cause: Throwable? = null) : Exception("audio too long for this device", cause)

    /** Whether [frames] samples of [bytesEach] bytes fit in the heap (after a garbage collection if the first look says no). */
    fun fits(frames: Long, bytesEach: Int): Boolean = HeapCheck.canHold(frames * bytesEach)

    /**
     * @param maxSec keep only the first [maxSec] seconds of the sound (0: all of it), and stop decoding there.
     * @return samples at [outRate], or null if the video has no audio.
     * @throws TooLongException if the result would not fit in memory.
     */
    fun decode(context: Context, uri: Uri, isActive: () -> Boolean, outRate: Int = RATE, maxSec: Double = 0.0, onProgress: (Float) -> Unit): FloatArray? =
        decode({ it.setDataSource(context, uri, null) }, isActive, outRate, maxSec, onProgress,
            { e, l -> PcmSink(e, l, outRate, guard = { b -> HeapCheck.canHold(b) }) }, 4, PcmSink::finish)

    /** As [decode] at 16 kHz, kept as 16-bit samples (half the memory), for the subtitles and the speakers. */
    fun decode16(context: Context, uri: Uri, isActive: () -> Boolean, onProgress: (Float) -> Unit): Pcm16? =
        decode({ it.setDataSource(context, uri, null) }, isActive, RATE, 0.0, onProgress,
            { e, l -> ShortSink(e, l, RATE, guard = { b -> HeapCheck.canHold(b) }) }, 2) { Pcm16(it.finish()) }

    /** A sound in the app's assets (stored uncompressed in the APK), mono at [outRate]. */
    fun decodeAsset(context: Context, path: String, outRate: Int): FloatArray? =
        context.assets.openFd(path).use { fd ->
            decode({ it.setDataSource(fd) }, { true }, outRate, 0.0, {}, { e, l -> PcmSink(e, l, outRate) }, 4, PcmSink::finish)
        }

    /** Runs [alloc] and, if the heap is out, collects garbage and tries once more (the first failure may be garbage not yet collected). */
    private fun <S> allocRetry(alloc: () -> S): S = try {
        alloc()
    } catch (e: OutOfMemoryError) {
        System.gc()
        try { alloc() } catch (e2: OutOfMemoryError) { throw TooLongException(e2) }
    }

    private fun <S : SampleSink, R> decode(
        source: (MediaExtractor) -> Unit,
        isActive: () -> Boolean,
        outRate: Int,
        maxSec: Double,
        onProgress: (Float) -> Unit,
        newSink: (expected: Long, limit: Long) -> S,
        bytesEach: Int,
        finish: (S) -> R,
    ): R? {
        val ex = MediaExtractor()
        try {
            source(ex)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val limit = (maxSec * outRate).toLong()
            val expected = if (durUs > 0) Math.round(durUs / 1_000_000.0 * outRate) else 0L
            // The need is exact (the one array of the result: mono at the out rate, whatever the track's own rate and channels are).
            if (expected > 0 && limit == 0L && !fits(expected, bytesEach)) throw TooLongException()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val sink = allocRetry { newSink(expected, limit) }
            var rs: StreamResampler? = null
            var mono = FloatArray(0)
            val toSink = StreamResampler.Out { a, n -> sink.add(a, n) }
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            try {
                while (!outputDone) {
                    if (!isActive()) return null
                    if (sink.full) break
                    if (!inputDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = codec.getInputBuffer(i)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                                if (durUs > 0) onProgress((ex.sampleTime.toFloat() / durUs).coerceIn(0f, 1f))
                                ex.advance()
                            }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                        o >= 0 -> {
                            val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            // A change of rate in the middle (rare): what the old filter holds is flushed first.
                            var cur = rs
                            if (cur == null || cur.inRate != rate) {
                                cur?.end(toSink)
                                cur = StreamResampler(rate, outRate)
                                rs = cur
                            }
                            val frames = (if (floatPcm) buf.remaining() / 4 else buf.remaining() / 2) / max(1, channels)
                            if (mono.size < frames) mono = FloatArray(frames)
                            if (floatPcm) {
                                val fb = buf.asFloatBuffer()
                                for (f in 0 until frames) {
                                    var s = 0f
                                    for (c in 0 until channels) s += fb.get()
                                    mono[f] = s / channels
                                }
                            } else {
                                val sb = buf.asShortBuffer()
                                for (f in 0 until frames) {
                                    var s = 0f
                                    for (c in 0 until channels) s += sb.get()
                                    mono[f] = s / channels / 32768f
                                }
                            }
                            cur.push(mono, frames, toSink)
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            } finally {
                codec.stop()
                codec.release()
            }
            if (!sink.full) rs?.end(toSink)
            return finish(sink)
        } catch (e: OutOfMemoryError) {
            throw TooLongException(e)
        } finally {
            ex.release()
        }
    }

    /** Resampling of a short sound (the same filter as the stream's, as the web's `resample.ts`). */
    fun resample(x: FloatArray, from: Int, to: Int): FloatArray = StreamResampler.resample(x, from, to)
}
