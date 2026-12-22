package com.elad.faceblur.subs

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

/** Runs the [SpeedVariant]s of [SpeedTest.kt] with the real Whisper on a 60 s excerpt of a sound. Off the main thread. */
object SpeedRunner {
    /** The phone's description for the report header: no personal data. */
    fun header(context: Context, models: List<File>, thermalBefore: String, appVersion: String): List<Pair<String, String>> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val h = ArrayList<Pair<String, String>>()
        h += "Phone" to "${Build.MANUFACTURER} ${Build.MODEL}"
        h += "SoC" to (if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE)
        h += "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        h += "RAM" to "${mi.totalMem shr 20} MB"
        h += "ABI" to (Build.SUPPORTED_ABIS.firstOrNull() ?: "?")
        h += "CPU features" to cpuFeatures()
        h += "Cores" to coreLayout()
        h += "ggml" to WhisperNative.systemInfo().trim()
        val default = WhisperNative.defaultCpuVariant()
        h += "CPU variant" to default + (WhisperNative.cpuVariant().takeIf { it != default }?.let { " (loaded now: $it)" } ?: "") + (WhisperNative.cpuVariants().takeIf { it.isNotEmpty() }?.let { " (this phone can run: ${it.joinToString(", ")})" } ?: "")
        h += "App" to appVersion
        h += "Models" to models.joinToString(", ") { "${it.name} ${it.length()} bytes" }
        h += "Thermal before" to thermalBefore
        return h
    }

    private fun cpuFeatures(): String {
        val line = runCatching { File("/proc/cpuinfo").readLines().firstOrNull { it.startsWith("Features") } }.getOrNull() ?: return "unknown"
        val f = line.substringAfter(":").trim().split(Regex("\\s+")).toSet()
        val names = linkedMapOf("asimddp" to "dotprod", "i8mm" to "i8mm", "asimdhp" to "fp16", "fphp" to "fp16 scalar", "bf16" to "bf16", "sve" to "sve", "sve2" to "sve2", "sme" to "sme")
        return names.filter { it.key in f }.values.joinToString(" ").ifEmpty { "none of dotprod, i8mm, fp16, bf16, sve" }
    }

    /**
     * Each core's top frequency in kHz (those the phone tells). Read by cluster (`cpufreq/policy*`: the top frequency and `related_cpus`, which
     * stay there while a core of the cluster is offline), else core by core (an offline core has no `cpufreq` folder and is left out).
     */
    fun coreFreqs(): List<Long> {
        val byCluster = runCatching {
            File("/sys/devices/system/cpu/cpufreq").listFiles { f -> f.name.startsWith("policy") }.orEmpty().sortedBy { it.name }.flatMap { p ->
                val max = File(p, "cpuinfo_max_freq").readText().trim().toLong()
                val n = File(p, "related_cpus").readText().trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                List(n) { max }
            }
        }.getOrDefault(emptyList())
        if (byCluster.isNotEmpty()) return byCluster
        return (0 until Runtime.getRuntime().availableProcessors()).mapNotNull {
            runCatching { File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }
    }

    /** "1 x 3.3 GHz, 5 x 3.0 GHz, 2 x 2.2 GHz": the cores by their top frequency. */
    private fun coreLayout(): String {
        val freqs = coreFreqs()
        if (freqs.isEmpty()) return "${Runtime.getRuntime().availableProcessors()} cores"
        return freqs.groupingBy { it }.eachCount().toSortedMap(reverseOrder()).entries.joinToString(", ") { "${it.value} x %.2f GHz".format(it.key / 1e6) }
    }

    fun thermal(context: Context): String = runCatching {
        if (Build.VERSION.SDK_INT < 29) "n/a" else (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus.toString()
    }.getOrDefault("n/a")

    private fun peakRssMb(): Long = runCatching {
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") }?.filter { it.isDigit() }?.toLong()?.div(1024) ?: 0L
    }.getOrDefault(0L)

    /**
     * Runs every variant of [file] on [pcm] (16 kHz mono; the first [SpeedVariant.windowSec] seconds of it) and calls [onRow] with each
     * result. The first variant is the reference the others are compared with.
     */
    fun run(file: File, pcm: FloatArray, lang: String, variants: List<SpeedVariant>, isActive: () -> Boolean, onRow: (SpeedRow) -> Unit) {
        var reference: List<RawWord>? = null
        // The CPU kernels the app chose; a variant with none named of its own runs on these (the one before may have loaded others, and the
        // first row is "today": the app's kernels, not whatever is loaded).
        val chosen = WhisperNative.defaultCpuVariant()
        try {
            for (v in variants) {
                if (!isActive()) return
                val kernels = v.cpu ?: chosen
                if (kernels != WhisperNative.cpuVariant() && !WhisperNative.selectCpuVariant(kernels)) {
                    onRow(failed(file, v, "CPU kernels skipped: a model is in use (or $kernels did not load)")); continue
                }
                val samples = pcm.copyOf(minOf(pcm.size, v.windowSec * AudioDecoder.RATE))
                val t0 = SystemClock.elapsedRealtime()
                var h = 0L
                try {
                    h = if (v.mode == 0) WhisperNative.init(file.path) else WhisperNative.initMode(file.path, v.mode)
                    if (h == 0L) { onRow(failed(file, v, "model failed to load")); continue }
                    // A subtitle run that started meanwhile may have brought the app's kernels back: the row would not be of the kernels it names.
                    if (kernels != WhisperNative.cpuVariant()) { onRow(failed(file, v, "CPU kernels changed to ${WhisperNative.cpuVariant()} while the model loaded")); continue }
                    val loaded = SystemClock.elapsedRealtime()
                    WhisperNative.timingsLog(h)
                    val code = WhisperNative.transcribeOpts(h, samples, lang, v.threads, 1, null, v.beam, v.audioCtx, null)
                    val done = SystemClock.elapsedRealtime()
                    if (code != 0) { onRow(failed(file, v, "transcribe returned $code")); continue }
                    val t = WhisperTimings.parse(WhisperNative.timingsLog(h))
                    val words = WhisperWords.collect(h, lang).words
                    val total = done - loaded
                    val sec = samples.size / AudioDecoder.RATE.toDouble()
                    // Totals from whisper's own lines; "rest" below is what is left (spectrogram, word times, joins).
                    // -1: whisper's lines could not be read (the report says n/a).
                    val encode = t?.encodeMs?.toLong() ?: -1L
                    val decode = t?.decoderMs?.toLong() ?: -1L
                    val agree = if (reference == null) null else {
                        // The reference's words of the same stretch (a shorter window compares with the first seconds).
                        val limit = v.windowSec * 1000L
                        SpeedAgreement.compare(reference!!.filter { it.startMs < limit }, words)
                    }
                    if (reference == null) reference = words
                    onRow(SpeedRow(file.name, v.label, loaded - t0, encode, decode, if (t == null) -1L else (total - encode - decode).coerceAtLeast(0), total, total / 1000.0 / sec, peakRssMb(), words.size, agree))
                } catch (e: Throwable) {
                    onRow(failed(file, v, e.javaClass.simpleName))
                } finally {
                    if (h != 0L) WhisperNative.free(h)
                }
            }
        } finally {
            WhisperNative.restoreDefaultCpuVariant()
        }
    }

    private fun failed(file: File, v: SpeedVariant, why: String) = SpeedRow(file.name, v.label, 0, 0, 0, 0, 0, 0.0, peakRssMb(), 0, null, why)
}
