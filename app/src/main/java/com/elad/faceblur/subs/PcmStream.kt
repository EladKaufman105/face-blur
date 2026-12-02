package com.elad.faceblur.subs

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mono resampling in a stream, with a proper low-pass: a Kaiser-windowed sinc as a polyphase filter (one precomputed kernel per
 * output phase). The same filter as the web's `web/src/lib/resample.ts` (pass band to 0.875 of the new Nyquist, stop band from
 * 1.0 at about -60 dB, unit gain at DC), so the two platforms hear the same 16 kHz sound. The sound comes in chunks and nothing
 * but the last few hundred samples is kept. Pure (no Android classes), so it runs in the JVM unit tests.
 */
class StreamResampler(val inRate: Int, val outRate: Int) {
    /** Where the resampled samples go: [n] samples of [a], valid only during the call. */
    fun interface Out {
        fun accept(a: FloatArray, n: Int)
    }

    private val r = inRate.toDouble() / outRate
    private val hw: Int
    private val taps: Int
    private val phases: Int
    private val exact: Boolean
    private val step: Long
    private val table: FloatArray

    /** Input not yet fully used (starting with [hw] zeros: the sound before its start), and the input index of its first sample. */
    private var carry: FloatArray
    private var carryLen: Int
    private var carryStart: Long
    private var work = FloatArray(0)
    private var outBuf = FloatArray(0)
    private var k = 0L
    private var total = 0L

    init {
        val low = min(inRate, outRate)
        val fc = 0.5 * low * (1 - TRANS) / inRate
        val delta = TRANS * low / inRate
        hw = max(4, ceil((ATTEN - 7.95) / (14.36 * delta) / 2).toInt())
        taps = 2 * hw
        val g = gcd(inRate, outRate)
        exact = outRate / g <= MAX_PHASES
        phases = if (exact) outRate / g else MAX_PHASES
        step = (inRate / g).toLong()
        table = FloatArray(phases * taps)
        for (ph in 0 until phases) {
            val frac = ph.toDouble() / phases
            var sum = 0.0
            val row = ph * taps
            val v = DoubleArray(taps)
            for (j in 0 until taps) {
                val t = j - hw + 1 - frac
                val x = 2 * PI * fc * t
                val u = t / hw
                val w = if (abs(u) >= 1) 0.0 else i0(BETA * sqrt(1 - u * u)) / i0(BETA)
                v[j] = 2 * fc * (if (abs(x) < 1e-9) 1.0 else sin(x) / x) * w
                sum += v[j]
            }
            // Unit gain at DC for every phase.
            for (j in 0 until taps) table[row + j] = (if (sum > 0) v[j] / sum else v[j]).toFloat()
        }
        carry = FloatArray(hw + 16)
        carryLen = hw
        carryStart = -hw.toLong()
    }

    /** Feeds the first [n] samples of [chunk]; what can be output so far goes to [out]. */
    fun push(chunk: FloatArray, n: Int, out: Out) {
        if (n <= 0) return
        if (inRate == outRate) { out.accept(chunk, n); return }
        total += n
        val len = carryLen + n
        if (work.size < len) work = FloatArray(len + len / 4)
        System.arraycopy(carry, 0, work, 0, carryLen)
        System.arraycopy(chunk, 0, work, carryLen, n)
        run(work, len, false, out)
    }

    /** The tail: the sound's end is padded with silence. */
    fun end(out: Out) {
        if (inRate == outRate) return
        val len = carryLen + hw + 1
        if (work.size < len) work = FloatArray(len)
        System.arraycopy(carry, 0, work, 0, carryLen)
        java.util.Arrays.fill(work, carryLen, len, 0f)
        run(work, len, true, out)
    }

    private fun run(buf: FloatArray, len: Int, last: Boolean, out: Out) {
        val first = carryStart
        val avail = first + len
        val est = ceil((avail - first) / r).toInt() + 4
        if (outBuf.size < est) outBuf = FloatArray(est)
        val ob = outBuf
        var n = 0
        var kk = k
        while (true) {
            val i0: Long
            var ph: Int
            if (exact) {
                val num = kk * step
                i0 = Math.floorDiv(num, phases.toLong())
                ph = (num - i0 * phases).toInt()
            } else {
                val p = kk * r
                var i = floor(p).toLong()
                ph = Math.round((p - i) * phases).toInt()
                if (ph >= phases) { ph = 0; i++ }
                i0 = i
            }
            // The outputs that exist: at the end up to the sound's last sample, else those whose whole kernel is here.
            if (if (last) i0 > total - 1 else i0 + hw >= avail) break
            val base = ph * taps
            val from = (i0 - hw + 1 - first).toInt()
            var acc = 0f
            for (j in 0 until taps) acc += buf[from + j] * table[base + j]
            ob[n++] = acc
            kk++
        }
        k = kk
        // Keep the input the next output still needs.
        val pos = if (exact) Math.floorDiv(kk * step, phases.toLong()) else floor(kk * r).toLong()
        val keepFrom = max(first, pos - hw + 1)
        val keepLen = (first + len - keepFrom).toInt()
        if (carry.size < keepLen) carry = FloatArray(keepLen + 16)
        System.arraycopy(buf, (keepFrom - first).toInt(), carry, 0, keepLen)
        carryLen = keepLen
        carryStart = keepFrom
        if (n > 0) out.accept(ob, n)
    }

