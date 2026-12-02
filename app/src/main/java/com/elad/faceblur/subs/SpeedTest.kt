package com.elad.faceblur.subs

import kotlin.math.abs

/**
 * The speed test (docs/specs/long-video.md, section 7, phase 0): a hidden developer screen (Settings > About) that runs variants of
 * the speech run on a 60 s excerpt and writes a short report to read, copy or share. Nothing here changes how a normal run works.
 * This file is pure (the report, the variants, the agreement); [SpeedRunner] is the part that runs Whisper.
 *
 * Privacy: the report holds numbers and the phone's description. No video name, no transcript, no word of the speech.
 */
object SpeedAgreement {
    /** How a variant's words compare with the reference run: [equalPct] of the words the same within [WINDOW_MS], and the start-time differences of those. */
    class Result(val equalPct: Double, val medianMs: Long, val p95Ms: Long, val words: Int, val refWords: Int)

    const val WINDOW_MS = 1000L

    /** Pairs each reference word with the same word (letters and digits, any case) of [other] nearest in time and within [WINDOW_MS], one to one. */
    fun compare(ref: List<RawWord>, other: List<RawWord>): Result {
        val taken = BooleanArray(other.size)
        val diffs = ArrayList<Long>()
        for (w in ref) {
            val n = WordMerge.norm(w.text)
            var best = -1
            var bd = Long.MAX_VALUE
            for (j in other.indices) {
                if (taken[j] || WordMerge.norm(other[j].text) != n) continue
                val d = abs(other[j].startMs - w.startMs)
                if (d <= WINDOW_MS && d < bd) { bd = d; best = j }
            }
            if (best >= 0) { taken[best] = true; diffs += bd }
        }
        diffs.sort()
        fun q(p: Double) = if (diffs.isEmpty()) 0L else diffs[((diffs.size - 1) * p).toInt()]
        val denom = maxOf(ref.size, other.size).coerceAtLeast(1)
        return Result(100.0 * diffs.size / denom, q(0.5), q(0.95), other.size, ref.size)
    }
}

/** One thing to run: how the model is loaded ([mode]: 0 = as the app does, 1 = flash attention and no word timing, 2 = word timing on), threads, beam and the length of the sound. */
class SpeedVariant(val label: String, val mode: Int, val threads: Int, val beam: Int, val windowSec: Int = 60, val audioCtx: Int = 0) {
    companion object {
        /**
         * The variants of one model on a phone with [cpus] cores whose normal thread count is [normalThreads]. The first is the reference
         * (what a run does today). [quick] keeps four of them.
         */
        fun list(cpus: Int, normalThreads: Int, quick: Boolean): List<SpeedVariant> {
            val out = ArrayList<SpeedVariant>()
            out += SpeedVariant("today ($normalThreads threads, beam 3, word timing)", 2, normalThreads, 3)
            out += SpeedVariant("no word timing, flash attention", 1, normalThreads, 3)
            out += SpeedVariant("beam 1, word timing", 2, normalThreads, 1)
            if (!quick) {
                for (t in listOf(4, 6, 8, cpus).distinct().filter { it in 1..cpus && it != normalThreads }) {
                    out += SpeedVariant("$t threads, beam 3, word timing", 2, t, 3)
                }
                out += SpeedVariant("beam 1, no word timing, flash attention", 1, normalThreads, 1)
                // The cheap single-window alignment: 10 s with an audio context of a third of Whisper's 1500 frames.
                out += SpeedVariant("10 s window, audio context 500, word timing", 2, normalThreads, 3, windowSec = 10, audioCtx = 500)
            } else {
                out += SpeedVariant("10 s window, audio context 500, word timing", 2, normalThreads, 3, windowSec = 10, audioCtx = 500)
            }
            return out
        }
    }
}

/** What one variant did. [error] is set when it could not run (the others go on). Times in ms, [speed] = seconds of work per second of sound. */
class SpeedRow(
    val model: String,
    val variant: String,
    val loadMs: Long,
    val encodeMs: Long,
    val decodeMs: Long,
    val otherMs: Long,
    val totalMs: Long,
    val speed: Double,
    val peakRssMb: Long,
    val words: Int,
    val agreement: SpeedAgreement.Result?,
    val error: String? = null,
)

object SpeedReport {
    /** The report text: the phone's header ([header] lines) then one block per row. No video name, no transcript. */
    fun format(header: List<Pair<String, String>>, rows: List<SpeedRow>): String {
        val sb = StringBuilder()
        sb.appendLine("ONIT speed test")
        for ((k, v) in header) sb.appendLine("$k: $v")
        var model = ""
        for (r in rows) {
            if (r.model != model) { model = r.model; sb.appendLine(); sb.appendLine("== ${r.model}") }
            if (r.error != null) { sb.appendLine("${r.variant}: failed: ${r.error}"); continue }
            val a = r.agreement
            sb.append("${r.variant}: speed %.2f".format(r.speed))
            sb.append(" | total %.1f s (load %.1f, encode %.1f, decode %.1f, rest %.1f)".format(r.totalMs / 1000.0, r.loadMs / 1000.0, r.encodeMs / 1000.0, r.decodeMs / 1000.0, r.otherMs / 1000.0))
            sb.append(" | peak RSS ${r.peakRssMb} MB | ${r.words} words")
            if (a != null) sb.append(" | same as reference %.1f%%, start diff median ${a.medianMs} ms, p95 ${a.p95Ms} ms".format(a.equalPct))
            sb.appendLine()
        }
        return sb.toString()
    }
}
