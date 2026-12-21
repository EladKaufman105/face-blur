package com.elad.faceblur.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the list of lines does to the model: cutting and bleeping by the recording's word, one undo step each. */
class LineEditModelTest {
    private fun words(vararg at: Long) = at.map { TimedWord(it, it + 400) }

    private fun model(): EditModel {
        val m = EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())
        m.setSentences(
            listOf(
                NewCue(1000, 3400, "aa bb", "", "he", words(1000, 3000)),
                NewCue(6000, 8400, "cc dd", "", "he", words(6000, 8000)),
            ),
        )
        return m
    }

    @Test fun cutsARecordedWordAndBringsItBackOneUndoStepEach() {
        val m = model()
        assertFalse(m.wordCut(1))
        assertTrue(m.toggleCutRecorded(1))
        assertTrue(m.wordCut(1))
        assertFalse(m.wordCut(0))
        assertFalse(m.toggleCutRecorded(1))
        assertFalse(m.wordCut(1))
        assertTrue(m.undo())
        assertTrue(m.wordCut(1))
        assertTrue(m.undo())
        assertFalse(m.wordCut(1))
    }

    @Test fun cutsAWholeLineAndSaysWhenItIsGone() {
        val m = model()
        val c = m.cues.minBy { it.startMs }
        assertFalse(m.lineGone(c))
        assertTrue(m.toggleCutLine(c.id))
        assertTrue(m.lineCut(c))
        assertTrue(m.lineGone(c))
        assertTrue(m.wordCut(0) && m.wordCut(1))
        assertFalse(m.wordCut(2))
        assertFalse(m.toggleCutLine(c.id))
        assertFalse(m.lineGone(c))
        // Word by word: the line is gone once every word of it is.
        m.toggleCutRecorded(0)
        assertFalse(m.lineGone(c))
        m.toggleCutRecorded(1)
        assertTrue(m.lineGone(c))
    }

    @Test fun bleepsTheRecordedWordAndRemovesManyInOneUndoStep() {
        val m = model()
        assertTrue(m.toggleBleepWord(0))
        assertTrue(m.toggleBleepWord(2))
        assertEquals(setOf(0, 2), m.bleepedSet())
        m.unbleepWords(listOf(0, 2))
        assertTrue(m.bleepedSet().isEmpty())
        assertTrue(m.undo())
        assertEquals(setOf(0, 2), m.bleepedSet())
    }

    @Test fun aBleepedWordOfADeletedLineIsListedAndCanBeRestored() {
        val m = model()
        m.toggleBleepWord(1)
        assertTrue(m.orphanWords().isEmpty())
        m.deleteCue(m.cues.minBy { it.startMs }.id)
        assertEquals(listOf(1), m.orphanWords())
        // Still bleeped in the sound.
        assertTrue(m.bleeps.isNotEmpty())
        assertFalse(m.toggleBleepWord(1))
        assertTrue(m.orphanWords().isEmpty())
        assertTrue(m.bleeps.isEmpty())
    }

    @Test fun editingTheTextMovesNoWordTimeAndNoBleep() {
        val m = model()
        m.toggleBleepWord(0)
        val times = m.words.map { it.t.startMs to it.t.endMs }
        val bleeps = m.bleeps.toMap()
        val c = m.cues.minBy { it.startMs }
        m.setCueTexts(c.id, "something else entirely written here", "")
        assertEquals(times, m.words.map { it.t.startMs to it.t.endMs })
        assertEquals(bleeps, m.bleeps.toMap())
        assertEquals(setOf(0), m.bleepedSet())
    }
}
