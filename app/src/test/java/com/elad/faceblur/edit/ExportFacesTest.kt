package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import java.util.TreeMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The export sheet's line about the faces: it never says more is blurred than the exported video shows (the web's exportfaces.cjs). */
class ExportFacesTest {
    /** 100 frames, 10 a second. */
    private fun model(vararg faces: IntRange) = EditModel(
        LongArray(100) { it * 100_000L }, IntArray(0), FloatArray(200), 16f / 9f, emptyMap(), 10f,
        faces.mapIndexed { k, r -> TreeMap<Int, Box>().also { m -> for (i in r) m[i] = Box(0.2f + 0.3f * k, 0.4f, 0.1f, 0.2f) } },
    )

    private fun EditModel.count() = exportFaces().let { it.blurred to it.visible }

    @Test
    fun aFreshSearchCountsEveryFaceBlurred() {
        val m = model(0..39, 0..39)
        assertEquals(2 to 0, m.count())
        assertEquals(m.people().size, m.exportFaces().let { it.blurred + it.visible })
    }

    @Test
    fun aFaceTurnedOffIsVisibleAndAllOff() {
        val m = model(0..39, 0..39)
        m.toggleOff(m.tracks[1].id)
        assertEquals(1 to 1, m.count())
        m.toggleOff(m.tracks[0].id)
        assertEquals(0 to 2, m.count())
    }

    @Test
    fun aPersonWithOneStretchOffIsVisible() {
        val m = model(0..39, 50..89)
        m.tracks[0].person = 0
        m.tracks[1].person = 0
        assertEquals(1 to 0, m.count())
        m.toggleOff(m.tracks[1].id)
        assertEquals(0 to 1, m.count())
    }

    @Test
    fun aBlurByHandIsOneOfItsOwn() {
        val m = model()
        assertEquals(0 to 0, m.count())
        m.add(3, 0.5f, 0.5f, 0.1f, 0.1f)
        assertEquals(1 to 0, m.count())
        val both = model(0..39)
        both.add(3, 0.5f, 0.5f, 0.1f, 0.1f)
        assertEquals(2 to 0, both.count())
    }

    @Test
    fun aStartOrAnEndCutShortLeavesTheFaceVisible() {
        val m = model(0..39)
        val id = m.tracks[0].id
        m.setEnd(id, 30)
        assertEquals(0 to 1, m.count())
        m.setEnd(id, 39)
        assertEquals(1 to 0, m.count())
        m.setStart(id, 5)
        assertEquals(0 to 1, m.count())
        // Only where the video itself is cut out: nothing of the face is left uncovered.
        m.cut(0, 500)
        assertEquals(1 to 0, m.count())
    }

    @Test
    fun theHalvesOfASplitCoverEachOther() {
        val m = model(0..39)
        val first = m.tracks[0].id
        val second = m.split(first, 20)!!
        assertEquals(2 to 0, m.count())
        m.toggleOff(second)
        assertEquals(1 to 1, m.count())
        m.toggleOff(second)
        // A half then cut short leaves frames neither covers: the line doesn't know whose they were, so it claims neither.
        m.setEnd(first, 10)
        assertEquals(0 to 2, m.count())
    }

    @Test
    fun whatIsWhollyCutOutIsNotCountedAsBlurred() {
        val m = model(0..39, 50..69)
        m.cut(5_000, 7_000)
        assertEquals(1 to 0, m.count())
        m.toggleOff(m.tracks[1].id)
        assertEquals(1 to 1, m.count())
    }

    @Test
    fun theLineIsNotSaidWhereItsAWarningsToSay() {
        val some = { ExportFaces(1, 1) }
        val found = BlurFacts(searched = true, wanted = true, blurs = 2, blursOn = 1, people = 2, peopleBlurred = 1)
        assertEquals(ExportFaces(1, 1), shownFaces(found, some))
        assertNull("still searching", shownFaces(found.copy(detecting = 0.5f), some))
        assertNull("never searched (a project with subtitles only, too)", shownFaces(BlurFacts(searched = false, wanted = false), some))
        assertNull("no active blur", shownFaces(found.copy(blursOn = 0), some))
        assertNull("found none", shownFaces(found.copy(blurs = 0, blursOn = 0, people = 0, peopleBlurred = 0), some))
        assertNull("nothing counted", shownFaces(found) { ExportFaces(0, 0) })
    }
}
