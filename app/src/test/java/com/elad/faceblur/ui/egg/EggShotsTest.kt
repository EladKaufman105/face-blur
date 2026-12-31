package com.elad.faceblur.ui.egg

import android.content.Context
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.OnBackPressedDispatcher
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.ui.FaceBlurTheme
import com.elad.faceblur.ui.SettingsActions
import com.elad.faceblur.ui.SettingsBody
import com.elad.faceblur.ui.SettingsFrame
import com.elad.faceblur.ui.SettingsState
import com.elad.faceblur.ui.Tags
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The hidden game over Settings: how it opens and closes, and pictures of it (app/build/shots, printed in CI's log). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EggShotsTest {
    @get:Rule val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After fun reset() { I18n.lang = Lang.HE }

    private fun frames(n: Int = 40) {
        repeat(n) { rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
    }

    private fun capture(name: String) = rule.onRoot().captureRoboImage("build/shots/00-0-0-0-0-game-$name.png")

    private fun show(hebrew: Boolean, content: @Composable () -> Unit) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        // The game draws every frame, so it is never idle: the clock is moved by hand.
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FaceBlurTheme(ThemeMode.DARK) { Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() } }
        }
        frames(4)
    }

    private fun stage(played: Boolean, art: EggArt): EggStage {
        val stage = EggStage(Egg(seeded(5)), seeded(9))
        stage.resize(412f, 915f)
        if (!played) return stage
        stage.begin()
        val egg = stage.egg
        // Played by hand: a stroke across each face that is high enough, until a few are blurred.
        var steps = 0
        while (egg.score < 7 && steps++ < 2000 && egg.mode == Mode.PLAY) {
            stage.step(1f / 60, art)
            val face = egg.things.firstOrNull { !it.done && it.kind == Kind.FACE && it.y > 120f && it.y < 560f } ?: continue
            stage.swipe(face.x - 60, face.y - 30, face.x + 60, face.y + 30, art)
        }
        repeat(3) { stage.step(1f / 60, art) }
        assertTrue(egg.score >= 5)
        return stage
    }

    private fun startMidEnd(language: String) {
        val art = EggArt.load(context)
        val hebrew = language == "he"
        val idle = stage(played = false, art)
        var shown: EggStage = idle
        val holder = androidx.compose.runtime.mutableStateOf(idle)
        show(hebrew) { androidx.compose.runtime.key(holder.value) { EggScreen(holder.value, art, null, null, onClose = {}) } }
        frames(160)
        capture("$language-1-start")
        shown = stage(played = true, art)
        rule.runOnUiThread { holder.value = shown }
        frames(2)
        capture("$language-2-play")
        rule.runOnUiThread {
            var steps = 0
            while (shown.egg.mode == Mode.PLAY && steps++ < 5000) shown.step(1f / 60, art)
        }
        frames(90)
        assertEquals(Mode.OVER, shown.egg.mode)
        rule.onNodeWithTag(Tags.EGG_AGAIN).assertExists()
        capture("$language-3-over")
    }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun hebrew() = startMidEnd("he")

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun english() = startMidEnd("en")

    /** The game over a picture of Settings blurred as on the device (Robolectric can't picture the live page). */
    private fun overPage(theme: ThemeMode) {
        val art = EggArt.load(context)
        var game by androidx.compose.runtime.mutableStateOf<Pair<EggStage, androidx.compose.ui.graphics.ImageBitmap>?>(null)
        I18n.lang = Lang.HE
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FaceBlurTheme(theme) {
                Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                    val g = game
                    if (g == null) {
                        SettingsFrame("הגדרות", false, onBack = {}) {
                            SettingsBody(SettingsState(Lang.HE, theme, "שואלים בכל פעם", "2.0"), SettingsActions())
                        }
                    } else {
                        EggScreen(g.first, art, null, g.second, onClose = {})
                    }
                }
            }
        }
        frames(60)
        val file = "build/egg-page-${theme.name}.png"
        rule.onRoot().captureRoboImage(file)
        val page = BitmapFactory.decodeFile(file)
        val blurred = blurredPage(page, lift = theme == ThemeMode.DARK)
        val stage = stage(played = true, art)
        rule.runOnUiThread {
            game = stage to blurred.asImageBitmap()
            // Nothing on the page is animating: the change is announced by hand.
            Snapshot.sendApplyNotifications()
        }
        frames(30)
        rule.onNodeWithTag(Tags.EGG).assertExists()
        capture("he-6-page-${theme.name.lowercase()}")
    }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun overThePageDark() = overPage(ThemeMode.DARK)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun overThePageLight() = overPage(ThemeMode.LIGHT)

    @Test fun aSourceThatReturnsItsLargestValueDrawsAndSounds() {
        val art = EggArt.load(context)
        val stage = EggStage(Egg({ 1f }), { 1f })
        val sounds = ArrayList<String>()
        stage.onSound = { sounds.add(it) }
        stage.resize(412f, 915f)
        stage.begin()
        var steps = 0
        while (stage.egg.score < 1 && steps++ < 600) {
            stage.step(1f / 60, art)
            val face = stage.egg.things.firstOrNull { it.kind == Kind.FACE && it.y < 800f } ?: continue
            stage.swipe(face.x - 60, face.y, face.x + 60, face.y, art)
        }
        assertTrue("crumble_3" in sounds)
        stage.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(412, 915, android.graphics.Bitmap.Config.ARGB_8888)), art, null, false)
    }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun inARoundBackPausesFirstAndThenCloses() {
        var back: OnBackPressedDispatcher? = null
        show(true) {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            EggHost {
                val tap = LocalEggTap.current
                SettingsFrame("הגדרות", false, onBack = {}) {
                    SettingsBody(SettingsState(Lang.HE, ThemeMode.DARK, "שואלים בכל פעם", "2.0"), SettingsActions(onVersionTap = tap))
                }
            }
        }
        rule.onNodeWithTag(Tags.VERSION_ROW).performScrollTo()
        frames()
        repeat(5) {
            rule.onNodeWithTag(Tags.VERSION_ROW).performClick()
            frames(4)
        }
        repeat(40) {
            Thread.sleep(50)
            frames(3)
        }
        rule.onNodeWithTag(Tags.EGG_PLAY).performClick()
        frames(10)
        rule.runOnUiThread { back!!.onBackPressed() }
        frames(10)
        rule.onNodeWithTag(Tags.EGG_RESUME).assertExists()
        rule.onNodeWithTag(Tags.EGG_RESUME).performClick()
        frames(10)
        rule.onNodeWithTag(Tags.EGG_RESUME).assertDoesNotExist()
        rule.runOnUiThread { back!!.onBackPressed() }
        frames(10)
        rule.runOnUiThread { back!!.onBackPressed() }
        frames(10)
        rule.onNodeWithTag(Tags.EGG).assertDoesNotExist()
        rule.onNodeWithTag(Tags.VERSION_ROW).assertExists()
    }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun backBetweenTheLastLifeAndTheEndCardDoesNothing() {
        var back: OnBackPressedDispatcher? = null
        show(true) {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            EggHost {
                val tap = LocalEggTap.current
                SettingsFrame("הגדרות", false, onBack = {}) {
                    SettingsBody(SettingsState(Lang.HE, ThemeMode.DARK, "שואלים בכל פעם", "2.0"), SettingsActions(onVersionTap = tap))
                }
            }
        }
        rule.onNodeWithTag(Tags.VERSION_ROW).performScrollTo()
        frames()
        repeat(5) {
            rule.onNodeWithTag(Tags.VERSION_ROW).performClick()
            frames(4)
        }
        repeat(40) {
            Thread.sleep(50)
            frames(3)
        }
        rule.onNodeWithTag(Tags.EGG_PLAY).performClick()
        frames(4)
        // Nothing is swiped: the faces fall until no life is left.
        fun lost() = rule.onAllNodes(hasContentDescription("חיים: 0")).fetchSemanticsNodes().isNotEmpty()
        var steps = 0
        while (!lost() && steps++ < 3000) frames(2)
        assertTrue(lost())
        rule.onNodeWithTag(Tags.EGG_AGAIN).assertDoesNotExist()
        rule.runOnUiThread { back!!.onBackPressed() }
        frames(2)
        rule.onNodeWithTag(Tags.EGG).assertExists()
        frames(90)
        rule.onNodeWithTag(Tags.EGG_AGAIN).assertExists()
        rule.runOnUiThread { back!!.onBackPressed() }
        frames(10)
        rule.onNodeWithTag(Tags.EGG).assertDoesNotExist()
    }

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun tablet() {
        val art = EggArt.load(context)
        val stage = stage(played = false, art)
        show(true) { EggScreen(stage, art, null, null, onClose = {}) }
        frames(160)
        capture("he-4-tablet")
    }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun fiveTapsOnTheVersionOpenItOverSettingsAndTheXClosesIt() {
        var held = 0
        show(true) {
            EggHost {
                SettingsFrame("הגדרות", false, onBack = {}) {
                    val tap = LocalEggTap.current
                    SettingsBody(SettingsState(Lang.HE, ThemeMode.DARK, "שואלים בכל פעם", "2.0"), SettingsActions(onVersionTap = tap, onVersionHold = { held++ }))
                }
            }
        }
        rule.onNodeWithTag(Tags.VERSION_ROW).performScrollTo()
        frames()
        repeat(4) {
            rule.onNodeWithTag(Tags.VERSION_ROW).performClick()
            frames(4)
        }
        rule.onNodeWithTag(Tags.EGG).assertDoesNotExist()
        rule.onNodeWithTag(Tags.VERSION_ROW).performClick()
        // The pictures load, and the page behind is pictured, on other threads.
        repeat(60) {
            Thread.sleep(50)
            frames(3)
        }
        rule.onNodeWithTag(Tags.EGG).assertExists()
        capture("he-5-over-settings")
        rule.onNodeWithTag(Tags.EGG_CLOSE).performClick()
        frames()
        rule.onNodeWithTag(Tags.EGG).assertDoesNotExist()
        rule.onNodeWithTag(Tags.VERSION_ROW).assertExists()
        assertEquals("taps are not a long press", 0, held)
    }
}
