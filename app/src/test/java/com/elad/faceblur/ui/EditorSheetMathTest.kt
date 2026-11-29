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
        for (h in listOf(560f, 600f, 640f, 700f, 752f, 800f, 900f)) for (alert in listOf(0f, 40f, 100f)) {
            val l = sheetLayout(h, alert)
            for (s in l.snaps()) {
                val d = l.density(l.height(s), s)
                val video = h - SheetSpec.TOP - SheetSpec.TRANSPORT - SheetSpec.timeline(d, l.tlFull) - alert - l.height(s)
                // Peek is the sheet's smallest size: on a very short screen with a tall alert the video may be left under its minimum there.
                if (s != SheetSnap.PEEK) assertTrue("h=$h alert=$alert $s video=$video min=${l.videoMin}", video >= l.videoMin - eps)
            }
        }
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
    fun theKeyboardLayoutKeepsTheVideoAtItsKeyboardMinimum() {
        for (h in listOf(300f, 400f, 452f, 600f)) {
            val k = keyboardLayout(h, 0f)
            val video = h - SheetSpec.TOP - SheetSpec.TL_MINI - k.sheet
            assertEquals(SheetSpec.videoKb(h), k.videoMin, 0.01f)
            if (k.sheet > 120f) assertEquals("h=$h", k.videoMin, video, eps)
        }
        assertEquals(72f, SheetSpec.videoKb(200f), 0.01f)
        assertEquals(120f, SheetSpec.videoKb(900f), 0.01f)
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
