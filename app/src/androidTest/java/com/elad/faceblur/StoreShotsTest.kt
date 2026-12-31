package com.elad.faceblur

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.audio.AudioEdit
import com.elad.faceblur.audio.VoiceFx
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.SubLang
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.models.ModelSeed
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.subs.SpeechModel
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.subs.SubPresets
import com.elad.faceblur.ui.Tags
import java.io.File
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Temporary (branch tmp/store-shots only): the Play store screenshots, from the real app on the emulator. */
@RunWith(AndroidJUnit4::class)
class StoreShotsTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private lateinit var out: File
    private lateinit var vm: MainViewModel
    private var lang = Lang.HE

    @Before fun seed() {
        ModelSeed.install(ModelSeed.ALL + PackId.IDENTITY)
    }

    private fun note(s: String) = File(out, "log.txt").appendText(s + "\n")

    private fun <T> main(block: () -> T): T {
        var r: Any? = null
        inst.runOnMainSync { r = block() }
        @Suppress("UNCHECKED_CAST")
        return r as T
    }

    private fun waitFor(what: String, ms: Long = 240_000, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!main(cond)) {
            check(System.currentTimeMillis() - t0 < ms) { "timed out: $what" }
            Thread.sleep(200)
        }
    }

    /** The compose test clock drives the app's redraws here: push it while the real work goes on. */
    private fun pump(ms: Long = 4000) {
        val t0 = System.currentTimeMillis()
        do {
            // Never waitForIdle: a playing video redraws for ever. The clock is stepped by hand.
            rule.mainClock.advanceTimeBy(250)
            Thread.sleep(150)
        } while (System.currentTimeMillis() - t0 < ms)
    }

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag, useUnmergedTree = false).performClick()
        pump(2000)
    }

    private fun shot(name: String, ctrl: EditorController?) {
        ctrl?.let { c -> main { c.pauser(); c.notice = null } }
        pump()
        runCatching { rule.onNodeWithTag(Tags.NOTICE_CLOSE).performClick() }
        ctrl?.let { c -> main { c.pauser(); c.notice = null } }
        pump(2500)
        // The player's surface keeps the size of its last frame after the sheet moves: draw a new one.
        ctrl?.let { c ->
            val f = main { c.frame }
            main { c.seek(if (f > 0) f - 1 else f + 1) }
            pump(1200)
            main { c.seek(f) }
            pump(2500)
        }
        val bmp = inst.uiAutomation.takeScreenshot()
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        note("shot $name ${bmp.width}x${bmp.height}")
    }

    private var opened = 0

    private fun open(clip: String): EditorController {
        val f = File(ctx.filesDir, "clip${clip}_${opened++}_${lang.name}.mp4")
        inst.context.assets.open("store/$clip.mp4").use { i -> f.outputStream().use { i.copyTo(it) } }
        main { vm.load(Uri.fromFile(f)) }
        waitFor("editor $clip") { vm.state is UiState.Editing }
        val ctrl = main { (vm.state as UiState.Editing).editor }
        pump(2500)
        main { ctrl.pauser() }
        return ctrl
    }

    private fun faces(ctrl: EditorController) {
        main { ctrl.findFaces() }
        waitFor("faces", 900_000) { !ctrl.session.subtitlesOnly && ctrl.findFacesProgress == null }
        repeat(5) {
            pump(3000)
            waitFor("people") { ctrl.peopleProgress == null }
        }
        main { ctrl.pauser() }
        note("tracks=${main { ctrl.model.tracks.map { "${it.id}:${it.start}-${it.end}" } }} frames=${ctrl.frameCount}")
    }

    /** The app's own speech recognition (and, when asked, its own translation). */
    private fun speech(ctrl: EditorController, m: SpeechModel, translate: Boolean) {
        val t0 = System.currentTimeMillis()
        main { ctrl.setTranslateTransient(translate); ctrl.generateSubtitles(m) }
        pump(1000)
        waitFor("subtitles", 1_500_000) { ctrl.subsProgress == null }
        pump(3000)
        note("speech ${m.name} ${(System.currentTimeMillis() - t0) / 1000}s notice=${main { ctrl.notice }}")
        main { ctrl.model.cues.map { "cue ${it.id} ${it.startMs}-${it.endMs} src=${it.src} he='${it.he}' en='${it.en}'" } }.forEach { note(it) }
        check(main { ctrl.model.cues.isNotEmpty() }) { "no subtitles" }
    }

    private fun seekMs(c: EditorController, ms: Long) {
        main { c.seek((ms * 24 / 1000).toInt().coerceIn(0, c.frameCount - 1)) }
    }

    private fun step(name: String, block: () -> Unit) {
        out = File(ctx.getExternalFilesDir(null), "store/${lang.name.lowercase()}").apply { mkdirs() }
        note("step $name")
        val prefs = AppPrefs(ctx)
        prefs.updateLang(lang)
        prefs.hintSeen()
        prefs.updateSubStyle(SubPresets.all.first { it.name == "טיקטוק" }.style)
        prefs.updateExport(ExportOptions(subs = SubLang.ORIGINAL, saveSrt = false))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { vm = ViewModelProvider(it)[MainViewModel::class.java] }
            pump(2000)
            try {
                block()
            } catch (e: Throwable) {
                note("FAILED $name: ${e.stackTraceToString().take(3000)}")
                runCatching { shot("failed-$name", null) }
            }
            runCatching { main { vm.closeEditor() } }
            pump(1500)
        }
    }

    /** Each clip through the app's own export, blur applied and no subtitles. */
    private fun export(clip: String) = step("export-$clip") {
        val c = open(clip)
        faces(c)
        main { vm.changeExport(vm.exportOptions.copy(subs = SubLang.NONE)); vm.export() }
        pump(2000)
        waitFor("export $clip", 900_000) { vm.state is UiState.Done || vm.state is UiState.Failed }
        val done = main { vm.state } as? UiState.Done ?: error("export failed: ${main { (vm.state as UiState.Failed).message }}")
        ctx.contentResolver.openInputStream(done.result.uri)!!.use { i -> File(out, "export-$clip.mp4").outputStream().use { i.copyTo(it) } }
        note("exported $clip")
    }

    /** The words said in the clip (3 in Hebrew, 2 in English), and their translation. */
    private fun cues(l: Lang) = when (l.name) {
        "HE" -> listOf(
            NewCue(200, 3100, "היום אנחנו מדברים עם דני.", "Today we're talking with Danny.", "he", null),
            NewCue(3800, 4700, "בואו נתחיל.", "Let's get started.", "he", null),
        )
        "EN" -> listOf(
            NewCue(980, 3010, "היום אנחנו מדברים עם דני.", "Today, we're talking with Danny.", "en", null),
            NewCue(3010, 4480, "בואו נתחיל!", "Let's get started!", "en", null),
        )
        "AR" -> listOf(
            NewCue(980, 3010, "اليوم نتحدث مع داني.", "Today, we're talking with Danny.", "en", null),
            NewCue(3010, 4480, "هيا نبدأ!", "Let's get started!", "en", null),
        )
        else -> listOf(
            NewCue(980, 3010, "Сегодня мы говорим с Дани.", "Today, we're talking with Danny.", "en", null),
            NewCue(3010, 4480, "Давайте начнём!", "Let's get started!", "en", null),
        )
    }

    @Test fun shots() {
        rule.mainClock.autoAdvance = false
        val only = InstrumentationRegistry.getArguments().getString("storeLang")
        for (l in Lang.entries.filter { only == null || it.name == only }) {
            lang = l
            step("faces") {
                val c = open("1")
                faces(c)
                seekMs(c, 500)
                tap(Tags.group("FACES"))
                main { c.toggleBlurOff(c.model.tracks.sortedBy { it.id }[1].id) }
                closeStrip()
                pump(15_000) // the faces' pictures load one by one
                shot("03b-choose-faces", c)
            }
            step("speaking") {
                val c = open(if (l == Lang.HE) "3" else "2")
                faces(c)
                main { c.changeTranslateTo(when (l) { Lang.HE -> "en"; Lang.EN -> "he"; else -> l.name.lowercase() }); c.model.setSentences(cues(l)); c.refresher() }
                tap(Tags.group("SUBTITLES"))
                runCatching { tap("tab.list") }
                main { vm.changeExport(vm.exportOptions.copy(subs = SubLang.BOTH)) }
                seekMs(c, 1900)
                closeStrip()
                shot("05-two-languages", c)
                main { vm.changeExport(vm.exportOptions.copy(subs = SubLang.ORIGINAL)) }
                val cue = main { c.model.cues.first { it.srcText.contains("Danny") || it.srcText.contains("דני") } }
                val i = cue.srcText.split(" ").indexOfFirst { it.contains("Danny") || it.contains("דני") }
                main { note("bleeped=" + c.model.toggleBleep(cue.id, i)); c.refresher() }
                main { c.deselect() }
                tap(Tags.group("SOUND"))
                runCatching { tap("tab.voice") }
                main { c.changeAudio(c.audio.copy(voice = VoiceFx.DEEP)) }
                seekMs(c, 1900)
                closeStrip()
                shot("06-voice-bleep", c)
                main { vm.changeExport(vm.exportOptions.copy(subs = SubLang.BOTH)) }
                tap(Tags.EXPORT)
                pump(2500)
                shot("08-export", null)
                inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                pump(800)
            }
            step("walk") {
                val c = open("4")
                faces(c)
                seekMs(c, 7250)
                closeStrip()
                shot("02-editor", c)
                tap(Tags.FULL_OPEN)
                pump(3000)
                seekMs(c, 7250)
                shot("01-player", c)
                runCatching { tap(Tags.FULL_EXIT) }
            }
        }
    }

    /** The "to check" strip closed with its own X, as a user would. */
    private fun closeStrip() {
        pump(2500)
        note("close strip: " + runCatching { tap(Tags.STATUS_CLOSE) }.isSuccess)
    }
}
