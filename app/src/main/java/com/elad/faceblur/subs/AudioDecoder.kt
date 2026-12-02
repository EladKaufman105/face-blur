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
 * was sized from the track's duration. So the memory is the result (3.8 MB a minute at 16 kHz, 230 MB for an hour) and a few
 * small buffers, and never the track at its own rate (48 kHz stereo is 11.5 MB a minute as floats, and the growing list doubled it).
 */
object AudioDecoder {
    const val RATE = 16_000

    /** The sound is too long to hold in memory on this device (or the device ran out while decoding it). */
    class TooLongException(cause: Throwable? = null) : Exception("audio too long for this device", cause)

    fun fits(frames: Long): Boolean = PcmSink.fits(frames)

    /**
     * @param maxSec keep only the first [maxSec] seconds of the sound (0: all of it), and stop decoding there.
     * @return samples at [outRate], or null if the video has no audio.
     * @throws TooLongException if the result would not fit in memory.
     */
    fun decode(context: Context, uri: Uri, isActive: () -> Boolean, outRate: Int = RATE, maxSec: Double = 0.0, onProgress: (Float) -> Unit): FloatArray? =
        decode({ it.setDataSource(context, uri, null) }, isActive, outRate, maxSec, onProgress)

    /** A sound in the app's assets (stored uncompressed in the APK), mono at [outRate]. */
    fun decodeAsset(context: Context, path: String, outRate: Int): FloatArray? =
        context.assets.openFd(path).use { fd -> decode({ it.setDataSource(fd) }, { true }, outRate, 0.0) {} }

    private fun decode(source: (MediaExtractor) -> Unit, isActive: () -> Boolean, outRate: Int, maxSec: Double, onProgress: (Float) -> Unit): FloatArray? {
        var sink: PcmSink? = null
        val ok = decodeCore(
            source, isActive, outRate, (maxSec * outRate).toLong(), onProgress,
            open = { expected, limit, _ ->
                if (expected > 0 && limit == 0L && !fits(expected)) throw TooLongException()
                val made = try { PcmSink(expected, limit, outRate) } catch (e: OutOfMemoryError) { throw TooLongException(e) }
                sink = made
                made
            },
        )
        return if (ok) sink!!.finish() else null
    }

