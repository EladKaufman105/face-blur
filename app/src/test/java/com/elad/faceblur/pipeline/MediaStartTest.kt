package com.elad.faceblur.pipeline

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The video's first frame on the player's clock, from a file whose picture starts 0.3 s after its sound (an empty edit). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MediaStartTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun aVideoThatStartsAfterItsSoundStartsThere() {
        val f = File.createTempFile("delayed", ".mp4")
        javaClass.classLoader!!.getResourceAsStream("delayed-video.mp4")!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        assertEquals(300_000L, MediaStart.read(context, Uri.fromFile(f)))
    }

    @Test
    fun aFileThatCanNotBeReadIsUnknown() {
        assertNull(MediaStart.read(context, Uri.fromFile(File("/no/such.mp4"))))
    }
}
