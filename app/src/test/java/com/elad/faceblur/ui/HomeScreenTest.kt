package com.elad.faceblur.ui

import android.net.Uri
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.prefs.Palette
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.project.ProjectMeta
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun project(
    id: String,
    name: String,
    updated: Long,
    blurs: Int = 0,
    cues: Int = 0,
    removed: Int = 0,
    unfinished: Boolean = false,
    batch: String? = null,
) = ProjectMeta(
    id, name, Uri.EMPTY, updated, updated, 46_000, false, blurs, cues, 3_000_000,
    removed = removed, unfinished = unfinished, batchId = batch, batchAt = if (batch != null) updated else 0,
)

/** The home screen's behaviour, on the real composables. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class HomeScreenTest {
    @get:Rule val rule = createComposeRule()

    private val calls = ArrayList<String>()
    private var projects by mutableStateOf(List(7) { project("p$it", "video $it", 1_000_000L - it, blurs = it) })
    private var list by mutableStateOf(false)
    private var locked by mutableStateOf<String?>(null)

    @Before fun english() { I18n.lang = Lang.EN }
    private var accept = true
    @After fun reset() { I18n.lang = Lang.HE }

    private fun show() {
        rule.setContent {
            FaceBlurTheme {
                HomeLayout(
                    projects, wide = false, beta = false, list = list,
                    actions = ProjectActions(
                        onOpen = { calls += "open $it" },
                        onDelete = { calls += "delete $it"; accept },
                        onRename = { id, name -> calls += "rename $id $name" },
                        onList = { list = it },
                    ),
                    onPick = { calls += "pick" }, onBatch = { calls += "batch" }, onSettings = { calls += "settings" },
                    batchRunning = locked != null, lockedBatchId = locked,
                    picture = { null },
                )
            }
        }
    }

    /** Text and icons that name no colour (the title, the projects' names, the settings gear) are read on the page: no Surface around the home gives them one. */
    @Test
    fun textWithNoColourOfItsOwnIsReadableInEveryPaletteAndMode() {
        var palette by mutableStateOf(Palette.ONIT)
        var mode by mutableStateOf(ThemeMode.DARK)
        var text = Color.Unspecified
        var page = Color.Unspecified
        rule.setContent {
            FaceBlurTheme(mode, palette) {
                HomeLayout(
                    projects, wide = false, beta = true, list = false, actions = ProjectActions(),
                    onPick = {}, onBatch = {}, onSettings = {},
                    banner = {
                        text = LocalContentColor.current
                        page = MaterialTheme.colorScheme.background
                    },
                    picture = { null },
                )
            }
        }
        for (p in Palette.entries) for (m in ThemeMode.entries) {
            palette = p
            mode = m
            rule.waitForIdle()
            val (dark, bright) = listOf(text.luminance(), page.luminance()).sorted()
            assertTrue("$p $m: text $text on $page", (bright + 0.05f) / (dark + 0.05f) >= 7f)
        }
    }

    @Test
    fun theDockPicksAVideoOrSeveral() {
        projects = emptyList()
        show()
        rule.onNodeWithText("Private video editor").assertIsDisplayed()
        rule.onNodeWithTag(Tags.PICK_VIDEO).performClick()
        rule.onNodeWithTag(Tags.BATCH).performClick()
        rule.onNodeWithTag(Tags.SETTINGS).performClick()
        assertEquals(listOf("pick", "batch", "settings"), calls)
    }

    @Test
    fun aRunningBatchTakesNoSecondBatch() {
        locked = "b"
        projects = listOf(project("x", "in batch", 5, batch = "b"))
        show()
        assertEquals(0, rule.onAllNodesWithTag(Tags.BATCH).fetchSemanticsNodes().size)
        rule.onNodeWithTag(Tags.PROJECT_FOLDER).assertIsDisplayed()
        // Its folder has no rename or delete while it runs.
        assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Delete", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun fiveShowUntilShowAll() {
        show()
        fun cards() = rule.onAllNodesWithTag(Tags.PROJECT_CARD).fetchSemanticsNodes().size
        assertEquals(5, cards())
        rule.onNodeWithTag(Tags.HOME_SHOW_ALL).performScrollTo().performClick()
        assertEquals(7, cards())
        rule.onNodeWithTag(Tags.HOME_LIST).performScrollTo().performClick()
        assertEquals(true, list)
        assertEquals(7, cards())
    }

    @Test
    fun deletingAsksFirstAndThenTellsTheModel() {
        show()
        rule.onNodeWithContentDescription("Delete: video 0").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), calls)
        rule.onNodeWithTag(Tags.DELETE_CONFIRM).performClick()
        rule.waitForIdle()
        assertEquals(listOf("delete p0"), calls)
    }

    /** A refused delete (a batch started meanwhile) leaves the card as it was, with its actions. */
    @Test
    fun aRefusedDeleteLeavesTheCard() {
        accept = false
        show()
        rule.onNodeWithContentDescription("Delete: video 0").performScrollTo().performClick()
        rule.onNodeWithTag(Tags.DELETE_CONFIRM).performClick()
        rule.waitForIdle()
        assertEquals(listOf("delete p0"), calls)
        rule.onNodeWithContentDescription("Delete: video 0").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aLockedBatchsProjectsHaveNoActions() {
        locked = "b"
        projects = listOf(project("x", "in batch", 5, batch = "b"), project("y", "also", 4, batch = "b"))
        show()
        rule.onNodeWithTag(Tags.PROJECT_FOLDER).performClick()
        rule.waitForIdle()
        assertEquals(2, rule.onAllNodesWithTag(Tags.PROJECT_CARD).fetchSemanticsNodes().size)
        for (word in listOf("Delete", "Rename")) {
            assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(word, substring = true)).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun anUnfinishedDetectionIsAtTheTopWithTheWayBack() {
        projects = listOf(project("a", "one", 9), project("b", "two", 8, unfinished = true))
        show()
        rule.onNodeWithTag(Tags.HOME_ALERT).assertIsDisplayed()
        rule.onNodeWithText("Open and continue").performClick()
        assertEquals(listOf("open b"), calls)
    }
}