    companion object {
        private const val ATTEN = 60.0
        private val BETA = if (ATTEN > 50) 0.1102 * (ATTEN - 8.7) else 0.5842 * (ATTEN - 21).pow(0.4) + 0.07886 * (ATTEN - 21)
        /** The transition band, as a fraction of the lower of the two rates: 1000 Hz at 16 kHz, from 7 to 8 kHz. */
        private const val TRANS = 1.0 / 16
        private const val MAX_PHASES = 1024

        private fun i0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            for (k in 1 until 60) {
                term *= (x / (2 * k)) * (x / (2 * k)); sum += term
                if (term < 1e-12 * sum) break
            }
            return sum
        }

        private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        /** All of [x] at [from] as one array at [to] (for short sounds and tests). */
        fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
            if (from == to || x.isEmpty()) return x
            // Sized from the input (the exact count is known for a whole short sound), so no second copy is made.
            val sink = PcmSink(Math.round(x.size.toDouble() * to / from), 0, to, exactLength = true)
            val rs = StreamResampler(from, to)
            val o = Out { a, n -> sink.add(a, n) }
            rs.push(x, x.size, o)
            rs.end(o)
            return sink.finish()
        }
    }
}

/** Where the decoder puts the mono samples it makes. */
interface SampleSink {
    /** [n] samples of [a] (valid only during the call). */
    fun add(a: FloatArray, n: Int)

    /** A limit was set and it is reached: no more is kept. */
    val full: Boolean
}

/**
 * Whether a block of memory can be allocated in the Java heap. The used memory the runtime reports counts garbage that was not yet
 * collected, so a refusal is only given after a collection and a second look. Pure: the numbers and the collection are given, so
 * it runs in the JVM unit tests.
 */
object HeapCheck {
    /** Kept free beyond the block: the codec's buffers, the resampler and the rest of the app's allocations while it is held. */
    const val HEADROOM = 16L shl 20

    /**
     * @param bytes the block to allocate (the exact need: the one array, nothing else is held at its size).
     * @param used the bytes in use now (garbage included); read again after [collect].
     * @param collect runs a garbage collection.
     */
    fun canHold(
        bytes: Long,
        maxMemory: Long = Runtime.getRuntime().maxMemory(),
        used: () -> Long = { Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } },
        collect: () -> Unit = { System.gc() },
    ): Boolean {
        if (bytes + HEADROOM <= maxMemory - used()) return true
        collect()
        return bytes + HEADROOM <= maxMemory - used()
    }
}

/**
 * Collects mono samples into one array that is allocated once, for [expected] samples (the track's duration times the rate), so
 * it never doubles: the only full-size array is the result.
 *
 * - [expected] 0 (unknown duration): the samples go into 1M-sample blocks and are joined at the end (one extra copy). Before each
 *   block, and before the join, [guard] is asked whether the memory is there; if not, [AudioDecoder.TooLongException] is thrown.
 * - [limit] above 0: at most that many samples are kept; the rest is dropped (for a clip taken from a long file).
 * - Otherwise the result has exactly [expected] samples when the real count is within [TOLERANCE_MS] of it (a codec's padding):
 *   the missing tail stays silent, an extra tail is dropped. Beyond that, the extra is kept in blocks and the result is joined
 *   to the real length (one extra copy: rare, since the duration of a track is almost always right).
 * - [exactLength]: the result is always as long as the samples given (a short sound whose size is only a close estimate).
 */
