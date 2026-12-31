package com.elad.faceblur.ui

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.project.ProjectMeta
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of the home screen, its sheets and the settings page (the real composables, with
 * made-up projects and pictures), in app/build/shots: CI prints them in its log.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomeShotsTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private fun shot(name: String, hebrew: Boolean = true, light: Boolean = false, before: () -> Unit = {}, font: Float = 1f, content: @Composable () -> Unit) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        rule.setContent {
            FaceBlurTheme(if (light) ThemeMode.LIGHT else ThemeMode.DARK) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalDensity provides Density(LocalDensity.current.density, font),
                ) {
                    // As in the app: a plain background, no Surface (one would give the text a colour the app does not give it).
                    Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() }
                }
            }
        }
        // The logo's opening motion ends before the picture is taken.
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        before()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    private fun picture(p: ProjectMeta): ImageBitmap? {
        if (p.unfinished) return null
        val b = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val hue = (p.name.hashCode() and 0xffff) % 360f
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, 320f, 180f, android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.6f, 0.7f)), android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.6f, 0.25f)), Shader.TileMode.CLAMP)
        }
        c.drawPaint(paint)
        paint.shader = null
        paint.color = android.graphics.Color.LTGRAY
        c.drawCircle(120f, 80f, 30f, paint)
        c.drawCircle(220f, 90f, 22f, paint)
        return b.asImageBitmap()
    }

    private val day = 86_400_000L

    private fun projects(hebrew: Boolean, unfinished: Boolean = false, folder: Boolean = false): List<ProjectMeta> {
        val now = System.currentTimeMillis()
        val names = if (hebrew) {
            listOf("ראיון ברחוב", "טיול בגליל עם שם ארוך מאוד מאוד שלא נכנס", "סיור בשוק", "חתונה של נועה", "ים", "אסיפת הורים", "שיעור")
        } else {
            listOf("Street interview", "A trip up north with a very long name that does not fit", "Market tour", "Noa's wedding", "The sea", "Parents meeting", "Lesson")
        }
        return listOfNotNull(
            project("a", names[0], now, blurs = 7, cues = 12),
            project("b", names[1], now - day, blurs = 9),
            if (folder) project("f1", "v1", now - day - 1, blurs = 2, batch = "x") else null,
            if (folder) project("f2", "v2", now - day - 2, batch = "x") else null,
            project("c", names[2], now - 9 * day),
            project("d", names[3], now - 9 * day - 1, unfinished = unfinished),
            project("e", names[4], now - 400 * day, removed = 3),
            project("g", names[5], now - 401 * day),
        )
    }

    @Composable
    private fun Home(
        projects: List<ProjectMeta>,
        list: Boolean = false,
        wide: Boolean = false,
        undo: String? = null,
        beta: Boolean = false,
        opened: HomeListState = HomeListState(),
    ) = HomeLayout(
        projects, wide, beta, list, ProjectActions(), onPick = {}, onBatch = {}, onSettings = {},
        undoable = undo, picture = { picture(it) }, listState = opened,
    )

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun emptyHeSmall() = shot("01-home-he-360x640-empty") { Home(emptyList()) }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun emptyEnSmall() = shot("02-home-en-360x640-empty", hebrew = false) { Home(emptyList(), beta = true) }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun gridHeSmall() = shot("03-home-he-360x640-grid") { Home(projects(true)) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun gridHe() = shot("04-home-he-412x915-grid") { Home(projects(true, unfinished = true)) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun listHe() = shot("05-home-he-412x915-list") { Home(projects(true, unfinished = true), list = true) }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun gridEnSmall() = shot("06-home-en-360x640-grid", hebrew = false) { Home(projects(false)) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun listEn() = shot("07-home-en-412x915-list", hebrew = false) { Home(projects(false), list = true) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun gridHeLight() = shot("08-home-he-412x915-light", light = true) { Home(projects(true, unfinished = true), beta = true) }

    @Config(qualifiers = "w360dp-h915dp-xhdpi")
    @Test fun folderHe() = shot("09-home-he-360x915-folder") { Home(projects(true, folder = true)) }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun undoHe() {
        rule.mainClock.autoAdvance = false
        shot("10-home-he-360x640-undo") { Home(projects(true), undo = "a") }
    }

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun tabletHe() = shot("11-home-he-1280x800", ) { Home(projects(true, unfinished = true), wide = true) }

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun tabletEnEmpty() = shot("12-home-en-1280x800-empty", hebrew = false) { Home(emptyList(), wide = true) }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun deleteSheet() = shot("13-delete-sheet-he-360") {
        Column(Modifier.padding(top = Space.XL)) {
            AskBody("למחוק את הפרויקט?", {}, Answer("ביטול") {}, Answer("מחק") {}, danger = true) {
                DeleteWhat("ראיון ברחוב", "יפונו " + projectSize(3_000_000) + ". הסרטון המקורי לא יימחק.", "אפשר לבטל כמה שניות אחרי המחיקה.")
            }
        }
    }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun renameSheet() = shot("14-rename-sheet-en-360", hebrew = false) {
        Column(Modifier.padding(top = Space.XL)) {
            AskBody("Project name", {}, Answer("Cancel") {}, Answer("Save") {}) { OutlinedTextField("Street interview", {}, singleLine = true) }
        }
    }

    @Config(qualifiers = "w360dp-h860dp-xhdpi")
    @Test fun settingsFirst() = shot("00-0-0-0-0-0-0-g-settings-he-360") { Settings(true, false) }

    @Config(qualifiers = "w360dp-h1400dp-mdpi")
    @Test fun settingsLarge() = shot("00-0-0-0-0-0-0-h-settings-he-2x", font = 2f) { Settings(true, false) }

    @Config(qualifiers = "w360dp-h860dp-mdpi")
    @Test fun settingsLight() = shot("00-0-0-0-0-0-0-i-settings-he-light", light = true) { Settings(true, false) }

    @Composable
    private fun Settings(hebrew: Boolean, wide: Boolean) =
        SettingsFrame(if (hebrew) "הגדרות" else "Settings", wide, onBack = {}) {
            SettingsBody(
                SettingsState(if (hebrew) Lang.HE else Lang.EN, ThemeMode.DARK, if (hebrew) "שואלים בכל פעם" else "Asked every time", "1.4.0"),
                SettingsActions(),
            )
        }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun settingsHeSmall() = shot("15-settings-he-360x640") { Settings(true, false) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun settingsHe() = shot("16-settings-he-412x915") { Settings(true, false) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun settingsEnLight() = shot("17-settings-en-412x915-light", hebrew = false, light = true) { Settings(false, false) }

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun settingsTablet() = shot("18-settings-he-1280x800") { Settings(true, true) }

    /** Twenty-five projects, as the owner has them. */
    private fun many(hebrew: Boolean): List<ProjectMeta> {
        val now = System.currentTimeMillis()
        return List(25) { i -> project("m$i", (if (hebrew) "סרטון " else "Video ") + (i + 1), now - i * day, blurs = i % 4, cues = i % 3) }
    }

    private fun toEnd() { rule.onNodeWithTag(Tags.HOME_MORE).performScrollTo() }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun moreStartHeSmall() = shot("20-home-he-360x640-more-start", before = ::toEnd) { Home(many(true)) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun moreStartEn() = shot("21-home-en-412x915-more-start", hebrew = false, before = ::toEnd) { Home(many(false)) }

    @Config(qualifiers = "w360dp-h2200dp-xhdpi")
    @Test fun moreOnceHe() = shot("22-home-he-360-more-once", before = ::toEnd) { Home(many(true), opened = HomeListState(extra = 10)) }

    @Config(qualifiers = "w412dp-h2600dp-xhdpi")
    @Test fun moreAllHe() = shot("23-home-he-412-more-all-list", before = ::toEnd) { Home(many(true), list = true, opened = HomeListState(extra = 30)) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun moreAllEnLight() = shot("24-home-en-412x915-show-less-light", hebrew = false, light = true, before = ::toEnd) {
        Home(many(false), list = true, opened = HomeListState(extra = 30))
    }

    /** The newest video, a batch of four, then a loose video right after it. */
    private fun batch(hebrew: Boolean): List<ProjectMeta> {
        val now = System.currentTimeMillis()
        return listOf(project("a", if (hebrew) "ראיון ברחוב" else "Street interview", now, blurs = 7, cues = 12)) +
            List(4) { i -> project("f$i", (if (hebrew) "קטע " else "Clip ") + (i + 1), now - day - i, blurs = i + 1, batch = "x") } +
            project("z", if (hebrew) "סיור בשוק" else "Market tour", now - 3 * day, cues = 3)
    }

    private val openBatch get() = HomeListState(open = setOf("x"))

    private fun toFolder() { rule.onNodeWithTag(Tags.PROJECT_FOLDER).performScrollTo() }

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun folderClosedHeSmall() = shot("25-folder-closed-he-360x640", before = ::toFolder) { Home(batch(true)) }

    @Config(qualifiers = "w360dp-h1600dp-xhdpi")
    @Test fun folderOpenGridHeSmall() = shot("26-folder-open-grid-he-360") { Home(batch(true), opened = openBatch) }

    @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    @Test fun folderOpenListHeSmall() = shot("27-folder-open-list-he-360") { Home(batch(true), list = true, opened = openBatch) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun folderOpenListHe() = shot("28-folder-open-list-he-412x915") { Home(batch(true), list = true, opened = openBatch) }

    @Config(qualifiers = "w412dp-h1700dp-xhdpi")
    @Test fun folderOpenGridEnLight() = shot("29-folder-open-grid-en-412-light", hebrew = false, light = true) { Home(batch(false), opened = openBatch) }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun folderClosedEn() = shot("30-folder-closed-en-412x915", hebrew = false) { Home(batch(false)) }

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun folderOpenTabletHe() = shot("31-folder-open-he-1280x800", before = ::toFolder) { Home(batch(true), wide = true, opened = openBatch) }

    /** Cards with nothing, one thing, everything, a long name and an unfinished detection, side by side. */
    private fun mixed(hebrew: Boolean): List<ProjectMeta> {
        val now = System.currentTimeMillis()
        return listOf(
            project("a", if (hebrew) "ראיון ברחוב" else "Street interview", now, blurs = 7, cues = 12),
            project("b", "1000328672", now - day),
            project("c", "1000326661", now - 2 * day, blurs = 6, cues = 16, removed = 1),
            project("d", if (hebrew) "טיול בגליל עם שם ארוך מאוד מאוד שלא נכנס" else "A trip up north with a very long name", now - 3 * day, blurs = 6, cues = 16, removed = 3, more = true),
            project("e", "1000326170", now - 4 * day, blurs = 2, unfinished = true),
            project("f", "1000322156", now - 400 * day, blurs = 1),
        )
    }

    @Config(qualifiers = "w360dp-h1800dp-xhdpi")
    @Test fun evenGridHe() = shot("32-even-grid-he-360") { Home(mixed(true), opened = HomeListState(extra = 10)) }

    @Config(qualifiers = "w360dp-h1300dp-xhdpi")
    @Test fun evenListHe() = shot("33-even-list-he-360") { Home(mixed(true), list = true, opened = HomeListState(extra = 10)) }

    @Config(qualifiers = "w412dp-h1900dp-xhdpi")
    @Test fun evenGridEn() = shot("34-even-grid-en-412", hebrew = false) { Home(mixed(false), opened = HomeListState(extra = 10)) }

    @Config(qualifiers = "w412dp-h1300dp-xhdpi")
    @Test fun evenListEn() = shot("35-even-list-en-412", hebrew = false) { Home(mixed(false), list = true, opened = HomeListState(extra = 10)) }

    /** Unfinished videos loose and in an open folder, at large fonts: the warning is never cut. */
    private fun warned(hebrew: Boolean): List<ProjectMeta> {
        val now = System.currentTimeMillis()
        return mixed(hebrew) + listOf(
            project("w0", if (hebrew) "קטע 1" else "Clip 1", now - 500 * day, blurs = 1, batch = "x"),
            project("w1", if (hebrew) "קטע 2" else "Clip 2", now - 500 * day - 1, blurs = 6, cues = 16, unfinished = true, batch = "x", more = true),
        )
    }

    private val warnedState get() = HomeListState(extra = 30, open = setOf("x"))

    @Config(qualifiers = "w320dp-h1900dp-xhdpi")
    @Test fun warningListHe() = shot("36-warning-list-he-320-font15", font = 1.5f) { Home(warned(true), list = true, opened = warnedState) }

    @Config(qualifiers = "w320dp-h2200dp-xhdpi")
    @Test fun warningListEn() = shot("37-warning-list-en-320-font2", hebrew = false, font = 2f) { Home(warned(false), list = true, opened = warnedState) }

    @Config(qualifiers = "w360dp-h1600dp-xhdpi")
    @Test fun warningListEnUsual() = shot("38-warning-list-en-360", hebrew = false) { Home(warned(false), list = true, opened = warnedState) }

    @Config(qualifiers = "w320dp-h3000dp-xhdpi")
    @Test fun warningGridEn() = shot("39-warning-grid-en-320-font2", hebrew = false, font = 2f) { Home(warned(false), opened = warnedState) }
}
