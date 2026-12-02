package com.elad.faceblur.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A message is on the screen once: in the subtitles sheet's line while the sheet is open, in the alert strip (or the banner) otherwise. */
class StripNoticeTest {
    private val msg = "הסרטון ארוך מדי ליצירת כתוביות במכשיר הזה"

    @Test
    fun theStripSaysNothingWhileTheSubtitlesSheetIsOpen() {
        assertNull(stripNotice(msg, subsSheetOpen = true))
        assertNull(stripNotice(null, subsSheetOpen = true))
    }

    @Test
    fun theStripSaysItWhenTheSheetIsClosed() {
        assertEquals(msg, stripNotice(msg, subsSheetOpen = false))
        assertNull(stripNotice(null, subsSheetOpen = false))
    }

    @Test
    fun everyNoticeIsShownByExactlyOneSurface() {
        // The sheet's line shows the notice whenever the sheet is open; the strip shows it whenever it is not.
        for (open in listOf(true, false)) {
            val sheetLine = if (open) msg else null
            val strip = stripNotice(msg, open)
            assertEquals("open=$open", 1, listOfNotNull(sheetLine, strip).size)
        }
    }
}
