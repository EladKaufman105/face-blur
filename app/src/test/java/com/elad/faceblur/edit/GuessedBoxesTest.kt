package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import com.elad.faceblur.project.ProjectStore
import java.io.File
import java.util.TreeMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A blur's guessed boxes (see HoleCover) in everything that draws, changes or saves blurs: a miss here leaves a face bare. */
class GuessedBoxesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val n = 60

    private fun run(frames: IntRange, cx: Float) = TreeMap<Int, Box>().apply { for (f in frames) put(f, Box(cx, 0.5f, 0.1f, 0.12f)) }

    /** One blur: seen on frames 0..19 at the left, guessed on 20..39 in the middle. */
    private fun model() = EditModel(
        LongArray(n) { it * 33_333L }, IntArray(0), FloatArray(n * 2), 16f / 9f, emptyMap(), 30f, listOf(run(0..19, 0.2f)),
        listOf(listOf(run(20..39, 0.5f))),
    )

    /** The centers drawn at [frame], as the export gets them. */
    private fun drawn(m: EditModel, frame: Int) = m.renderTracks().mapNotNull { it[frame]?.cx }.sorted()

    private fun guessed(m: EditModel, frame: Int) = m.renderTracks().any { t -> t[frame]?.let { it.cx > 0.45f } == true }

    @Test
    fun theExportAndThePreviewDrawThemAndNotOfAnOffBlur() {
        val m = model()
        assertTrue(guessed(m, 30))
        assertTrue(m.shapesAt(30, 1.6f).any { it.cx > 0.45f })
        m.toggleOff(m.tracks[0].id)
        assertTrue(m.renderTracks().all { it[30] == null })
        assertTrue(m.shapesAt(30, 1.6f).isEmpty())
    }

    @Test
    fun movingResizingAndDeletingActOnThem() {
        val m = model()
        val id = m.tracks[0].id
        m.moveBy(id, 10, 0.1f, 0f)
        assertEquals(0.6f, m.renderTracks().mapNotNull { it[30]?.cx }.max(), 1e-4f)
        val w = m.renderTracks().mapNotNull { it[30]?.w }.max()
        m.setScale(id, 2f)
        assertEquals(w * 2, m.renderTracks().mapNotNull { it[30]?.w }.max(), 1e-4f)
        m.delete(id)
        assertTrue(drawn(m, 30).isEmpty())
        m.undo()
        assertTrue(guessed(m, 30))
    }

    @Test
    fun aTrimHidesThemAndATrimBackBringsThem() {
        val m = model()
        val id = m.tracks[0].id
        m.setEnd(id, 9)
        assertTrue(drawn(m, 30).isEmpty())
        m.setEnd(id, 19)
        assertTrue(guessed(m, 30))
    }

    @Test
    fun aSplitKeepsThemWithTheLaterHalf() {
        val m = model()
        val later = m.split(m.tracks[0].id, 10)!!
        assertTrue(guessed(m, 30))
        m.delete(later)
        assertTrue(drawn(m, 30).isEmpty())
    }

    @Test
    fun followingReplacesThemOnlyWhereItFoundTheFace() {
        val m = model()
        m.applyTracking(m.tracks[0].id, run(20..29, 0.8f), fresh = false)
        assertEquals(listOf(0.8f), drawn(m, 25))
        assertTrue(guessed(m, 35))
    }

    @Test
    fun aRerunNeverTurnsACoveredFrameOff() {
        val m = model()
        // A turned-off blur on the frames of the guess, at its place; the re-run finds nothing and takes the old blur out.
        val off = m.add(25, 0.5f, 0.5f, 0.1f, 0.12f)
        m.setStart(off, 20)
        m.setEnd(off, 39)
        m.toggleOff(off)
        m.rerun(emptyList(), RerunMode.REPLACE)
        for (f in 20..39) assertTrue("frame $f", guessed(m, f))
    }

    @Test
    fun theyAreSavedAndReadBackWithAndWithoutWords() {
        val m = model()
        val st = m.exportState()
        for (words in listOf(st.words, null)) {
            // (A short piece stays one: the grouping into people reads it from the project.)
            st.tracks[0].piece = true
            val f = File(tmp.root, "edits.bin")
            ProjectStore.writeEdits(f, EditState(st.tracks, st.cues, st.bleeps, st.nextId, st.nextCueId, st.sfx, st.removed, words))
            val back = model()
            back.restore(ProjectStore.readEdits(f))
            assertTrue("words $words", guessed(back, 30))
            assertTrue("words $words", back.tracks[0].piece)
            assertTrue("words $words", back.tracks.drop(1).none { it.piece })
        }
    }
}
