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

    // ------------------------------------------------------------------ typing and undo

    private fun EditModel.first() = cues.minBy { it.startMs }
    private fun EditModel.type(id: Int, text: String, atMs: Long, fresh: Boolean = false) = typeCueTexts(id, text, "", fresh, atMs)

    @Test fun undoAfterTypingBleepTypingKeepsTheBleep() {
        val m = model()
        val id = m.first().id
        m.type(id, "aa bb x", 0, fresh = true)
        m.toggleBleepWord(0)
        m.type(id, "aa bb xy", 100)
        m.undo()
        assertEquals(setOf(0), m.bleepedSet())
        assertEquals("aa bb x", m.first().srcText)
    }

    @Test fun undoAfterTypingCutTypingKeepsTheCut() {
        val m = model()
        val id = m.first().id
        m.type(id, "aa bb x", 0, fresh = true)
        m.toggleCutRecorded(0)
        m.type(id, "aa bb xy", 100)
        m.undo()
        assertTrue(m.wordCut(0))
        assertEquals("aa bb x", m.first().srcText)
    }

    @Test fun typingAfterAnUndoIsItsOwnStepAndDropsTheRedo() {
        val m = model()
        val id = m.first().id
        m.type(id, "one", 0, fresh = true)
        m.undo()
        assertEquals("aa bb", m.first().srcText)
        m.type(id, "two", 100)
        // The redo of "one" is gone.
        assertFalse(m.redo())
        assertTrue(m.undo())
        assertEquals("aa bb", m.first().srcText)
        assertTrue(m.redo())
        assertEquals("two", m.first().srcText)
    }

    @Test fun keystrokesAreOneStepAndAPauseOrAnotherLineStartsANewOne() {
        val m = model()
        val (a, b) = m.cues.sortedBy { it.startMs }.map { it.id }
        m.type(a, "a1", 0, fresh = true)
        m.type(a, "a12", 500)
        m.type(a, "a123", 1301)
        m.type(b, "b1", 1400)
        m.undo()
        assertEquals("cc dd", m.cue(b)!!.srcText)
        assertEquals("a123", m.cue(a)!!.srcText)
        m.undo()
        assertEquals("a12", m.cue(a)!!.srcText)
        m.undo()
        assertEquals("aa bb", m.cue(a)!!.srcText)
    }

    // ------------------------------------------------------------------ bleeps a neighbour covers

    private fun close(vararg words: TimedWord): EditModel {
        val m = EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())
        m.setSentences(listOf(NewCue(0, 5000, words.indices.joinToString(" ") { "w$it" }, "", "he", words.toList())))
        return m
    }

    @Test fun aTapOnAWordOnlyItsNeighbourCoversMakesNoStepAndKeepsTheRedo() {
        // The second word lies inside the first one's bleep.
        val m = close(TimedWord(1000, 2000), TimedWord(1400, 1500), TimedWord(4000, 4400))
        m.toggleBleepWord(0)
        m.toggleBleepWord(2)
        m.undo()
        assertTrue(1 in m.bleepedSet())
        val before = m.bleeps.toMap()
        assertTrue("still bleeped", m.toggleBleepWord(1))
        assertEquals(before, m.bleeps.toMap())
        assertTrue(m.redo())
        assertTrue(2 in m.bleepedSet())
    }

    @Test fun twoOrphansWithTheSameStretchDoNotKeepEachOther() {
        val m = close(TimedWord(1000, 1400), TimedWord(1000, 1400))
        m.toggleBleepWord(0)
        m.deleteCue(m.cues[0].id)
        assertEquals(listOf(0, 1), m.orphanWords())
        assertFalse(m.toggleBleepWord(0))
        assertTrue(m.bleeps.isEmpty())
    }
}
