package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import java.util.TreeMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The export sheet's line about the faces: it says only whether each person's blur is on, never how much it covers (the web's exportfaces.cjs). */
class ExportFacesTest {
    /** 100 frames, 10 a second. */
    private fun model(vararg faces: IntRange) = EditModel(
        LongArray(100) { it * 100_000L }, IntArray(0), FloatArray(200), 16f / 9f, emptyMap(), 10f,
        faces.mapIndexed { k, r -> TreeMap<Int, Box>().also { m -> for (i in r) m[i] = Box(0.2f + 0.3f * k, 0.4f, 0.1f, 0.2f) } },
    )

    private fun EditModel.count() = exportFaces().let { it.on to it.off }

    @Test
    fun aFreshSearchCountsEveryFaceOn() {
        val m = model(0..39, 0..39)
        assertEquals(2 to 0, m.count())
        assertEquals(m.people().size, m.exportFaces().let { it.on + it.off })
    }

    @Test
    fun aFaceTurnedOffCountsAsOff() {
        val m = model(0..39, 0..39)
        m.toggleOff(m.tracks[1].id)
        assertEquals(1 to 1, m.count())
        m.toggleOff(m.tracks[0].id)
        assertEquals(0 to 2, m.count())
    }

    @Test
    fun aPersonWithOneStretchOffIsOffUnlessThatStretchIsCutOut() {
        val m = model(0..39, 50..89)
        m.tracks[0].person = 0
        m.tracks[1].person = 0
        assertEquals(1 to 0, m.count())
        m.toggleOff(m.tracks[1].id)
        assertEquals(0 to 1, m.count())
        m.cut(5_000, 9_000)
        assertEquals(1 to 0, m.count())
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

    /** The line says whether the blur is on, never how much it covers: a blur cut short or split is still on. */
    @Test
    fun aBlurCutShortOrSplitIsCountedByItsSwitchAlone() {
        val m = model(0..39)
        val first = m.tracks[0].id
        m.setEnd(first, 10)
        assertEquals(1 to 0, m.count())
        m.setEnd(first, 39)
        val second = m.split(first, 20)!!
        assertEquals(2 to 0, m.count())
        m.toggleOff(second)
        assertEquals(1 to 1, m.count())
    }

    @Test
    fun whatIsWhollyCutOutIsNotCounted() {
        val m = model(0..39, 50..69)
        m.cut(5_000, 7_000)
        assertEquals(1 to 0, m.count())
        m.toggleOff(m.tracks[1].id)
        assertEquals(1 to 0, m.count())
    }

    @Test
    fun theLineIsNotSaidWhereItsAWarningsToSayAndCarriesThePlacesToCheck() {
        val some = { ExportFaces(1, 1) }
        val found = BlurFacts(searched = true, wanted = true, blurs = 2, blursOn = 1, people = 2, peopleBlurred = 1)
        assertEquals(ExportFaces(1, 1), shownFaces(found, some))
        assertEquals(ExportFaces(1, 1, holes = 3), shownFaces(found.copy(holes = 3), some))
        assertNull("still searching", shownFaces(found.copy(detecting = 0.5f), some))
        assertNull("never searched (a project with subtitles only, too)", shownFaces(BlurFacts(searched = false, wanted = false), some))
        assertNull("no active blur", shownFaces(found.copy(blursOn = 0), some))
        assertNull("found none", shownFaces(found.copy(blurs = 0, blursOn = 0, people = 0, peopleBlurred = 0), some))
        assertNull("nothing counted", shownFaces(found) { ExportFaces(0, 0) })
    }
}