    /** The system's name for what a video's audio is (its size and time of change), for [PcmFile.keyOf]. */
    private fun stamp(context: Context, uri: Uri): Pair<Long, Long> {
        var size = 0L
        var modified = 0L
        try {
            if (uri.scheme == "file") {
                val f = java.io.File(uri.path ?: "")
                size = f.length(); modified = f.lastModified()
            } else {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                        val mi = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        if (mi >= 0 && !c.isNull(mi)) modified = c.getLong(mi)
                    }
                }
            }
        } catch (_: Exception) {}
        return size to modified
    }

    /** The folder of decoded sounds. The system may clear it whenever it likes: [decodeToFile] decodes again when a file is gone. */
    fun soundDir(context: Context) = java.io.File(context.cacheDir, "sound")

    /** The audio track's duration in microseconds (0 if unknown), or -1 if the video has no audio. */
    fun trackDurationUs(context: Context, uri: Uri): Long {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val t = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return -1
            val f = ex.getTrackFormat(t)
            return if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
        } finally {
            ex.release()
        }
    }

    /** The sound of [uri] if it is already decoded and whole in the cache, else null (no decoding). */
    fun cachedFile(context: Context, uri: Uri): PcmFile? {
        val durUs = try { trackDurationUs(context, uri) } catch (_: Exception) { return null }
        if (durUs < 0) return null
        val (size, mod) = stamp(context, uri)
        return PcmFile.open(soundDir(context), PcmFile.keyOf(uri.toString(), size, mod, durUs))
    }

    /** The key a decoded sound of [uri] would have (what the journal remembers), or null if it has no audio. */
    fun fileKey(context: Context, uri: Uri): String? {
        val durUs = try { trackDurationUs(context, uri) } catch (_: Exception) { return null }
        if (durUs < 0) return null
        val (size, mod) = stamp(context, uri)
        return PcmFile.keyOf(uri.toString(), size, mod, durUs)
    }

    /**
     * Decodes the audio track of [uri] into a [PcmFile] in the cache (mono, 16 kHz, 16-bit: the memory is the codec's own buffers and
     * the heap stays flat whatever the length), or finds it already there. Returns null if the video has no audio.
     * @throws NotEnoughStorageException when the free space is under 1.5 times the file.
     * @throws kotlinx.coroutines.CancellationException when [isActive] turns false (the partial file is deleted).
     */
    fun decodeToFile(context: Context, uri: Uri, isActive: () -> Boolean, onProgress: (Float) -> Unit): PcmFile? {
        val dir = soundDir(context)
        val durUs = try { trackDurationUs(context, uri) } catch (e: java.io.IOException) { return null }
        if (durUs < 0) return null
        val (size, mod) = stamp(context, uri)
        val key = PcmFile.keyOf(uri.toString(), size, mod, durUs)
        PcmFile.open(dir, key)?.let { onProgress(1f); return it }
        // One decode of a key at a time in this process (the bleep levels, the subtitles and the service can ask together): the
        // others wait, then find the finished file. Waiting still honours a stop.
        val lock = locks.getOrPut(key) { java.util.concurrent.locks.ReentrantLock() }
        while (!lock.tryLock(200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            if (!isActive()) throw kotlinx.coroutines.CancellationException("sound decode stopped")
        }
        try {
            PcmFile.open(dir, key)?.let { onProgress(1f); return it }
            return decodeLocked(context, uri, dir, key, isActive, onProgress)
        } finally {
            lock.unlock()
        }
    }

    private val locks = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.locks.ReentrantLock>()

    private fun decodeLocked(context: Context, uri: Uri, dir: java.io.File, key: String, isActive: () -> Boolean, onProgress: (Float) -> Unit): PcmFile? {
        PcmFile.sweepKeeping(dir, SoundCleanup.inUse() + key, SWEEP_AGE_MS, SWEEP_BYTES)
        var writer: PcmFile.Writer? = null
        var result: PcmFile? = null
        try {
            val ok = decodeCore(
                { it.setDataSource(context, uri, null) }, isActive, RATE, 0L, onProgress,
                open = { expected, _, _ ->
                    if (expected > 0) {
                        val need = PcmFile.bytesFor(expected)
                        dir.mkdirs()
                        val free = dir.usableSpace
                        if (!PcmFile.enoughSpace(free, expected)) throw NotEnoughStorageException(need, free)
                    }
                    FileSink(PcmFile.create(dir, key, RATE).also { writer = it })
                },
            )
            if (!ok) {
                writer?.abort()
                if (!isActive()) throw kotlinx.coroutines.CancellationException("sound decode stopped")
                return null
            }
            result = writer?.finish()
            return result
        } catch (e: Throwable) {
            if (result == null) writer?.abort()
            throw e
        }
    }

    /** The free storage is under what the decoded sound needs (1.5 times its size): [needBytes] and [freeBytes] say how much. */
    class NotEnoughStorageException(val needBytes: Long, val freeBytes: Long) : Exception("not enough storage for the sound")

    private const val SWEEP_AGE_MS = 6 * 3600_000L
    const val SWEEP_BYTES = 1_000_000_000L

    /**
     * The decode loop shared by the array and the file versions: [open] makes the [SampleSink] once the track is known (given the
     * expected sample count, the limit, and the duration in microseconds). Returns false if it was stopped by [isActive] or the track
     * is missing; true when the sink holds the whole sound.
     */
    private fun decodeCore(
        source: (MediaExtractor) -> Unit,
        isActive: () -> Boolean,
        outRate: Int,
        limit: Long,
        onProgress: (Float) -> Unit,
        open: (expected: Long, limit: Long, durUs: Long) -> SampleSink,
    ): Boolean {
        val ex = MediaExtractor()
        try {
            source(ex)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val expected = if (durUs > 0) Math.round(durUs / 1_000_000.0 * outRate) else 0L
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val sink = open(expected, limit, durUs)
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
                    if (!isActive()) return false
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
            return true
        } catch (e: OutOfMemoryError) {
            throw TooLongException(e)
        } finally {
            ex.release()
        }
    }

    /** Resampling of a short sound (the same filter as the stream's, as the web's `resample.ts`). */
    fun resample(x: FloatArray, from: Int, to: Int): FloatArray = StreamResampler.resample(x, from, to)
}
