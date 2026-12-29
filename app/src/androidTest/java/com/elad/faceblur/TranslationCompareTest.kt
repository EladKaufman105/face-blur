package com.elad.faceblur

import android.os.Debug
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.Translator
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Evaluation only (branch eval/translation-compare): ML Kit's output for a fixed test set. */
@RunWith(AndroidJUnit4::class)
class TranslationCompareTest {
    @Test
    fun dumpMlKit() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val set = JSONObject(inst.context.assets.open("mt_testset.json").bufferedReader().readText())
        val lines = set.getJSONArray("lines")
        val targets = set.getJSONObject("targets")
        val out = JSONObject()
        val outputs = JSONObject()
        val speed = JSONObject()
        out.put("outputs", outputs)
        out.put("speed", speed)
        Runtime.getRuntime().gc()
        out.put("pss_kb_before", Debug.getPss())
        var peak = 0L
        for (src in targets.keys()) {
            val tos = targets.getJSONArray(src)
            for (t in 0 until tos.length()) {
                val to = tos.getString(t)
                val mine = (0 until lines.length()).map { lines.getJSONObject(it) }.filter { it.getString("lang") == src }
                val items = mine.map { SubtitleEngine.Item(it.getString("text"), src, to) }
                // Download (first time) and one line.
                var t0 = SystemClock.elapsedRealtime()
                Translator.translate(items.take(1))
                val warmMs = SystemClock.elapsedRealtime() - t0
                val times = ArrayList<Long>()
                t0 = SystemClock.elapsedRealtime()
                var last = t0
                val r = Translator.translate(items, onLine = { _, _ ->
                    val now = SystemClock.elapsedRealtime()
                    times += now - last
                    peak = maxOf(peak, Debug.getPss())
                    last = SystemClock.elapsedRealtime()
                })
                mine.forEachIndexed { i, l -> outputs.put("${l.getString("id")}>$to", r[i]) }
                speed.put(
                    "$src>$to",
                    JSONObject().put("first_call_with_download_ms", warmMs).put("first_line_with_load_ms", times[0])
                        .put("per_line_ms", JSONArray(times.drop(1))),
                )
            }
        }
        out.put("pss_kb_peak", peak)
        val files = JSONObject()
        for (root in listOf(context.filesDir, context.noBackupFilesDir)) {
            root.walkTopDown().filter { it.isFile && it.path.contains("translat") }.forEach { files.put(it.path, it.length()) }
        }
        out.put("model_files", files)
        val dir = File(context.getExternalFilesDir(null), "mt").apply { mkdirs() }
        File(dir, "mlkit.json").writeText(out.toString())
    }
}
