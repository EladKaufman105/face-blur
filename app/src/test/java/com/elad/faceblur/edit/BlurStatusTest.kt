package com.elad.faceblur.edit

import com.elad.faceblur.i18n.t
import com.elad.faceblur.project.THUMB_STAMP
import com.elad.faceblur.project.ThumbUse
import com.elad.faceblur.project.ThumbWrite
import com.elad.faceblur.project.thumbUse
import com.elad.faceblur.project.thumbWrite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every state of face blur, and what the strip, the export, the preview, the done screen, the list and the saved file each do in it. */
class BlurStatusTest {
    private fun blocked(s: BlurStatus) = s as BlurStatus.Blocked
    private fun check(s: BlurStatus) = s as BlurStatus.Check

    /** What is written in project.json as the unfinished mark: asked for and not searched. */
    private fun mark(f: BlurFacts) = f.wanted && !f.searched

    @Test
    fun offIsNeutralAndTheExportCalm() {
        val f = BlurFacts(searched = false, wanted = false)
        assertEquals(BlurStatus.Off, blurStatusOf(f))
        assertFalse(f.warnNoBlur)
        assertFalse(f.warnUnsearched)
        assertFalse(f.saysFaces)
        assertFalse(f.firstSearch)
        assertFalse(mark(f))
        assertEquals(ThumbWrite.REAL, thumbWrite(0, mark(f), hasFrame = true, complete = true))
        assertEquals(t("כדאי לצפות בסרטון לפני שמפרסמים."), doneNote(saysFaces = false, hasWords = false))
    }

    @Test
    fun theFirstDetectionIsNeverShownAsProtected() {
        for (p in listOf(0f, 0.4f, 1f)) {
            val f = BlurFacts(searched = false, wanted = true, detecting = p)
            val s = blurStatusOf(f) as BlurStatus.Detecting
            assertEquals(p == 0f, s.preparing)
            assertTrue(f.firstSearch)
            assertTrue(mark(f))
            assertEquals(ThumbWrite.COARSE, thumbWrite(0, mark(f), hasFrame = true, complete = true))
            assertEquals(ThumbUse.PLACEHOLDER, thumbUse(0, 0, mark(f)))
        }
    }

    @Test
    fun aDetectionRunAgainOnFoundFacesPlaysAndIsNotMarked() {
        val f = BlurFacts(searched = true, wanted = true, detecting = 0.5f, blurs = 2, blursOn = 2, people = 2, peopleBlurred = 2)
        assertTrue(blurStatusOf(f) is BlurStatus.Detecting)
        assertFalse(f.firstSearch)
        assertFalse(mark(f))
    }

    @Test
    fun failedIsBlockedAndWarns() {
        val f = BlurFacts(searched = false, wanted = true, failed = true)
        val s = blocked(blurStatusOf(f))
        assertEquals(t("הפנים לא מטושטשות: זיהוי הפנים נכשל"), s.text)
        assertEquals(t("נסה שוב"), s.action)
        assertEquals(StripFix.DETECT, s.fix)
        assertTrue(f.warnNoBlur)
        assertFalse(f.saysFaces)
        assertTrue(mark(f))
    }

    @Test
    fun stoppedOrKilledIsBlockedNeverOff() {
        val f = BlurFacts(searched = false, wanted = true)
        val s = blocked(blurStatusOf(f))
        assertEquals(t("הזיהוי לא הסתיים: הפנים לא מטושטשות"), s.text)
        assertEquals(t("זהה פנים מחדש"), s.action)
        assertTrue(f.warnNoBlur)
        assertTrue(mark(f))
        assertEquals(ThumbUse.PLACEHOLDER, thumbUse(0, 0, mark(f)))
    }

    @Test
    fun aFailureWithHandBlursSaysOnlyTheyAreActive() {
        val f = BlurFacts(searched = false, wanted = true, failed = true, blurs = 1, blursOn = 1, people = 1, peopleBlurred = 1)
        assertEquals(t("הזיהוי לא הסתיים: רק הטשטושים שהוספת פעילים"), blocked(blurStatusOf(f)).text)
        assertFalse(f.warnNoBlur)
        assertTrue(f.warnUnsearched)
        assertFalse(f.saysFaces)
    }

