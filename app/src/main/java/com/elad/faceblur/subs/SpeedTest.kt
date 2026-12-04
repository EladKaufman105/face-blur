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

/**
 * One thing to run: how the model is loaded ([mode]: 0 = as the app does, 1 = flash attention and no word timing, 2 = word timing on),
 * threads, beam and the length of the sound. [cpu] is the CPU kernels' library to load for it (null: the one the app chose).
 */
class SpeedVariant(val label: String, val mode: Int, val threads: Int, val beam: Int, val windowSec: Int = 60, val audioCtx: Int = 0, val cpu: String? = null) {
    companion object {
        /** The kernels the app ran before it had a choice: dot product and fp16 arithmetic, no i8mm. */
        const val CPU_BASELINE = "android_armv8.2_2"

        /**
         * The thread counts that are "the fastest cores only", from the cores' top frequencies (kHz, one per core): the first group
         * (1 x 3.3 GHz -> 1), the first two (1 + 5 -> 6), and so on, ending with all of them. Cores of one frequency are one group.
         */
        fun coreGroups(freqs: List<Long>): List<Int> {
            val out = ArrayList<Int>()
            var n = 0
            for ((_, count) in freqs.groupingBy { it }.eachCount().toSortedMap(reverseOrder())) { n += count; out += n }
            return out
        }

        /**
         * The variants of one model on a phone with [cpus] cores whose normal thread count is [normalThreads]. The first is the reference
         * (what a run does today). [quick] keeps four of them. [cpuVariants] are the CPU kernels this phone can run (the first run uses the
         * one the app chose, the others are run with the same settings, so the report shows what the kernels alone change); [coreGroups]
         * are the "fastest cores only" thread counts ([coreGroups] of the frequencies); [inUse] is the kernels the first run uses.
         */
        fun list(cpus: Int, normalThreads: Int, quick: Boolean, cpuVariants: List<String> = emptyList(), groups: List<Int> = emptyList(), inUse: String? = null): List<SpeedVariant> {
            val out = ArrayList<SpeedVariant>()
            out += SpeedVariant("today ($normalThreads threads, beam 3, word timing)", 2, normalThreads, 3)
            out += SpeedVariant("no word timing, flash attention", 1, normalThreads, 3)
            out += SpeedVariant("beam 1, word timing", 2, normalThreads, 1)
            // The same model and settings with other CPU kernels: a quick run only the baseline the app had before, a full run every one.
            // The kernels already in use are the first run: not repeated.
            for (c in (if (quick) cpuVariants.filter { it == CPU_BASELINE } else cpuVariants).filter { it != inUse }) {
                out += SpeedVariant("CPU kernels $c ($normalThreads threads, beam 3, word timing)", 2, normalThreads, 3, cpu = c)
            }
            if (!quick) {
                // 4, 6 and 8 threads, every core, and each "fastest cores only" count.
                for (t in (listOf(4, 6, 8, cpus) + groups).distinct().sorted().filter { it in 1..cpus && it != normalThreads }) {
                    val only = if (t in groups && t < cpus) ", the $t fastest cores only" else ""
                    out += SpeedVariant("$t threads$only, beam 3, word timing", 2, t, 3)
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

/**
 * whisper.cpp's own timings, read from the text of its `whisper_print_timings` (WhisperNative.timingsLog). Pure.
 *
 * `whisper_get_timings` is not used: it returns the average per run ("per run" = one token, one window), not the total, so a decode of
 * thousands of tokens at 20 ms each read as "0.0 s". The printed lines carry the total and the run count: "decode time = 12345.67 ms / 380 runs".
 */
object WhisperTimings {
    /** Totals in ms. */
    class Totals(val sampleMs: Double, val encodeMs: Double, val decodeMs: Double, val batchdMs: Double, val promptMs: Double) {
        /**
         * The decoder's work: picking tokens (sample), the single-token steps (decode), the batched steps of a beam search (batchd) and the
         * prompt. Everything else of a run (the spectrogram, the word times, the joins) is "rest".
         */
        val decoderMs: Double get() = sampleMs + decodeMs + batchdMs + promptMs
    }

    private val LINE = Regex("""(sample|encode|decode|batchd|prompt) time =\s*([0-9]+(?:\.[0-9]+)?) ms""")

    /** The totals in [log], or null when it has no timing line at all (a phase missing counts as 0). */
    fun parse(log: String): Totals? {
        val found = HashMap<String, Double>()
        for (m in LINE.findAll(log)) found[m.groupValues[1]] = m.groupValues[2].toDouble()
        if (found.isEmpty()) return null
        fun g(k: String) = found[k] ?: 0.0
        return Totals(g("sample"), g("encode"), g("decode"), g("batchd"), g("prompt"))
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
    /** Seconds with one decimal; a negative time is one that could not be read: "n/a". */
    private fun sec(ms: Long): String = if (ms < 0) "n/a" else "%.1f".format(ms / 1000.0)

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
            sb.append(" | total %.1f s (load %.1f, encode %s, decode %s, rest %s)".format(r.totalMs / 1000.0, r.loadMs / 1000.0, sec(r.encodeMs), sec(r.decodeMs), sec(r.otherMs)))
            sb.append(" | peak RSS ${r.peakRssMb} MB | ${r.words} words")
            if (a != null) sb.append(" | same as reference %.1f%%, start diff median ${a.medianMs} ms, p95 ${a.p95Ms} ms".format(a.equalPct))
            sb.appendLine()
        }
        return sb.toString()
    }
}
