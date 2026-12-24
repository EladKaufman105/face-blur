package com.elad.faceblur.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteUndoTest {
    private val saved = object : Tombstones {
        var ids = emptySet<String>()
        override fun read() = ids
        override fun write(ids: Set<String>) { this.ids = ids }
    }
    private val erased = ArrayList<String>()
    private var works = true
    private fun undo() = DeleteUndo(saved) { id, gone ->
        erased += id
        if (works) gone()
    }

    @Test
    fun aDeletedProjectIsOnlyHiddenUntilItsTimeIsUp() {
        val d = undo()
        d.schedule("a")
        assertEquals(setOf("a"), d.hidden())
        assertTrue(erased.isEmpty())
        d.commit()
        assertEquals(listOf("a"), erased)
        assertTrue(d.hidden().isEmpty())
        d.commit()
        assertEquals(listOf("a"), erased)
    }

    @Test
    fun undoBringsItBackAndNothingIsErased() {
        val d = undo()
        d.schedule("a")
        assertTrue(d.undo())
        assertTrue(d.hidden().isEmpty())
        d.commit()
        assertTrue(erased.isEmpty())
        assertFalse(d.undo())
    }

    @Test
    fun deletingAnotherErasesTheFirstAndUndoIsForTheLastOne() {
        val d = undo()
        d.schedule("a")
        d.schedule("b")
        assertEquals(listOf("a"), erased)
        assertEquals("b", d.waiting)
        d.undo()
        assertEquals(listOf("a"), erased)
        assertTrue(d.hidden().isEmpty())
    }

    @Test
    fun aKilledAppFinishesTheDeleteOnItsNextStart() {
        undo().schedule("a")
        val next = undo()
        assertEquals(setOf("a"), next.hidden())
        next.finishLeftovers()
        assertEquals(listOf("a"), erased)
        assertTrue(next.hidden().isEmpty())
    }

    @Test
    fun whatCouldNotBeErasedStaysHiddenAndIsTriedAgain() {
        works = false
        val d = undo()
        d.schedule("a")
        d.commit()
        assertEquals(setOf("a"), d.hidden())
        works = true
        undo().finishLeftovers()
        assertEquals(listOf("a", "a"), erased)
        assertTrue(saved.ids.isEmpty())
    }

    @Test
    fun aProjectThatIsOpenedIsNotErased() {
        val d = undo()
        d.schedule("a")
        d.cancel("a")
        assertNull(d.waiting)
        d.commit()
        d.finishLeftovers()
        assertTrue(erased.isEmpty())
    }
}
