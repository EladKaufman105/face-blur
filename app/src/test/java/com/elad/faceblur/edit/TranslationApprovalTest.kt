package com.elad.faceblur.edit

import com.elad.faceblur.project.ProjectStore
import com.elad.faceblur.subs.Srt
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * "I checked, show it": a hidden translation the person approved shows, in the video and the .srt, only while everything it was
 * approved for is as it was. And the line editor's draft: saved in one step, split and merged with it, translated without touching
 * the model.
 */
class TranslationApprovalTest {
    @get:Rule val tmp = TemporaryFolder()

    private val three = listOf(TimedWord(0, 1000), TimedWord(1000, 2000), TimedWord(2000, 3000))
    private val later = listOf(TimedWord(4000, 5000), TimedWord(5000, 6000))

    private fun empty() = EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())

    /** "שלום עולם יפה" with its middle word bleeped and a translation typed by hand, and a second sentence. */
    private fun model(en: String = "Hello beautiful"): EditModel {
        val m = empty()
        m.setSentences(listOf(NewCue(0, 3000, "שלום עולם יפה", en, "he", three), NewCue(4000, 6000, "להתראות חברים", "Bye friends", "he", later)))
        m.toggleBleep(m.cues[0].id, 1)
        return m
    }

    private fun approved(): Pair<EditModel, Int> {
        val m = model()
        val id = m.cues[0].id
        assertTrue(m.approveTranslation(id, true))
        assertTrue(shows(m, id))
        return m to id
    }

    /** The preview's rule, the video's and the .srt's: they are one. */
    private fun shows(m: EditModel, id: Int): Boolean {
        val preview = m.translationShown(m.cue(id)!!, true)
        val exported = m.exportCues(true).first { it.id == id }.en.isNotBlank()
        assertEquals(preview, exported)
        assertEquals(preview, Srt.format(m.srtCues(true).filter { it.id == id }, english = true).isNotBlank())
        return preview
    }

    @Test
    fun anApprovalShowsTheTranslationInOneUndoStep() {
        val (m, id) = approved()
        // Its own field: the translation is still not one the translator made.
        assertNull(m.cue(id)!!.trm)
        assertTrue(m.translationJobs(true).none { it.group == m.cue(id)!!.group })
        assertTrue(m.undo())
        assertFalse(shows(m, id))
        assertTrue(m.redo())
        assertTrue(shows(m, id))
    }

    /** Every way the approval can stop being about what is there: hidden again, and not back by changing it back. */
    @Test
    fun anyLaterChangeTakesTheApprovalAway() {
        val changes: List<Pair<String, (EditModel, Int) -> Unit>> = listOf(
            "text" to { m, id -> m.setCueTexts(id, "שלום עולם נחמד", m.cue(id)!!.en) },
            "translation" to { m, id -> m.setCueTexts(id, m.cue(id)!!.srcText, "Hello nice") },
            "typing" to { m, id -> m.typeCueTexts(id, m.cue(id)!!.srcText, "Hello beautiful!", fresh = true) },
            "replace all" to { m, _ -> m.replaceAll("beautiful", "pretty") },
            "another bleep" to { m, id -> m.toggleBleep(id, 2) },
            "its bleep off and on" to { m, id -> m.toggleBleep(id, 1); m.toggleBleep(id, 1) },
            "split" to { m, id -> assertTrue(m.splitCueAtWord(id, 2) >= 0) },
            "merge" to { m, id -> assertTrue(m.mergeWithNext(id)) },
            "a new translation" to { m, id -> m.fillGroup(m.cue(id)!!.group, "Hello **** pretty", true, "something else") },
        )
        for ((what, change) in changes) {
            val (m, id) = approved()
            change(m, id)
            assertTrue(what, m.cues.none { it.ok != null })
            assertFalse(what, m.cue(id)?.let { m.translationShown(it, true) } == true)
        }
        // Changed and changed back: still not approved.
        val (m, id) = approved()
        val was = m.cue(id)!!.en
        m.setCueTexts(id, m.cue(id)!!.srcText, "x")
        m.setCueTexts(id, m.cue(id)!!.srcText, was)
        assertFalse(shows(m, id))
        // A new recognition and an imported file start over.
        val (n, _) = approved()
        n.setSentences(listOf(NewCue(0, 3000, "שלום עולם יפה", "Hello beautiful", "he", three)))
        assertFalse(shows(n, n.cues[0].id))
        val (i, _) = approved()
        i.importCues(listOf(NewCue(0, 3000, "שלום עולם יפה", "Hello beautiful", "he", null)))
        assertTrue(i.cues.none { it.ok != null })
    }

    @Test
    fun theOtherSentenceDoesNotTouchIt() {
        val (m, id) = approved()
        m.setCueTexts(m.cues[1].id, "להתראות", "Bye")
        assertTrue(shows(m, id))
    }

    /** Two sentences, the first one's translation typed by hand; [bleeps]: words of the second bleeped ("נדבר על סודות."). */
    private fun two(vararg bleeps: Int, en: String = "secrets, everyone", second: String = "נדבר על סודות."): EditModel {
        val m = empty()
        val at = listOf(TimedWord(4000, 5000), TimedWord(5000, 6000), TimedWord(6000, 7000))
        m.setSentences(listOf(NewCue(0, 2000, "שלום לכולם.", en, "he", three.take(2)), NewCue(4000, 7000, second, "", "he", at.take(second.split(" ").size))))
        for (i in bleeps) m.toggleBleep(m.cues[1].id, i)
        return m
    }

    private fun approveFirst(m: EditModel): Int = m.cues[0].id.also { assertTrue(m.approveTranslation(it, true)); assertTrue(shows(m, it)) }

    /** An approval is for the words bleeped in the whole video then: a new one on another sentence takes it away. */
    @Test
    fun aNewWordBleepedOnAnotherSentenceTakesTheApprovalAway() {
        val m = two(0)
        val id = approveFirst(m)
        val other = m.cues[1].id
        m.toggleBleep(other, 2) // סודות
        assertNull(m.cue(id)!!.ok)
        assertFalse(shows(m, id))
        assertFalse(Srt.format(m.srtCues(true), english = true).contains("secrets"))
        // Undo gives back what there was, as it does; taking the bleep off by hand does not.
        assertTrue(m.undo())
        assertTrue(shows(m, id))
        assertTrue(m.redo())
        m.toggleBleep(other, 2)
        assertFalse(shows(m, id))
    }

    @Test
    fun aBleepRemovedOrOneMoreOfTheSameWordKeepsIt() {
        val m = two(0, 2)
        val id = approveFirst(m)
        val other = m.cues[1].id
        m.toggleBleep(other, 2)
        assertTrue(shows(m, id))
        m.toggleBleep(other, 2)
        assertTrue(shows(m, id))
        m.toggleBleep(other, 0)
        m.toggleBleep(other, 2)
        assertTrue(shows(m, id))
        // (The review's swap: given for one word, that one taken off, another bleeped.)
        val n = two(0)
        val first = approveFirst(n)
        n.toggleBleep(n.cues[1].id, 0)
        assertTrue(shows(n, first))
        n.toggleBleep(n.cues[1].id, 2)
        assertFalse(shows(n, first))
        // Another occurrence of an already bleeped word.
        val twice = two(0, second = "סודות על סודות.")
        val kept = approveFirst(twice)
        twice.toggleBleep(twice.cues[1].id, 2)
        assertTrue(shows(twice, kept))
    }

    /** The text of a bleeped word edited: what it says now is not known to the approval. */
    @Test
    fun aBleepedWordEditedOnAnotherSentenceTakesItAway() {
        val m = two(2)
        val id = approveFirst(m)
        m.setCueTexts(m.cues[1].id, "נדבר על מטמונים.", "")
        assertFalse(shows(m, id))
    }

    /** A bleep over no known word, an approval of the older form or a forged one: not approved. */
    @Test
    fun unknownWordsAndOldOrForgedStampsApproveNothing() {
        val m = two(2)
        val id = approveFirst(m)
        val stamp = m.cue(id)!!.ok!!
        for (bad in listOf(stamp.substringBeforeLast('\u0001'), stamp.substringBeforeLast('\u0001') + "\u0001", "x", "")) {
            m.cues[0].ok = bad
            assertFalse(bad, m.translationShown(m.cues[0], true))
        }
        val state = m.also { it.cues[0].ok = stamp }.exportState()
        val back = empty().also { it.restore(EditState(state.tracks, state.cues, state.bleeps + longArrayOf(9000, 9500), state.nextId, state.nextCueId, words = state.words)) }
        assertTrue(back.cues.all { it.ok == null })
        assertFalse(back.approveTranslation(back.cues[0].id, true))
    }

    /** A word a neighbour's bleep covers is a bleeped one: a translation that says it can't be approved. */
    @Test
    fun aCoveredWordCannotBeSaidByAnApprovedTranslation() {
        val m = empty()
        m.setSentences(listOf(NewCue(0, 3000, "foo bar", "bar x", "he", listOf(TimedWord(1000, 1500), TimedWord(1050, 1450)))))
        m.toggleBleep(m.cues[0].id, 0)
        assertTrue(m.translationSaysBleeped(m.cues[0]))
        assertFalse(m.approveTranslation(m.cues[0].id, true))
    }

    @Test
    fun aTranslationThatSaysTheBleepedWordCannotBeApproved() {
        for (en in listOf("Hello עולם", "שלום, ועולם!")) {
            val m = model(en)
            assertTrue(m.translationSaysBleeped(m.cues[0]))
            assertFalse(m.approveTranslation(m.cues[0].id, true))
            assertNull(m.cues[0].ok)
            // Not even with a stamp of it (a tampered or wrong project).
            m.cues[0].ok = m.approvalStamp(m.cues[0])
            assertFalse(m.translationShown(m.cues[0], true))
        }
    }

    @Test
    fun itIsSavedAndAnOldProjectHasNone() {
        val (m, id) = approved()
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, m.exportState())
        val back = empty().also { it.restore(ProjectStore.readEdits(f)) }
        assertEquals(m.cue(id)!!.ok, back.cue(id)!!.ok)
        assertTrue(shows(back, id))
        // A project saved without approvals (every project from before them): not approved.
        val old = model()
        ProjectStore.writeEdits(f, old.exportState())
        assertTrue(ProjectStore.readEdits(f).cues.all { it.ok == null })
        // A stamp that is not of what is there (another video's, a hand-edited file) shows nothing.
        old.cues[0].ok = "not this"
        assertFalse(old.translationShown(old.cues[0], true))
    }

    private fun draft(m: EditModel, id: Int, spoken: String = m.cue(id)!!.srcText, translation: String = m.cue(id)!!.otherText) =
        EditModel.LineDraft(id, spoken, translation)

    @Test
    fun aDraftIsTranslatedFromItsMaskedTextAndLeavesTheModelAlone() {
        val m = model()
        val id = m.cues[0].id
        val d = draft(m, id, spoken = "שלום עולם נחמד")
        val job = m.withDraft(d) { m.sentenceJob(id, true) }!!
        assertEquals("שלום **** נחמד", job.source)
        assertEquals("שלום **** נחמד" to "", job.pair)
        assertEquals("שלום עולם יפה", m.cue(id)!!.srcText)
        val fill = m.withDraft(d) { m.fillOf(job, "Hello **** nice") }!!
        val full = d.copy(translation = fill.parts[id]!!, fill = fill)
        assertFalse(m.withDraft(full) { m.needsTranslation(id, true) }!!)
        assertTrue(m.withDraft(full) { m.translationShown(it, true) }!!)
        assertNull(m.cue(id)!!.trm)
        // Saved: the text and the translation with their source, one undo step.
        assertTrue(m.saveDraft(full))
        assertEquals("Hello **** nice", m.cue(id)!!.en)
        assertEquals("שלום **** נחמד", m.cue(id)!!.trm)
        assertTrue(shows(m, id))
        assertTrue(m.undo())
        assertEquals("שלום עולם יפה", m.cue(id)!!.srcText)
        assertEquals("Hello beautiful", m.cue(id)!!.en)
    }

    @Test
    fun aDraftsApprovalIsSavedOnlyWithWhatWasChecked() {
        val m = model()
        val id = m.cues[0].id
        val d = draft(m, id, translation = "Hello pretty")
        val stamp = m.withDraft(d) { m.approvalStamp(it) }!!
        assertNull(m.cue(id)!!.ok)
        assertTrue(m.saveDraft(d.copy(translation = "Hello other", approved = stamp)))
        assertFalse(shows(m, id))
        m.undo()
        assertTrue(m.saveDraft(d.copy(approved = stamp)))
        assertTrue(shows(m, id))
    }

    /** A split or a merge from the editor saves the draft first: the same result as saving and then doing it, in one undo step. */
    @Test
    fun splitAndMergeKeepTheDraftBleepsAndWordTimes() {
        fun words(m: EditModel) = m.cues.map { c -> listOf(c.srcText, c.startMs, c.endMs, c.wi, m.bleepedWords(c), c.words?.map { it.startMs }) }
        val a = model()
        val b = model()
        val id = a.cues[0].id
        assertTrue(a.saveThen(draft(a, id, spoken = "היי עולם יפה")) { a.splitCueAtWord(id, 2) >= 0 })
        b.editCueTexts(id, "היי עולם יפה", b.cue(id)!!.otherText)
        assertTrue(b.splitCueAtWord(id, 2) >= 0)
        assertEquals(words(b), words(a))
        assertTrue(a.undo())
        assertEquals("שלום עולם יפה", a.cue(id)!!.srcText)
        assertEquals(2, a.cues.size)

        assertTrue(a.saveThen(draft(a, id, spoken = "היי עולם יפה")) { a.mergeWithNext(id) })
        assertEquals("היי עולם יפה להתראות חברים", a.cues.single().srcText)
        assertTrue(a.undo())
        assertEquals(2, a.cues.size)
        assertEquals("שלום עולם יפה", a.cue(id)!!.srcText)

        // Refused: nothing changes, the draft neither.
        assertFalse(a.saveThen(draft(a, id, spoken = "היי")) { a.splitCueAtWord(id, 1) >= 0 })
        assertEquals("שלום עולם יפה", a.cue(id)!!.srcText)
    }

    @Test
    fun aSentenceGoesIntoTheLanguageOfTheOtherTranslations() {
        fun m(vararg cues: NewCue) = empty().also { it.setSentences(cues.toList()) }
        fun target(m: EditModel, i: Int, pick: String? = null, auto: Boolean = false) = m.translationTarget(m.sentenceJob(m.cues[i].id, true)!!, pick, auto)
        // A reopened project: the pick is unknown, the other lines say.
        val ar = m(NewCue(0, 1000, "שלום", "", "he", null), NewCue(2000, 3000, "להתראות", "مع السلامة", "he", null))
        assertEquals("ar", target(ar, 0))
        assertEquals("ar", target(ar, 0, pick = "ru"))
        // Speech in two languages, automatic: each its own way.
        val both = m(NewCue(0, 1000, "שלום", "Hello", "he", null), NewCue(2000, 3000, "", "Good night", "en", null))
        assertEquals("he", target(both, 1, auto = true))
        assertEquals("en", target(both, 0, auto = true))
        // Nothing to go by: the pick, or the old automatic; with neither, nothing is translated.
        assertNull(target(m(NewCue(0, 1000, "שלום", "", "he", null)), 0))
        assertEquals("en", target(m(NewCue(0, 1000, "שלום", "", "he", null)), 0, auto = true))
        assertEquals("ru", target(m(NewCue(0, 1000, "שלום", "", "he", null)), 0, pick = "ru"))
    }
}
