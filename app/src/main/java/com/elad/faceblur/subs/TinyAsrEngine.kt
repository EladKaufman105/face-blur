package com.elad.faceblur.subs

import org.json.JSONArray
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * tinyasr (Apache-2.0), its whole-file pass, one language per model: Arabic or Persian. [model] is the pack's gzipped .tzf;
 * the gzipped Silero VAD (MIT) sits beside it. Both are unpacked into [scratch] while the model loads.
 */
class TinyAsrEngine(private val model: File, private val threads: Int, private val scratch: File) : SteppedEngine() {
    override val kind = EngineKind.TINYASR

    private val lang = SpeechVariant.ofFile(model.name)?.speech.orEmpty()
    private var h = 0L

    override fun load() {
        val vad = File(model.parentFile, vadName(lang))
        if (!model.isFile || !vad.isFile) throw SubtitleEngine.ModelLoadException()
        val dir = File(scratch, "tinyasr-$lang")
        try {
            dir.mkdirs()
            val asr = unpack(model, File(dir, "model.tzf"))
            val silero = unpack(vad, File(dir, "vad.onnx"))
            h = TinyAsrNative.load(asr.path, silero.path, threads)
        } catch (e: java.io.IOException) {
            throw SubtitleEngine.ModelLoadException()
        } finally {
            dir.deleteRecursively()
        }
        if (h == 0L) throw SubtitleEngine.ModelLoadException()
    }

    private fun unpack(from: File, to: File): File {
        GZIPInputStream(from.inputStream().buffered(), 1 shl 16).use { i -> to.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
        return to
    }

    override suspend fun transcribe(samples: FloatArray, lang: String, onWindowProgress: (Float) -> Unit): WindowResult {
        if (h == 0L) throw SubtitleEngine.ModelLoadException()
        // Always the model's own language, never detected.
        val f = TinyAsrNative.fileNew(h, this.lang)
        if (f == 0L) error("tinyasr could not start")
        try {
            val words = ArrayList<RawWord>()
            fun drain() {
                while (true) {
                    val json = TinyAsrNative.fileNext(f) ?: break
                    parse(String(json, Charsets.UTF_8), words)
                }
            }
            steps(samples, onWindowProgress) { TinyAsrNative.filePush(f, it); drain() }
            TinyAsrNative.fileFinish(f)
            drain()
            return WindowResult(LooseTimes.attachPunctuation(words), this.lang)
        } finally {
            TinyAsrNative.fileFree(f)
        }
    }

    override fun free() {
        if (h != 0L) TinyAsrNative.free(h)
        h = 0L
    }

    companion object {
        fun vadName(lang: String) = "tinyasr-$lang-silero_vad.onnx.gz"

        /** One piece's words, a JSON array of {"text", "start", "end"} in seconds ("join": written onto the word before). */
        internal fun parse(json: String, into: MutableList<RawWord>) {
            val a = JSONArray(json)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val text = o.getString("text").trim()
                if (text.isEmpty()) continue
                val start = (o.getDouble("start") * 1000).toLong()
                val prev = into.lastOrNull()
                if (o.optBoolean("join", false) && prev != null) into[into.lastIndex] = RawWord(prev.startMs, prev.endMs, prev.text + text)
                else into += RawWord(start, start, text)
            }
        }
    }
}
