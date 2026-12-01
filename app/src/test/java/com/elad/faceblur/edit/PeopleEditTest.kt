package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import java.util.TreeMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * People: blurs of one face seen in several stretches share [EditTrack.person]. Grouping, separating and merging by hand only change
 * the labels: the frames the blurs cover, and so what is blurred, never change, and each is one undo step.
 */
class PeopleEditTest {
    private fun path(a: Int, b: Int) = TreeMap<Int, Box>().apply { for (f in a..b) put(f, Box(0.5f, 0.4f, 0.2f, 0.25f)) }

    /** Four blurs: 1 frames 0-20, 2 frames 30-50, 3 frames 10-40 (on screen with both), 4 frames 60-80. */
    private fun model(): EditModel {
        val n = 100
        return EditModel(
            LongArray(n) { it * 33_333L }, IntArray(0), FloatArray(n * 2), 16f / 9f, emptyMap(), 30f,
            listOf(path(0, 20), path(30, 50), path(10, 40), path(60, 80)),
        )
    }

    private fun coverage(m: EditModel): List<Pair<Int, IntRange>> = m.tracks.map { it.id to (it.start..it.end) }

    @Test
    fun withoutGroupsEveryBlurIsAPersonOfItsOwn() {
        val m = model()
        assertEquals(4, m.people().size)
        assertEquals(4, m.peopleOn)
        assertEquals(listOf(1, 3, 2, 4), m.people().map { it.tracks.single().id })
    }

    @Test
    fun aGroupIsOnePersonWithAllItsStretchesAndOnlyLabelsChange() {
        val m = model()
        val before = coverage(m)
        m.setPeople(listOf(listOf(1, 2, 4)))
        assertEquals(before, coverage(m))
        val p = m.people()
        assertEquals(2, p.size)
        assertEquals(listOf(1, 2, 4), p[0].tracks.map { it.id })
        assertEquals(0, p[0].first)
        assertEquals(80, p[0].last)
        assertEquals(listOf(3), p[1].tracks.map { it.id })
        // The grouping done as the faces come in is not an undo step.
        assertFalse(m.canUndo)
    }

    @Test
    fun aPersonTurnsOffAndOnTogetherAndPartlyOffTurnsAllOn() {
        val m = model()
        m.setPeople(listOf(listOf(1, 2, 4)))
        val key = m.people()[0].key
        m.togglePersonOff(key)
        assertTrue(m.tracks.filter { it.id in listOf(1, 2, 4) }.all { it.off })
        assertFalse(m.track(3)!!.off)
        assertEquals(1, m.renderTracks().size)
        m.togglePersonOff(key)
        assertEquals(4, m.renderTracks().size)
        // One stretch off by hand: the person is not counted as blurred, and the next tap turns every stretch on (never fewer blurs).
        m.toggleOff(2)
        assertEquals(1, m.peopleOn)
        m.togglePersonOff(key)
        assertEquals(4, m.renderTracks().size)
        assertTrue(m.undo())
        assertTrue(m.track(2)!!.off)
    }

    @Test
    fun peopleOnScreenTogetherCannotBeMergedByHand() {
        val m = model()
        val before = coverage(m)
        // 3 (frames 10-40) is on screen with 1 (0-20) and 2 (30-50).
        assertFalse(m.mergePeople(m.tracks[0].personKey, m.track(3)!!.personKey))
        assertFalse(m.mergePeople(m.track(3)!!.personKey, m.track(2)!!.personKey))
        assertFalse(m.canUndo)
        // 1 and 2 never are: joined, one undo step; then 4 joins them.
        assertTrue(m.mergePeople(m.track(1)!!.personKey, m.track(2)!!.personKey))
        assertEquals(3, m.people().size)
        assertTrue(m.mergePeople(m.track(1)!!.personKey, m.track(4)!!.personKey))
        assertEquals(2, m.people().size)
        assertEquals(before, coverage(m))
        assertFalse(m.mergePeople(m.track(1)!!.personKey, m.track(1)!!.personKey))
        assertFalse(m.mergePeople(m.track(1)!!.personKey, 999))
        assertTrue(m.undo())
        assertEquals(3, m.people().size)
        assertTrue(m.undo())
        assertEquals(4, m.people().size)
        assertFalse(m.canUndo)
    }

    @Test
    fun aStretchCanBeSeparatedAndAWholePersonUnmerged() {
        val m = model()
        m.setPeople(listOf(listOf(1, 2, 4)))
        val before = coverage(m)
        // Nothing to separate from for a blur on its own.
        assertFalse(m.separate(listOf(3)))
        assertFalse(m.separate(listOf(1, 2, 4)))
        assertTrue(m.separate(listOf(2)))
        assertEquals(3, m.people().size)
        assertEquals(listOf(1, 4), m.people().first { it.tracks.any { t -> t.id == 1 } }.tracks.map { it.id })
        assertEquals(before, coverage(m))
        assertTrue(m.undo())
        assertEquals(2, m.people().size)
        assertTrue(m.unmerge(m.people()[0].key))
        assertEquals(4, m.people().size)
        assertEquals(before, coverage(m))
        assertFalse(m.unmerge(m.people()[0].key))
        assertTrue(m.undo())
        assertEquals(2, m.people().size)
    }

