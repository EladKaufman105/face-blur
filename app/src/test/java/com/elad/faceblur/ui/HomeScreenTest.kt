package com.elad.faceblur.ui

import android.net.Uri
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.elad.faceblur.project.ProjectEntry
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
    /** Every other kind of edit too: bleeped words, a voice, sounds, a background. */
    more: Boolean = false,
) = ProjectMeta(
    id, name, Uri.EMPTY, updated, updated, 46_000, false, blurs, cues, 3_000_000,
    bleeped = if (more) 2 else 0, voice = more, sounds = if (more) 2 else 0, background = more,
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

    private fun show(restoration: StateRestorationTester? = null) {
        val set: (@androidx.compose.runtime.Composable () -> Unit) -> Unit = { content -> restoration?.setContent(content) ?: rule.setContent(content) }
        set {
            FaceBlurTheme {
                HomeLayout(
                    projects, wide = false, beta = false, list = list,
                    actions = ProjectActions(
                        onOpen = { calls += "open $it" },
                        onDelete = { calls += "delete $it"; accept },
                        onRename = { id, name -> calls += "rename $id $name" },
                        onList = { list = it },
                        onRenameFolder = { id, name -> calls += "renameFolder $id $name" },
                        onDeleteFolder = { calls += "deleteFolder $it" },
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

    private fun cards() = rule.onAllNodesWithTag(Tags.PROJECT_CARD).fetchSemanticsNodes().size
    private fun nodes(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun more() = rule.onNodeWithTag(Tags.HOME_MORE).performScrollTo().performClick().also { rule.waitForIdle() }
    private fun singles(n: Int) = List(n) { project("p$it", "video $it", 1_000_000L - it) }

    @Test
    fun fiveShowAtFirstAndEachTapBringsTenMore() {
        projects = singles(27)
        show()
        assertEquals(5, cards())
        for ((label, after) in listOf("Show more (22)" to 15, "Show more (12)" to 25, "Show more (2)" to 27)) {
            rule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
            more()
            assertEquals(after, cards())
            rule.onNodeWithTag(Tags.HOME_MORE_SAID).assert(hasContentDescription("Showing $after of 27"))
        }
        // Everything shown: the same button goes back to the start, with the heading in view.
        rule.onNodeWithText("Show less").performScrollTo().assertIsDisplayed()
        more()
        assertEquals(5, cards())
        rule.onNodeWithText("My projects").assertIsDisplayed()
        rule.onNodeWithText("Show more (22)").assertExists()
    }

    @Test
    fun nothingHiddenMeansNoButton() {
        projects = singles(5)
        show()
        assertEquals(5, cards())
        assertEquals(0, nodes(Tags.HOME_MORE))
    }

    @Test
    fun showMoreSurvivesAListViewAndRecreation() {
        projects = singles(20)
        val restoration = StateRestorationTester(rule)
        show(restoration)
        more()
        rule.onNodeWithTag(Tags.HOME_LIST).performScrollTo().performClick()
        assertEquals(true, list)
        assertEquals(15, cards())
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(15, cards())
        rule.onNodeWithText("Show more (5)").assertExists()
    }

    @Test
    fun deletedProjectsNeverLeaveAWrongNumberOrAnEmptyButton() {
        projects = singles(20)
        show()
        more()
        assertEquals(15, cards())
        projects = singles(12)
        rule.waitForIdle()
        assertEquals(12, cards())
        rule.onNodeWithText("Show less").assertExists()
        projects = singles(18)
        rule.waitForIdle()
        rule.onNodeWithText("Show more (3)").assertExists()
        projects = singles(3)
        rule.waitForIdle()
        assertEquals(3, cards())
        assertEquals(0, nodes(Tags.HOME_MORE))
    }

    /** The newest leads, then a batch of three, then loose videos. */
    private fun withFolder(loose: Int) = listOf(project("lead", "newest", 1_000)) +
        List(3) { project("b$it", "in batch $it", 900L - it, batch = "b") } +
        List(loose) { project("p$it", "video $it", 800L - it) }

    @Test
    fun aFolderCountsAsOneEntry() {
        projects = withFolder(loose = 10)
        show()
        // The lead, the folder and three more: seven loose videos are hidden.
        assertEquals(4, cards())
        rule.onNodeWithText("Show more (7)").assertExists()
    }

    @Test
    fun aClosedFolderShowsNoVideosAndAnOpenOneHoldsThemInside() {
        projects = withFolder(loose = 1)
        show()
        fun header() = rule.onNodeWithTag(Tags.PROJECT_FOLDER).fetchSemanticsNode().config
        // Where each thing lies, whole (also the part scrolled out of sight).
        fun bounds(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().map {
            androidx.compose.ui.geometry.Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
        }
        assertEquals(2, cards())
        assertEquals(0, nodes(Tags.HOME_FOLDER_ITEMS))
        assertEquals("Collapsed", header().getOrNull(SemanticsProperties.StateDescription))
        assertTrue(header().contains(SemanticsActions.Expand))
        rule.onNodeWithTag(Tags.PROJECT_FOLDER).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("Expanded", header().getOrNull(SemanticsProperties.StateDescription))
        assertTrue(header().contains(SemanticsActions.Collapse))
        assertEquals(5, cards())
        rule.onNodeWithTag(Tags.HOME_FOLDER_BOX).performScrollTo()
        val box = bounds(Tags.HOME_FOLDER_BOX).single()
        // The lead, the folder's three, then the loose one.
        val all = bounds(Tags.PROJECT_CARD)
        val inside = all.subList(1, 4)
        for (card in inside) {
            assertTrue("$card outside $box", card.left > box.left && card.right < box.right && card.top > box.top && card.bottom < box.bottom)
        }
        val loose = all.last()
        assertTrue("the loose video $loose is outside the folder $box", loose.top >= box.bottom)
        rule.onNodeWithTag(Tags.PROJECT_FOLDER).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(2, cards())
        assertEquals(0, nodes(Tags.HOME_FOLDER_ITEMS))
    }

    @Test
    fun aFoldersRenameAndDeleteDoNotOpenIt() {
        projects = withFolder(loose = 0)
        show()
        rule.onNode(hasContentDescription("Rename: Batch ", substring = true)).performScrollTo().performClick()
        rule.onNodeWithTag(Tags.RENAME_FIELD).assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Delete: Batch ", substring = true)).performScrollTo().performClick()
        rule.onNodeWithTag(Tags.DELETE_CONFIRM).performClick()
        rule.waitForIdle()
        assertEquals(listOf("deleteFolder b"), calls)
        assertEquals(0, nodes(Tags.HOME_FOLDER_ITEMS))
    }

    @Test
    fun anOpenFolderStaysOpenThroughRecreation() {
        projects = withFolder(loose = 0)
        val restoration = StateRestorationTester(rule)
        show(restoration)
        rule.onNodeWithTag(Tags.PROJECT_FOLDER).performScrollTo().performClick()
        rule.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(4, cards())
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

    /** Videos with nothing, one thing, three, all, a long name and an unfinished detection (the lead is one more, first). */
    private fun mixed() = listOf(project("lead", "newest", 1_000)) + listOf(
        project("none", "none", 900),
        project("one", "one", 899, blurs = 6),
        project("three", "three", 898, blurs = 6, cues = 16, removed = 1),
        project("all", "all", 897, blurs = 6, cues = 16, removed = 3, more = true),
        project("long", "a very long name that does not fit on one line of any card here at all", 896),
        project("warn", "unfinished", 895, blurs = 2, unfinished = true),
    )

    private fun sameHeights(hebrew: Boolean, grid: Boolean, font: Float) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        projects = mixed()
        list = !grid
        val density = androidx.compose.ui.unit.Density(2f, font)
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides density,
                androidx.compose.ui.platform.LocalLayoutDirection provides if (hebrew) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
            ) {
                FaceBlurTheme {
                    HomeLayout(projects, wide = false, beta = false, list = list, actions = ProjectActions(), onPick = {}, onBatch = {}, onSettings = {}, picture = { null })
                }
            }
        }
        more()
        val cards = rule.onAllNodesWithTag(Tags.PROJECT_CARD).fetchSemanticsNodes()
        assertEquals(7, cards.size)
        // The lead is the large one; every other card is one height.
        assertEquals("heights ${cards.drop(1).map { it.size.height }}", 1, cards.drop(1).map { it.size.height }.distinct().size)
        // The full words are what a screen reader is told.
        val all = cards[4].config[SemanticsProperties.ContentDescription].joinToString()
        for (pill in projectPills(projects[4])) assertTrue("$all has no ${pill.text}", pill.text in all)
    }

    @Test fun rowsAreOneHeightInHebrew() = sameHeights(hebrew = true, grid = false, font = 1f)
    @Test fun rowsAreOneHeightWithALargeFont() = sameHeights(hebrew = true, grid = false, font = 1.3f)
    @Test fun rowsAreOneHeightInEnglishWithALargeFont() = sameHeights(hebrew = false, grid = false, font = 1.3f)
    @Test fun gridCardsAreOneHeightInHebrew() = sameHeights(hebrew = true, grid = true, font = 1f)
    @Test fun gridCardsAreOneHeightInEnglish() = sameHeights(hebrew = false, grid = true, font = 1f)
    @Test fun gridCardsAreOneHeightWithALargeFont() = sameHeights(hebrew = true, grid = true, font = 1.3f)

    /** The mixed videos, and a batch's folder with an unfinished one inside. */
    private fun withWarnings() = mixed() + listOf(
        project("b0", "clip one", 800, blurs = 1, batch = "b"),
        project("b1", "clip two", 799, blurs = 6, cues = 16, unfinished = true, batch = "b", more = true),
    )

    /** The text is all there: nothing cut, no ellipsis, no word broken in two, and no parent hiding part of it. */
    private fun assertWhole(node: SemanticsNode, what: String) {
        val results = ArrayList<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val r = results.single()
        val text = r.layoutInput.text.text
        // Measured by the lines themselves: the result's own overflow flags compare the paragraph's
        // room with the text's size, and so are set for any text narrower than its room.
        assertTrue("$what \"$text\": more lines than allowed", !r.multiParagraph.didExceedMaxLines)
        assertEquals("$what \"$text\": not all of it is laid out", text.length, r.getLineEnd(r.lineCount - 1))
        for (i in 0 until r.lineCount) {
            val wide = r.getLineRight(i) - r.getLineLeft(i)
            assertTrue("$what \"$text\": line $i is $wide wide in ${node.size}", wide <= node.size.width + 1)
        }
        val tall = r.getLineBottom(r.lineCount - 1)
        assertTrue("$what \"$text\": $tall tall in ${node.size}", tall <= node.size.height + 1)
        for (i in 0 until r.lineCount) assertTrue("$what \"$text\": line $i has an ellipsis", !r.isLineEllipsized(i))
        for (i in 0 until r.lineCount - 1) {
            val end = r.getLineEnd(i)
            assertTrue("$what \"$text\": a word is broken", text[end - 1].isWhitespace() || text[end].isWhitespace())
        }
        val seen = node.boundsInRoot
        assertTrue("$what \"$text\": ${node.size} shows only $seen", seen.width >= node.size.width - 1 && seen.height >= node.size.height - 1)
    }

    /**
     * On a phone of this width, at every font size, in both languages, list and grid, loose and in an
     * open folder: the unfinished warning and the dates are whole, and the cards keep one height.
     */
    private fun warningsAreWhole() {
        projects = withWarnings()
        var case by mutableStateOf(Triple(true, false, 1f))
        rule.setContent {
            val (hebrew, grid, font) = case
            key(case) {
                I18n.lang = if (hebrew) Lang.HE else Lang.EN
                CompositionLocalProvider(
                    LocalDensity provides Density(2f, font),
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    FaceBlurTheme {
                        HomeLayout(
                            projects, wide = false, beta = false, list = !grid, actions = ProjectActions(), onPick = {}, onBatch = {}, onSettings = {},
                            picture = { null }, listState = HomeListState(extra = 30, open = setOf("b")),
                        )
                    }
                }
            }
        }
        val uneven = ArrayList<String>()
        for (hebrew in listOf(true, false)) for (grid in listOf(false, true)) for (font in listOf(1f, 1.3f, 1.5f, 2f)) {
            case = Triple(hebrew, grid, font)
            rule.waitForIdle()
            val tag = "${if (hebrew) "he" else "en"} ${if (grid) "grid" else "list"} $font"
            val chip = if (grid) Tags.HOME_PICTURE_WARNING else Tags.editChip(PillKind.UNFINISHED)
            val warnings = rule.onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and (hasTestTag(chip) or hasAnyAncestor(hasTestTag(chip))),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }
            assertEquals("$tag: one loose, one in the folder", 2, warnings.size)
            warnings.forEach { assertWhole(it, tag) }
            val dates = projects.flatMap { listOf(whenText(it.updated, time = false), whenText(it.updated), numericDay(it.updated)) }.toSet()
            val shown = dates.flatMap { rule.onAllNodes(hasText(it) and hasAnyAncestor(hasTestTag(Tags.PROJECT_CARD)), useUnmergedTree = true).fetchSemanticsNodes() }
            assertEquals("$tag: every card has its date", projects.size, shown.size)
            shown.forEach { assertWhole(it, tag) }
            val heights = rule.onAllNodesWithTag(Tags.PROJECT_CARD).fetchSemanticsNodes().drop(1).map { it.size.height }
            assertEquals("$tag: cards", 8, heights.size)
            // Rows are one height, loose and in the folder. A folder's squares are narrower, so its cards are compared among themselves.
            for (group in if (grid) listOf(heights.take(6), heights.drop(6)) else listOf(heights)) {
                if (group.distinct().size != 1) {
                    val lines = rule.onAllNodesWithTag(Tags.HOME_EDITS_LINE, useUnmergedTree = true).fetchSemanticsNodes().map { it.size }
                    uneven += "$tag: heights $heights, lines $lines"
                }
            }
        }
        assertEquals("", uneven.joinToString("\n"))
    }

    @Config(qualifiers = "w320dp-h3000dp-xhdpi")
    @Test fun theWarningIsWholeAt320() = warningsAreWhole()

    @Config(qualifiers = "w360dp-h3000dp-xhdpi")
    @Test fun theWarningIsWholeAt360() = warningsAreWhole()

    @Config(qualifiers = "w412dp-h3000dp-xhdpi")
    @Test fun theWarningIsWholeAt412() = warningsAreWhole()

    /** Two batches of one day: the default name is on one line, whole, and its time tells them apart. */
    private fun folderNames(hebrew: Boolean, lines: Int) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        val now = System.currentTimeMillis()
        projects = listOf(project("lead", "newest", now + 10_000_000), project("x", "one", now, batch = "x"), project("y", "two", now - 60_000, batch = "y"))
        show()
        val names = listOf(now, now - 60_000).map { at ->
            folderName(ProjectEntry.Folder("f", listOf(project("p", "p", at, batch = "f")), at))
        }
        assertEquals(2, names.toSet().size)
        for (name in names) {
            val node = rule.onNodeWithText(name, useUnmergedTree = true).performScrollTo().fetchSemanticsNode()
            assertWhole(node, "folder")
            val results = ArrayList<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
            assertEquals(name, lines, results.single().lineCount)
        }
    }

    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    @Test fun folderNamesAreOneLineInHebrew() = folderNames(hebrew = true, lines = 1)

    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    @Test fun folderNamesAreOneLineInEnglish() = folderNames(hebrew = false, lines = 1)

    @Config(qualifiers = "w320dp-h800dp-xhdpi")
    @Test fun folderNamesOfOneDayAreToldApartAt320() = folderNames(hebrew = false, lines = 1)

    @Test
    fun aDefaultFolderNameHasTheYearOnlyWhenItIsNotThisOne() {
        val at = java.util.GregorianCalendar(2025, 11, 21, 14, 28).timeInMillis
        val folder = ProjectEntry.Folder("f", listOf(project("p", "p", at, batch = "f")), at)
        val then = java.util.GregorianCalendar(2025, 11, 30).timeInMillis
        val later = java.util.GregorianCalendar(2026, 0, 2).timeInMillis
        assertEquals("Batch Dec 21 · 14:28", folderName(folder, then))
        assertEquals("Batch Dec 21, 2025 · 14:28", folderName(folder, later))
        I18n.lang = Lang.HE
        assertEquals("עיבוד 21.12 · 14:28", folderName(folder, then))
        assertEquals("עיבוד 21.12.25 · 14:28", folderName(folder, later))
    }

    /** What was announced after "Show more" holds no longer once a project is deleted. */
    @Test
    fun theAnnouncementGoesWhenAProjectIsDeleted() {
        projects = singles(20)
        show()
        more()
        assertEquals(1, nodes(Tags.HOME_MORE_SAID))
        projects = singles(19)
        rule.waitForIdle()
        assertEquals(0, nodes(Tags.HOME_MORE_SAID))
    }

    /** How many nodes with [tag] are really placed (a chip with no room is composed but not placed). */
    private fun placed(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().count { it.layoutInfo.isPlaced }

    private fun everything(unfinished: Boolean = false) =
        project("all", "all", 500, blurs = 6, cues = 16, removed = 3, unfinished = unfinished, more = true)

    @Test
    fun everyKindOfEditFitsAsIconsInARow() {
        projects = listOf(project("lead", "newest", 1_000), everything())
        list = true
        show()
        for (kind in listOf(PillKind.BLURS, PillKind.SUBS, PillKind.BLEEPED, PillKind.VOICE, PillKind.SOUNDS, PillKind.BACKGROUND, PillKind.CUTS)) {
            assertEquals("$kind", 1, placed(Tags.editChip(kind)))
        }
        assertEquals(0, placed(Tags.HOME_EDITS_MORE))
        // No numbers or words on the chips.
        rule.onNodeWithText("16 subtitles", useUnmergedTree = true).assertDoesNotExist()
    }

    // Wide enough for the words, an icon or so and "+N" (at 360 dp the English words may take the whole line, and then stand alone).
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test
    fun anUnfinishedDetectionKeepsItsWordsAndTheIconsGiveWay() {
        projects = listOf(project("lead", "newest", 1_000), everything(unfinished = true))
        list = true
        show()
        assertEquals(1, placed(Tags.editChip(PillKind.UNFINISHED)))
        // In words on its chip (the alert at the top of the screen says them too).
        rule.onNode(hasText("Faces not blurred") and hasAnyAncestor(hasTestTag(Tags.editChip(PillKind.UNFINISHED))), useUnmergedTree = true).assertExists()
        assertEquals(1, placed(Tags.HOME_EDITS_MORE))
        val icons = listOf(PillKind.BLURS, PillKind.SUBS, PillKind.BLEEPED, PillKind.VOICE, PillKind.SOUNDS, PillKind.BACKGROUND, PillKind.CUTS).sumOf { placed(Tags.editChip(it)) }
        assertTrue("$icons icons", icons in 1..6)
        rule.onNodeWithText(ltr("+${7 - icons}"), useUnmergedTree = true).assertExists()
    }

    /** In the grid the warning is on the picture, in words; the line under the date has the icons. */
    @Test
    fun aGridCardSaysEachThingOnce() {
        projects = listOf(project("lead", "newest", 1_000), project("warn", "unfinished", 500, blurs = 2, unfinished = true))
        show()
        assertEquals(0, placed(Tags.editChip(PillKind.UNFINISHED)))
        assertEquals(1, placed(Tags.editChip(PillKind.BLURS)))
    }
}
