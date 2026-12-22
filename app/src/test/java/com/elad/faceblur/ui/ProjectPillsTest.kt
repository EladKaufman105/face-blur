package com.elad.faceblur.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.project.ProjectMeta
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProjectPillsTest {
    @After fun reset() { I18n.lang = Lang.HE }

    private fun meta(subsOnly: Boolean = false, blurs: Int = 0, cues: Int = 0, removed: Int = 0, unfinished: Boolean = false) =
        ProjectMeta("p", "x", Uri.EMPTY, 0, 0, 1000, subsOnly, blurs, cues, 0, removed = removed, unfinished = unfinished)

    private fun kinds(p: ProjectMeta) = projectPills(p).map { it.kind }

    @Test
    fun anUnfinishedDetectionIsSaidFirst() {
        assertEquals(listOf(PillKind.UNFINISHED, PillKind.SUBS), kinds(meta(subsOnly = true, cues = 2, unfinished = true)))
        assertEquals(PillKind.UNFINISHED, kinds(meta(blurs = 4, unfinished = true)).first())
    }

    @Test
    fun theEditsInTheirOrder() {
        assertEquals(listOf(PillKind.BLURS, PillKind.SUBS, PillKind.CUTS), kinds(meta(blurs = 7, cues = 3, removed = 1)))
        assertEquals(listOf(PillKind.NONE), kinds(meta()))
        assertEquals("כתוביות בלבד", projectPills(meta(subsOnly = true, cues = 5)).single().text)
        assertEquals("7 טשטושים", projectPills(meta(blurs = 7)).single().text)
    }

    @Test
    fun whenIsTodayYesterdayOrTheDay() {
        I18n.lang = Lang.EN
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 21, 12, 0) }.timeInMillis
        fun at(y: Int, m: Int, d: Int) = Calendar.getInstance().apply { set(y, m, d, 9, 4) }.timeInMillis
        assertEquals("Today " + ltr("09:04"), whenText(at(2026, Calendar.DECEMBER, 21), now))
        assertEquals("Yesterday " + ltr("09:04"), whenText(at(2026, Calendar.DECEMBER, 20), now))
        assertEquals("Dec 12", whenText(at(2026, Calendar.DECEMBER, 12), now))
        assertEquals("Dec 17, 2025", whenText(at(2025, Calendar.DECEMBER, 17), now))
        // A small card's line has no time of day.
        assertEquals("Today", whenText(at(2026, Calendar.DECEMBER, 21), now, time = false))
        assertEquals("Yesterday", whenText(at(2026, Calendar.DECEMBER, 20), now, time = false))
        assertEquals("Dec 12", whenText(at(2026, Calendar.DECEMBER, 12), now, time = false))
    }

    @Test
    fun theEditsLineShowsWhatFitsAndCountsTheRest() {
        // Seven chips of 26 with 4 between: 206.
        val seven = List(7) { 26 }
        assertEquals(7, editsThatFit(seven, 4, 26, 206))
        // One short: room is kept for "+N", so two chips make way, not one.
        assertEquals(5, editsThatFit(seven, 4, 26, 205))
        assertEquals(4, editsThatFit(seven, 4, 26, 146))
        assertEquals(3, editsThatFit(seven, 4, 26, 145))
        // A wide warning first: it stays, the icons give way.
        assertEquals(2, editsThatFit(listOf(170, 26, 26, 26), 4, 26, 236))
        assertEquals(0, editsThatFit(listOf(170, 26), 4, 26, 150))
        assertEquals(0, editsThatFit(emptyList(), 4, 26, 100))
    }
}
