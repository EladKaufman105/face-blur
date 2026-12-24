package com.elad.faceblur.ui

import kotlin.math.roundToInt
import kotlin.math.abs
import com.elad.faceblur.edit.guidesAfterTap
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.EditorPanel
import com.elad.faceblur.i18n.t
import com.elad.faceblur.template.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The editor's bars: the top bar and its ⋮ menu, the tabs, the bleep section and the guides' menu. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class EditorBarsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theTopBarIsOneRowAndItsMenuHoldsTheQuietTools() {
        val pressed = ArrayList<String>()
        rule.setContent {
            EditorTheme {
                EditorTopBar(
                    TopBarState(canUndo = true, canRedo = true, guidesOn = false, blurView = true, hasBlurs = true, template = true),
                    onBack = { pressed += "back" }, onUndo = { pressed += "undo" }, onRedo = { pressed += "redo" }, onExport = { pressed += "export" },
                    onGuides = { pressed += "guides" }, onView = { pressed += "view" }, onTemplate = { pressed += "template" },
                )
            }
        }
        for (tag in listOf(Tags.BACK, Tags.UNDO, Tags.REDO, Tags.TOP_MORE, Tags.EXPORT)) {
            val b = rule.onNodeWithTag(tag).getBoundsInRoot()
            assertTrue("$tag is off the row: $b", b.left >= 0.dp && b.right <= 360.dp && b.top < 56.dp)
            // The area that answers a touch (an icon button draws 40 dp inside its 48).
            val touch = rule.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
            val min = with(rule.density) { 44.dp.toPx() }
            assertTrue("$tag is under 44 dp: $touch", touch.height >= min && touch.width >= min)
        }
        for (tag in listOf(Tags.BACK, Tags.UNDO, Tags.REDO, Tags.EXPORT)) rule.onNodeWithTag(tag).performClick()
        for (tag in listOf(Tags.SAFE_ZONE, Tags.TOP_VIEW, Tags.TOP_TEMPLATE)) {
            rule.onNodeWithTag(Tags.TOP_MORE).performClick()
            rule.onNodeWithTag(tag).performClick()
        }
        assertEquals(listOf("back", "undo", "redo", "export", "guides", "view", "template"), pressed)
    }

    @Test fun aTabPicksItsPanel() {
        val tabs = tabsOf(ToolGroup.PICTURE, false)
        var current by mutableStateOf(tabs[0])
        rule.setContent { EditorTheme { GroupTabs(tabs, current, Feature.BACKGROUND.color) { current = it } } }
        rule.onNodeWithTag(Tags.tab(EditorPanel.WATERMARK)).performClick()
        rule.waitForIdle()
        assertEquals(EditorPanel.WATERMARK, current.panel)
        rule.onNodeWithTag(Tags.tab(EditorPanel.WATERMARK)).assertIsSelected()
    }

    @Test fun theGroupBarSaysWhichGroupWasTapped() {
        var tapped: ToolGroup? = null
        rule.setContent { EditorTheme { GroupBar(ToolGroup.FACES, emptySet(), emptyMap(), enabled = true, vertical = false) { tapped = it } } }
        rule.onNodeWithTag(Tags.group("FACES")).assertIsSelected()
        rule.onNodeWithTag(Tags.group("SOUND")).performClick()
        assertEquals(ToolGroup.SOUND, tapped)
    }

    @Test fun theBleepSectionOpensAndClears() {
        var cleared = false
        var removed = false
        var restored: Int? = null
        var tone by mutableStateOf(true)
        var maskWords by mutableStateOf(true)
        var open by mutableStateOf(false)
        rule.setContent {
            EditorTheme {
                BleepFold(
                    count = 2, tone = tone, maskWords = maskWords, orphans = listOf(OrphanWord(7, "סוד", 4_000)), open = open,
                    onOpen = { open = it }, onTone = { tone = it }, onMaskWords = { maskWords = it }, onRestore = { restored = it },
                    onRemoveOrphans = { removed = true }, onClear = { cleared = true },
                )
            }
        }
        // Closed: nothing of the settings, but the section says what it holds (also that a word has no subtitle).
        rule.onNodeWithTag(Tags.BLEEP_MASK).assertDoesNotExist()
        rule.onNodeWithTag(Tags.BLEEP_CLEAR).assertDoesNotExist()
        rule.onNodeWithText(t("%d בלי כתובית").format(1), substring = true).assertExists()
        rule.onNodeWithTag(Tags.BLEEP_FOLD).performClick()
        rule.waitForIdle()
        assertTrue(open)
        rule.onNodeWithText(t("שקט")).performClick()
        rule.onNodeWithTag(Tags.BLEEP_MASK).performClick()
        rule.onNodeWithTag(Tags.orphan(7)).performClick()
        rule.onNodeWithTag(Tags.ORPHANS_CLEAR).performClick()
        rule.onNodeWithTag(Tags.BLEEP_CLEAR).performClick()
        rule.waitForIdle()
        assertEquals(false, tone)
        assertEquals(false, maskWords)
        assertEquals(7, restored)
        assertTrue(removed)
        assertTrue(cleared)
    }

    @Test fun theGuidesMenuHasEqualRoundButtonsAndCloses() {
        var platform = Platform.TIKTOK
        var mirrored by mutableStateOf(false)
        var closed = false
        rule.setContent { EditorTheme { SafeZoneBar(platform, { platform = it }, mirrored, { mirrored = it }, { closed = true }) } }
        val boxes = Platform.entries.map { rule.onNodeWithTag(Tags.SAFE_ZONE + "." + it.name).getBoundsInRoot() } +
            listOf(Tags.SAFE_ZONE + ".mirror", Tags.SAFE_ZONE + ".close").map { rule.onNodeWithTag(it).getBoundsInRoot() }
        assertEquals(1, boxes.map { (it.right - it.left).value.toInt() to (it.bottom - it.top).value.toInt() }.toSet().size)
        rule.onNodeWithTag(Tags.SAFE_ZONE + ".REELS").performClick()
        rule.onNodeWithTag(Tags.SAFE_ZONE + ".mirror").performClick()
        rule.onNodeWithTag(Tags.SAFE_ZONE + ".close").performClick()
        assertEquals(Platform.REELS, platform)
        assertTrue(mirrored)
        assertTrue(closed)
    }

    @Test fun theContextBarSettlesOnAButtonAndStillTakesTaps() {
        var splits = 0
        var deletes = 0
        val actions = listOf("Properties", "Split", "Forward", "Back", "Delete").map { name ->
            ContextAction(name, AppIcons.Tune) {
                if (name == "Split") splits++
                if (name == "Delete") deletes++
            }
        }
        rule.setContent { EditorTheme { ContextBar(ContextBarContent(Feature.FACES, "Faces", actions), {}) } }
        fun scroll() = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
        fun range() = scroll().fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
        val slot = rule.onNodeWithText("Split").fetchSemanticsNode().size.width.toFloat()
        // Dragged slowly (no fling) to between two buttons: the row glides to one and comes to rest.
        scroll().performTouchInput { swipe(center, center - Offset(slot * 0.8f, 0f), durationMillis = 1000) }
        rule.waitForIdle()
        val at = range().value()
        assertTrue("the row did not move", at > 0f)
        assertTrue("the row rests between two buttons: $at of $slot", abs(at - (at / slot).roundToInt() * slot) <= 2f)
        rule.onNodeWithText("Split").performScrollTo()
        rule.waitForIdle()
        rule.onNodeWithText("Split").performClick()
        rule.onNodeWithText("Delete").performScrollTo()
        rule.waitForIdle()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(1 to 1, splits to deletes)
    }

    @Test fun clipTextIsReadableOnEveryLane() {
        var text = Color.Unspecified
        var card = Color.Unspecified
        rule.setContent {
            EditorTheme {
                text = MaterialTheme.colorScheme.onSurface
                card = MaterialTheme.colorScheme.surfaceContainerHigh
            }
        }
        rule.waitForIdle()
        // A clip's fill is the same when it is selected (the selection is an edge and handles); quieter clips are darker.
        for (lane in listOf(Feature.FACES, Feature.SUBTITLES, Feature.SOUND)) {
            for (alpha in listOf(1f, 0.35f, 0.3f)) {
                val fill = clipFill(lane.color, alpha).compositeOver(card)
                val ratio = (text.luminance() + 0.05f) / (fill.luminance() + 0.05f)
                assertTrue("$lane at $alpha: $ratio", ratio >= 4.5f)
            }
        }
    }

    @Test fun theGuidesButtonOpensTheMenuOfGuidesThatCameOnWithTheProject() {
        // Off: on. On and seen: off. On from a saved project, not yet seen: the menu first.
        assertTrue(guidesAfterTap(on = false, menuSeen = false))
        assertTrue(guidesAfterTap(on = false, menuSeen = true))
        assertTrue(!guidesAfterTap(on = true, menuSeen = true))
        assertTrue(guidesAfterTap(on = true, menuSeen = false))
    }
}