class PcmSink(
    private val expected: Long,
    private val limit: Long,
    private val rate: Int = 16_000,
    private val exactLength: Boolean = false,
    private val guard: (bytes: Long) -> Boolean = { true },
) : SampleSink {
    private val cap: Long = when {
        limit > 0 && expected > 0 -> minOf(limit, expected)
        limit > 0 -> limit
        else -> expected
    }
    private var main: FloatArray = if (cap > 0) FloatArray(Math.toIntExact(cap)) else FloatArray(0)
    private var n = 0
    private var blocks: ArrayList<FloatArray>? = null
    private var blockFill = 0
    private var spilled = 0L

    /** Samples kept so far. */
    val count: Long get() = n.toLong() + spilled

    /** The limit is reached: no more is kept. */
    override val full: Boolean get() = limit > 0 && n.toLong() >= cap

    /** The size of the one array held (its capacity), in samples. */
    val capacity: Int get() = main.size

    override fun add(a: FloatArray, n: Int) {
        var from = 0
        var left = n
        if (this.n < main.size) {
            val c = minOf(left, main.size - this.n)
            System.arraycopy(a, 0, main, this.n, c)
            this.n += c; from += c; left -= c
        }
        if (left <= 0 || limit > 0) return
        val bl = blocks ?: ArrayList<FloatArray>().also { blocks = it }
        while (left > 0) {
            if (bl.isEmpty() || blockFill == BLOCK) {
                if (!guard(BLOCK * 4L)) throw AudioDecoder.TooLongException()
                bl += FloatArray(BLOCK); blockFill = 0
            }
            val c = minOf(left, BLOCK - blockFill)
            System.arraycopy(a, from, bl.last(), blockFill, c)
            blockFill += c; from += c; left -= c; spilled += c
        }
    }

    fun finish(): FloatArray {
        val tol = rate * TOLERANCE_MS / 1000L
        val bl = blocks
        if (limit > 0) return if (n == main.size) main else main.copyOf(n)
        if (bl == null || bl.isEmpty()) {
            if (n == main.size) return main
            if (!exactLength && cap > 0 && main.size - n <= tol) return main
            return main.copyOf(n)
        }
        if (!exactLength && cap > 0 && spilled <= tol) { blocks = null; return main }
        if (!guard((n + spilled) * 4)) throw AudioDecoder.TooLongException()
        val out = main.copyOf(Math.toIntExact(n + spilled))
        var at = n
        for ((i, b) in bl.withIndex()) {
            val c = if (i == bl.size - 1) blockFill else BLOCK
            System.arraycopy(b, 0, out, at, c); at += c
        }
        blocks = null
        return out
    }

    companion object {
        const val BLOCK = 1 shl 20
        const val TOLERANCE_MS = 250L
    }
}

/**
 * The same as [PcmSink], but the samples are kept as 16-bit integers (2 bytes a sample, half of the floats: 1.9 MB a minute at
 * 16 kHz, 115 MB for an hour). The sample at index i is the same one [PcmSink] would keep at i, so times do not move; only the
 * value is rounded to 1/32768 (the decoder's own sound is 16-bit for most codecs, and Whisper does not hear it).
 */
class ShortSink(
    private val expected: Long,
    private val limit: Long,
    private val rate: Int = 16_000,
    private val guard: (bytes: Long) -> Boolean = { true },
) : SampleSink {
    private val cap: Long = when {
        limit > 0 && expected > 0 -> minOf(limit, expected)
        limit > 0 -> limit
        else -> expected
    }
    private var main: ShortArray = if (cap > 0) ShortArray(Math.toIntExact(cap)) else ShortArray(0)
    private var n = 0
    private var blocks: ArrayList<ShortArray>? = null
    private var blockFill = 0
    private var spilled = 0L

    val count: Long get() = n.toLong() + spilled
    override val full: Boolean get() = limit > 0 && n.toLong() >= cap
    val capacity: Int get() = main.size

    override fun add(a: FloatArray, n: Int) {
        var from = 0
        var left = n
        if (this.n < main.size) {
            val c = minOf(left, main.size - this.n)
            for (i in 0 until c) main[this.n + i] = toShort(a[i])
            this.n += c; from += c; left -= c
        }
        if (left <= 0 || limit > 0) return
        val bl = blocks ?: ArrayList<ShortArray>().also { blocks = it }
        while (left > 0) {
            if (bl.isEmpty() || blockFill == BLOCK) {
                if (!guard(BLOCK * 2L)) throw AudioDecoder.TooLongException()
                bl += ShortArray(BLOCK); blockFill = 0
            }
            val c = minOf(left, BLOCK - blockFill)
            val b = bl.last()
            for (i in 0 until c) b[blockFill + i] = toShort(a[from + i])
            blockFill += c; from += c; left -= c; spilled += c
        }
    }

    fun finish(): ShortArray {
        val tol = rate * PcmSink.TOLERANCE_MS / 1000L
        val bl = blocks
        if (limit > 0) return if (n == main.size) main else main.copyOf(n)
        if (bl == null || bl.isEmpty()) {
            if (cap > 0 && (n == main.size || main.size - n <= tol)) return main
            return main.copyOf(n)
        }
        if (cap > 0 && spilled <= tol) { blocks = null; return main }
        if (!guard((n + spilled) * 2)) throw AudioDecoder.TooLongException()
        val out = main.copyOf(Math.toIntExact(n + spilled))
        var at = n
        for ((i, b) in bl.withIndex()) {
            val c = if (i == bl.size - 1) blockFill else BLOCK
            System.arraycopy(b, 0, out, at, c); at += c
        }
        blocks = null
        return out
    }

    companion object {
        const val BLOCK = PcmSink.BLOCK

        fun toShort(x: Float): Short = Math.round(x * 32768f).coerceIn(-32768, 32767).toShort()
    }
}

/** A decoded 16 kHz mono track held as 16-bit samples: half the memory of floats. Index i is the sample at i / 16000 s. */
class Pcm16(val data: ShortArray) {
    val size: Int get() = data.size

    /** The samples [from] until [to] as floats in -1..1 (a window: the only floats made of it). */
    fun floats(from: Int = 0, to: Int = data.size): FloatArray = FloatArray(to - from) { data[from + it] / 32768f }
}
