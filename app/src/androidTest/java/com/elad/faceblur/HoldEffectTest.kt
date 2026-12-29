package com.elad.faceblur

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.edit.CutMap
import com.elad.faceblur.effects.CutEffect
import com.elad.faceblur.effects.HoldEffect
import com.elad.faceblur.effects.HoldFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A real export of a clip with a frozen second: every frame is kept, and the long one is given again when the subtitle on it changes (the clip: see SpeechEnginesTest). */
@RunWith(AndroidJUnit4::class)
class HoldEffectTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun frames(f: File): LongArray {
        val x = MediaExtractor()
        x.setDataSource(f.path)
        val k = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        x.selectTrack(k)
        val out = ArrayList<Long>()
        while (x.sampleTime >= 0) {
            out += x.sampleTime
            if (!x.advance()) break
        }
        x.release()
        return out.toLongArray().also { it.sort() }
    }

    @Test
    fun aFrozenSecondIsGivenAgain() {
        val names = instrumentation.context.assets.list("speech").orEmpty()
        assumeTrue("no clip in this build", "hold.mp4.bin" in names)
        val ctx = instrumentation.targetContext
        val src = File(ctx.cacheDir, "hold.mp4")
        instrumentation.context.assets.open("speech/hold.mp4.bin").use { i -> src.outputStream().use { i.copyTo(it) } }
        val times = frames(src)
        val plan = HoldFrames.plan(times, 3_000_000, listOf(1_300_000L to 1_700_000L), animated = false)
        assertEquals("one frozen stretch in the clip", 1, plan.size)
        val out = File(ctx.cacheDir, "hold-out.mp4").apply { delete() }
        val done = CountDownLatch(1)
        var error: ExportException? = null
        instrumentation.runOnMainSync {
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(src))).setRemoveAudio(true)
                .setEffects(Effects(emptyList(), listOf(HoldEffect(plan), CutEffect(CutMap(emptyList()))))).build()
            Transformer.Builder(ctx).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) = done.countDown()
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    error = exportException
                    done.countDown()
                }
            }).build().start(item, out.path)
        }
        assertTrue("the export did not end", done.await(120, TimeUnit.SECONDS))
        assertNull(error)
        val got = frames(out)
        Log.i("SPEECHTEST", "hold: ${times.size} frames in, ${got.size} out, longest ${got.toList().zipWithNext { a, b -> b - a }.max()} us")
        assertEquals(times.size + plan.values.sumOf { it.size }, got.size)
        for (want in listOf(1_300_000L, 1_700_000L)) assertTrue("a frame when the subtitle changes, at $want", got.any { kotlin.math.abs(it - want) < 2_000 })
    }
}
