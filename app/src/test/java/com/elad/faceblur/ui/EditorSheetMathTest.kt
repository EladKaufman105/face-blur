package com.elad.faceblur.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tool sheet demo's numbers (EditorSheet.kt): the same table as the web's (web/src/lib/sheet.ts). */
class EditorSheetMathTest {
    private val eps = 1f

    @Test
    fun a360x800PhoneHasTheHandoversSnaps() {
        // 800 dp minus about 48 dp of system bars.
        val l = sheetLayout(752f, 0f)
        assertEquals(82f, l.peek, eps)
        assertEquals(316f, l.half!!, eps)
        assertEquals(444f, l.full, eps)
        assertEquals(150.4f, l.videoMin, eps)
    }

    @Test
    fun theVideoKeepsItsMinimumAtEverySnap() {
        for (h in listOf(560f, 600f, 640f, 700f, 752f, 800f, 900f)) for (alert in listOf(0f, 60f, 100f)) {
            val l = sheetLayout(h, alert)
            for (s in l.snaps()) {
                val tl = when (densityOf(s)) { TlDensity.FULL -> SheetSpec.TL_FULL; TlDensity.COMPACT -> SheetSpec.TL_COMPACT; TlDensity.MINI -> SheetSpec.TL_MINI }
                val video = h - SheetSpec.TOP - SheetSpec.TRANSPORT - tl - alert - l.height(s)
                // (Peek has the full timeline and may leave less than the minimum on a very short screen: it is the sheet's smallest size.)
                if (s != SheetSnap.PEEK) assertTrue("h=$h alert=$alert $s video=$video min=${l.videoMin}", video >= l.videoMin - eps)
            }
        }
    }

    @Test
    fun aShortScreenHasNoHalf() {
        assertNull(sheetLayout(599f, 0f).half)
        assertEquals(listOf(SheetSnap.PEEK, SheetSnap.FULL), sheetLayout(560f, 0f).snaps())
        assertEquals(listOf(SheetSnap.PEEK, SheetSnap.HALF, SheetSnap.FULL), sheetLayout(752f, 0f).snaps())
    }

    @Test
    fun theKeyboardLayoutKeepsTheVideoAt72() {
        val h = 800f - 48f - 300f
        val sheet = keyboardSheet(h, 0f)
        val video = h - SheetSpec.TOP - SheetSpec.TL_MINI - sheet
        assertEquals(72f, video, eps)
    }

    @Test
    fun theNearestSnapFollowsTheProjectedHeight() {
        val l = sheetLayout(752f, 0f)
        assertEquals(SheetSnap.PEEK, l.nearest(100f))
        assertEquals(SheetSnap.HALF, l.nearest(300f))
        assertEquals(SheetSnap.FULL, l.nearest(430f))
    }
}