    @Test
    fun theKeysOfPeopleNeverCollide() {
        val m = model()
        m.setPeople(listOf(listOf(1, 2)))
        assertTrue(m.separate(listOf(2)))
        val keys = m.people().map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(m.mergePeople(m.track(2)!!.personKey, m.track(4)!!.personKey))
        val k2 = m.people().map { it.key }
        assertEquals(k2.size, k2.toSet().size)
    }

    @Test
    fun aSplitStretchStaysWithItsPerson() {
        val m = model()
        m.setPeople(listOf(listOf(1, 2, 4)))
        val key = m.track(2)!!.personKey
        val id = m.split(2, 40)!!
        assertEquals(key, m.track(id)!!.personKey)
        assertEquals(2, m.people().size)
        assertEquals(4, m.people()[0].tracks.size)
    }

    @Test
    fun aSecondGroupingKeepsHandEditsAndSeparatedPairs() {
        val m = model()
        m.setPeople(listOf(listOf(1, 2, 4)))
        // By hand: 4 is not the same person as the others.
        assertTrue(m.separate(listOf(4)))
        val before = coverage(m)
        // The run finds 1, 2 and 4 again, and now also 3 with nobody (it is on screen with 1 and 2).
        assertFalse(m.addPeople(listOf(listOf(1, 2, 4), listOf(1, 3))))
        assertEquals(listOf(1, 2), m.people().first { it.tracks.any { t -> t.id == 1 } }.tracks.map { it.id })
        assertEquals(listOf(4), m.people().first { it.tracks.any { t -> t.id == 4 } }.tracks.map { it.id })
        assertEquals(before, coverage(m))
        // A whole person taken apart stays apart too.
        assertTrue(m.unmerge(m.track(1)!!.personKey))
        assertFalse(m.addPeople(listOf(listOf(1, 2))))
        assertEquals(4, m.people().size)
    }

    @Test
    fun aFreshGroupingJoinsWhatItFindsAsOneUndoStep() {
        val m = model()
        assertTrue(m.addPeople(listOf(listOf(1, 2, 4))))
        assertEquals(2, m.people().size)
        assertTrue(m.undo())
        assertEquals(4, m.people().size)
        assertFalse(m.addPeople(emptyList()))
    }

    @Test
    fun aPersonNeverHoldsTwoBlursOnScreenTogether() {
        val m = model()
        m.setPeople(listOf(listOf(1, 2)))
        // Trimming blur 2 back over blur 1's frames would put one person twice on screen: the person falls apart.
        m.track(2)!!.start = 10
        m.toggleOff(4)
        val p = m.people().first { it.tracks.any { t -> t.id == 1 } }
        assertEquals(listOf(1), p.tracks.map { it.id })
        assertEquals(4, m.people().size)
    }

    @Test
    fun separatedPairsSurviveUndoAndSaving() {
        val m = model()
        m.setPeople(listOf(listOf(1, 2, 4)))
        assertTrue(m.separate(listOf(4)))
        // Saved and put back into a new model: still never joined.
        val m2 = model()
        m2.restore(m.exportState())
        assertFalse(m2.addPeople(listOf(listOf(1, 4))))
        // Undoing the separation also forgets that it was done by hand: the pair may be joined again.
        assertTrue(m.undo())
        assertEquals(2, m.people().size)
        assertTrue(m.separate(listOf(4)))
        assertTrue(m.undo())
        assertTrue(m.addPeople(listOf(listOf(3, 1))).not())
        assertTrue(m.unmerge(m.track(1)!!.personKey))
        assertTrue(m.undo())
        assertEquals(2, m.people().size)
    }

    @Test
    fun aRunNeverJoinsTwoPeopleAlreadyMade() {
        val two = model()
        // Make a second real person from blurs 4 and 3 (3 is on screen with 1 and 2, so it stays apart from them).
        two.setPeople(listOf(listOf(1, 2), listOf(4, 3)))
        val before = two.people().map { p -> p.tracks.map { it.id } }
        assertFalse(two.addPeople(listOf(listOf(1, 4))))
        assertEquals(before, two.people().map { p -> p.tracks.map { it.id } })
    }

    @Test
    fun aPlanLeavesOutBlursDrawnByHand() {
        val m = model()
        val hand = m.add(5, 0.3f, 0.3f, 0.1f, 0.1f)
        val plan = com.elad.faceblur.analysis.FaceEmbedder.plan(m, 640, 360)
        assertFalse(plan.items.any { it.id == hand })
        assertTrue(plan.prints.keys.none { it == hand })
        assertEquals(4, plan.items.size)
    }

    @Test
    fun aBlurEditedWhileARunWentOnHasAnotherFingerprint() {
        val m = model()
        val was = (1..4).associateWith { m.fingerprint(it) }
        m.setEnd(2, 45)
        m.moveBy(4, 70, 0.05f, 0f)
        m.delete(1)
        assertEquals(was[3], m.fingerprint(3))
        assertTrue(m.fingerprint(2) != was[2])
        assertTrue(m.fingerprint(4) != was[4])
        assertEquals(null, m.fingerprint(1))
        // Turning a blur off is not an edit of what it covers.
        m.track(3)!!.off = true
        assertEquals(was[3], m.fingerprint(3))
    }
}
