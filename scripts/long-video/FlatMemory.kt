package com.elad.faceblur.subs

import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * The flat-memory proof of docs/specs/long-video.md (test 2). Streams [hours] hours (default 3) of synthetic sound through
 * PcmFile's writer and its envelope, then reads it back in the chunk windows the transcription uses. Run it with a small heap
 * (-Xmx64m): it must finish, and the heap in use after each stage stays about the same whatever the length.
 *
 * scripts/long-video/flat-memory.sh compiles and runs it.
 */
fun main(args: Array<String>) {
    val hours = args.getOrNull(0)?.toDouble() ?: 3.0
    val dir = File(args.getOrNull(1) ?: System.getProperty("java.io.tmpdir"), "flatmem-" + System.nanoTime()).also { it.mkdirs() }
    val frames = (hours * 3600 * PcmFile.RATE).toLong()
    val rt = Runtime.getRuntime()
    fun used(): Long { System.gc(); return (rt.totalMemory() - rt.freeMemory()) / (1 shl 20) }
    val before = used()
    println("heap max ${rt.maxMemory() shr 20} MB, in use before: $before MB, sound: $hours h = ${frames * 2 shr 20} MB on disk")
    var peak = before
    try {
        val w = PcmFile.create(dir, "long")
        val buf = FloatArray(4096)
        var at = 0L
        while (at < frames) {
            val n = minOf(buf.size.toLong(), frames - at).toInt()
            for (i in 0 until n) {
                val t = (at + i).toDouble()
                buf[i] = (0.3 * sin(2 * PI * 220.0 * t / PcmFile.RATE) * (0.5 + 0.5 * sin(2 * PI * t / 90_000))).toFloat()
            }
            w.write(buf, n)
            at += n
            if (at % (PcmFile.RATE.toLong() * 1800) < buf.size) peak = maxOf(peak, used())
        }
        val f = w.finish()
        val afterWrite = used()
        peak = maxOf(peak, afterWrite)
        println("written ${f.frames} frames; heap after writing: $afterWrite MB")
        val env = f.envelope()
        println("envelope: ${env.size} steps (${env.size * 4 shr 10} KB); heap: ${used()} MB")
        // The chunk windows of the plan: 300 s own + 4 s each side.
        var chunks = 0
        var s = 0L
        val own = 300L * PcmFile.RATE
        val ctx = 4L * PcmFile.RATE
        var sum = 0.0
        while (s < f.frames) {
            val a = maxOf(0, s - ctx)
            val b = minOf(f.frames, s + own + ctx)
            val x = f.read(a, (b - a).toInt())
            sum += x[x.size / 2]
            chunks++
            if (chunks % 5 == 0) peak = maxOf(peak, used())
            s += own
        }
        // A pass over all of it in blocks (what the loudness and the bleep levels do).
        var seen = 0L
        f.blocks(1 shl 16) { _, _, n -> seen += n }
        check(seen == f.frames) { "blocks saw $seen of ${f.frames}" }
        // The readers of commit 3: loudness as a stream, the bleep levels from windows, the pause finder from the envelope.
        val lufs = com.elad.faceblur.audio.Loudness.measure(f)
        peak = maxOf(peak, used())
        val bleeps = (0 until 200).map { longArrayOf(it * 50_000L, it * 50_000L + 600) }
        val lv = com.elad.faceblur.audio.BleepLevel.levels(f, bleeps, 1f)
        val pauses = com.elad.faceblur.edit.SilenceFinder.find(env, 700, emptyList())
        println("loudness $lufs LUFS, ${lv.size} bleep levels, ${pauses.size} pauses")
        val end = used()
        peak = maxOf(peak, end)
        println("$chunks chunk windows read, ${seen} samples in blocks; heap at the end: $end MB; peak seen: $peak MB")
        val growth = peak - before
        println("growth over the start: $growth MB")
        if (growth > 40) { println("FAIL: the heap grew with the length"); System.exit(1) }
        println("PASS: flat")
    } finally {
        dir.deleteRecursively()
    }
}
