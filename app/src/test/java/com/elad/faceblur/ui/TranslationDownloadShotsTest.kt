package com.elad.faceblur.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.SubLang
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.models.MeteredQuestion
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.NetworkRule
import com.elad.faceblur.models.PackId
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.subs.ModelManager
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Downloading the translation pack on mobile data: the question (in the editor, before a batch, before a template) and the
 * subtitles panel after "Wait for Wi-Fi". CI prints the pictures.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class TranslationDownloadShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** On mobile data, with "Wi-Fi only". */
    @Before
    fun mobileData() {
        ModelDownloads.resetForTest()
        ModelStore.resetForTest()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        ModelDownloads.get(ctx).updateRule(NetworkRule(wifiOnly = true))
        I18n.lang = Lang.HE
        File("build/shots").mkdirs()
    }

    @After
    fun reset() {
        scope.cancel()
        I18n.lang = Lang.HE
        ModelDownloads.resetForTest()
        ModelStore.resetForTest()
    }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                FaceBlurTheme(ThemeMode.DARK) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun question(name: String, without: MeteredQuestion.Without?) {
        ModelDownloads.get(ctx).request(listOf(PackId.TRANSLATE_HE), translation = true, without = without)
        show { ModelQuestionHost() }
        rule.waitForIdle()
        rule.onNodeWithText(t("הורד עכשיו")).assertExists()
        captureScreenRoboImage("build/shots/00-0-translate-ask-$name-he-360.png")
    }

    @Test fun questionInTheEditor() = question("editor", null)

    @Test fun questionBeforeABatch() = question("batch", MeteredQuestion.Without.VIDEOS)

    @Test fun questionBeforeATemplate() = question("template", MeteredQuestion.Without.VIDEO)

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            Thread.sleep(20)
        }
    }

    /** A translated subtitle and one still without: the choice of what is shown sits with the translation. */
    @Test
    fun panelWithATranslation() {
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        session.model.setSentences(listOf(NewCue(1000, 3400, "שלום לכולם", "Hello everyone", "he", null), NewCue(4000, 6000, "מה נשמע", "", "he", null)))
        val ctrl = EditorController(session, scope, ctx, ModelManager(ctx), null)
        ctrl.subsShow = SubLang.BOTH
        show { SubtitlesPanel(ctrl, ctrl.shownExport(ExportOptions()), {}) }
        rule.waitForIdle()
        rule.onNodeWithText(t("שתיהן")).performScrollTo().assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/shots/00-0-translate-panel-choice-he-360.png")
    }

    @Test
    fun panelAfterWaitForWifi() {
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        session.model.setSentences(listOf(NewCue(1000, 3400, "שלום לכולם", "", "he", null)))
        val ctrl = EditorController(session, scope, ctx, ModelManager(ctx), null)
        show { SubtitlesPanel(ctrl, ExportOptions(), {}) }
        val d = ModelDownloads.get(ctx)
        ctrl.changeTranslateTo("en")
        ctrl.translateSubtitles()
        until("question") { d.question != null }
        d.answer(downloadNow = false)
        until("waiting") { ctrl.translationNeedsPack && ctrl.subsProgress == null }
        rule.waitForIdle()
        rule.onNodeWithText(t("הורד ותרגם")).assertExists()
        rule.onRoot().captureRoboImage("build/shots/00-0-translate-panel-waiting-he-360.png")
    }
}
