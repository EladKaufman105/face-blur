package com.elad.faceblur.subs

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Subtitles in two languages at once: each runs on its own. A new word, a missing one or a wrapped one in one language never moves,
 * rescales or restarts the other (the web's wordsboth.cjs).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class TwoLanguageWordsTest {
    private val renderer = SubtitleRenderer.get(ApplicationProvider.getApplicationContext())
    private val w = 360
    private val h = 640
    private val end = 3_000_000L
    private val he = "שלום לכולם"
    private val en = "hello to all of you"
    private val heTimes = longArrayOf(0, 1_500_000)
    private val enTimes = longArrayOf(0, 500_000, 1_000_000, 2_000_000, 2_500_000)
    private val oneWord = SubtitleStyle().copy(effect = SubEffect.ONE_WORD, position = 0.5f, shadow = false)

    private class Frame(val bitmap: Bitmap, val bounds: RectF?) {
        /** The pixels of the rows from [from] until [to]. */
        fun rows(from: Int, to: Int) = IntArray(bitmap.width * (to - from)).also { bitmap.getPixels(it, 0, bitmap.width, 0, from, bitmap.width, to - from) }
    }

    private fun frame(
        t: Long,
        style: SubtitleStyle = oneWord,
        blocks: List<String> = listOf(he, en),
        times: List<LongArray?> = listOf(heTimes, enTimes),
    ): Frame {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val bounds = renderer.draw(Canvas(bmp), blocks, 0, end, t, style, w, h, times)
        return Frame(bmp, bounds)
    }

    /** The upper (Hebrew) half of two one-line words: the middle of the subtitle falls in the gap between them. */
    private fun assertSameHebrew(why: String, a: Frame, b: Frame) {
        val cut = a.bounds!!.centerY().toInt()
        val pa = a.rows(0, cut)
        assertTrue("no Hebrew drawn: $why", pa.any { it != 0 })
        assertArrayEquals("the Hebrew changed: $why", pa, b.rows(0, cut))
    }

    @Test
    fun anEnglishWordStartingLeavesTheHebrewAsItWas() {
        for (start in enTimes.drop(1)) {
            val before = frame(start - 1_000)
            assertSameHebrew("just after the English word at $start", before, frame(start + 1_000))
            assertSameHebrew("while it pops at $start", before, frame(start + 90_000))
        }
    }

    @Test
    fun aHebrewWordStartingLeavesTheEnglishAsItWas() {
        val before = frame(1_499_000)
        val after = frame(1_501_000)
        val cut = before.bounds!!.centerY().toInt()
        assertArrayEquals(before.rows(cut, h), after.rows(cut, h))
    }

    @Test
    fun aLanguageWithNoWordYetKeepsItsPlace() {
        val late = listOf(heTimes, longArrayOf(800_000, 900_000, 1_000_000, 2_000_000, 2_500_000))
        val before = frame(700_000, times = late)
        val after = frame(850_000, times = late)
        assertEquals(before.bounds!!.top, after.bounds!!.top, 0f)
        assertEquals(before.bounds.bottom, after.bounds.bottom, 0f)
        assertSameHebrew("the first English word came in", before, after)
        // The same with the Hebrew still to come: the English stays in its lower place.
        val heLate = listOf(longArrayOf(800_000, 1_500_000), enTimes)
        val alone = frame(700_000, times = heLate)
        val cut = alone.bounds!!.centerY().toInt()
        assertTrue(alone.rows(0, cut).all { it == 0 })
        assertArrayEquals(alone.rows(cut, h), frame(700_000).rows(cut, h))
        // Before either has a word nothing is drawn.
        assertNull(frame(700_000, times = listOf(longArrayOf(800_000, 900_000), longArrayOf(800_000, 900_000, 1_000_000, 2_000_000, 2_500_000))).bounds)
    }

    @Test
    fun theSubtitleStaysInItsPlaceAlsoWithAWordThatWraps() {
        val long = "hello antidisestablishmentarianismantidisestablishmentarianism all of you"
        val first = frame(200_000, blocks = listOf(he, long))
        for (t in 0..end step 100_000) {
            val f = frame(t, blocks = listOf(he, long))
            assertEquals("top at $t", first.bounds!!.top, f.bounds!!.top, 0f)
            assertEquals("bottom at $t", first.bounds.bottom, f.bounds.bottom, 0f)
        }
        // The long word really takes more than one line.
        val short = frame(200_000).bounds!!
        assertTrue(first.bounds!!.height() > short.height())
        // And the Hebrew stays where it was when it comes in.
        val cut = (first.bounds.top + short.height() * 0.45f).toInt()
        val popping = frame(590_000, blocks = listOf(he, long))
        assertTrue(first.rows(0, cut).any { it != 0 })
        assertArrayEquals(first.rows(0, cut), popping.rows(0, cut))
    }

    /** Whatever the effect, the Hebrew at a moment does not depend on when the English words are said. */
    @Test
    fun noEffectLetsOneLanguagesWordsTouchTheOther() {
        val other = longArrayOf(0, 100_000, 200_000, 300_000, 400_000)
        for (effect in SubEffect.values()) {
            val style = oneWord.copy(effect = effect)
            // (In the effects of the whole subtitle both frames are the same moment of it.)
            for (t in listOf(150_000L, 560_000L, 1_040_000L, 2_900_000L)) {
                val a = frame(t, style)
                val b = frame(t, style, times = listOf(heTimes, other))
                // (Above the middle: a lower word that jumps must not reach the compared rows.)
                val cut = (a.bounds!!.top + a.bounds.height() * 0.42f).toInt()
                assertArrayEquals("$effect at $t", a.rows(0, cut), b.rows(0, cut))
            }
        }
    }

    /** One language looks as it always did: its word popping around the middle of the subtitle (what a still of it, scaled, shows). */
    @Test
    fun oneLanguageLooksAsBefore() {
        for ((t, scale) in listOf(500_000L to SubtitleRenderer.pop(0f), 554_000L to SubtitleRenderer.pop(0.3f), 900_000L to 1f)) {
            val f = frame(t, oneWord.copy(size = 1f), listOf(en), listOf(enTimes))
            val still = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val plain = oneWord.copy(effect = SubEffect.NONE, size = 1.25f)
            val canvas = Canvas(still)
            // The still's bounds are the word's own place: the pop goes around their middle.
            val place = renderer.draw(Canvas(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)), listOf("to"), 0, end, t, plain, w, h)!!
            canvas.scale(scale, scale, w / 2f, place.centerY())
            renderer.draw(canvas, listOf("to"), 0, end, t, plain, w, h)
            assertEquals(place, f.bounds)
            assertArrayEquals("at $t", Frame(still, null).rows(0, h), f.rows(0, h))
        }
    }

    @Test
    fun aFrameIsRedrawnWhenEitherLanguageChanges() {
        fun key(t: Long) = renderer.frameKey(listOf(he, en), 0, end, t, oneWord, listOf(heTimes, enTimes))
        assertNotEquals(key(900_000), key(1_100_000)) // English only
        assertNotEquals(key(1_400_000), key(1_600_000)) // Hebrew only
        assertNotEquals(key(1_001_000), key(1_050_000)) // popping
        assertEquals(key(1_250_000), key(1_300_000))
    }

    /** A strip of six moments for the PR's log (app/build/shots, see ci/print-shots.py). */
    @Test
    fun strip() {
        val moments = listOf(100_000L, 450_000L, 530_000L, 950_000L, 1_030_000L, 1_700_000L)
        val strip = Bitmap.createBitmap(w * moments.size, h / 3, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(strip)
        canvas.drawColor(0xFF303038.toInt())
        moments.forEachIndexed { i, t -> canvas.drawBitmap(frame(t).bitmap, w * i.toFloat(), -h / 3f, null) }
        val dir = File("build/shots").apply { mkdirs() }
        File(dir, "one_word_two_languages.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