    @Test
    fun finishedWithNoFacesIsBlockedWithAddBlur() {
        val f = BlurFacts(searched = true, wanted = true)
        val s = blocked(blurStatusOf(f))
        assertEquals(StripFix.ADD_BLUR, s.fix)
        assertTrue(f.warnNoBlur)
        assertTrue(f.saysFaces)
        assertFalse(mark(f))
    }

    @Test
    fun handBlursOnlyAreToBeCheckedAndTheExportWarns() {
        val f = BlurFacts(searched = false, wanted = false, blurs = 1, blursOn = 1, people = 1, peopleBlurred = 1)
        val s = check(blurStatusOf(f))
        assertEquals(t("הפנים לא נסרקו: רק הטשטושים שהוספת פעילים"), s.text)
        assertEquals(StripFix.DETECT, s.fix)
        assertTrue(f.warnUnsearched)
        assertFalse(f.saysFaces)
        // The picture is covered where the blur is, never bare.
        assertEquals(ThumbWrite.COVERED, thumbWrite(1, mark(f), hasFrame = true, complete = true))
        assertEquals(ThumbUse.STAND_IN, thumbUse(1, 0, mark(f)))
        assertEquals(ThumbUse.PICTURE, thumbUse(1, THUMB_STAMP, mark(f)))
    }

    @Test
    fun everyBlurOffIsBlockedAlsoBeforeASearch() {
        for (searched in listOf(true, false)) {
            val f = BlurFacts(searched = searched, wanted = false, blurs = 2, blursOn = 0, people = 2, peopleBlurred = 0)
            assertEquals(StripFix.ENABLE_ALL, blocked(blurStatusOf(f)).fix)
            assertTrue(f.warnNoBlur)
            assertFalse(f.warnUnsearched)
        }
    }

