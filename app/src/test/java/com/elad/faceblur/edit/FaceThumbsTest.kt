package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import org.junit.Assert.assertEquals
import org.junit.Test

/** The faces list's pictures: a frame that can't be read for a moment is tried again, and never holds up the others. */
class FaceThumbsTest {
    private val specs = (1..3).map { FaceThumbs.Spec(it, Box(0.5f, 0.5f, 0.1f, 0.1f), 0L) }
    private val asked = ArrayList<List<Int>>()
    private val shown = ArrayList<Set<Int>>()

    private fun run(isActive: () -> Boolean = { true }, reads: (id: Int, pass: Int) -> Boolean) =
        FaceThumbs.withRetries<String>(specs, isActive, waitMs = 1, onPass = { shown += it.keys }) { left, out ->
            asked += left.map { it.id }
            for (s in left) if (reads(s.id, asked.size)) out[s.id] = "picture ${s.id}"
        }

    @Test fun aFrameThatFailedOnceIsReadAgain() {
        assertEquals(setOf(1, 2, 3), run { id, pass -> id != 1 || pass == 2 }.keys)
        assertEquals("only the missing one is asked for again", listOf(listOf(1, 2, 3), listOf(1)), asked)
        assertEquals("the others don't wait for it", listOf(setOf(2, 3), setOf(1, 2, 3)), shown)
    }

    @Test fun nothingIsReadTwiceWhenAllWorked() {
        assertEquals(3, run { _, _ -> true }.size)
        assertEquals(1, asked.size)
    }

    @Test fun aFrameThatNeverComesEndsTheTries() {
        assertEquals(setOf(1, 3), run { id, _ -> id != 2 }.keys)
        assertEquals(4, asked.size)
    }

    @Test fun leavingTheListStopsTheTries() {
        var here = true
        assertEquals(emptySet<Int>(), run({ here }) { _, _ -> here = false; false }.keys)
        assertEquals(1, asked.size)
    }
}
