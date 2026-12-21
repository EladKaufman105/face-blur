package com.elad.faceblur.project

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.edit.EditState
import com.elad.faceblur.edit.EditTrack
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TreeMap

/** The stamp on a project's stored picture: given only to a picture drawn with the blurs, taken off when it can't be drawn. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ProjectPictureTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val frame = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
    private val face = ThumbCover(listOf(ThumbEllipse(0.5f, 0.5f, 0.2f, 0.2f)), complete = true)

    private val none = ThumbCover(emptyList(), complete = true)

    private fun json() = JSONObject().put("uri", Uri.parse("file:///x.mp4").toString()).put("name", "x")
    private fun edits(blurs: Int) = EditState(
        List(blurs) { EditTrack(it, false, TreeMap<Int, Box>().apply { put(0, Box(0.5f, 0.5f, 0.2f, 0.2f)) }, 0, 0) },
        emptyList(), emptyList(), blurs, 0,
    )

    private fun analysis() = AnalysisResult(LongArray(1), IntArray(0), FloatArray(1), emptyMap(), emptyList(), 64, 64, 0, 30f, null)

    private fun meta(id: String) = ProjectStore.list(context).first { it.id == id }

    @Test
    fun theStampFollowsThePicture() {
        ProjectStore.create(context, "p", analysis(), ProjectPicture(frame, face), json(), edits(1))
        assertEquals(THUMB_STAMP, meta("p").thumbStamp)
        assertNotNull(ProjectStore.listPicture(context, meta("p")))
        // A save that draws no picture: the blurs may have changed under the old one.
        ProjectStore.save(context, "p", JSONObject(), edits(2))
        assertEquals(0, meta("p").thumbStamp)
        assertEquals(ThumbUse.STAND_IN, meta("p").let { thumbUse(it.blurs, it.thumbStamp, it.unfinished) })
        ProjectStore.save(context, "p", JSONObject(), edits(2), ProjectPicture(frame, face))
        assertEquals(THUMB_STAMP, meta("p").thumbStamp)
        // Detection not done, or no frame: no stamp.
        ProjectStore.save(context, "p", JSONObject(), edits(2), ProjectPicture(frame, null))
        assertEquals(0, meta("p").thumbStamp)
        ProjectStore.save(context, "p", JSONObject(), edits(2), ProjectPicture(null, face))
        assertEquals(0, meta("p").thumbStamp)
    }

    @Test
    fun aPictureThatMissesABlurIsKeptButNeverStamped() {
        val partly = ThumbCover(face.faces, complete = false)
        ProjectStore.create(context, "s", analysis(), ProjectPicture(frame, partly), json(), edits(2))
        assertEquals(0, meta("s").thumbStamp)
        // The stand-in is made from it.
        assertNotNull(ProjectStore.listPicture(context, meta("s")))
    }

    @Test
    fun aFoldersDeleteLeavesTheOneWaitingForItsUndo() {
        for (id in listOf("a", "b", "c")) ProjectStore.create(context, id, analysis(), ProjectPicture(frame, none), json().put("batchId", "B"), edits(0))
        assertEquals(2, ProjectStore.deleteBatch(context, "B", setOf("b")))
        assertEquals(listOf("b"), ProjectStore.list(context).map { it.id })
    }

    @Test
    fun aFinishedDetectionTakesTheMarkOff() {
        ProjectStore.create(context, "t", analysis(), ProjectPicture(frame, none), json().put("faceBlurPending", true), edits(0))
        assertEquals(true, meta("t").unfinished)
        // Saves that don't say keep it; a detection that finished says false.
        ProjectStore.save(context, "t", JSONObject(), edits(0))
        assertEquals(true, meta("t").unfinished)
        ProjectStore.save(context, "t", JSONObject().put("faceBlurPending", false), edits(0))
        assertEquals(false, meta("t").unfinished)
    }

    @Test
    fun aPictureWithoutBlursIsNeverStamped() {
        ProjectStore.create(context, "q", analysis(), ProjectPicture(frame, none), json(), edits(0))
        assertEquals(0, meta("q").thumbStamp)
        assertNotNull(ProjectStore.listPicture(context, meta("q")))
    }

    @Test
    fun anUnfinishedDetectionIsReadFromTheProjectAndShowsNoPicture() {
        ProjectStore.create(context, "r", analysis(), ProjectPicture(frame, none), json(), edits(0))
        assertEquals(false, meta("r").unfinished)
        ProjectStore.save(context, "r", JSONObject().put("faceBlurPending", true), edits(0), ProjectPicture(frame, none))
        assertEquals(true, meta("r").unfinished)
        assertNull(ProjectStore.listPicture(context, meta("r")))
    }
}