    @Test
    fun someOffOrLowConfidenceIsToBeChecked() {
        val some = BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 2, people = 3, peopleBlurred = 2)
        assertEquals(t("לבדיקה: %d מתוך %d פנים מטושטשות").format(2, 3), check(blurStatusOf(some)).text)
        val low = BlurFacts(searched = true, wanted = true, blurs = 2, blursOn = 2, people = 2, peopleBlurred = 2, lowConfidence = true)
        assertEquals(StripFix.OPEN_FACES, check(blurStatusOf(low)).fix)
        assertEquals(BlurStatus.Ok(2, 2), blurStatusOf(low.copy(lowConfidence = false)))
    }

    /** Comparing faces is a task of the strip, not a state of the line: no warning about a face that may show ever gives way to it. */
    @Test
    fun comparingFacesIsATaskAndNeverHidesAWarning() {
        val task = tasksOf(TaskFacts(comparing = 0.4f)).single()
        assertEquals("compare", task.id)
        assertEquals(t("משווה פנים…"), task.label)
        assertEquals(0.4f, task.progress)
        assertEquals(TaskStop.GROUPING, task.stop)
        val done = BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 3, people = 3, peopleBlurred = 3)
        // The line's states that a task leaves in place (see StatusStrip): everything that says a face may show.
        check(blurStatusOf(done.copy(peopleBlurred = 2)))
        check(blurStatusOf(done.copy(lowConfidence = true)))
        blocked(blurStatusOf(done.copy(blursOn = 0, peopleBlurred = 0)))
    }

    /** Left to the fast or selfie notice only where that is all the line would say: nothing that shows a face is ever left out. */
    @Test
    fun onlyThePartialDetectionLineIsLeftToTheNotice() {
        val partial = BlurFacts(searched = true, wanted = true, blurs = 2, blursOn = 2, people = 2, peopleBlurred = 2, lowConfidence = true)
        assertTrue(saidByTheNotices(partial, lighter = true))
        assertFalse(saidByTheNotices(partial, lighter = false))
        assertFalse(saidByTheNotices(partial.copy(blursOn = 1, peopleBlurred = 1), lighter = true))
        assertFalse(saidByTheNotices(partial.copy(blurs = 0, blursOn = 0, people = 0, peopleBlurred = 0), lighter = true))
        assertFalse(saidByTheNotices(partial.copy(searched = false), lighter = true))
        assertFalse(saidByTheNotices(partial.copy(detecting = 0.5f), lighter = true))
    }

    /** Suspected holes: said with their number, before the lighter detection's line, until closed; nothing that shows a face gives way. */
    @Test
    fun suspectedHolesAreSaidUntilClosed() {
        val done = BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 3, people = 3, peopleBlurred = 3)
        val two = check(blurStatusOf(done.copy(holes = 2, lowConfidence = true)))
        assertEquals(t("לבדיקה: ייתכן שפנים לא טושטשו ב-%d מקומות").format(2), two.text)
        assertEquals(StripFix.NEXT_HOLE, two.fix)
        assertTrue(two.closable)
        assertEquals(t("לבדיקה: ייתכן שפנים לא טושטשו במקום אחד"), check(blurStatusOf(done.copy(holes = 1))).text)
        // Closing the lighter detection's line never silences holes; closed places are not counted in [BlurFacts.holes].
        assertEquals(StripFix.NEXT_HOLE, check(blurStatusOf(done.copy(holes = 2, lowConfidence = true, checkDone = true))).fix)
        assertEquals(BlurStatus.Ok(3, 3), blurStatusOf(done.copy(lowConfidence = true, checkDone = true)))
        assertTrue(check(blurStatusOf(done.copy(lowConfidence = true))).closable)
        // Someone turned off does not hide a hole: the holes are said first.
        assertEquals(StripFix.NEXT_HOLE, check(blurStatusOf(done.copy(holes = 2, peopleBlurred = 2))).fix)
        assertFalse(check(blurStatusOf(done.copy(peopleBlurred = 2))).closable)
        assertFalse(check(blurStatusOf(done.copy(searched = false, wanted = false, checkDone = true))).closable)
        blocked(blurStatusOf(done.copy(holes = 2, blursOn = 0, peopleBlurred = 0, checkDone = true)))
        // Holes are the line's own, never left to the fast or selfie notice; closed, the line stays out of the way.
        assertFalse(saidByTheNotices(done.copy(lowConfidence = true, holes = 1), lighter = true))
        assertFalse(saidByTheNotices(done.copy(lowConfidence = true, holes = 1, checkDone = true), lighter = true))
        assertTrue(saidByTheNotices(done.copy(lowConfidence = true, checkDone = true), lighter = true))
    }

    /** Undo of the first detection: faces "not searched" again, blur still wanted: blocked, never off, never protected. */
    @Test
    fun undoOfTheDetectionIsBlockedNeverOff() {
        val none = BlurFacts(searched = false, wanted = true)
        assertTrue(blurStatusOf(none) is BlurStatus.Blocked)
        assertTrue(none.warnNoBlur)
        val hand = BlurFacts(searched = false, wanted = true, blurs = 1, blursOn = 1, people = 1, peopleBlurred = 1)
        assertEquals(t("הזיהוי לא הסתיים: רק הטשטושים שהוספת פעילים"), blocked(blurStatusOf(hand)).text)
        assertTrue(hand.warnUnsearched)
        assertTrue(mark(hand))
    }

    /** Projects saved by earlier versions: the mark is read from faceBlurPending, "searched" from subtitlesOnly. */
    @Test
    fun oldProjectsOpenInTheRightState() {
        fun open(subtitlesOnly: Boolean, pending: Boolean, blurs: Int) = blurStatusOf(
            BlurFacts(searched = !subtitlesOnly, wanted = pending || !subtitlesOnly, blurs = blurs, blursOn = blurs, people = blurs, peopleBlurred = blurs),
        )
        assertEquals(BlurStatus.Off, open(subtitlesOnly = true, pending = false, blurs = 0))
        assertTrue(open(subtitlesOnly = true, pending = false, blurs = 1) is BlurStatus.Check)
        assertTrue(open(subtitlesOnly = true, pending = true, blurs = 0) is BlurStatus.Blocked)
        assertEquals(StripFix.ADD_BLUR, blocked(open(subtitlesOnly = false, pending = false, blurs = 0)).fix)
        assertEquals(BlurStatus.Ok(2, 2), open(subtitlesOnly = false, pending = false, blurs = 2))
    }
}
