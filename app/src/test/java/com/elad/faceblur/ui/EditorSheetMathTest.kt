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
                // The groups row (the peek) comes before the video's minimum: the video gives way to it, so the sheet is never under its peek
                // (unless the strip alone leaves less than that; the strip's cap keeps the peek).
                val feasible = h - SheetSpec.TOP - SheetSpec.TRANSPORT - alert >= SheetSpec.PEEK
                assertTrue("h=$h alert=$alert $s video=$video min=${l.videoMin}", !feasible || video >= l.videoMin - eps)
                assertTrue("h=$h alert=$alert $s: the sheet is under its peek", !feasible || l.height(s) >= SheetSpec.PEEK - eps)
                // A capped strip (no keyboard) still leaves the peek.
                assertTrue(SheetSpec.alertMax(h, false) <= h - SheetSpec.TOP - SheetSpec.TRANSPORT - SheetSpec.PEEK + eps)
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
        val tall = sheetLayout(640f, 160f)
        assertTrue(tall.density(tall.peek, SheetSnap.PEEK) != TlDensity.FULL)
    }

    @Test
    fun theFullTimelineIsOnlyAsTallAsItsRowsNeed() {
        // The ruler, the filmstrip and one row of blurs: 106 dp; a second row, 138; never more than the cap, however many rows there are.
        assertEquals(106f, SheetSpec.timelineFull(false, false, 1), eps)
        assertEquals(106f, SheetSpec.timelineFull(false, false, 0), eps)
        assertEquals(138f, SheetSpec.timelineFull(false, false, 2), eps)
        assertEquals(138f, SheetSpec.timelineFull(false, false, 9), eps)
        // The subtitles' lane and the sounds' lane add theirs; the rows give way to the cap before the lanes do, but two rows of blurs always show whole
        // (so with both lanes the timeline passes the cap by a row), and a row is never cut in half: the height is always the lanes plus whole rows.
        assertEquals(166f, SheetSpec.timelineFull(true, false, 3), eps)
        assertEquals(189f, SheetSpec.timelineFull(true, true, 3), eps)
        assertEquals(2, SheetSpec.timelineRows(true, true, 5))
        assertEquals(1, SheetSpec.timelineRows(true, true, 1))
        for (subs in listOf(false, true)) for (sfx in listOf(false, true)) for (rows in 0..8) {
            val tl = SheetSpec.timelineFull(subs, sfx, rows)
            val shown = SheetSpec.timelineRows(subs, sfx, rows)
            assertTrue("subs=$subs sfx=$sfx rows=$rows: $tl", tl >= 106f && (tl <= SheetSpec.TL_FULL || shown == 2))
            assertTrue("two rows whole where there are two: $shown", shown >= minOf(rows, 2))
        }
        // At the peek on a 360 x 800 phone the video takes what the shorter timeline leaves: more than it did with the fixed 202 dp one.
        val l = sheetLayout(752f, 0f, SheetSpec.timelineFull(false, false, 1))
        val video = 752f - SheetSpec.TOP - SheetSpec.TRANSPORT - l.timeline(TlDensity.FULL) - l.peek
        assertEquals(106f, l.timeline(TlDensity.FULL), eps)
        assertTrue("video $video", video > 752f * 0.5f)
        assertTrue(video > 752f - SheetSpec.TOP - SheetSpec.TRANSPORT - 202f - SheetSpec.PEEK + 90f)
    }

    @Test
    fun aShortScreenHasNoHalf() {
        assertNull(sheetLayout(599f, 0f).half)
        assertEquals(listOf(SheetSnap.PEEK, SheetSnap.FULL), sheetLayout(560f, 0f).snaps())
        assertEquals(listOf(SheetSnap.PEEK, SheetSnap.HALF, SheetSnap.FULL), sheetLayout(752f, 0f).snaps())
    }

    @Test
    fun theKeyboardLayoutGivesWayInTheRightOrder() {
        for (h in listOf(60f, 120f, 200f, 300f, 400f, 452f, 600f)) for (alert in listOf(0f, 40f, 100f, 160f, 400f)) {
            val k = keyboardLayout(h, alert)
            val total = k.top + k.videoMin + k.timeline + k.sheet + alert
            assertTrue("h=$h alert=$alert: ${k.top} ${k.videoMin} ${k.timeline} ${k.sheet} take more than $h", total <= h + eps || h - alert < SheetSpec.KB_SHEET_FLOOR)
            assertTrue(k.sheet >= 0f && k.timeline in 0f..SheetSpec.TL_MINI && k.top in 0f..SheetSpec.TOP)
            // The sheet keeps its floor (the focused field) wherever the strip leaves the room; the video and the top bar give way before it.
            if (h - alert >= SheetSpec.KB_SHEET_FLOOR) assertTrue("h=$h alert=$alert: sheet ${k.sheet}", k.sheet >= SheetSpec.KB_SHEET_FLOOR - eps)
            // The top bar gives way only after the video has.
            // The top bar goes whole, never in part.
            assertTrue("h=$h alert=$alert: top ${k.top}", k.top == 0f || k.top == SheetSpec.TOP)
            if (k.videoMin < SheetSpec.videoKb(h) - eps) assertTrue("h=$h alert=$alert", k.timeline == 0f)
        }
        assertEquals(72f, SheetSpec.videoKb(200f), 0.01f)
        assertEquals(120f, SheetSpec.videoKb(900f), 0.01f)
        // 360 x 560 with a 300 dp keyboard (212 dp) and a 100 dp strip: the sheet keeps 56, the video 56 (the top bar is whole): nothing left for more.
        val k = keyboardLayout(212f, 100f)
        assertEquals(56f, k.sheet, eps)
        assertEquals(56f, k.videoMin, eps)
        assertEquals(0f, k.top, eps)
        // A strip taller than the room scrolls: its cap leaves the sheet its floor.
        assertEquals(212f - SheetSpec.KB_SHEET_FLOOR, SheetSpec.alertMax(212f, true), eps)
    }

    @Test
    fun theListsOpenAtHalfAtLeast() {
        val s = SheetState(SheetSnap.PEEK)
        s.set(SheetSnap.FULL)
        // An open snap is only ever half or full, so a tool (the lists too) never opens at peek.
        assertEquals(SheetSnap.FULL, s.openSnap(sheetLayout(752f, 0f)))
        assertTrue(SheetState(SheetSnap.PEEK).openSnap(sheetLayout(752f, 0f)) != SheetSnap.PEEK)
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

    @Test
    fun theSheetAndTheTimelineAreReadOffOnePositionAndTheVideoShrinksOnlyAsItGrows() {
        for (h in listOf(640f, 700f, 752f, 800f, 900f)) for (alert in listOf(0f, 56f, 100f)) {
            val l = sheetLayout(h, alert)
            // The snaps are the anchors.
            for (s in l.snaps()) {
                assertEquals(l.height(s), l.heightAt(l.position(s)), 0.01f)
                assertEquals(l.timeline(l.density(l.height(s), s)), l.timelineAt(l.position(s)), 0.01f)
                assertEquals(l.position(s), l.positionOf(l.height(s)), 0.01f)
            }
            // Peek to full in small steps: the sheet only grows, the timeline only shrinks, and the video (what is left) never grows back
            // after it starts shrinking (one glide, no step and no jump of more than a few dp a step).
            var prevSheet = l.heightAt(0f)
            var prevTl = l.timelineAt(0f)
            var prevVideo = h - SheetSpec.TOP - SheetSpec.TRANSPORT - prevTl - alert - prevSheet
            var p = 0.02f
            while (p <= 2f) {
                val sh = l.heightAt(p)
                val tl = l.timelineAt(p)
                val video = h - SheetSpec.TOP - SheetSpec.TRANSPORT - tl - alert - sh
                assertTrue("h=$h alert=$alert p=$p: the sheet shrank", sh >= prevSheet - 0.01f)
                assertTrue("h=$h alert=$alert p=$p: the timeline grew", tl <= prevTl + 0.01f)
                assertTrue("h=$h alert=$alert p=$p: the video jumped ($prevVideo -> $video)", kotlin.math.abs(video - prevVideo) < 12f)
                prevSheet = sh; prevTl = tl; prevVideo = video
                p += 0.02f
            }
        }
    }

    @Test
    fun aDragHeightGoesToAPositionAndBack() {
        val l = sheetLayout(752f, 0f)
        for (h in listOf(104f, 150f, 220f, 316f, 380f, 444f)) assertEquals(h, l.heightAt(l.positionOf(h)), 0.5f)
        // Past the ends it stops at them.
        assertEquals(0f, l.positionOf(10f), 0.01f)
        assertEquals(2f, l.positionOf(900f), 0.01f)
        // No half snap (a short screen): peek 0, full 2, straight between.
        val short = sheetLayout(560f, 0f)
        assertNull(short.half)
        assertEquals(2f, short.position(SheetSnap.HALF), 0.01f)
        assertEquals((short.peek + short.full) / 2, short.heightAt(1f), 0.5f)
    }
}
