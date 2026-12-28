package com.elad.faceblur.subs

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.EditModel
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.SubLang
import com.elad.faceblur.edit.SubTiming
import com.elad.faceblur.edit.TimedWord
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every effect draws every subtitle that shows: at any shift, with and without "no gaps", also the ones a shift squeezes against an end of
 * the video (speech running to the end). Word times stay in order and inside their subtitle, the first one with it (the web's subtiming.cjs).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EveryEffectShowsTest {
    private val renderer = SubtitleRenderer.get(ApplicationProvider.getApplicationContext())
    private val bitmap = Bitmap.createBitmap(180, 320, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(180 * 320)

    private var seed = 3L
    private fun ri(n: Int): Int { seed = seed * 48271 % 2147483647; return (seed % n).toInt() }

    /** A video that ends with its speech; one word per subtitle in every other layout. */
    private fun model(oneWord: Boolean): EditModel {
        var t = if (ri(4) == 0) ri(50).toLong() else 200L + ri(1500)
        val sentences = List(2 + ri(6)) {
            val words = List(if (oneWord) 1 else 1 + ri(4)) {
                val len = 100L + ri(500)
                val w = TimedWord(t, t + len)
                t += len + if (ri(10) < 6) 20L else ri(1200).toLong()
                w
            }
            NewCue(words.first().startMs, words.last().endMs, words.indices.joinToString(" ") { "מילה$it" }, "", "he", words)
        }
        val frames = (sentences.last().endMs * 1000 / 33_333 + 1).toInt()
        return EditModel(LongArray(frames) { it * 33_333L }, IntArray(0), FloatArray(frames * 2), 16f / 9f, emptyMap(), 30f, emptyList())
            .also { it.setSentences(sentences) }
    }

    private fun drawn(): Boolean {
        bitmap.getPixels(pixels, 0, 180, 0, 0, 180, 320)
        return pixels.any { it != 0 }
    }

    @Test
    fun everyEffectDrawsEverySubtitleAndTheWordsStayInIt() {
        var squeezed = 0
        for (run in 0 until 30) {
            val m = model(run % 2 == 0)
            for (shift in -1000..1000 step 50) for (noGaps in listOf(false, true)) {
                m.timing = SubTiming(shift, noGaps)
                for (c in m.cues) {
                    val s = m.shown(c)
                    val times = m.shownBlockTimes(c, SubLang.ORIGINAL, false)
                    val us = checkNotNull(times.single()) { "no word times: ${c.he}" }
                    val why = "run $run, shift $shift, no gaps $noGaps, ${c.he} ${c.startMs}-${c.endMs} shown $s ${us.toList()}"
                    assertTrue("the first word does not show with its subtitle: $why", kotlin.math.abs(us[0] - s.startMs * 1000) <= 1000)
                    for (k in us.indices) {
                        assertTrue("out of order: $why", k == 0 || us[k] >= us[k - 1])
                        assertTrue("outside the subtitle: $why", us[k] >= s.startMs * 1000 - 1000 && us[k] <= s.sayEndMs * 1000)
                    }
                    if (shift != 0 && s.startMs != maxOf(0L, c.startMs + shift)) squeezed++
                    // Drawing is slow here: a few layouts and shifts.
                    if (run >= 4 || shift % 250 != 0) continue
                    for (effect in SubEffect.values()) {
                        val style = SubtitleStyle().copy(effect = effect)
                        val shows = listOf(0.5, 0.95, 0.25, 0.75).any { f ->
                            bitmap.eraseColor(0)
                            val at = s.startMs * 1000 + (f * (s.endMs - s.startMs) * 1000).toLong()
                            renderer.draw(Canvas(bitmap), listOf(c.he), s.startMs * 1000, s.endMs * 1000, at, style, 180, 320, times, s.sayEndMs * 1000)
                            drawn()
                        }
                        assertTrue("nothing drawn with $effect: $why", shows)
                    }
                }
            }
        }
        assertTrue("few squeezed subtitles: $squeezed", squeezed > 100)
    }
}
