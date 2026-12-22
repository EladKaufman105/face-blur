package com.elad.faceblur

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.GlTextureInfo
import androidx.media3.effect.DefaultGlObjectsProvider
import androidx.media3.effect.GlShaderProgram
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.effects.BlurEffect
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.track.FaceShape
import com.elad.faceblur.track.GuardedFaceSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The cover of a frame whose faces are not known, drawn by the real effect on this device's GPU over a test picture: fine
 * detail is gone, the blur is at least 5.5% of the long side, large areas keep their colour, the right way up, and where the
 * soft cover fails the frame is filled dark.
 */
@RunWith(AndroidJUnit4::class)
class SoftCoverTest {
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var surface = EGL14.EGL_NO_SURFACE

    @Before fun gl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1))
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        val attrs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) && n[0] > 0)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, surface, surface, context))
    }

    @After fun done() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
    }

    private class Picture(val w: Int, val h: Int, val px: IntArray) {
        fun r(x: Int, y: Int) = px[y * w + x] shr 16 and 255
        fun g(x: Int, y: Int) = px[y * w + x] shr 8 and 255
        fun b(x: Int, y: Int) = px[y * w + x] and 255
    }

    private fun picture(w: Int, h: Int, at: (Int, Int) -> Int) = Picture(w, h, IntArray(w * h) { at(it % w, it / w) or (0xff shl 24) })

    /** [input] through the effect, as a covered frame ([covered]) or one with no face in it. Rows come back in the input's order. */
    private fun render(input: Picture, covered: Boolean = true): Picture {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        val bmp = Bitmap.createBitmap(input.px, input.w, input.h, Bitmap.Config.ARGB_8888)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)

        val source = object : GuardedFaceSource {
            override fun facesAt(tUs: Long): List<FaceShape> = emptyList()
            override fun guardedFacesAt(tUs: Long): List<FaceShape>? = if (covered) null else emptyList()
        }
        val program = BlurEffect(source, BlurMode.BLUR, 0.5f).toGlShaderProgram(InstrumentationRegistry.getInstrumentation().targetContext, false)
        var out: GlTextureInfo? = null
        var error: Exception? = null
        program.setOutputListener(object : GlShaderProgram.OutputListener {
            override fun onOutputFrameAvailable(outputTexture: GlTextureInfo, presentationTimeUs: Long) { out = outputTexture }
        })
        program.setErrorListener(Executor { it.run() }) { error = it }
        program.queueInputFrame(DefaultGlObjectsProvider(), GlTextureInfo(ids[0], -1, -1, input.w, input.h), 0L)
        assertNull(error)
        val frame = out ?: error("no frame came out")
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, frame.fboId)
        val buf = ByteBuffer.allocateDirect(input.w * input.h * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, input.w, input.h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        val px = IntArray(input.w * input.h) { i ->
            val r = buf.get(i * 4).toInt() and 255
            val g = buf.get(i * 4 + 1).toInt() and 255
            val b = buf.get(i * 4 + 2).toInt() and 255
            (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }
        program.release()
        GLES20.glDeleteTextures(1, ids, 0)
        return Picture(input.w, input.h, px)
    }

    /** Sizes: landscape, portrait (a phone's frame turned upright), odd sides, small ones. */
    private val sizes = listOf(640 to 360, 360 to 640, 1280 to 720, 1081 to 607, 90 to 160, 160 to 90, 48 to 27)

    /** The spread of an edge between black and white along [line]: the sigma of the Gaussian that would blur it so. */
    private fun edgeSigma(line: IntArray): Double {
        var sum = 0.0
        var mean = 0.0
        val d = DoubleArray(line.size - 1) { max(0, line[it + 1] - line[it]).toDouble() }
        for (i in d.indices) { sum += d[i]; mean += d[i] * i }
        assertTrue("no edge came through: the cover is flat", sum > 100)
        mean /= sum
        var v = 0.0
        for (i in d.indices) v += d[i] * (i - mean) * (i - mean)
        return sqrt(v / sum)
    }

    @Test
    fun theBlurIsAtLeastItsMinimumOnBothAxes() {
        for ((w, h) in sizes) {
            val long = max(w, h)
            val across = render(picture(w, h) { x, _ -> if (x < w / 2) 0 else 0xffffff })
            val sx = edgeSigma(IntArray(w) { across.g(it, h / 2) })
            assertTrue("${w}x$h: sigma across $sx of $long", sx >= 0.055 * long)
            val down = render(picture(w, h) { _, y -> if (y < h / 2) 0 else 0xffffff })
            val sy = edgeSigma(IntArray(h) { down.g(w / 2, it) })
            assertTrue("${w}x$h: sigma down $sy of $long", sy >= 0.055 * long)
        }
    }

    @Test
    fun fineDetailIsGoneAndLargeAreasKeepTheirColourTheRightWayUp() {
        for ((w, h) in sizes) {
            // Left half: a fine checkerboard. Right half: red over blue (asymmetric both ways).
            val input = picture(w, h) { x, y ->
                if (x < w / 2) (if ((x / 2 + y / 2) % 2 == 0) 0xffffff else 0) else if (y < h / 2) 0xdc1e1e else 0x1e1edc
            }
            val out = render(input)
            // No step between neighbours is larger than a Gaussian of 5.5% of the long side leaves of the hardest edge (+2: rounding).
            val most = 0.75 * 255 / (0.055 * max(w, h) * 2.5066) + 2
            for (y in 0 until h) for (x in 0 until w) {
                for ((dx, dy) in listOf(1 to 0, 0 to 1)) {
                    if (x + dx >= w || y + dy >= h) continue
                    val step = maxOf(abs(out.r(x, y) - out.r(x + dx, y + dy)), abs(out.g(x, y) - out.g(x + dx, y + dy)), abs(out.b(x, y) - out.b(x + dx, y + dy)))
                    assertTrue("${w}x$h: a step of $step at $x,$y (most $most)", step <= most)
                }
            }
            // Three quarters of the colour and a quarter of the dark tone (about 18, 18, 23).
            fun near(x: Int, y: Int, r: Int, g: Int, b: Int, what: String) =
                assertTrue("${w}x$h $what: ${out.r(x, y)},${out.g(x, y)},${out.b(x, y)}", abs(out.r(x, y) - r) <= 25 && abs(out.g(x, y) - g) <= 25 && abs(out.b(x, y) - b) <= 25)
            near(w * 7 / 8, h / 8, 170, 27, 28, "red at the top")
            near(w * 7 / 8, h * 7 / 8, 27, 27, 171, "blue at the bottom")
            near(w / 8, h / 2, 100, 100, 101, "the checkerboard is one grey")
        }
    }

    @Test
    fun aFrameThatIsNotCoveredIsTheFrame() {
        val input = picture(64, 36) { x, y -> if ((x + y) % 2 == 0) 0xffffff else 0x204060 }
        val out = render(input, covered = false)
        for (i in input.px.indices) assertTrue("pixel $i", input.px[i] == out.px[i])
    }

    @Test
    fun whereTheSoftCoverFailsTheFrameIsFilledDark() {
        BlurEffect.breakSoftCover = true
        try {
            val out = render(picture(320, 180) { x, y -> if ((x / 2 + y / 2) % 2 == 0) 0xffffff else 0xff0000 })
            for (y in 0 until out.h) for (x in 0 until out.w) {
                assertTrue("at $x,$y: ${out.r(x, y)},${out.g(x, y)},${out.b(x, y)}", abs(out.r(x, y) - 18) <= 2 && abs(out.g(x, y) - 18) <= 2 && abs(out.b(x, y) - 23) <= 2)
            }
        } finally {
            BlurEffect.breakSoftCover = false
        }
    }
}
