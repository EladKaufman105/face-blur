package com.elad.faceblur.edit

import com.elad.faceblur.project.ProjectStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A subtitle never shows a bleeped word, even after its text was edited or the speech was recognized again (its word times
 * no longer say where the word is): the bleeped word's text hides it, and a subtitle that may still show it is flagged.
 */
class BleepTextMaskTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun model(): EditModel {
        val n = 10
        return EditModel(LongArray(n) { it * 333_333L }, IntArray(0), FloatArray(n * 2), 16f / 9f, emptyMap(), 30f, emptyList())
    }

    /** "a b SECRET" over 0-3000 ms, SECRET said at 2500-3000 and bleeped. */
    private fun withSecretBleeped(): EditModel {
        val m = model()
        m.setSentences(listOf(NewCue(0, 3000, "a b SECRET", "", "he", listOf(TimedWord(0, 1000), TimedWord(1000, 2500), TimedWord(2500, 3000)))))
        assertTrue(m.toggleBleep(m.cues[0].id, 2))
        return m
    }

    private fun shown(m: EditModel) = m.exportCues(true)[0].he

    @Test
    fun anEditThatChangesTheWordCountStillHidesTheBleepedWord() {
        val m = withSecretBleeped()
        assertEquals("a b ****", shown(m))
        // The repro: a word added, the times are spread by length and the bleep no longer covers half of the last token.
        m.editCueTexts(m.cues[0].id, "a really b SECRET", "")
        assertEquals("a really b ****", shown(m))
        assertTrue(m.maskWarned().isEmpty())
        // The same while typing (no undo step per key).
        m.setCueTexts(m.cues[0].id, "a really truly b SECRET", "")
        assertEquals("a really truly b ****", shown(m))
    }

    @Test
    fun punctuationAndCaseDoNotHideTheWord() {
        val m = withSecretBleeped()
        m.editCueTexts(m.cues[0].id, "so a b, \"Secret!\"", "")
        assertEquals("so a b, \"****!\"", shown(m))
    }

    @Test
    fun recognizingTheSpeechAgainStillHidesIt() {
        val m = withSecretBleeped()
        // New words: the same word is timed 1900-3000, so the bleep (2500-3000) covers under half of it.
        m.setSentences(listOf(NewCue(0, 3000, "a b SECRET", "", "he", listOf(TimedWord(0, 900), TimedWord(900, 1900), TimedWord(1900, 3000)))))
        assertEquals(setOf(2), m.bleepedWords(m.cues[0]))
        assertEquals("a b ****", shown(m))
        // Another text (the word moved, the count changed): still hidden by what it says.
        m.setSentences(listOf(NewCue(0, 3000, "hello a b SECRET now", "", "he", null)))
        // (The last token may be hidden by place as well: the times are spread by length. Never fewer than the word's text.)
        assertTrue(3 in m.bleepedWords(m.cues[0]) && shown(m).startsWith("hello a b ****"))
    }

    @Test
    fun aSubtitleWhereTheBleepedWordIsInNoTokenIsFlaggedUntilFixed() {
        val m = withSecretBleeped()
        assertTrue(m.maskWarned().isEmpty())
        m.editCueTexts(m.cues[0].id, "x y z w", "")
        assertEquals(listOf(m.cues[0].id), m.maskWarned().map { it.id })
        // Typing the word back hides it and takes the flag away.
        m.editCueTexts(m.cues[0].id, "x secret z w", "")
        assertEquals(true, shown(m).contains("x **** z"))
        assertTrue(m.maskWarned().isEmpty())
    }

    @Test
    fun aBleepOverOnlyAnEdgeOfASubtitleIsNotFlagged() {
        val m = model()
        m.setSentences(listOf(
            NewCue(0, 3000, "a b c", "", "he", listOf(TimedWord(0, 1000), TimedWord(1000, 2000), TimedWord(2000, 3000))),
            NewCue(2950, 5000, "d e f", "", "he", listOf(TimedWord(2950, 3500), TimedWord(3500, 4000), TimedWord(4000, 5000))),
        ))
        m.bleeps[2000L] = 3000L
        assertTrue(m.maskWarned().isEmpty())
    }

    @Test
    fun takingTheBleepBackShowsTheWordAgainAndUndoBringsItBack() {
        val m = withSecretBleeped()
        m.editCueTexts(m.cues[0].id, "a really b SECRET", "")
        // The bleep is on by text; the tap un-bleeps by place only if the place is bleeped: clearing is the sure way.
        m.clearBleeps()
        assertEquals("a really b SECRET", shown(m))
        assertTrue(m.undo())
        assertEquals("a really b ****", shown(m))
    }

    @Test
    fun theTextsSurviveSavingAndLoading() {
        val m = withSecretBleeped()
        m.editCueTexts(m.cues[0].id, "a really b SECRET", "")
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, m.exportState())
        val m2 = model()
        m2.restore(ProjectStore.readEdits(f))
        assertEquals("a really b ****", m2.exportCues(true)[0].he)
        assertFalse(m2.bleepTexts.isEmpty())
    }

    @Test
    fun aProjectFromBeforeTheTextsReadsThemFromItsTimedWords() {
        val m = withSecretBleeped()
        val old = m.exportState()
        val m2 = model()
        m2.restore(EditState(old.tracks, old.cues, old.bleeps, 1, 5))
        m2.editCueTexts(m2.cues[0].id, "a really b SECRET", "")
        assertEquals("a really b ****", m2.exportCues(true)[0].he)
    }
}
