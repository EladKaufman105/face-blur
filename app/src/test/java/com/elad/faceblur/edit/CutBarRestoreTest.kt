package com.elad.faceblur.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cut stretch's restore bar (a tap on a cut on the timeline): the model's part. [EditModel.restoreCutStartingAt] brings back the stretch
 * that starts at the given time (the bar's), one undo step, and does nothing for a time that starts no cut; the playhead being inside a cut
 * ([EditModel.cutAt]) is no longer what offers it (the editor shows nothing for that).
 */
class CutBarRestoreTest {
    private fun model(): EditModel {
        val n = 300
        return EditModel(LongArray(n) { it * 33_333L }, IntArray(0), FloatArray(n * 2), 9f / 16f, emptyMap(), 30f, emptyList())
    }

    @Test fun restoresOnlyThatCutAndUndoBringsItBack() {
        val m = model()
        m.cut(1000, 2000)
        m.cut(5000, 6000)
        assertEquals(2, m.removed.size)
        assertTrue(m.restoreCutStartingAt(1000))
        assertEquals(listOf(5000L), m.removed.keys.toList())
        assertTrue(m.undo())
        assertEquals(listOf(1000L, 5000L), m.removed.keys.toList())
    }

    @Test fun aTimeThatStartsNoCutDoesNothing() {
        val m = model()
        m.cut(1000, 2000)
        assertFalse(m.restoreCutStartingAt(1500))
        assertFalse(m.restoreCutStartingAt(0))
        assertEquals(1, m.removed.size)
    }

    @Test fun thePlayheadInsideACutStillFindsIt() {
        val m = model()
        m.cut(1000, 2000)
        assertEquals(1000L, m.cutAt(1500)!![0])
        assertNull(m.cutAt(2500))
    }
}
