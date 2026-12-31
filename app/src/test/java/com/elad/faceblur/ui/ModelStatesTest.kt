package com.elad.faceblur.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.models.FailReason
import com.elad.faceblur.models.Installed
import com.elad.faceblur.models.Job
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import com.elad.faceblur.models.PackStatus
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings > Models: a clear row for every state of a pack, with what can be done about it; pictures in app/build/shots. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1800dp-mdpi")
class ModelStatesTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private class State(val id: PackId, val installed: Installed, val job: Job?, val words: List<String>, val offline: Boolean = false)

    private val states = listOf(
        State(PackId.FACES, Installed.MISSING, null, listOf("הורד")),
        State(PackId.SELFIE, Installed.MISSING, Job.Queued, listOf("בתור", "ביטול")),
        State(PackId.PEOPLE, Installed.MISSING, Job.Waiting(wifi = true), listOf("ממתין ל-Wi-Fi", "הורד עכשיו", "ביטול")),
        State(PackId.SPEAKERS, Installed.MISSING, Job.Downloading(40, 100), listOf("מוריד 40%", "ביטול")),
        State(PackId.IDENTITY, Installed.MISSING, Job.Failed(FailReason.NETWORK), listOf("ההורדה נכשלה", "נסה שוב")),
        State(PackId.SPEECH_HE, Installed.UPDATE_AVAILABLE, null, listOf("עדכון זמין", "מחק")),
        State(PackId.SPEECH_ANY, Installed.NEEDS_UPDATE, null, listOf("צריך עדכון", "מחק")),
        State(PackId.TRANSLATE_HE, Installed.READY, null, listOf("במכשיר", "מחק")),
        State(PackId.TRANSLATE_AR, Installed.PENDING, null, listOf("עוד לא זמין")),
        State(PackId.TRANSLATE_RU, Installed.MISSING, null, listOf("הורד"), offline = true),
    )

    private val taps = mutableListOf<String>()

    private fun show(theme: ThemeMode) {
        val registry = ModelStore.get(ApplicationProvider.getApplicationContext<Context>()).registry
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                FaceBlurTheme(theme) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.L)) {
                            OptionCard {
                                for (s in states) {
                                    PackRow(
                                        PackStatus(registry[s.id], s.installed, s.job), s.offline,
                                        onDownload = { taps += "download ${s.id}" }, onCancel = { taps += "cancel ${s.id}" },
                                        onNow = { taps += "now ${s.id}" }, onDelete = { taps += "delete ${s.id}" }, onLicence = { taps += "licence ${s.id}" },
                                    )
                                    OptionDivider()
                                }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun inRow(id: PackId, text: String) =
        rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag(Tags.modelLicence(id))), useUnmergedTree = true)

    @Test
    fun everyStateSaysWhatItIsAndWhatCanBeDone() {
        show(ThemeMode.DARK)
        for (s in states) for (word in s.words) inRow(s.id, word).assertExists()
        rule.onNodeWithTag(Tags.modelDownload(PackId.FACES)).assertIsEnabled()
        rule.onNodeWithTag(Tags.modelDownload(PackId.TRANSLATE_RU)).assertIsNotEnabled()
        rule.onRoot().captureRoboImage("build/shots/00-0-0-0-0-0-0-e-model-states-he-dark.png")
    }

    @Test
    fun theButtonActsAndTheRowOpensTheLicence() {
        show(ThemeMode.LIGHT)
        rule.onNodeWithTag(Tags.modelDownload(PackId.FACES)).performScrollTo().performClick()
        rule.onNodeWithTag(Tags.modelLicence(PackId.FACES)).performClick()
        assertEquals(listOf("download FACES", "licence FACES"), taps)
        rule.onRoot().captureRoboImage("build/shots/00-0-0-0-0-0-0-f-model-states-he-light.png")
    }
}
