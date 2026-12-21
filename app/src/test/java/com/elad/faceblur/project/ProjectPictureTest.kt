package com.elad.faceblur.project

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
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

    private fun file(id: String) = ProjectStore.thumb(context, id)

    private fun stored(id: String): Bitmap = BitmapFactory.decodeFile(file(id).path)

    private fun red(c: Int) = Color.red(c) > 200 && Color.green(c) < 60 && Color.blue(c) < 60

    /** Black and white squares: a bare frame and a coarse one can't be mistaken for each other. */
    private val detail = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until 64) for (x in 0 until 64) setPixel(x, y, if ((x / 8 + y / 8) % 2 == 0) Color.BLACK else Color.WHITE)
    }

    private fun contrast(b: Bitmap): Int {
        val greys = (0 until b.width).flatMap { x -> (0 until b.height).map { y -> Color.green(b.getPixel(x, y)) } }
        return greys.max() - greys.min()
    }

    private fun assertBare(id: String) {
        assertEquals(64, stored(id).width)
        assertTrue("contrast ${contrast(stored(id))}", contrast(stored(id)) > 200)
    }

    private fun assertCoarse(id: String) {
        assertEquals(96, stored(id).width)
        assertTrue("contrast ${contrast(stored(id))}", contrast(stored(id)) < 60)
    }

    @Test
    fun theFileHoldsTheCoveredFrameOnlyWhenEveryBlurIsOnIt() {
        ProjectStore.create(context, "p", analysis(), ProjectPicture(detail, face), json(), edits(1))
        assertEquals(THUMB_STAMP, meta("p").thumbStamp)
        assertEquals(64, stored("p").width)
        // The face in the middle is gone, the corner is as it was.
        assertTrue(Color.green(stored("p").getPixel(32, 32)) in 40..215)
        assertTrue(Color.green(stored("p").getPixel(3, 3)) < 40)
        ProjectStore.save(context, "p", JSONObject(), edits(2), ProjectPicture(detail, ThumbCover(face.faces, complete = false)))
        assertEquals(THUMB_COARSE, meta("p").thumbStamp)
        assertCoarse("p")
        ProjectStore.save(context, "p", JSONObject(), edits(2), ProjectPicture(detail, face))
        assertEquals(THUMB_STAMP, meta("p").thumbStamp)
    }

    @Test
    fun noCoverOrNoFrameLeavesNoFile() {
        ProjectStore.create(context, "n", analysis(), ProjectPicture(frame, face), json(), edits(1))
        for (picture in listOf(null, ProjectPicture(frame, null), ProjectPicture(null, face))) {
            ProjectStore.save(context, "n", JSONObject(), edits(1), ProjectPicture(frame, face))
            assertTrue(file("n").exists())
            ProjectStore.save(context, "n", JSONObject(), edits(1), picture)
            assertFalse(file("n").exists())
            assertNull(ProjectStore.listPicture(context, meta("n")))
        }
    }

    @Test
    fun aWaitingDetectionIsStoredCoarseAndNoBlursBringTheFrameBack() {
        ProjectStore.create(context, "w", analysis(), ProjectPicture(detail, none), json(), edits(0))
        assertBare("w")
        ProjectStore.save(context, "w", JSONObject().put("faceBlurPending", true), edits(0), ProjectPicture(detail, none))
        assertCoarse("w")
        ProjectStore.save(context, "w", JSONObject().put("faceBlurPending", false), edits(1), ProjectPicture(detail, face))
        assertEquals(THUMB_STAMP, meta("w").thumbStamp)
        ProjectStore.save(context, "w", JSONObject(), edits(0), ProjectPicture(detail, none))
        assertEquals(0, meta("w").thumbStamp)
        assertBare("w")
    }

    @Test
    fun aBlurTurnedOffStillKeepsTheBareFrameOutOfTheFile() {
        val off = edits(1).also { e -> e.tracks.forEach { it.off = true } }
        ProjectStore.create(context, "o", analysis(), ProjectPicture(detail, ThumbCover(emptyList(), complete = false)), json(), off)
        assertCoarse("o")
    }

    /** As an earlier version left it: the bare frame, blurs, and no stamp (or the old, weaker one). */
    @Test
    fun anOldBarePictureIsMadeCoarseInTheFileWhenTheListReadsIt() {
        for ((id, stamp) in listOf("old" to null, "one" to 1)) {
            ProjectStore.create(context, id, analysis(), ProjectPicture(detail, none), json().put("batchId", "B"), edits(0))
            val project = File(ProjectStore.dir(context, id), "project.json")
            val o = JSONObject(project.readText()).put("blurs", 2)
            if (stamp == null) o.remove("thumbStamp") else o.put("thumbStamp", stamp)
            project.writeText(o.toString())
            assertBare(id)
            assertEquals(THUMB_COARSE, meta(id).thumbStamp)
            assertCoarse(id)
        }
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
        assertTrue(red(stored("q").getPixel(32, 32)))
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
