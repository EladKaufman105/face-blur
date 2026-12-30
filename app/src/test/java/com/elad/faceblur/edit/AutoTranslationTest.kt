package com.elad.faceblur.edit

import com.elad.faceblur.project.ProjectStore
import com.elad.faceblur.subs.Align
import com.elad.faceblur.subs.SpokenWord
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The translations when the bleeps change: a translation that showed is made again from the masked text or brought back; any
 * other not made from exactly the text shown waits for the person's approval, hidden. The model's side; the engine's answers are given here by hand.
 */
class AutoTranslationTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun empty() = EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())

    private fun at(from: Long, n: Int) = (0 until n).map { TimedWord(from + it * 1000, from + it * 1000 + 900) }

    /** "שלום דני היקר" translated by the engine, and "נתראה מחר בבוקר" whose translation was typed by hand. */
    private fun model(second: String = "See you tomorrow morning"): EditModel {
        val m = empty()
        m.setSentences(listOf(NewCue(0, 3000, "שלום דני היקר", "", "he", at(0, 3)), NewCue(4000, 7000, "נתראה מחר בבוקר", second, "he", at(4000, 3))))
        val job = m.sentenceJob(m.cues[0].id, true)!!
        assertTrue(m.fillIfUnchanged(job, "Hello dear Danny", true))
        return m
    }

    private fun EditModel.shows(i: Int): Boolean {
        val shown = translationShown(cues[i], true)
        assertEquals(shown, exportCues(true).first { it.id == cues[i].id }.en.isNotBlank())
        return shown
    }

    private fun EditModel.bleep(i: Int = 0, word: Int = 1) = toggleBleep(cues[i].id, word)

    @Test
    fun aBleepedSentenceWaitsAndIsTranslatedFromTheMaskedTextOnly() {
        val m = model()
        assertTrue(m.bleep())
        assertFalse(m.shows(0))
        val item = m.autoWork(true).single()
        assertEquals("שלום **** היקר", item.job.source)
        assertEquals("שלום **** היקר" to "", item.job.pair)
        assertFalse(item.byHand)
        assertTrue(m.arrived(item, "Hello dear ****"))
        assertTrue(m.shows(0))
        assertEquals("Hello dear ****", m.cues[0].en)
        // The arrival made no step: one undo takes the bleep back, with the translation as it was.
        assertTrue(m.undo())
        assertEquals("Hello dear Danny", m.cues[0].en)
        assertTrue(m.shows(0))
        assertTrue(m.shows(1))
        assertEquals("See you tomorrow morning", m.cues[1].en)
        // And the redo, not broken by the arrival, gives the arrived one.
        assertTrue(m.redo())
        assertEquals("Hello dear ****", m.cues[0].en)
        assertTrue(m.shows(0))
    }

    @Test
    fun anUnbleepBringsBackWhatThereWas() {
        val m = model()
        m.bleep()
        // Off again before anything came.
        m.bleep()
        assertEquals("Hello dear Danny", m.cues[0].en)
        assertTrue(m.shows(0))
        assertTrue(m.autoWork(true).isEmpty())
        // Off after it came.
        m.bleep()
        m.arrived(m.autoWork(true).single(), "Hello dear ****")
        m.bleep()
        assertEquals("Hello dear Danny", m.cues[0].en)
        assertTrue(m.shows(0))
        assertTrue(m.cues.all { it.pend == 0 })
    }

    @Test
    fun noStarsStayOnceTheWordIsNotBleeped() {
        val m = model()
        m.bleep()
        m.arrived(m.autoWork(true).single(), "Hello dear ****")
        // The text changed since: there is nothing to bring back, so it is made again, and never shows with its stars.
        m.setCueTexts(m.cues[0].id, "שלום דני הטוב", m.cues[0].en)
        m.clearBleeps()
        assertFalse(m.shows(0))
        val item = m.autoWork(true).single()
        assertEquals("שלום דני הטוב", item.job.source)
        m.arrived(item, "Hello good Danny")
        assertTrue(m.shows(0))
    }

    @Test
    fun anAnswerForAnOldStateIsDropped() {
        val m = model()
        m.bleep()
        val old = m.autoWork(true).single()
        assertTrue(m.undo())
        assertFalse(m.arrived(old, "Hello dear ****"))
        assertEquals("Hello dear Danny", m.cues[0].en)
        assertTrue(m.redo())
        assertFalse(m.shows(0))
        // A second word before the first answer: the first answer is for a text that is gone.
        m.bleep(0, 2)
        assertFalse(m.arrived(old, "Hello dear ****"))
        assertFalse(m.shows(0))
        assertEquals("שלום **** ****", m.autoWork(true).single().job.source)
    }

    @Test
    fun aHandCorrectedTranslationOfTheBleepedSentenceIsReplaced() {
        val m = model()
        m.setCueTexts(m.cues[0].id, m.cues[0].srcText, "Hi dearest Daniel")
        m.approveTranslation(m.cues[0].id, true)
        m.bleep()
        assertTrue(m.autoWork(true).single().byHand)
    }

    @Test
    fun aTypedTranslationOnAnotherLineWaitsForApproval() {
        // French, and Hebrew with English: no translation a person typed shows by itself once something is bleeped.
        for (typed in listOf("See you tomorrow morning", "À demain matin, Dany", "נתראה עם Danny")) {
            val m = model(typed)
            m.bleep()
            assertFalse(typed, m.shows(1))
            assertEquals(typed, m.cues[1].en)
            assertEquals(0, m.cues[1].pend)
            assertTrue(m.autoWork(true).none { it.job.group == m.cues[1].group })
            assertTrue(m.approveTranslation(m.cues[1].id, true))
            assertTrue(m.shows(1))
            // One more word: asked again.
            m.bleep(0, 2)
            assertFalse(m.shows(1))
            m.clearBleeps()
            assertTrue(m.shows(1))
        }
    }

    @Test
    fun twentySentencesAtOnceAreOneBatch() {
        val m = empty()
        m.setSentences((0 until 20).map { NewCue(it * 3000L, it * 3000L + 2900, "שלום דני", "", "he", at(it * 3000L, 2)) })
        for (c in m.cues.toList()) m.fillIfUnchanged(m.sentenceJob(c.id, true)!!, "Hello Danny", true)
        for (c in m.cues.toList()) m.toggleBleep(c.id, 1)
        val work = m.autoWork(true)
        assertEquals(20, work.size)
        for (item in work) assertTrue(m.arrived(item, "Hello ****"))
        assertTrue(m.cues.all { m.translationShown(it, true) && it.en == "Hello ****" })
        m.clearBleeps()
        assertTrue(m.cues.all { m.translationShown(it, true) && it.en == "Hello Danny" })
    }

    @Test
    fun aClosedProjectGoesOnWaiting() {
        val m = model()
        m.bleep()
        val f = File(tmp.root, "edits.bin")
        ProjectStore.writeEdits(f, m.exportState())
        val back = empty().also { it.restore(ProjectStore.readEdits(f)) }
        assertFalse(back.shows(0))
        assertFalse(back.shows(1))
        assertEquals(1, back.autoWork(true).size)
        // A waiting mark this version doesn't know (an earlier build's): hidden.
        val old = empty().also { it.restore(ProjectStore.readEdits(f)) }
        old.cues.forEach { it.pend = 1 }
        assertFalse(old.shows(0))
        assertFalse(old.shows(1))
        assertTrue(old.autoWork(true).isEmpty())
        // What the translation was before the bleep came along.
        back.bleep()
        assertEquals("Hello dear Danny", back.cues[0].en)
        assertTrue(back.shows(0))
    }

    @Test
    fun givingUpLeavesItHiddenAsBefore() {
        val m = model()
        m.bleep()
        m.stopWaiting(m.cues.map { it.group })
        assertTrue(m.cues.all { it.pend == 0 })
        assertFalse(m.shows(0))
        assertNull(m.cues[0].ok)
        assertTrue(m.needsTranslation(m.cues[0].id, true))
    }

    /** The reviewer's cases: in a Persian video no line is sent by itself as Arabic, and a typed translation stays. */
    @Test
    fun aPersianLineIsNeverSentByItselfAndKeepsItsTranslation() {
        for (src in listOf("fa", "")) for (word in listOf(0 to 1, 1 to 2)) {
            val m = empty()
            m.setSentences(listOf(NewCue(0, 3000, "من خیلی شما را", "", src, at(0, 4)), NewCue(4000, 9000, "فردا صبح می بینمت", "", src, at(4000, 4))))
            val typed = listOf("אני מאוד אוהב אותך", "אראה אותך מחר בבוקר")
            m.cues.forEachIndexed { i, c -> m.setCueTexts(c.id, c.he, typed[i]) }
            m.toggleBleep(m.cues[word.first].id, word.second)
            assertTrue(m.autoWork(true).isEmpty())
            assertTrue(m.cues.all { it.pend == 0 })
            assertEquals(typed, m.cues.map { it.en })
            assertFalse(m.shows(0))
            assertFalse(m.shows(1))
        }
        // A line that only looks Persian, in a video that isn't: not by itself either.
        val m = empty()
        m.setSentences(listOf(NewCue(0, 3000, "پدر من", "my father", "he", at(0, 2))))
        m.toggleBleep(m.cues[0].id, 1)
        assertTrue(m.autoWork(true).isEmpty())
    }

    @Test
    fun aBleepedNumberIsSaidHoweverItIsWrittenApart() {
        fun says(word: String, text: String) = Align.says(text, listOf(SpokenWord(word, TimedWord(0, 900))), setOf(0))
        for (t in listOf("call 050-1234567", "050 123 4567", "050\u2009123\u202F4567", "050\u200F1234567")) assertTrue(t, says("0501234567", t))
        assertFalse(says("0501234567", "call 050-7654321"))
        assertFalse(says("12", "I have 1 or 2"))
    }

    @Test
    fun aCorrectionTypedWhileBleepedStaysWhenAnotherBleepRemains() {
        val m = model()
        m.bleep()
        m.arrived(m.autoWork(true).single(), "Hello dear ****")
        m.bleep(1, 1)
        m.setCueTexts(m.cues[0].id, m.cues[0].srcText, "Hello my dear friend")
        assertTrue(m.approveTranslation(m.cues[0].id, true))
        m.bleep()
        assertEquals("Hello my dear friend", m.cues[0].en)
        assertEquals(0, m.cues[0].pend)
        assertFalse(m.shows(0))
        m.bleep(1, 1)
        assertEquals("Hello my dear friend", m.cues[0].en)
        assertTrue(m.shows(0))
    }

    /** Nothing is hidden with nothing queued, however the subtitles of a waiting sentence are cut or joined. */
    private fun EditModel.assertQueued(group: Int) {
        val cs = cues.filter { it.group == group }
        assertTrue(cs.any { it.otherText.isNotBlank() })
        for (c in cs) assertTrue("hidden and not queued: ${c.srcText}", c.pend != 0 || translationShown(c, true))
    }

    @Test
    fun regroupingAWaitingSentenceKeepsItWaiting() {
        val m = model()
        m.bleep()
        val group = m.cues[0].group
        m.regroup(SplitRule(words = 1))
        assertEquals(3, m.cues.count { it.group == group })
        m.assertQueued(group)
        val item = m.autoWork(true).single { it.job.group == group }
        assertEquals("שלום **** היקר", item.job.source)
        // What showed before the bleep is still there for the un-bleep, shared over the new subtitles.
        val c = m.cues.first { it.group == group && it.srcText == "דני" }
        m.toggleBleep(c.id, 0)
        assertEquals("Hello dear Danny", m.cues.filter { it.group == group }.joinToString(" ") { it.en }.trim().replace(Regex(" +"), " "))
        assertTrue(m.cues.filter { it.group == group }.all { m.translationShown(it, true) })
    }

    @Test
    fun splittingAndJoiningByHandKeepItWaiting() {
        val m = model()
        m.bleep()
        val id = m.cues[0].id
        val second = m.splitCueAtWord(id, 2)
        assertTrue(second >= 0)
        m.assertQueued(m.cue(id)!!.group)
        m.assertQueued(m.cue(second)!!.group)
        assertTrue(m.mergeWithNext(id))
        m.assertQueued(m.cue(id)!!.group)
    }
}
