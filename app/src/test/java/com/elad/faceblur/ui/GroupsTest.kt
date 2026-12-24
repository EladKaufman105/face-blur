package com.elad.faceblur.ui

import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The editor's five groups and their tabs (Groups.kt), as the web's `GROUPS` and `subsOf`. */
class GroupsTest {
    @Test fun fiveGroupsInTheWebsOrder() {
        assertEquals(listOf("FACES", "EDIT", "PICTURE", "SUBTITLES", "SOUND"), ToolGroup.entries.map { it.name })
    }

    @Test fun eachGroupHasTwoToFourTabsButFaces() {
        for (g in ToolGroup.entries) for (cues in listOf(false, true)) {
            val n = tabsOf(g, cues).size
            if (g == ToolGroup.FACES) assertEquals(0, n) else assertTrue("$g has $n tabs", n in 2..4)
        }
    }

    @Test fun everyPanelIsATabOfItsGroup() {
        for (p in EditorPanel.entries) {
            // The frame shape is Picture's second tab, the watermark its third.
            assertTrue("$p", p in panelsOf(groupOf(p), hasCues = true))
        }
        assertEquals(ToolGroup.PICTURE, groupOf(EditorPanel.WATERMARK))
        assertEquals(listOf(EditorPanel.BACKGROUND, EditorPanel.FRAME, EditorPanel.WATERMARK), panelsOf(ToolGroup.PICTURE, false))
    }

    @Test fun theSubtitlesTextTabNeedsSubtitles() {
        assertEquals(listOf(EditorPanel.SUBTITLES, EditorPanel.STYLE), panelsOf(ToolGroup.SUBTITLES, false))
        assertEquals(listOf(EditorPanel.SUBTITLES, EditorPanel.LIST, EditorPanel.STYLE), panelsOf(ToolGroup.SUBTITLES, true))
    }

    @Test fun theSoundTabsOpenCleanupFirstAndKeepTheirNumbers() {
        assertEquals(listOf(2, 1, 0), tabsOf(ToolGroup.SOUND, false).map { it.sound!!.index })
        assertEquals(listOf("tab.cleanup", "tab.voice", "tab.sfx"), tabsOf(ToolGroup.SOUND, false).map { it.tag })
    }

    @Test fun anOldSavedGroupStillOpens() {
        assertEquals(ToolGroup.FACES, savedGroup("PRIVACY"))
        assertEquals(ToolGroup.PICTURE, savedGroup("BRAND"))
        assertEquals(ToolGroup.SOUND, savedGroup("SOUND"))
        assertEquals(ToolGroup.FACES, savedGroup("something else"))
        assertEquals(ToolGroup.FACES, savedGroup(null))
    }

    @Test fun contextActionsShareTheRoomOrShowPartOfTheNext() {
        // Room for all: equal shares.
        assertEquals(100f, contextSlot(300f, 3, 72f), 0.01f)
        // No room: a whole number and a bit over half of the next one.
        val slot = contextSlot(225f, 5, 72f)
        assertEquals(2.55f, 225f / slot, 0.01f)
        assertTrue(slot >= 72f)
    }

    @Test fun aShortPhoneGivesThePanelLessHeight() {
        assertEquals(300.dp, panelBodyHeightFor(800))
        assertEquals(206.dp, panelBodyHeightFor(640))
        assertEquals(160.dp, panelBodyHeightFor(480))
    }
}
