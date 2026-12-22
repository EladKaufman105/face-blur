package com.elad.faceblur.project

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.edit.EditState
import com.elad.faceblur.edit.EditTrack
import java.io.IOException
import java.util.TreeMap
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The first detection's hand-over to the disk, stopped before each of its writes in turn (a kill, a full disk): the project reads as
 * unfinished, or it is whole. Never searched with blurs on the wrong frames, and a blur placed by hand stays on its moment.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DetectionHandOverTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun reset() {
        ProjectStore.beforeWrite = null
    }

    private fun analysis(times: LongArray) = AnalysisResult(times, IntArray(0), FloatArray(times.size * 2), emptyMap(), emptyList(), 64, 64, 0, 30f, null)

    private fun track(id: Int, manual: Boolean, frame: Int) =
        EditTrack(id, manual, TreeMap<Int, Box>().apply { put(frame, Box(0.5f, 0.5f, 0.2f, 0.2f)) }, frame, frame)

    private fun edits(vararg tracks: EditTrack) = EditState(tracks.toList(), emptyList(), emptyList(), 10, 1)

    private fun fields(searched: Boolean) = JSONObject().put("subtitlesOnly", !searched).put("faceBlurPending", !searched)

    /** Frames of the video before its detection, and as the detection decoded them. */
    private val before = LongArray(30) { it * 33_333L }

    private fun handOver(id: String, after: LongArray, failAt: Int): List<String> {
        ProjectStore.create(context, id, analysis(before), ProjectPicture(null, null), fields(false).put("uri", Uri.parse("file:///x.mp4").toString()).put("name", "x"), edits(track(1, true, 20)))
        // The hand-made blur's moment, and where it is on the detection's frames; the face found.
        val moment = before[20]
        val hand = after.indices.minBy { Math.abs(after[it] - moment) }
        val writes = mutableListOf<String>()
        ProjectStore.beforeWrite = { name ->
            writes += name
            if (writes.size == failAt) throw IOException("stopped before $name")
        }
        var onDisk = false
        val failed = runCatching {
            ProjectStore.saveDetection(context, id, fields(true), edits(track(1, true, hand), track(2, false, 3)), null, analysis(after)) { onDisk = true }
        }.isFailure
        assertEquals(failAt <= writes.size, failed)
        ProjectStore.beforeWrite = null

        val label = "stopped before write $failAt (${writes.getOrNull(failAt - 1)})"
        check(id, after, moment, label)
        // A later autosave of the same session says what the disk has: held back until the analysis is written.
        if (failed) {
            val f = if (onDisk) fields(true) else ProjectStore.heldBack(fields(true), wanted = true)
            ProjectStore.save(context, id, f, edits(track(1, true, hand), track(2, false, 3)).let { if (onDisk) it else it.withTimes(after) })
            check(id, after, moment, "$label, then an autosave")
        }
        return writes
    }

    private fun check(id: String, after: LongArray, moment: Long, label: String) {
        val p = ProjectStore.load(context, id)
        val unfinished = p.json.getBoolean("subtitlesOnly")
        val times = p.analysis.times
        if (unfinished) {
            assertTrue("$label: not marked as waiting", p.meta.unfinished)
        } else {
            assertFalse(label, p.meta.unfinished)
            assertTrue("$label: searched without the detection's analysis", times.contentEquals(after))
            assertTrue("$label: searched without the face found", p.edits!!.tracks.any { !it.manual })
        }
        val hand = p.edits!!.tracks.single { it.manual }
        val at = times[hand.start]
        assertTrue("$label: the hand-made blur moved from $moment to $at", Math.abs(at - moment) <= 34_000L)
        assertTrue(label, hand.path.containsKey(hand.start))
    }

    private fun everyWrite(prefix: String, after: LongArray) {
        val writes = handOver("$prefix-0", after, failAt = Int.MAX_VALUE)
        assertTrue(writes.toString(), "analysis.bin" in writes)
        for (k in 1..writes.size) handOver("$prefix-$k", after, k)
    }

    @Test
    fun theSameFrameTimes() = everyWrite("same", before.copyOf())

    @Test
    fun otherFrameTimes() = everyWrite("other", LongArray(60) { it * 16_666L })

    @Test
    fun fewerFramesAndShifted() = everyWrite("fewer", LongArray(15) { 10_000L + it * 66_666L })
}
