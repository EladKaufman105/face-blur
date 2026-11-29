package com.elad.faceblur.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tool sheet's numbers (EditorSheet.kt): the same table as the web's (web/src/lib/sheet.ts) and docs/parity.md. */
class EditorSheetMathTest {
    private val eps = 1f

    @Test
    fun a360x800PhoneHasTheSpecsSnaps() {
        // 800 dp minus about 48 dp of system bars.
        val l = sheetLayout(752f, 0f)
        assertEquals(104f, l.peek, eps)
        assertEquals(316f, l.half!!, eps)
        assertEquals(444f, l.full, eps)
        assertEquals(150.4f, l.videoMin, eps)
    }

    @Test
    fun theVideoKeepsItsMinimumAtEverySnapWithEveryAlertHeight() {
        // The strip and the video's minimum win: the sheet gives way first, then the timeline; the peek included.
        for (h in listOf(480f, 560f, 600f, 640f, 700f, 752f, 800f, 900f)) for (alert in listOf(0f, 40f, 100f, 160f, 260f)) {
            val l = sheetLayout(h, alert)
            for (s in l.snaps()) {
                val d = l.density(l.height(s), s)
                val video = h - SheetSpec.TOP - SheetSpec.TRANSPORT - l.timeline(d) - alert - l.height(s)
                // (With so tall a strip that the stage alone leaves the video under its minimum there is nothing to give: the sheet and the timeline are 0.)
                val feasible = h - SheetSpec.TOP - SheetSpec.TRANSPORT - alert >= l.videoMin
                assertTrue("h=$h alert=$alert $s video=$video min=${l.videoMin}", !feasible || video >= l.videoMin - eps)
                assertTrue("h=$h alert=$alert $s: the sheet is under its peek", l.height(s) >= minOf(SheetSpec.PEEK, h - SheetSpec.TOP - SheetSpec.TRANSPORT - alert - l.videoMin) - eps)
            }
        }
    }

    @Test
    fun theSheetGivesWayBeforeTheTimelineAndTheStripNeverGivesWay() {
        // 360 x 560 dp with two alerts (about 100 dp): the sheet is at its peek, and the mini timeline is what is left (34 dp, not the 48).
        val l = sheetLayout(488f, 100f)
        assertTrue(l.full < sheetLayout(488f, 0f).full)
        assertEquals(SheetSpec.PEEK, l.full, eps)
        assertEquals(34f, l.miniH, eps)
        // Not even the peek fits with 260 dp of alerts: the timeline goes first, then the sheet is clipped to what is left.
        val tall = sheetLayout(488f, 260f)
        assertEquals(0f, tall.miniH, eps)
    }

    @Test
    fun theTimelineGivesWayWhenTheVideoWouldBeSmall() {
        val l = sheetLayout(640f, 0f)
        assertEquals(TlDensity.MINI, l.density(l.full, SheetSnap.FULL))
        // A tall alert strip takes room: the peek's full timeline gives way to a smaller one.
        val tall = sheetLayout(640f, 120f)
        assertTrue(tall.density(tall.peek, SheetSnap.PEEK) != TlDensity.FULL)
    }

    @Test
    fun aShortScreenHasNoHalf() {
        assertNull(sheetLayout(599f, 0f).half)
        assertEquals(listOf(SheetSnap.PEEK, SheetSnap.FULL), sheetLayout(560f, 0f).snaps())
        assertEquals(listOf(SheetSnap.PEEK, SheetSnap.HALF, SheetSnap.FULL), sheetLayout(752f, 0f).snaps())
    }

    @Test
    fun theKeyboardLayoutKeepsTheVideoAtItsKeyboardMinimumWhateverTheStripSays() {
        for (h in listOf(120f, 200f, 300f, 400f, 452f, 600f)) for (alert in listOf(0f, 40f, 100f, 160f)) {
            val k = keyboardLayout(h, alert)
            val video = h - SheetSpec.TOP - alert - k.timeline - k.sheet
            assertEquals(SheetSpec.videoKb(h), k.videoMin, 0.01f)
            // No floor of 120: the strip and the video win, the sheet gives way first, then the timeline.
            assertTrue("h=$h alert=$alert video=$video min=${k.videoMin}", video >= k.videoMin - eps || h - SheetSpec.TOP - alert < k.videoMin)
            assertTrue("h=$h alert=$alert: sheet ${k.sheet} timeline ${k.timeline}", k.sheet >= 0f && k.timeline >= 0f && k.timeline <= SheetSpec.TL_MINI)
            if (k.sheet > SheetSpec.KB_SHEET_MIN + eps) assertEquals("h=$h alert=$alert", SheetSpec.TL_MINI, k.timeline, eps)
        }
        assertEquals(72f, SheetSpec.videoKb(200f), 0.01f)
        assertEquals(120f, SheetSpec.videoKb(900f), 0.01f)
        // 360 x 640 with a 300 dp keyboard and a 100 dp strip: about 290 dp are left; the video keeps 72 dp, the sheet is not the 120 dp floor.
        val k = keyboardLayout(290f, 100f)
        assertEquals(72f, k.videoMin, eps)
        assertTrue(k.sheet < SheetSpec.KB_SHEET_MIN)
    }

    @Test
    fun theListsOpenAtHalfAtLeast() {
        val s = SheetState(SheetSnap.PEEK)
        s.set(SheetSnap.FULL)
        assertEquals(SheetSnap.FULL, s.openSnap(sheetLayout(752f, 0f), com.elad.faceblur.edit.EditorPanel.LIST))
        assertEquals(SheetSnap.FULL, s.openSnap(sheetLayout(752f, 0f), com.elad.faceblur.edit.EditorPanel.BLUR))
        assertTrue(needsHalf(com.elad.faceblur.edit.EditorPanel.LIST))
        assertTrue(!needsHalf(com.elad.faceblur.edit.EditorPanel.BLUR))
    }

    @Test
    fun theNearestSnapFollowsTheProjectedHeight() {
        val l = sheetLayout(752f, 0f)
        assertEquals(SheetSnap.PEEK, l.nearest(100f))
        assertEquals(SheetSnap.HALF, l.nearest(300f))
        assertEquals(SheetSnap.FULL, l.nearest(430f))
    }

    @Test
    fun anOpenSnapIsKeptForTheSession() {
        val s = SheetState(SheetSnap.PEEK)
        s.set(SheetSnap.FULL)
        s.set(SheetSnap.PEEK)
        assertEquals(SheetSnap.FULL, s.openSnap(sheetLayout(752f, 0f)))
        // A short screen has no half: it opens at full.
        s.set(SheetSnap.HALF)
        assertEquals(SheetSnap.FULL, s.openSnap(sheetLayout(560f, 0f)))
    }
}
