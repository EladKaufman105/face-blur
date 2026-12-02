package com.elad.faceblur.subs

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import kotlin.math.log10
import kotlin.math.max

/**
 * A decoded sound kept in a file, so the heap never holds it: mono, 16-bit little-endian, at [rate] (16 kHz for Whisper). An hour is
 * 115 MB on disk and about nothing in memory. Everything that needs the sound reads small windows from it ([read], [blocks]).
 *
 * File: a 32 byte header (magic, version, rate, frame count, `complete`), then the samples. A sidecar `<key>.env` holds the 20 ms
 * RMS envelope in dB (one float per 20 ms: 0.7 MB an hour) made while the sound was written, which is all the pause finder needs.
 * The file is written with `complete` 0 and set to 1 last, so a file whose writer was killed is never taken for a whole sound:
 * [open] deletes it. Pure (no Android classes), so it runs in the JVM unit tests.
 */
class PcmFile private constructor(val file: File, val rate: Int, val frames: Long) {
    val durationMs: Long get() = frames * 1000 / rate
    val seconds: Double get() = frames.toDouble() / rate

    private val envFile: File get() = envOf(file)

    @Volatile private var envCache: FloatArray? = null

    /** The 20 ms RMS envelope in dB ([STEP_MS] a step; the last partial step is left out, as the silence finder always did). */
    fun envelope(): FloatArray {
        envCache?.let { return it }
        val b = ByteBuffer.wrap(envFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        b.position(8)
        val out = FloatArray((b.remaining() / 4))
        b.asFloatBuffer().get(out)
        envCache = out
        return out
    }

    /** Up to [count] samples from [start] (fewer at the end of the sound; empty past it) as floats in -1..1. */
    fun read(start: Long, count: Int): FloatArray {
        val a = start.coerceIn(0, frames)
        val n = minOf(count.toLong(), frames - a).toInt().coerceAtLeast(0)
        val out = FloatArray(n)
        if (n == 0) return out
        RandomAccessFile(file, "r").use { raf -> readInto(raf.channel, a, out, 0, n) }
        return out
    }

    /** The samples of [fromMs, toMs) (clamped to the sound). */
    fun readMs(fromMs: Long, toMs: Long): FloatArray {
        val a = fromMs.coerceAtLeast(0) * rate / 1000
        val b = (toMs.coerceAtLeast(0) * rate / 1000).coerceAtLeast(a)
        return read(a, Math.toIntExact(b - a))
    }

    /**
     * All the sound in order, [size] samples at a time (the last block is shorter): [onBlock] gets the block's first sample index, an
     * array that is reused (valid only during the call) and the number of samples in it.
     */
    fun blocks(size: Int, onBlock: (start: Long, data: FloatArray, n: Int) -> Unit) {
        require(size > 0)
        val buf = FloatArray(size)
        RandomAccessFile(file, "r").use { raf ->
            val ch = raf.channel
            var at = 0L
            while (at < frames) {
                val n = minOf(size.toLong(), frames - at).toInt()
                readInto(ch, at, buf, 0, n)
                onBlock(at, buf, n)
                at += n
            }
        }
    }

    private fun readInto(ch: FileChannel, start: Long, dst: FloatArray, off: Int, n: Int) {
        val bb = ByteBuffer.allocate(IO_SAMPLES * 2).order(ByteOrder.LITTLE_ENDIAN)
        var done = 0
        while (done < n) {
            val c = minOf(IO_SAMPLES, n - done)
            bb.clear()
            bb.limit(c * 2)
            var pos = HEADER + (start + done) * 2
            while (bb.hasRemaining()) {
                val r = ch.read(bb, pos)
                if (r < 0) throw IOException("sound file ends early")
                pos += r
            }
            bb.flip()
            for (i in 0 until c) dst[off + done + i] = bb.short / 32768f
            done += c
        }
    }

    /** The file is still whole on disk (the system may clear the cache while the editor holds the handle). */
    fun alive(): Boolean = file.length() == HEADER + frames * 2 && envFile.exists()

    fun delete() {
        file.delete()
        envFile.delete()
    }

    /** Writes a sound sample by sample into a new file; [finish] makes it a whole [PcmFile]. */
    class Writer internal constructor(private val finalFile: File, private val rate: Int) {
        // Written under temporary names that no other decode shares, and renamed to the final ones only when whole (see [finish]):
        // another reader or decoder of the same key never sees, or deletes, a half-written file.
        private val tag = java.util.UUID.randomUUID().toString().take(8)
        private val file = File(finalFile.path + ".$tag.tmp")
        private val envTmp = File(envOf(finalFile).path + ".$tag.tmp")
        private val raf = RandomAccessFile(file, "rw")
        private val ch = raf.channel
        private val bb = ByteBuffer.allocate(IO_SAMPLES * 2).order(ByteOrder.LITTLE_ENDIAN)
        private val step = rate * STEP_MS / 1000
        private var env = FloatArray(1024)
        private var envN = 0
        private var sum = 0.0
        private var inStep = 0
        private var written = 0L
        private var closed = false

        init {
            raf.setLength(0)
            ch.write(header(rate, 0, false), 0)
            ch.position(HEADER)
        }

        /** The samples written so far. */
        val count: Long get() = written

        /** Appends the first [n] samples of [a] (floats in -1..1; others are clipped). */
        fun write(a: FloatArray, n: Int) {
            try {
                for (i in 0 until n) {
                    val s = Math.round(a[i] * 32768f).coerceIn(-32768, 32767).toShort()
                    if (!bb.hasRemaining()) flushBuf()
                    bb.putShort(s)
                    val v = s / 32768f
                    sum += v.toDouble() * v
                    if (++inStep == step) {
                        if (envN == env.size) env = env.copyOf(env.size * 2)
                        env[envN++] = (10 * log10(max(sum / step, 1e-10))).toFloat()
                        sum = 0.0
                        inStep = 0
                    }
                }
                written += n
            } catch (e: Throwable) {
                abort()
                throw e
            }
        }

        private fun flushBuf() {
            bb.flip()
            while (bb.hasRemaining()) ch.write(bb)
            bb.clear()
        }

        /** Seals the file: the envelope and the header with `complete` set are written, then both are renamed to their final names (envelope first). */
        fun finish(): PcmFile {
            try {
                flushBuf()
                val e = ByteBuffer.allocate(8 + envN * 4).order(ByteOrder.LITTLE_ENDIAN)
                e.putInt(ENV_MAGIC).putInt(envN)
                for (i in 0 until envN) e.putFloat(env[i])
                envTmp.writeBytes(e.array())
                ch.force(false)
                ch.write(header(rate, written, true), 0)
                ch.force(false)
                close()
                move(envTmp, envOf(finalFile))
                move(file, finalFile)
            } catch (t: Throwable) {
                abort()
                throw t
            }
            return PcmFile(finalFile, rate, written)
        }

        private fun move(from: File, to: File) {
            try {
                java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }

        /** Gives up: this writer's temporary files are deleted (a whole file of the same key that another decode made stays). */
        fun abort() {
            close()
            file.delete()
            envTmp.delete()
        }

        private fun close() {
            if (closed) return
            closed = true
            try { raf.close() } catch (_: IOException) {}
        }
    }

    companion object {
        const val RATE = 16_000
        const val HEADER = 32L
        const val STEP_MS = 20
        private const val MAGIC = 0x4F4E5043 // "ONPC"
        private const val ENV_MAGIC = 0x4F4E4556 // "ONEV"
        private const val VERSION = 1
        private const val IO_SAMPLES = 32 * 1024

        private fun header(rate: Int, frames: Long, complete: Boolean): ByteBuffer =
            ByteBuffer.allocate(HEADER.toInt()).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(MAGIC).putInt(VERSION).putInt(rate).putLong(frames).putInt(if (complete) 1 else 0)
                .also { it.position(0); it.limit(HEADER.toInt()) }

        private fun envOf(pcm: File) = File(pcm.parentFile, pcm.name.removeSuffix(".pcm") + ".env")

        fun fileOf(dir: File, key: String) = File(dir, "$key.pcm")

        /**
         * The name of a decoded sound: a hash of what identifies the video's audio, so the same video finds its file again and an
         * edited or replaced one does not.
         */
        fun keyOf(uri: String, size: Long, modifiedMs: Long, durationUs: Long): String {
            val d = MessageDigest.getInstance("SHA-256").digest("$uri|$size|$modifiedMs|$durationUs|v$VERSION".toByteArray())
            return d.take(12).joinToString("") { "%02x".format(it) }
        }

        /**
         * The finished sound for [key] in [dir], or null. A file without `complete`, with a wrong frame count or length, a wrong rate,
         * or without its envelope is deleted (a decode that was killed leaves such a file).
         */
        fun open(dir: File, key: String, rate: Int = RATE): PcmFile? {
            val f = fileOf(dir, key)
            if (!f.exists()) return null
            val ok = try {
                RandomAccessFile(f, "r").use { raf ->
                    val h = ByteBuffer.allocate(HEADER.toInt()).order(ByteOrder.LITTLE_ENDIAN)
                    raf.channel.read(h, 0)
                    h.flip()
                    if (h.remaining() < HEADER) null else {
                        val magic = h.int; val ver = h.int; val r = h.int; val frames = h.long; val complete = h.int
                        if (magic == MAGIC && ver == VERSION && r == rate && complete == 1 && frames >= 0 && raf.length() == HEADER + frames * 2) {
                            val e = envOf(f)
                            val steps = frames / (rate * STEP_MS / 1000)
                            if (e.exists() && e.length() == 8 + steps * 4) PcmFile(f, r, frames).also { f.setLastModified(System.currentTimeMillis()) } else null
                        } else null
                    }
                }
            } catch (_: IOException) { null }
            if (ok == null) { f.delete(); envOf(f).delete() }
            return ok
        }

        /** Starts a new sound for [key] in [dir] (made if needed) under temporary names; [Writer.finish] makes it the file of [key]. */
        fun create(dir: File, key: String, rate: Int = RATE): Writer {
            dir.mkdirs()
            return Writer(fileOf(dir, key), rate)
        }

        /** A temporary file that was not written to for this long is a dead decode's, and is swept; a fresh one is a decode that is running. */
        const val TMP_STALE_MS = 30 * 60 * 1000L

        /** Bytes the file of [frames] samples takes on disk, and the free space it needs: 1.5 times that. */
        fun bytesFor(frames: Long): Long = HEADER + frames * 2 + 8 + frames / (RATE * STEP_MS / 1000) * 4

        fun enoughSpace(freeBytes: Long, frames: Long): Boolean = freeBytes >= bytesFor(frames) * 3 / 2

        /**
         * Deletes the sound files in [dir] other than [keep] that were not used for [maxAgeMs], and then the oldest until the rest
         * is under [maxBytes]. The system may clear the cache whenever it likes, so every user decodes again when a file is gone.
         */
        fun sweep(dir: File, keep: String?, maxAgeMs: Long, maxBytes: Long, now: Long = System.currentTimeMillis()) =
            sweepKeeping(dir, setOfNotNull(keep), maxAgeMs, maxBytes, now)

        /** [sweep] that leaves every sound in [keep] alone (the ones in use: a running subtitle run's, the open editor's), also when the size cap is over. */
        fun sweepKeeping(dir: File, keep: Set<String>, maxAgeMs: Long, maxBytes: Long, now: Long = System.currentTimeMillis()) {
            val files = dir.listFiles() ?: return
            // Temporary files: a running decode keeps writing (its time is fresh); the stale ones are a dead decode's.
            for (f in files) if (f.name.endsWith(".tmp") && now - f.lastModified() > TMP_STALE_MS) f.delete()
            val all = files.filter { it.name.endsWith(".pcm") && it.nameWithoutExtension !in keep }
            var total = 0L
            val live = ArrayList<File>()
            for (f in all) {
                if (now - f.lastModified() > maxAgeMs) { f.delete(); envOf(f).delete() } else { live += f; total += f.length() }
            }
            for (f in live.sortedBy { it.lastModified() }) {
                if (total <= maxBytes) break
                total -= f.length()
                f.delete(); envOf(f).delete()
            }
        }

        /** Deletes the sound of [key] and its envelope (the project it belonged to is gone: the unbleeped voice must not stay). */
        fun remove(dir: File, key: String) {
            val f = fileOf(dir, key)
            f.delete()
            envOf(f).delete()
        }
    }
}
