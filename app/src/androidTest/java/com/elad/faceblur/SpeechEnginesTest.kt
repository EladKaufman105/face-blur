package com.elad.faceblur

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.edit.Subtitles
import com.elad.faceblur.subs.SpeechVariant
import com.elad.faceblur.subs.SubtitleEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Each small speech engine on a short clip in its language, through the whole subtitle pipeline, on the device. The model files
 * and clips are put into the test APK's assets/speech (each with ".bin" added, so aapt leaves the .gz ones as they are) by
 * .github/workflows/trial-apk.yml; without them the test is skipped.
 */
@RunWith(AndroidJUnit4::class)
class SpeechEnginesTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = instrumentation.targetContext

    private fun files(): File {
        val names = instrumentation.context.assets.list("speech").orEmpty()
        assumeTrue("no speech models and clips in this build", names.isNotEmpty())
        val dir = File(ctx.cacheDir, "speech-test").apply { mkdirs() }
        for (n in names) instrumentation.context.assets.open("speech/$n").use { i -> File(dir, n.removeSuffix(".bin")).outputStream().use { i.copyTo(it) } }
        return dir
    }

    private fun run(variant: SpeechVariant, lang: String) = runBlocking {
        val dir = files()
        val t0 = System.currentTimeMillis()
        val r = SubtitleEngine.run(ctx, Uri.fromFile(File(dir, "$lang.wav")), File(dir, variant.fileName).path, lang, translate = false) { _, _ -> }
        val words = r.lines.flatMap { it.words.orEmpty() }
        val text = r.lines.joinToString(" ") { if (it.he.isNotBlank()) it.he else it.en }
        val ref = File(dir, "$lang.txt").readText().trim()
        fun norm(s: String) = Subtitles.words(s).map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
        for (l in r.lines) {
            Log.i("SPEECHTEST", "$lang LINE ${l.startMs}-${l.endMs} ${if (l.he.isNotBlank()) l.he else l.en} | " + l.words.orEmpty().joinToString(" ") { "${it.startMs}-${it.endMs}" })
        }
        val expected = norm(ref)
        val got = norm(text).toSet()
        val found = expected.count { it in got }
        Log.i("SPEECHTEST", "$lang ${System.currentTimeMillis() - t0} ms, ${words.size} words, $found of ${expected.size} reference words\nREF $ref\nGOT $text")
        println("SPEECHTEST $lang: $found of ${expected.size}; got: $text")
        assertTrue("$lang: no words", words.isNotEmpty())
        assertTrue("$lang: too far from the reference ($found of ${expected.size}): $text", found * 4 >= expected.size)
        for (w in words) {
            assertTrue("marked as untrusted", w.loose)
            val (a, b) = Subtitles.bleepSpanMsOf(w)
            assertTrue("bleep from before the word", a <= maxOf(0, w.startMs - 300))
            assertTrue("bleep at least 600 ms", b - w.startMs >= 600)
        }
        for ((x, y) in words.zip(words.drop(1))) assertTrue("a bleep reaches the next word", Subtitles.bleepSpanMsOf(x).second >= y.startMs)
    }

    @Test
    fun hebrew() = run(SpeechVariant.HE_FAST, "he")

    @Test
    fun arabic() = run(SpeechVariant.AR_FAST, "ar")

    @Test
    fun persian() = run(SpeechVariant.FA_FAST, "fa")
}
