package com.elad.faceblur

import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import com.elad.faceblur.ui.ExportSheetBody
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.elad.faceblur.pipeline.ExportQuality
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.ui.FaceBlurTheme
import com.elad.faceblur.ui.MainScreen
import com.elad.faceblur.pipeline.WatermarkPosition
import com.elad.faceblur.pipeline.WatermarkLook
import com.elad.faceblur.pipeline.Watermark
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.pipeline.ExportOptions
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.FaceBlurProcessor
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.ui.EditorScreen
import com.elad.faceblur.ui.EditorTheme
import com.elad.faceblur.template.BuiltInTemplates
import com.elad.faceblur.ui.Tags
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Drives the blur editor on a sample clip: screenshots of its states, a deleted face re-added
 * by hand and followed by the manual tracker, a few edits, and an export of the result.
 */
@RunWith(AndroidJUnit4::class)
class EditorScreenTest {
    /** The model packs, from the test assets (ci/fetch-models.sh), installed as the app installs a download. */
    @org.junit.Before
    fun seedModels() = com.elad.faceblur.models.ModelSeed.install()


    /** The tests that don't turn the tool sheet on still run the phone layout before it (the app itself always has the sheet). */
    @org.junit.Before
    fun sheetOff() { com.elad.faceblur.ui.SheetFlag.on = false }

    @org.junit.After
    fun sheetBack() { com.elad.faceblur.ui.SheetFlag.on = true }

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun editAndExport() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        // The new phone editor: the pinned stage and the tool sheet.
        com.elad.faceblur.ui.SheetFlag.on = true
        // Not cleared: the other test in this class writes here too (test order isn't fixed).
        val outDir = File(ctx.getExternalFilesDir(null), "editor").apply { mkdirs() }
        val log = StringBuilder()
        fun note(s: String) {
            log.appendLine(s)
            File(outDir, "log.txt").writeText(log.toString())
        }
        val names = inst.context.assets.list("samples")?.toList() ?: emptyList()
        val name = listOf("classroom.mp4", "walk.mp4").firstOrNull { it in names } ?: run {
            fail("no sample clip")
            return
        }
        val src = File(ctx.cacheDir, "editor_$name")
        inst.context.assets.open("samples/$name").use { i -> src.outputStream().use { i.copyTo(it) } }
        val info = VideoInfo.probe(ctx, Uri.fromFile(src))
        val settings = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, settings) {} }
        note("$name: frames=${analysis.frameCount} tracks=${analysis.tracks.size} store=${analysis.frames?.size}")
        val session = EditSession(info, settings, analysis, 0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val ctrl = EditorController(session, scope)

        var dir by mutableStateOf(LayoutDirection.Rtl)
        var export by mutableStateOf(ExportOptions())
        var tablet by mutableStateOf(false)
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(LocalLayoutDirection provides dir) {
                    Tablet(tablet) {
                        EditorScreen(ctrl, onClose = {}, onExport = {}, export = export, onExportChange = { export = it })
                    }
                }
            }
        }
        rule.waitForIdle()
        Thread.sleep(3500)
        shot(outDir, "1_overview.png")

        // The same editor on a landscape tablet: the timeline under the video, a panel beside them.
        rule.runOnIdle { tablet = true }
        Thread.sleep(2500)
        tabletShot(outDir, "1t_tablet.png")
        rule.runOnIdle { ctrl.watermarkPanel = true }
        Thread.sleep(1200)
        tabletShot(outDir, "1u_tablet_panel.png")
        rule.runOnIdle {
            ctrl.watermarkPanel = false
            tablet = false
        }
        Thread.sleep(2000)

        // Playback: the playhead must advance on its own.
        // (While playing the UI is never idle: talk to it on the main thread directly.)
        val f0 = rule.runOnIdle { ctrl.frame }
        inst.runOnMainSync { ctrl.playToggler() }
        Thread.sleep(2000)
        var f1 = 0
        var wasPlaying = false
        inst.runOnMainSync {
            f1 = ctrl.frame
            wasPlaying = ctrl.playing
            ctrl.pauser()
        }
        Thread.sleep(500)
        shot(outDir, "1b_after_play.png")
        note("playback: frame $f0 -> $f1, playing=$wasPlaying, preview=${rule.runOnIdle { ctrl.previewAvailable }}")
        if (f1 <= f0) fail("playback did not advance")

        val first = rule.runOnIdle { ctrl.model.tracks.maxByOrNull { it.end - it.start } }
        if (first == null) {
            note("no automatic tracks")
            fail("no tracks in $name")
            return
        }
        val origStart = first.start
        val origEnd = first.end
        val mid = (origStart + origEnd) / 2
        val orig = (origStart..origEnd).associateWith { rule.runOnIdle { ctrl.model.boxAt(first, it)!! } }
        rule.runOnIdle {
            ctrl.focus(first.id)
            ctrl.seek(mid)
        }
        Thread.sleep(2000)
        shot(outDir, "2_selected.png")
        // Selected: its bar floats over the timeline; the groups stay.
        rule.onNodeWithTag(Tags.DESELECT).assertExists()
        rule.onNodeWithTag(Tags.group("FACES")).assertExists()
        sheetBoxes(::note)

        // Trim the clip's end by dragging its edge, then undo.
        rule.runOnIdle {
            ctrl.beginTrim()
            ctrl.trimTo(first.id, start = false, f = mid + 5)
        }
        Thread.sleep(800)
        shot(outDir, "2b_trimming.png")
        rule.runOnIdle { ctrl.endTrim() }
        val trimmedEnd = rule.runOnIdle { ctrl.model.track(first.id)!!.end }
        rule.runOnIdle { ctrl.undo() }
        note("trim: end $origEnd -> $trimmedEnd, after undo ${rule.runOnIdle { ctrl.model.track(first.id)!!.end }}")
        // Redo puts the trim back, undo takes it away again.
        rule.runOnIdle { ctrl.redo() }
        val redone = rule.runOnIdle { ctrl.model.track(first.id)!!.end }
        rule.runOnIdle { ctrl.undo() }
        note("redo: end $redone")
        if (redone != trimmedEnd) fail("redo gave end $redone, not $trimmedEnd")
        if (trimmedEnd != mid + 5) fail("trim failed")

        // Delete the face's blur, then put it back by hand and let the tracker follow it.
        val target = orig[mid]!!
        rule.runOnIdle {
            ctrl.deleteSelected()
            ctrl.addMode = true
        }
        Thread.sleep(800)
        shot(outDir, "3_add_mode.png")
        rule.runOnIdle { ctrl.tap(target.cx, target.cy - 0.06f * target.h) }
        val t0 = System.currentTimeMillis()
        while (rule.runOnIdle { ctrl.trackingProgress } != null) {
            if (System.currentTimeMillis() - t0 > 180_000) fail("tracking timed out")
            Thread.sleep(200)
        }
        note("tracking took ${System.currentTimeMillis() - t0}ms; notice=${rule.runOnIdle { ctrl.notice }}")
        val manual = rule.runOnIdle { ctrl.model.tracks.firstOrNull { it.manual } }
        if (manual == null) {
            fail("manual blur missing")
            return
        }
        var followed = 0
        for ((i, b) in orig) {
            val m = rule.runOnIdle { ctrl.model.boxAt(manual, i) } ?: continue
            if (abs(m.cx - b.cx) < b.w * 0.5f && abs(m.cy - b.cy) < b.h * 0.5f) followed++
        }
        val frac = followed.toFloat() / orig.size
        note("auto track $origStart..$origEnd; manual ${manual.start}..${manual.end}; follows ${"%.2f".format(frac)} of the face's frames")
        Thread.sleep(1500)
        shot(outDir, "4_manual_tracked.png")

        // A few more edits: split, resize, undo, trim.
        rule.runOnIdle {
            ctrl.select(manual.id)
            ctrl.splitSelected()
            ctrl.setSelectedScale(1.6f)
            ctrl.endSlider()
            ctrl.undo()
            ctrl.undo()
            ctrl.endHere()
        }
        note("after edits: ${rule.runOnIdle { ctrl.model.tracks.joinToString { "${it.id}:${it.start}-${it.end}x${"%.1f".format(it.scale)}" } }}")
        Thread.sleep(1000)
        shot(outDir, "5_after_edits.png")
        rule.runOnIdle { ctrl.togglePreview() }
        Thread.sleep(1200)
        shot(outDir, "6_outlines.png")
        // The platform's safe zone over a vertical frame (preview only).
        rule.runOnIdle {
            ctrl.safeZoneOn = true
            ctrl.safeMenu = true
            export = ExportOptions(aspect = com.elad.faceblur.edit.ExportAspect.VERTICAL)
        }
        Thread.sleep(1500)
        shot(outDir, "6b_safe_zone.png")
        rule.runOnIdle { ctrl.safeZoneOn = false; export = ExportOptions() }
        Thread.sleep(600)

        // Export sheet, then the whole editor in English.
        rule.onNodeWithTag(Tags.EXPORT).performClick()
        rule.waitForIdle()
        val opened = runCatching { rule.waitUntil(5000) { rule.onAllNodes(isRoot()).fetchSemanticsNodes().size > 1 } }.isSuccess
        note("export sheet opened: $opened")
        Thread.sleep(1000)
        // The sheet is its own window: screenshot the whole display.
        screen(outDir, "7_export_sheet.png")
        // Back key to the sheet's window (Espresso's pressBack waits for the wrong window's focus).
        // Again if something else took it (the CI emulator sometimes shows a system "not
        // responding" dialog).
        for (attempt in 0 until 4) {
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            rule.waitForIdle()
            Thread.sleep(500)
            if (rule.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1) break
        }
        rule.runOnIdle {
            I18n.lang = Lang.EN
            dir = LayoutDirection.Ltr
            ctrl.togglePreview()
            ctrl.focus(manual.id)
        }
        Thread.sleep(1500)
        shot(outDir, "8_english.png")
        rule.runOnIdle {
            I18n.lang = Lang.HE
            dir = LayoutDirection.Rtl
            ctrl.deselect()
            // A text watermark in the middle, in a box: the panel, and the video showing it.
            export = export.copy(watermark = Watermark(text = "@onit", position = WatermarkPosition.CENTER, look = WatermarkLook.BOX, color = 0xFFFFD60A.toInt(), size = 1.6f, font = com.elad.faceblur.subs.SubFont.ALLO, weight = 900, round = 100))
            ctrl.watermarkPanel = true
        }
        Thread.sleep(1200)
        shot(outDir, "8b_watermark_panel.png")
        rule.runOnIdle {
            ctrl.watermarkPanel = false
            export = export.copy(watermark = Watermark())
        }

        val saved = runBlocking(Dispatchers.Main) {
            FaceBlurProcessor(ctx).render(info, settings, analysis, ctrl.model, 0) {}
        }
        ctx.contentResolver.openInputStream(saved.uri)!!.use { i -> File(outDir, "edited.mp4").outputStream().use { i.copyTo(it) } }
        note("exported: blurs=${saved.faces} frames=${saved.frames} render=${saved.renderMs}ms")
        scope.cancel()
        session.close()
        if (frac < 0.5f) fail("manual tracker followed only $frac of the face")
    }


    /** Waits until the playing video is past [start], at most 10 s (a slow emulator starts late); the caller checks that it moved. */
    private fun waitForPlayback(start: Int, frame: () -> Int) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val until = SystemClock.elapsedRealtime() + 10_000
        var now = start
        while (now <= start && SystemClock.elapsedRealtime() < until) {
            Thread.sleep(100)
            inst.runOnMainSync { now = frame() }
        }
    }

    /**
     * Owner's test of 2.1.0-beta.46: passing over a cut offered "bring it back" and the video changed size. Now nothing shows while scrubbing (the video's
     * rect never changes), the cut's bar opens only from [EditorController.showCutBar] (what a tap on the cut does), brings it back, undoably; and the
     * full-screen preview opens over the editor at the same time, with its controls, and closes again.
     */
    @Test
    fun cutBarOnlyFromATapAndFullScreenPreview() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        com.elad.faceblur.ui.SheetFlag.on = true
        val info = probeSample()
        val settings = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, settings) {} }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val ctrl = EditorController(EditSession(info, settings, analysis, 0), scope)
        rule.setContent {
            EditorTheme { EditorScreen(ctrl, onClose = {}, onExport = {}) }
        }
        rule.waitForIdle()
        Thread.sleep(3000)
        val n = ctrl.frameCount
        rule.runOnIdle { ctrl.seek(n / 4); ctrl.startCutHere(); ctrl.seek(n / 2); ctrl.endCutHere() }
        rule.waitForIdle()
        if (ctrl.model.removed.isEmpty()) fail("the cut was not made")
        val before = rule.onNodeWithTag(Tags.VIDEO_FRAME).getBoundsInRoot()
        // Scrubbing into, through and out of the cut: no prompt, and the video's rect does not change.
        for (f in listOf(n / 4, n * 3 / 8, n / 2 - 1, n * 3 / 4)) {
            rule.runOnIdle { ctrl.seek(f) }
            rule.waitForIdle()
            Thread.sleep(300)
            if (ctrl.cutBarMs != null) fail("the cut's bar opened without a tap (frame $f)")
            rule.onNodeWithText("הקטע הזה נחתך מהסרטון").assertDoesNotExist()
            val now = rule.onNodeWithTag(Tags.VIDEO_FRAME).getBoundsInRoot()
            if (now != before) fail("the video's rect changed while scrubbing ($before -> $now)")
        }
        // A real tap on the timeline with the playhead in the cut (the strip, at the centre: the playhead) opens the cut's bar.
        rule.runOnIdle { ctrl.seek(n * 3 / 8) }
        rule.waitForIdle()
        rule.onNodeWithTag("sheet.timeline").performTouchInput { click(Offset(width / 2f, 30.dp.toPx())) }
        rule.waitForIdle()
        if (!ctrl.cutBarOpen) fail("a tap on the cut in the timeline did not open its bar")
        // Selecting a blur on the video replaces the cut's bar with the blur's own.
        val blurId = ctrl.model.tracks.firstOrNull()?.id
        if (blurId != null) {
            rule.runOnIdle { ctrl.select(blurId) }
            rule.waitForIdle()
            if (ctrl.cutBarOpen) fail("the cut's bar stayed after a blur was selected")
            rule.onNodeWithTag(Tags.DESELECT).assertIsDisplayed()
            rule.runOnIdle { ctrl.deselect() }
        }
        // A cut that goes (an undo, a redo) takes its bar with it.
        val start0 = ctrl.model.removed.firstKey()
        rule.runOnIdle { ctrl.showCutBar(start0); ctrl.clearCuts() }
        rule.waitForIdle()
        if (ctrl.cutBarMs != null) fail("the cut's bar stayed after its cut was gone")
        rule.runOnIdle { ctrl.undo() }
        rule.waitForIdle()
        // A tap on the cut: its bar (the check mark closes it), bring it back, undo.
        val start = ctrl.model.removed.firstKey()
        rule.runOnIdle { ctrl.showCutBar(start) }
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.DESELECT).assertIsDisplayed()
        rule.onNodeWithTag(Tags.DESELECT).performClick()
        rule.waitForIdle()
        if (ctrl.cutBarMs != null) fail("the check mark did not close the cut's bar")
        rule.runOnIdle { ctrl.showCutBar(start) }
        rule.runOnIdle { ctrl.restoreCutBar() }
        rule.waitForIdle()
        if (ctrl.model.removed.isNotEmpty()) fail("the cut was not brought back")
        rule.runOnIdle { ctrl.undo() }
        rule.waitForIdle()
        if (ctrl.model.removed.isEmpty()) fail("undo did not bring the cut back")
        // The full-screen preview: the same player plays on across it, and the blur is on in it whatever the eye says.
        rule.runOnIdle { ctrl.seek(0) }
        rule.waitForIdle()
        val player0 = ctrl.preview
        val epoch0 = ctrl.playerEpoch
        rule.runOnIdle { if (ctrl.previewOn) ctrl.togglePreview() }
        rule.runOnIdle { if (ctrl.preview?.enabled != false) fail("eye off must disable the live blur outside full screen") }
        val frame = rule.runOnIdle { ctrl.frame }
        rule.onNodeWithTag(Tags.FULL_OPEN).performClick()
        rule.waitForIdle()
        Thread.sleep(800)
        rule.onNodeWithTag(Tags.FULL_SCREEN).assertIsDisplayed()
        rule.onNodeWithTag(Tags.FULL_EXIT).assertIsDisplayed()
        rule.onNodeWithTag(Tags.FULL_PLAY).assertIsDisplayed()
        rule.onNodeWithTag(Tags.FULL_SEEK).assertIsDisplayed()
        rule.onNodeWithTag(Tags.FULL_OPEN).assertDoesNotExist()
        if (ctrl.preview?.enabled != true) fail("the blur is off in the full-screen preview (the eye is off)")
        // Playing inside the preview moves the editor's own clock (the same player). (While playing the UI is never idle: talk to it directly.)
        inst.runOnMainSync { ctrl.playToggler() }
        waitForPlayback(frame) { ctrl.frame }
        var fB = 0
        inst.runOnMainSync { fB = ctrl.frame; ctrl.playToggler() }
        if (fB <= frame) fail("the video did not play in the preview ($frame -> $fB)")
        Thread.sleep(300)
        var fBefore = 0
        inst.runOnMainSync { fBefore = ctrl.frame }
        rule.onNodeWithTag(Tags.FULL_EXIT).performClick()
        rule.waitForIdle()
        Thread.sleep(500)
        if (ctrl.fullPreview) fail("the exit button did not close the preview")
        if (ctrl.frame != fBefore) fail("the editor is not at the time the preview left off (${ctrl.frame} vs $fBefore)")
        if (ctrl.preview?.enabled != false) fail("the eye's own setting (off) did not come back on leaving the preview")
        if (ctrl.preview !== player0 || ctrl.playerEpoch != epoch0) fail("the player was made again by the preview")
        var fC = 0
        inst.runOnMainSync { fC = ctrl.frame; ctrl.playToggler() }
        waitForPlayback(fC) { ctrl.frame }
        var fD = 0
        inst.runOnMainSync { fD = ctrl.frame; ctrl.pauser() }
        if (fD <= fC) fail("the video did not play on after the preview closed ($fC -> $fD)")
        rule.onNodeWithTag(Tags.FULL_SCREEN).assertDoesNotExist()
        rule.onNodeWithTag(Tags.VIDEO_FRAME).assertIsDisplayed()
        // Opening with the playhead inside a cut: the preview shows the first kept time after it, and the editor gets its own time back on leaving.
        val inCut = n * 3 / 8
        rule.runOnIdle { ctrl.seek(inCut) }
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.FULL_OPEN).performClick()
        rule.waitForIdle()
        Thread.sleep(500)
        if (ctrl.model.cutAt(ctrl.msAtRelUs(ctrl.timeOf(ctrl.frame))) != null) fail("the preview opened on a time that is cut (frame ${ctrl.frame})")
        rule.onNodeWithTag(Tags.FULL_EXIT).performClick()
        rule.waitForIdle()
        Thread.sleep(300)
        if (ctrl.frame != inCut) fail("the editor's time was not given back after the preview snapped out of the cut (${ctrl.frame} vs $inCut)")
        // Where the live blur's effect failed on this device (the plain video), the preview shows solid shapes and says so.
        rule.runOnIdle { ctrl.seek(0); ctrl.effectsLevel = 2 }
        rule.waitForIdle()
        Thread.sleep(1500)
        if (ctrl.liveBlur) fail("the live blur counts as running after its effect failed")
        rule.onNodeWithTag(Tags.FULL_OPEN).performClick()
        rule.waitForIdle()
        Thread.sleep(500)
        if (ctrl.model.tracks.isEmpty()) fail("the sample has no faces, so the fallback's note cannot be checked")
        rule.onNodeWithTag(Tags.FULL_UNSUPPORTED).assertIsDisplayed()
        // The note does not sit over the exit button.
        val note = rule.onNodeWithTag(Tags.FULL_UNSUPPORTED).getBoundsInRoot()
        val exit = rule.onNodeWithTag(Tags.FULL_EXIT).getBoundsInRoot()
        if (note.left < exit.right && note.right > exit.left && note.top < exit.bottom && note.bottom > exit.top) fail("the unsupported note overlaps the exit button ($note vs $exit)")
        rule.onNodeWithTag(Tags.FULL_EXIT).performClick()
        rule.waitForIdle()
        scope.cancel()
    }

    /**
     * A tap on nothing clears the selection, wherever nothing is: the video, the black around it, the timeline and its room. A drag, a
     * long press, scrubbing and a mode that waits for a tap leave it.
     */
    @Test
    fun aTapOnNothingClearsTheSelection() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        com.elad.faceblur.ui.SheetFlag.on = true
        val info = probeSample()
        val settings = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, settings) {} }
        val session = EditSession(info, settings, analysis, 0)
        val cue = session.model.addCueInGap(0L, 1_500L)
        val sfx = session.model.addSfx("boom", 0L, 500L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val ctrl = EditorController(session, scope)
        rule.setContent { EditorTheme { EditorScreen(ctrl, onClose = {}, onExport = {}) } }
        rule.waitForIdle()
        Thread.sleep(3000)
        val track = ctrl.model.tracks.firstOrNull() ?: run { fail("no face on the sample"); return }
        val blur = track.id
        val at = track.start
        fun selected() = rule.runOnIdle { listOfNotNull(ctrl.selectedId, ctrl.selectedCueId, ctrl.selectedSfxId, ctrl.cutBarMs) }
        fun choose(what: () -> Unit) {
            rule.runOnIdle { ctrl.deselect(); what() }
            rule.waitForIdle()
            if (selected().isEmpty()) fail("nothing was selected")
        }
        fun cleared(where: String) {
            rule.waitForIdle()
            if (selected().isNotEmpty()) fail("a tap $where left ${selected()} selected")
        }
        fun kept(where: String) {
            rule.waitForIdle()
            if (rule.runOnIdle { ctrl.selectedId } != blur) fail("$where cleared the selected blur")
        }
        /** Taps at [x], [y] of the node's size (0..1). */
        fun tap(tag: String, x: Float, y: Float) = rule.onNodeWithTag(tag).performTouchInput { click(Offset(x * width, y * height)) }
        /** Taps the middle of the widest black around the video, inside the player's box. */
        fun tapBlack() {
            val s = rule.onNodeWithTag(Tags.VIDEO_STAGE).fetchSemanticsNode().boundsInRoot
            val v = rule.onNodeWithTag(Tags.VIDEO_FRAME).fetchSemanticsNode().boundsInRoot
            val side = v.left - s.left
            val top = v.top - s.top
            if (maxOf(side, top) < 8f) fail("no black around the video: $v in $s")
            val p = if (side >= top) Offset(side / 2, s.height / 2) else Offset(s.width / 2, top / 2)
            rule.onNodeWithTag(Tags.VIDEO_STAGE).performTouchInput { click(p) }
        }
        rule.runOnIdle { ctrl.seek(at) }
        rule.waitForIdle()
        val shape = rule.runOnIdle { ctrl.model.shapesAt(at, ctrl.padding).first { it.id == blur } }
        val face = Offset(shape.cx.coerceIn(0.02f, 0.98f), shape.cy.coerceIn(0.02f, 0.98f))
        val empty = rule.runOnIdle {
            listOf(Offset(0.04f, 0.04f), Offset(0.96f, 0.04f), Offset(0.04f, 0.5f), Offset(0.96f, 0.5f), Offset(0.04f, 0.7f), Offset(0.96f, 0.7f))
                .firstOrNull { ctrl.hitTest(it.x, it.y) == null }
        } ?: run { fail("no empty place on the video"); return }

        // The video: an empty place, and the selected blur itself.
        choose { ctrl.select(blur) }
        tap(Tags.VIDEO_FRAME, empty.x, empty.y)
        cleared("on an empty part of the video")
        tap(Tags.VIDEO_FRAME, face.x, face.y)
        rule.waitForIdle()
        if (rule.runOnIdle { ctrl.selectedId } == null) fail("a tap on a blur did not select it")
        val hit = rule.runOnIdle { ctrl.selectedId!! }
        tap(Tags.VIDEO_FRAME, face.x, face.y)
        cleared("on the selected blur (#$hit)")

        // The black around it, inside the player's box; a mode that waits for a tap keeps its meaning.
        choose { ctrl.select(blur) }
        tapBlack()
        cleared("on the black beside the video")
        choose { ctrl.select(blur); ctrl.addMode = true }
        tapBlack()
        kept("a tap on the black while adding a blur")
        rule.runOnIdle { if (!ctrl.addMode) fail("the tap ended the adding of a blur"); ctrl.addMode = false }

        // Not taps: a long press and a drag.
        choose { ctrl.select(blur) }
        rule.onNodeWithTag(Tags.VIDEO_FRAME).performTouchInput { longClick(Offset(empty.x * width, empty.y * height)) }
        kept("a long press on the video")
        rule.onNodeWithTag(Tags.VIDEO_FRAME).performTouchInput { swipe(Offset(face.x * width, face.y * height), Offset(face.x * width + 60f, face.y * height + 60f), 300) }
        kept("dragging the blur")

        // The timeline: the ruler, the filmstrip and the lanes, left of the clips (at the start) and right of them (at the end).
        for ((frame, x) in listOf(0 to 0.03f, ctrl.frameCount - 1 to 0.97f)) {
            rule.runOnIdle { ctrl.seek(frame) }
            for (y in listOf(0.04f, 0.2f, 0.5f, 0.75f, 0.97f)) {
                choose { ctrl.select(blur) }
                tap("sheet.timeline", x, y)
                cleared("on the timeline at $x, $y")
            }
        }
        // A blur's own clip: a tap selects it, a second one on it clears it. (The playhead is at its start: the clip is just right of it.)
        rule.runOnIdle { ctrl.deselect(); ctrl.seek(at) }
        rule.waitForIdle()
        fun tapRow(up: Int) = rule.onNodeWithTag("sheet.timeline").performTouchInput { click(Offset(width / 2f + 6.dp.toPx(), height - (20 + 32 * up).dp.toPx())) }
        val row = (0..3).firstOrNull { up ->
            tapRow(up)
            rule.waitForIdle()
            rule.runOnIdle { ctrl.selectedId } != null
        } ?: run { fail("no clip under any tap on the timeline"); return }
        rule.runOnIdle { ctrl.seek(at) }
        rule.waitForIdle()
        tapRow(row)
        cleared("on the selected blur's clip")

        rule.runOnIdle { ctrl.seek(0) }
        // The ruler over the clips is empty too.
        choose { ctrl.select(blur) }
        tap("sheet.timeline", 0.6f, 0.04f)
        cleared("on the ruler")
        // Every kind of selection goes the same way.
        choose { ctrl.selectCue(cue) }
        tap("sheet.timeline", 0.03f, 0.5f)
        cleared("on the timeline with a subtitle selected")
        choose { ctrl.selectCue(cue) }
        tapBlack()
        cleared("on the black with a subtitle selected")
        choose { ctrl.selectSfx(sfx) }
        tap(Tags.VIDEO_FRAME, empty.x, empty.y)
        cleared("on the video with a sound selected")
        rule.runOnIdle { ctrl.seek(ctrl.frameCount / 4); ctrl.startCutHere(); ctrl.seek(ctrl.frameCount / 2); ctrl.endCutHere() }
        val cut = rule.runOnIdle { ctrl.model.removed.firstKey() }
        choose { ctrl.showCutBar(cut) }
        tapBlack()
        cleared("on the black with a cut's bar open")
        rule.runOnIdle { ctrl.clearCuts(); ctrl.seek(0) }

        // The row of the time and the play button, on the time.
        choose { ctrl.select(blur) }
        rule.onNodeWithTag(Tags.TRANSPORT).performTouchInput { click(Offset(20.dp.toPx(), height / 2f)) }
        cleared("beside the play button")

        // Scrubbing moves through the video and keeps the selection.
        choose { ctrl.select(blur) }
        val from = rule.runOnIdle { ctrl.frame }
        rule.onNodeWithTag("sheet.timeline").performTouchInput { swipe(Offset(width * 0.8f, height * 0.2f), Offset(width * 0.3f, height * 0.2f), 600) }
        kept("scrubbing the timeline")
        if (rule.runOnIdle { ctrl.frame } == from) fail("the timeline did not scrub")

        // With the properties open, the tap closes them as the X does.
        rule.runOnIdle { ctrl.seek(at) }
        choose { ctrl.select(blur) }
        rule.onNodeWithText(com.elad.faceblur.i18n.t("מאפיינים")).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.PROPS_SIZE).assertExists()
        tapBlack()
        cleared("on the black with the properties open")
        rule.onNodeWithTag(Tags.PROPS_SIZE).assertDoesNotExist()
        scope.cancel()
    }

    /** Probes the first sample clip (a copy in the cache). */
    private fun probeSample(): VideoInfo {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val names = inst.context.assets.list("samples")?.toList() ?: emptyList()
        val name = listOf("classroom.mp4", "walk.mp4").firstOrNull { it in names } ?: error("no sample clip")
        val src = File(ctx.cacheDir, "pins_$name")
        inst.context.assets.open("samples/$name").use { i -> src.outputStream().use { i.copyTo(it) } }
        return VideoInfo.probe(ctx, Uri.fromFile(src))
    }

    /**
     * Privacy pins: in the export sheet on a 360x640 dp phone, with subtitles (and a translation) and a watermark set, the
     * no-blur warning and the Export button are in view without scrolling (the footer is pinned under the options' scroll).
     * The sheet's room is the screen less the status bar and the sheet's top margin (600 dp is generous to the code).
     */
    private fun exportFooterInView(lang: Lang) {
        val info = probeSample()
        I18n.lang = lang
        try {
            rule.setContent {
                EditorTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides if (lang == Lang.HE) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        Box(Modifier.size(360.dp, 600.dp).testTag("sheetRoom")) {
                            ExportSheetBody(
                                info, ExportOptions(watermark = Watermark(text = "@onit", position = WatermarkPosition.CENTER, size = 1.6f)), {},
                                onExport = {}, hasSubs = true, hasTranslation = true, action = "export", onEditWatermark = {},
                                onSaveTemplate = {}, audioOnly = false, onAudioOnly = {}, noBlur = true,
                            )
                        }
                    }
                }
            }
            rule.waitForIdle()
            val room = rule.onNodeWithTag("sheetRoom").getBoundsInRoot()
            for (tag in listOf(Tags.NO_BLUR_WARNING, Tags.EXPORT_GO)) {
                rule.onNodeWithTag(tag).assertIsDisplayed()
                val b = rule.onNodeWithTag(tag).getBoundsInRoot()
                if (b.bottom > room.bottom || b.top < room.top) fail("$lang: $tag is outside the sheet's room without scrolling: $b in $room")
            }
        } finally {
            I18n.lang = Lang.HE
        }
    }

    @Test
    fun exportFooterPinnedOnSmallPhone() = exportFooterInView(Lang.HE)

    @Test
    fun exportFooterPinnedOnSmallPhoneEnglish() = exportFooterInView(Lang.EN)

    /**
     * The export sheet's footer with subtitles that may show a bleeped word (as the web's): the warning and its box are in view with the
     * button, the button is off until the box is ticked. (At 360 dp wide, 600 dp tall.)
     */
    @Test
    fun exportFooterAsksBeforeExportingSubtitlesThatMayShowABleepedWord() {
        val info = probeSample()
        var went = 0
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(360.dp, 600.dp).testTag("sheetRoom")) {
                        ExportSheetBody(
                            info, ExportOptions(), {}, onExport = { went++ }, hasSubs = true, hasTranslation = false, action = "export",
                            onEditWatermark = null, onSaveTemplate = null, audioOnly = false, onAudioOnly = null, noBlur = false, maskWarn = 2,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val room = rule.onNodeWithTag("sheetRoom").getBoundsInRoot()
        for (tag in listOf(Tags.MASK_WARN_NOTE, Tags.EXPORT_GO)) {
            rule.onNodeWithTag(tag).assertIsDisplayed()
            val b = rule.onNodeWithTag(tag).getBoundsInRoot()
            if (b.bottom > room.bottom) fail("$tag is below the sheet's room without scrolling")
        }
        rule.onNodeWithTag(Tags.EXPORT_GO).assertIsNotEnabled()
        rule.onNodeWithTag(Tags.MASK_WARN_NOTE).performClick()
        rule.onNodeWithTag(Tags.EXPORT_GO).assertIsEnabled()
        rule.onNodeWithTag(Tags.EXPORT_GO).performClick()
        if (went != 1) fail("the export did not go after the box was ticked")
    }

    /**
     * The mask gate in the editor itself (not the sheet's body alone): a subtitle edited so that it may show a bleeped word puts an
     * alert in the strip under the video (full width, off the video), which opens on a tap to all its words, and the export sheet opened
     * from the editor has the box in its footer with Export off until it is ticked.
     */
    @Test
    fun editorExportSheetIsGatedBySubtitlesThatMayShowABleepedWord() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val info = probeSample()
        val normal = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, normal) {} }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val ctrl = EditorController(EditSession(info, normal, analysis, 0), scope)
        var went = 0
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(360.dp, 640.dp)) { EditorScreen(ctrl, onClose = {}, onExport = { went++ }) }
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            ctrl.importSubtitles(listOf(NewCue(0, 900, "a b SECRET", "", "he", listOf(TimedWord(0, 300), TimedWord(300, 600), TimedWord(600, 900)))))
            val id = ctrl.model.cues[0].id
            ctrl.toggleBleepWord(ctrl.model.wordOfToken(ctrl.model.cue(id)!!, 2)!!)
            ctrl.selectCue(id)
            ctrl.editSelectedCueTexts("x y z w", "")
        }
        rule.waitForIdle()
        if (rule.runOnIdle { ctrl.maskWarned.size } != 1) fail("the edited subtitle is not flagged")
        rule.onNodeWithTag(Tags.MASK_WARN_ALERT).assertIsDisplayed()
        // The alert is a strip of the full width, above the timeline; a tap opens its whole text, with the action under it.
        val banner = rule.onNodeWithTag(Tags.MASK_WARN_ALERT).getBoundsInRoot()
        val timeline = rule.onNodeWithTag(Tags.TIMELINE).getBoundsInRoot()
        if (banner.bottom > timeline.top) fail("the mask alert $banner is over the timeline $timeline")
        if ((banner.right - banner.left) < 300.dp) fail("the mask alert is not a full-width strip: $banner")
        rule.onNodeWithTag(Tags.MASK_WARN_ALERT).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.MASK_WARN_ALERT + ".text").assertIsDisplayed()
        rule.onNodeWithTag(Tags.MASK_WARN_ALERT + ".action").assertIsDisplayed()
        // Opened, it still sits above the timeline, which is still on the screen.
        val open = rule.onNodeWithTag(Tags.MASK_WARN_ALERT).getBoundsInRoot()
        val timelineNow = rule.onNodeWithTag(Tags.TIMELINE).getBoundsInRoot()
        if (open.bottom > timelineNow.top + 1.dp) fail("the opened mask alert $open runs over the timeline $timelineNow")
        if (timelineNow.bottom > 640.dp + 1.dp) fail("the timeline $timelineNow is pushed off the screen by the opened alert")
        rule.onNodeWithTag(Tags.EXPORT).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.MASK_WARN_NOTE).assertIsDisplayed()
        rule.onNodeWithTag(Tags.EXPORT_GO).assertIsNotEnabled()
        rule.onNodeWithTag(Tags.MASK_WARN_NOTE).performClick()
        rule.onNodeWithTag(Tags.EXPORT_GO).assertIsEnabled()
        rule.onNodeWithTag(Tags.EXPORT_GO).performClick()
        rule.waitForIdle()
        if (went != 1) fail("the export did not go after the box was ticked")
        // Fixing the subtitle takes the gate away: the sheet has no box.
        rule.runOnIdle { ctrl.editSelectedCueTexts("x secret z w", "") }
        rule.waitForIdle()
        if (rule.runOnIdle { ctrl.maskWarned.size } != 0) fail("the fixed subtitle is still flagged")
        rule.onNodeWithTag(Tags.EXPORT).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.EXPORT_GO).assertIsEnabled()
        rule.onAllNodesWithTag(Tags.MASK_WARN_NOTE).assertCountEquals(0)
        scope.cancel()
    }

    /**
     * Privacy pins: the fast detection notice is a card of the alert strip, under the video and above the timeline (its bounds and the
     * timeline's don't overlap), full width, and not over the safe zone's platform chooser (with the zone on it, the strip is under the
     * video that holds the chooser). At 360x640 dp.
     */
    @Test
    fun detectionNoticeOffTimeline() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val info = probeSample()
        val normal = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, normal) {} }
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false, fast = true), analysis, 0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val ctrl = EditorController(session, scope)
        var export by mutableStateOf(ExportOptions())
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(360.dp, 640.dp)) { EditorScreen(ctrl, onClose = {}, onExport = {}, export = export, onExportChange = { export = it }) }
                }
            }
        }
        rule.waitForIdle()
        Thread.sleep(1500)
        val notice = rule.onNodeWithTag(Tags.FAST_NOTICE).getBoundsInRoot()
        val timeline = rule.onNodeWithTag(Tags.TIMELINE).getBoundsInRoot()
        if (notice.bottom > timeline.top) fail("the fast notice $notice overlaps the timeline $timeline")
        if ((notice.right - notice.left) < 300.dp) fail("the fast notice is not a full-width strip: $notice")

        // The safe zone's chooser (a vertical frame, the zone on): the notice is under the video, not over the chooser.
        rule.runOnIdle { export = ExportOptions(aspect = com.elad.faceblur.edit.ExportAspect.VERTICAL); ctrl.safeZoneOn = true; ctrl.safeMenu = true }
        rule.waitForIdle()
        Thread.sleep(800)
        val chooser = rule.onNodeWithTag(Tags.SAFE_ZONE + ".chooser").getBoundsInRoot()
        val under = rule.onNodeWithTag(Tags.FAST_NOTICE).getBoundsInRoot()
        if (under.top < chooser.bottom) fail("the fast notice $under covers the safe zone's chooser $chooser")
        scope.cancel()
        session.close()
    }

    /**
     * A small phone (360x560 dp) at twice the font size, with the mask alert and a detection notice both open: every headline stays on the
     * screen (an opened text is held to a tenth of the room and scrolls), so the timeline stays on the screen under the strip.
     */
    @Test
    fun everyAlertHeadlineAndTheTimelineStayOnASmallPhoneWithLargeFonts() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val info = probeSample()
        val normal = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, normal) {} }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val ctrl = EditorController(EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false, fast = true), analysis, 0), scope)
        val d = ctx.resources.displayMetrics.density
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, 2f),
                ) {
                    Box(Modifier.size(360.dp, 560.dp)) { EditorScreen(ctrl, onClose = {}, onExport = {}) }
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            ctrl.importSubtitles(listOf(NewCue(0, 900, "a b SECRET", "", "he", listOf(TimedWord(0, 300), TimedWord(300, 600), TimedWord(600, 900)))))
            val id = ctrl.model.cues[0].id
            ctrl.toggleBleepWord(ctrl.model.wordOfToken(ctrl.model.cue(id)!!, 2)!!)
            ctrl.selectCue(id)
            ctrl.editSelectedCueTexts("x y z w", "")
        }
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.MASK_WARN_ALERT).performClick()
        rule.onNodeWithTag(Tags.FAST_NOTICE).performClick()
        rule.waitForIdle()
        val strip = rule.onNodeWithTag(Tags.DETECTION_NOTICES).getBoundsInRoot()
        val timeline = rule.onNodeWithTag(Tags.TIMELINE).getBoundsInRoot()
        // Every headline is on the screen, the mask alert first, whatever is open.
        val warn = rule.onNodeWithTag(Tags.MASK_WARN_ALERT).assertIsDisplayed().getBoundsInRoot()
        val fast = rule.onNodeWithTag(Tags.FAST_NOTICE).assertIsDisplayed().getBoundsInRoot()
        if (warn.top >= fast.top) fail("the mask alert $warn is not above the notice $fast")
        if (fast.bottom > 560.dp || warn.top < 0.dp) fail("a headline is off the screen: $warn $fast")
        if (strip.bottom > timeline.top + 1.dp) fail("the strip $strip runs over the timeline $timeline")
        if (timeline.bottom > 560.dp + 1.dp || timeline.bottom - timeline.top < 40.dp) fail("the timeline $timeline is off the screen or squeezed out")
        scope.cancel()
    }

    /**
     * A phone held sideways (640x330 dp) at twice the font size, with the mask alert and a detection notice both open: every headline stays on the
     * screen (an opened text is held to about two lines in a room this short and scrolls), so the transport and the timeline stay on the screen.
     */
    @Test
    fun everyAlertHeadlineAndTheTimelineStayOnALandscapePhoneWithLargeFonts() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val info = probeSample()
        val normal = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, normal) {} }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val ctrl = EditorController(EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false, fast = true), analysis, 0), scope)
        val d = ctx.resources.displayMetrics.density
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, 2f),
                ) {
                    Box(Modifier.size(640.dp, 330.dp)) { EditorScreen(ctrl, onClose = {}, onExport = {}) }
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            ctrl.importSubtitles(listOf(NewCue(0, 900, "a b SECRET", "", "he", listOf(TimedWord(0, 300), TimedWord(300, 600), TimedWord(600, 900)))))
            val id = ctrl.model.cues[0].id
            ctrl.toggleBleepWord(ctrl.model.wordOfToken(ctrl.model.cue(id)!!, 2)!!)
            ctrl.selectCue(id)
            ctrl.editSelectedCueTexts("x y z w", "")
        }
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.MASK_WARN_ALERT).performClick()
        rule.onNodeWithTag(Tags.FAST_NOTICE).performClick()
        rule.waitForIdle()
        val strip = rule.onNodeWithTag(Tags.DETECTION_NOTICES).getBoundsInRoot()
        val timeline = rule.onNodeWithTag(Tags.TIMELINE).getBoundsInRoot()
        // Every headline is on the screen, the mask alert first, whatever is open.
        val warn = rule.onNodeWithTag(Tags.MASK_WARN_ALERT).assertIsDisplayed().getBoundsInRoot()
        val fast = rule.onNodeWithTag(Tags.FAST_NOTICE).assertIsDisplayed().getBoundsInRoot()
        if (warn.top >= fast.top) fail("the mask alert $warn is not above the notice $fast")
        if (fast.bottom > 330.dp || warn.top < 0.dp) fail("a headline is off the screen: $warn $fast")
        if (strip.bottom > timeline.top + 1.dp) fail("the strip $strip runs over the timeline $timeline (warn $warn, fast $fast)")
        if (timeline.bottom > 330.dp + 1.dp || timeline.bottom - timeline.top < 16.dp) fail("the timeline $timeline is off the screen or squeezed out")
        // The action is on the screen too, in the headline row (not inside the short scrolling text): it goes to the subtitle.
        rule.runOnIdle { ctrl.selectCue(null) }
        rule.onNodeWithTag(Tags.MASK_WARN_ALERT + ".action").assertIsDisplayed().performClick()
        rule.waitForIdle()
        if (ctrl.selectedCueId != ctrl.model.cues[0].id) fail("the action did not go to the subtitle: ${ctrl.selectedCueId}")
        scope.cancel()
    }

    /** Whether the text of the node tagged [tag] is all laid out: no ellipsis, nothing cut. */
    private fun assertTextNotCut(tag: String) {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val results = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
        node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        for (r in results) if (r.hasVisualOverflow || (0 until r.lineCount).any { r.isLineEllipsized(it) }) fail("$tag is cut short: ${r.layoutInput.text}")
    }

    /**
     * The privacy notices are never cut short, whatever the font: on a portrait frame (9:16, 360 dp wide) at a font scale of 1.5, the
     * alert strip's headline, its opened text and its action show all their words (no ellipsis), as a full-width strip.
     */
    @Test
    fun alertStripShowsItsWholeTextAtLargeFontOnAPortraitFrame() {
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        var went = 0
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, 1.5f),
                ) {
                    // (Scrollable: the strip under the 640 dp frame is laid out whole, whatever the window's height.)
                    androidx.compose.foundation.layout.Column(Modifier.width(360.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                        Box(Modifier.size(360.dp, 640.dp).testTag("portraitFrame"))
                        com.elad.faceblur.ui.AlertStrip(
                            listOf(
                                com.elad.faceblur.ui.StripAlert(
                                    "alert", "ייתכן שמילה מצופצפת תופיע בכתוביות", com.elad.faceblur.ui.maskWarnText(2, export = false), "עבור לכתובית", { went++ }, severe = true,
                                ),
                            ),
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val alert = rule.onNodeWithTag("alert").getBoundsInRoot()
        if ((alert.right - alert.left) < 300.dp) fail("the alert is not a full-width strip: $alert")
        rule.onNodeWithTag("alert").performScrollTo().performClick()
        rule.waitForIdle()
        assertTextNotCut("alert.text")
        rule.onNodeWithTag("alert.action").performScrollTo().assertIsDisplayed()
        val text = rule.onNodeWithTag("alert.text", useUnmergedTree = true).getBoundsInRoot()
        val action = rule.onNodeWithTag("alert.action").getBoundsInRoot()
        if (action.top < text.bottom) fail("the action $action is not under the text $text")
        rule.onNodeWithTag("alert.action").performScrollTo().performClick()
        if (went != 1) fail("the alert's action did not go")
    }

    /**
     * Privacy pins: with a footer that takes more than 60% of the sheet (a font twice the size, the mask gate's text, the no-blur
     * warning), nothing is pinned: the sheet scrolls as a whole, so the options and the button are all reachable.
     */
    @Test
    fun exportSheetScrollsAsAWholeWhenTheFooterIsTall() {
        val info = probeSample()
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        var went = 0
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, 2f),
                ) {
                    Box(Modifier.size(360.dp, 560.dp).testTag("sheetRoom")) {
                        ExportSheetBody(
                            info, ExportOptions(), {}, onExport = { went++ }, hasSubs = true, hasTranslation = true, action = "export",
                            onEditWatermark = null, onSaveTemplate = {}, audioOnly = false, onAudioOnly = null, noBlur = true, maskWarn = 3,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        // Everything can be reached by scrolling: the first option, and the footer's note and button.
        for (tag in listOf(Tags.MASK_WARN_NOTE, Tags.NO_BLUR_WARNING, Tags.EXPORT_GO)) rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(Tags.MASK_WARN_NOTE).performClick()
        rule.onNodeWithTag(Tags.EXPORT_GO).performScrollTo().performClick()
        if (went != 1) fail("the export did not go after the box was ticked")
    }

    /** Settings screen with the export card, then English in the light theme, then app settings. */
    /**
     * A tall video on a landscape tablet: the video at full height, the panel and the timeline
     * beside it; tools switch the panel (never two at once), subtitles included.
     */
    @Test
    fun tallVideoOnTablet() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val outDir = File(ctx.getExternalFilesDir(null), "editor").apply { mkdirs() }
        val name = "portrait_rot90.mp4"
        if (inst.context.assets.list("samples")?.contains(name) != true) return
        val src = File(ctx.cacheDir, "tall_$name")
        inst.context.assets.open("samples/$name").use { i -> src.outputStream().use { i.copyTo(it) } }
        val info = VideoInfo.probe(ctx, Uri.fromFile(src))
        val settings = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, settings) {} }
        val ctrl = EditorController(EditSession(info, settings, analysis, 0), CoroutineScope(SupervisorJob() + Dispatchers.Main))
        var tablet by mutableStateOf(true)
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Tablet(tablet) { EditorScreen(ctrl, onClose = {}, onExport = {}) }
                }
            }
        }
        rule.waitForIdle()
        Thread.sleep(3000)
        tabletShot(outDir, "1v_tablet_tall.png")
        rule.runOnIdle { ctrl.bgPanel = true }
        rule.runOnIdle { ctrl.subsSheet = true }
        Thread.sleep(1200)
        if (rule.runOnIdle { ctrl.bgPanel || !ctrl.subsSheet }) fail("panels: two open at once")
        tabletShot(outDir, "1w_tablet_tall_subs.png")
        // The panel closes (the video takes the room) and a tool opens it again.
        rule.onNodeWithContentDescription("סגור את הפאנל").performClick()
        Thread.sleep(1000)
        tabletShot(outDir, "1y_tablet_panel_closed.png")
        if (rule.runOnIdle { ctrl.panel != null }) fail("panel still open")
        rule.runOnIdle { ctrl.subsSheet = true }
        Thread.sleep(800)
        // On a phone the subtitles open in the timeline's place, like the other panels.
        rule.runOnIdle { tablet = false }
        Thread.sleep(1500)
        shot(outDir, "1x_phone_subs.png")
        rule.runOnIdle { ctrl.subsSheet = false }
    }

    /** The home, editor and settings screens (he / en, light / dark, phone / tablet): screenshots, weekly. */
    @Test
    @Weekly
    fun mainScreen() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val outDir = File(ctx.getExternalFilesDir(null), "editor").apply { mkdirs() }
        val name = inst.context.assets.list("samples")?.firstOrNull { it.startsWith("classroom60") }
            ?: inst.context.assets.list("samples")?.firstOrNull() ?: return
        val src = File(ctx.cacheDir, "main_$name")
        inst.context.assets.open("samples/$name").use { i -> src.outputStream().use { i.copyTo(it) } }
        val vm = inst.onMain { MainViewModel(ctx.applicationContext as android.app.Application).apply { prefs.updateLang(Lang.HE) } }
        var tablet by mutableStateOf(false)
        rule.setContent {
            val prefs = vm.prefs
            FaceBlurTheme(prefs.themeMode, prefs.palette) {
                val d = if (prefs.lang == Lang.HE) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides d) { Tablet(tablet) { MainScreen(vm) } }
            }
        }
        rule.waitForIdle()
        Thread.sleep(600)
        shot(outDir, "9a_home.png")
        rule.runOnIdle { tablet = true }
        Thread.sleep(1200)
        tabletShot(outDir, "9t_tablet_home.png")
        rule.runOnIdle { tablet = false }
        // The settings page, in English and light, from the home screen.
        rule.runOnIdle {
            vm.prefs.updateLang(Lang.EN)
            vm.prefs.updateThemeMode(ThemeMode.LIGHT)
        }
        Thread.sleep(800)
        shot(outDir, "10_home_en.png")
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        runCatching { rule.waitUntil(5000) { rule.onAllNodes(isRoot()).fetchSemanticsNodes().size > 1 } }
        Thread.sleep(1000)
        screen(outDir, "11_app_settings.png")
        // Leave the defaults for other runs.
        rule.runOnIdle {
            vm.prefs.updateLang(Lang.HE)
            vm.prefs.updateThemeMode(ThemeMode.DARK)
        }
        for (attempt in 0 until 4) {
            if (rule.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 &&
                rule.onAllNodes(androidx.compose.ui.test.hasTestTag(Tags.SETTINGS_PAGE)).fetchSemanticsNodes().isEmpty()
            ) break
            inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            rule.waitForIdle()
            Thread.sleep(500)
        }
        // A picked video opens the editor at once, with blur off; the folded detection choice; the template sheet.
        inst.runOnMainSync { vm.load(Uri.fromFile(src)) }
        val t0 = System.currentTimeMillis()
        while (inst.onMain { vm.state !is UiState.Editing } && System.currentTimeMillis() - t0 < 30_000) Thread.sleep(100)
        // A picked video starts playing, and Compose is never idle while it does: stopped before anything waits for it.
        inst.runOnMainSync { (vm.state as UiState.Editing).editor.let { it.autoPlay = false; it.pauser() } }
        rule.waitForIdle()
        Thread.sleep(600)
        shot(outDir, "9_editor_off_he.png")
        rule.runOnIdle { tablet = true }
        Thread.sleep(1500)
        tabletShot(outDir, "9u_tablet_editor_off.png")
        rule.onNodeWithTag(Tags.BLUR_SETTINGS).performScrollTo().performClick()
        rule.waitForIdle()
        Thread.sleep(700)
        tabletShot(outDir, "9b_tablet_detection_open.png")
        rule.runOnIdle { tablet = false }
        Thread.sleep(800)
        rule.onNodeWithTag(Tags.TOP_MORE).performClick()
        rule.onNodeWithTag(Tags.TOP_TEMPLATE).performClick()
        rule.waitForIdle()
        Thread.sleep(1200)
        screen(outDir, "9c_template_sheet.png")
        rule.onNodeWithTag(Tags.templateRow(BuiltInTemplates.BOLD.id)).performScrollTo().performClick()
        rule.waitForIdle()
        Thread.sleep(700)
        screen(outDir, "9d_template_chosen.png")
        inst.runOnMainSync { vm.closeEditor() }
    }

    /**
     * The phone sheet's boxes, in every group and at every snap (the Bigger button steps through them): the video keeps its minimum
     * (max(140 dp, 20% of the height)), the timeline ends where the sheet begins, the groups row is in the sheet, and nothing is wider than the screen.
     */
    private fun sheetBoxes(note: (String) -> Unit) {
        fun box(tag: String) = rule.onNodeWithTag(tag).getBoundsInRoot()
        fun check(g: com.elad.faceblur.ui.ToolGroup, at: String) {
            val root = box("sheet.root")
            val video = box("sheet.video")
            val tl = box("sheet.timeline")
            val sheet = box("sheet.sheet")
            val groups = box("sheet.groups")
            note("${g.name} $at: root=${root.height.value} video=${video.height.value} timeline=${tl.height.value} sheet=${sheet.height.value}")
            if (tl.bottom.value > sheet.top.value + 1f) fail("${g.name} $at: the timeline (${tl.bottom}) runs under the sheet (${sheet.top})")
            if (video.bottom.value > tl.top.value + 1f) fail("${g.name} $at: the video runs under the timeline")
            if (groups.top.value < sheet.top.value - 1f || groups.bottom.value > sheet.bottom.value + 1f) fail("${g.name} $at: the groups row is outside the sheet")
            if (sheet.width.value > root.width.value + 1f) fail("${g.name} $at: the sheet is wider than the screen")
            if (video.height.value < maxOf(140f, 0.2f * root.height.value) - 1f) fail("${g.name} $at: the video is only ${video.height.value} dp high")
        }
        for (g in com.elad.faceblur.ui.ToolGroup.entries) {
            // Peek first (the sheet is at peek or the last group's snap: step down), then the group opens at its snap, then Bigger through the snaps.
            repeat(3) { runCatching { rule.onNodeWithTag("sheet.smaller").performClick(); rule.waitForIdle() } }
            Thread.sleep(500)
            check(g, "peek")
            rule.onNodeWithTag(Tags.group(g.name)).performClick()
            rule.waitForIdle()
            repeat(3) {
                Thread.sleep(500)
                check(g, "snap$it")
                runCatching { rule.onNodeWithTag("sheet.bigger").performClick(); rule.waitForIdle() }
            }
            // The sheet reopens with the last group (not Faces): step down to peek and up again.
            repeat(3) { runCatching { rule.onNodeWithTag("sheet.smaller").performClick(); rule.waitForIdle() } }
            runCatching { rule.onNodeWithTag("sheet.bigger").performClick(); rule.waitForIdle() }
            Thread.sleep(300)
            rule.onNodeWithTag(Tags.group(g.name)).assertExists()
            val reopened = rule.onAllNodesWithTag(Tags.PANEL_DONE).fetchSemanticsNodes().isNotEmpty()
            note("${g.name}: reopened from peek, panel open=$reopened")
            // Done: back to the peek.
            runCatching { rule.onNodeWithTag(Tags.PANEL_DONE).performClick(); rule.waitForIdle() }
        }
    }

    /**
     * The strip and the video's minimum win over the sheet, with the keyboard up and with a tall alert (the people background's block, a
     * whole sentence, at a font 1.0 and 2.0) on a 360 x 560 and a 360 x 640 phone (about 48 dp of system bars out, 300 dp of keyboard):
     * the strip is in view above the sheet and its headline is not cut; the video keeps its keyboard minimum (72 dp); nothing overlaps;
     * and with no keyboard the video keeps max(140 dp, 20%) and the strip is above the sheet at every snap.
     */
    @Test
    fun sheetKeepsTheStripAndTheVideoWithTheKeyboardAndAlerts() {
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val people = "הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע."
        var room by mutableStateOf(212f)
        var kb by mutableStateOf(true)
        var font by mutableStateOf(1f)
        val state = com.elad.faceblur.ui.SheetState(com.elad.faceblur.ui.SheetSnap.FULL)
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, font),
                ) {
                    Box(Modifier.size(360.dp, room.dp).testTag("room")) {
                        com.elad.faceblur.ui.PhoneSheetLayout(
                            state = state, keyboard = kb,
                            topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                            video = { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) },
                            transport = { Box(Modifier.fillMaxWidth().height(48.dp)) },
                            timeline = { _, _ -> Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.DarkGray)) },
                            alert = {
                                com.elad.faceblur.ui.AlertStrip(
                                    listOf(
                                        // As in production: the mask warning first, then the plain message.
                                        com.elad.faceblur.ui.StripAlert("alert.mask", "ייתכן שמילה מצופצפת תופיע בכתוביות", severe = true),
                                        com.elad.faceblur.ui.StripAlert("alert.notice", people),
                                    ),
                                )
                            },
                            groups = { Box(Modifier.fillMaxSize()) },
                            body = { androidx.compose.material3.OutlinedTextField("", {}, Modifier.fillMaxWidth().testTag("field")) },
                        )
                    }
                }
            }
        }
        // UNCLIPPED boxes in dp (getBoundsInRoot is clipped by its parents: a strip that spills over the top bar would pass): [left, top, right, bottom].
        fun ubox(tag: String, merged: Boolean = true): FloatArray {
            val n = rule.onNodeWithTag(tag, useUnmergedTree = !merged).fetchSemanticsNode()
            val x = n.positionInRoot.x / d; val y = n.positionInRoot.y / d
            return floatArrayOf(x, y, x + n.size.width / d, y + n.size.height / d)
        }
        fun check(label: String, kbNow: Boolean) {
            rule.waitForIdle()
            Thread.sleep(700)
            val root = ubox("room")
            val rootH = root[3] - root[1]
            val video = ubox("sheet.video")
            val tl = ubox("sheet.timeline")
            val alert = ubox("sheet.alert")
            val sheet = ubox("sheet.sheet")
            val v = video[3] - video[1]
            val alertH = alert[3] - alert[1]
            // What the video's minimum is: the keyboard layout's, or max(140, 20%) as far as the stage has the room.
            val videoMin = if (kbNow) com.elad.faceblur.ui.keyboardLayout(rootH, alertH).videoMin
            else minOf(maxOf(140f, 0.2f * rootH), maxOf(0f, rootH - 56f - 48f - alertH - com.elad.faceblur.ui.SheetSpec.PEEK))
            if (v < videoMin - 1f) fail("$label: the video is only $v dp (minimum $videoMin)")
            // Nothing is outside the room, unclipped: not the strip over the top bar, not the sheet behind the keyboard.
            if (alert[1] < root[1] - 1f || alert[3] > root[3] + 1f) fail("$label: the strip ${alert.toList()} is outside the room ${root.toList()}")
            if (video[1] < root[1] - 1f) fail("$label: the video starts above the room")
            val noSheet = sheet[3] - sheet[1] < 1f
            if (!noSheet && (sheet[3] > root[3] + 1f || sheet[1] < alert[3] - 1f)) fail("$label: the sheet ${sheet.toList()} is outside the room or under the strip ${alert.toList()}")
            if (alert[1] < tl[3] - 1f && tl[3] - tl[1] > 0f) fail("$label: the strip is under the timeline")
            // Every headline: whole (nothing cut) and inside the strip's slot, or the strip is at its cap and scrolls as a whole.
            val cap = com.elad.faceblur.ui.SheetSpec.alertMax(rootH, kbNow)
            val atCap = alertH >= cap - 1f
            if (atCap) {
                // At its cap the strip scrolls as a whole: a vertical scroll range with room to go, resting at 0, and the first headline whole inside it.
                fun scrollRange(n: androidx.compose.ui.semantics.SemanticsNode): androidx.compose.ui.semantics.ScrollAxisRange? =
                    (if (androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange in n.config) n.config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange] else null) ?: n.children.firstNotNullOfOrNull { scrollRange(it) }
                val range = scrollRange(rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode())
                if (range == null) fail("$label: the strip is at its cap ($cap dp) and has no vertical scroll range")
                else {
                    if (range.maxValue() <= 0f) fail("$label: the strip is at its cap and has nothing to scroll (max ${range.maxValue()})")
                    if (range.value() != 0f) fail("$label: the strip rests at ${range.value()}, not at 0")
                    val first = ubox("alert.mask.headline", merged = false)
                    if (first[1] < alert[1] - 1f || first[3] > alert[3] + 1f) fail("$label: the first headline ${first.toList()} is not whole inside the strip ${alert.toList()} at scroll 0")
                }
            }
            for (tag in listOf("alert.notice.headline", "alert.mask.headline")) {
                assertTextNotCut(tag)
                val hb = ubox(tag, merged = false)
                val inside = hb[1] >= alert[1] - 1f && hb[3] <= alert[3] + 1f
                if (!inside && alertH < cap - 1f) fail("$label: $tag ${hb.toList()} is outside the strip ${alert.toList()}, which is not at its cap $cap")
                if (hb[3] > root[3] + 1f && inside) fail("$label: $tag is behind the keyboard")
            }
            if (kbNow && !noSheet) {
                val f = ubox("field")
                if (sheet[3] - sheet[1] < 55f) fail("$label: the sheet is ${sheet[3] - sheet[1]} dp with the keyboard up (it keeps 56)")
                if (f[1] < sheet[1] - 1f || f[1] >= sheet[3] || f[1] > root[3]) fail("$label: the focused field ${f.toList()} is not inside the sheet ${sheet.toList()} and on the screen")
            }
        }
        for ((total, name) in listOf(560 to "360x560", 640 to "360x640")) for (f in listOf(1f, 2f)) {
            rule.runOnIdle { font = f; kb = true; room = (total - 48 - 300).toFloat() }
            check("$name font $f keyboard", true)
            rule.runOnIdle { kb = false; room = (total - 48).toFloat() }
            for (s in listOf(com.elad.faceblur.ui.SheetSnap.PEEK, com.elad.faceblur.ui.SheetSnap.HALF, com.elad.faceblur.ui.SheetSnap.FULL)) {
                rule.runOnIdle { state.snap = s }
                check("$name font $f $s", false)
            }
        }
    }

    /**
     * The strip at its cap brings an alert that comes in into view: a mask warning is showing, a gate arrives second (it is behind the
     * first and must not be left below the fold: its headline is whole in the strip), and one arriving at the top while the strip is
     * scrolled to its end puts the strip back at its start. An alert that only goes away does not move the scroll.
     */
    @Test
    fun sheetStripBringsAnAlertThatComesInIntoView() {
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        // (A gate whose headline is short, so that it fits the strip whole: a headline taller than the strip can only have its top at the strip's top.)
        val notice = com.elad.faceblur.ui.StripAlert("alert.notice", "שינוי הקול נכשל")
        val fast = com.elad.faceblur.ui.StripAlert("alert.fast", "זיהוי מהיר: בקהל כדאי לבדוק")
        val selfie = com.elad.faceblur.ui.StripAlert("alert.selfie", "סלפי: פנים רחוקות עלולות לא להיטשטש")
        val extra = com.elad.faceblur.ui.StripAlert("alert.extra", "התראה נוספת שלא נכנסת למסך הקטן")
        val mask = com.elad.faceblur.ui.StripAlert("alert.mask", "ייתכן שמילה מצופצפת תופיע בכתוביות", severe = true)
        var alerts by mutableStateOf(listOf(mask, fast, selfie, extra))
        val state = com.elad.faceblur.ui.SheetState(com.elad.faceblur.ui.SheetSnap.FULL)
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, 2f),
                ) {
                    // 360 x 640 with the keyboard up (about 48 dp of system bars out, 300 dp of keyboard): the strip is at its cap at font 2.0.
                    Box(Modifier.size(360.dp, (640 - 48 - 300).dp).testTag("room")) {
                        com.elad.faceblur.ui.PhoneSheetLayout(
                            state = state, keyboard = true,
                            topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                            video = { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) },
                            transport = { Box(Modifier.fillMaxWidth().height(48.dp)) },
                            timeline = { _, _ -> Box(Modifier.fillMaxSize()) },
                            alert = { com.elad.faceblur.ui.AlertStrip(alerts) },
                            groups = { Box(Modifier.fillMaxSize()) },
                            body = { Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }
        fun scrollRange(n: androidx.compose.ui.semantics.SemanticsNode): androidx.compose.ui.semantics.ScrollAxisRange? =
            (if (androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange in n.config) n.config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange] else null) ?: n.children.firstNotNullOfOrNull { scrollRange(it) }
        fun range() = scrollRange(rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode())
            ?: throw AssertionError("the strip has no vertical scroll range")
        fun wholeInStrip(tag: String): Boolean {
            val strip = rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode()
            val h = rule.onNodeWithTag("$tag.headline", useUnmergedTree = true).fetchSemanticsNode()
            return h.positionInRoot.y >= strip.positionInRoot.y - 1f && h.positionInRoot.y + h.size.height <= strip.positionInRoot.y + strip.size.height + 1f
        }
        fun settle() { rule.waitForIdle(); Thread.sleep(600); rule.waitForIdle() }
        settle()
        if (range().maxValue() <= 0f) fail("the strip has nothing to scroll (max ${range().maxValue()}): it is not at its cap")
        // The strip is scrolled to its end; a gate arrives second, behind the mask warning: the strip scrolls back to it, and its headline is whole.
        repeat(4) { rule.onNodeWithTag("sheet.alert").performTouchInput { swipeUp() }; rule.waitForIdle() }
        val atEnd = range().value()
        if (atEnd <= 0f) fail("the strip did not scroll to its end")
        rule.runOnIdle { alerts = listOf(mask, notice, fast, selfie, extra) }
        settle()
        if (range().value() == atEnd) fail("the strip did not move when a gate arrived second ($atEnd)")
        if (!wholeInStrip("alert.notice")) fail("the gate that arrived second is not whole in view")
        // A gate whose headline is taller than the strip: its top is at the strip's top.
        val tall = com.elad.faceblur.ui.StripAlert("alert.tall", "הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע. ".repeat(6), severe = true)
        repeat(4) { rule.onNodeWithTag("sheet.alert").performTouchInput { swipeUp() }; rule.waitForIdle() }
        rule.runOnIdle { alerts = listOf(mask, tall, notice, fast, selfie, extra) }
        settle()
        run {
            val strip = rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode()
            val h = rule.onNodeWithTag("alert.tall", useUnmergedTree = true).fetchSemanticsNode()
            val dy = (h.positionInRoot.y - strip.positionInRoot.y) / d
            if (kotlin.math.abs(dy) > 1f) fail("the tall alert's top is $dy dp from the strip's top")
        }
        rule.runOnIdle { alerts = listOf(mask, notice, fast, selfie, extra) }
        settle()
        // Back to the first one: scrolled to the end, an alert comes in at the top: the strip rests at 0 with its headline whole.
        repeat(4) { rule.onNodeWithTag("sheet.alert").performTouchInput { swipeUp() }; rule.waitForIdle() }
        if (range().value() <= 0f) fail("the strip did not scroll")
        val top = com.elad.faceblur.ui.StripAlert("alert.top", "התראת פרטיות חדשה", severe = true)
        rule.runOnIdle { alerts = listOf(top) + alerts }
        settle()
        if (range().value() != 0f) fail("the strip rests at ${range().value()} after a new alert at the top, not at 0")
        if (!wholeInStrip("alert.top")) fail("the new first headline is not in view")
        // An alert that only goes away does not move the scroll to the start.
        repeat(4) { rule.onNodeWithTag("sheet.alert").performTouchInput { swipeUp() }; rule.waitForIdle() }
        rule.runOnIdle { alerts = alerts.filter { it.tag != "alert.extra" } }
        settle()
        if (range().value() <= 0f) fail("the strip went back to its start when an alert only went away")
    }

    /**
     * What an arrival may move at the cap (font 2.0, 360 x 640, keyboard up): a progress tick is no arrival (the strip stays at its start and the
     * mask warning whole); a prompt that comes in beside the mask warning does not push it out of view; a gate that comes in during a drag is still
     * brought into view when the finger lifts, after a progress alert came in; the selected clip's bar is outside the strip and its height is taken off the cap.
     */
    @Test
    fun sheetStripRanksWhatComesIn() {
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        fun alert(tag: String, text: String, gate: Boolean = false, ident: String? = null) =
            com.elad.faceblur.ui.StripAlert(tag, text, severe = gate, gate = gate, ident = ident, privacy = tag == "alert.mask" || tag == "alert.peopleblock")
        val mask = alert("alert.mask", "ייתכן שמילה מצופצפת תופיע בכתוביות", gate = true)
        val fast = alert("alert.fast", "זיהוי מהיר: בקהל כדאי לבדוק")
        val selfie = alert("alert.selfie", "סלפי: פנים רחוקות עלולות לא להיטשטש")
        val extra = alert("alert.extra", "התראה נוספת שלא נכנסת למסך הקטן")
        val notice = alert("alert.notice", "שינוי הקול נכשל", gate = true)
        val people = alert("alert.peopleblock", "הרקע של האנשים לא מוכן: אי אפשר לייצא", gate = true)
        fun find(p: Int) = alert("alert.find", "מזהה פנים… $p%", ident = "alert.find")
        var alerts by mutableStateOf(listOf(mask, fast, selfie, extra))
        var bar by mutableStateOf(false)
        val state = com.elad.faceblur.ui.SheetState(com.elad.faceblur.ui.SheetSnap.FULL)
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, 2f),
                ) {
                    Box(Modifier.size(360.dp, (640 - 48 - 300).dp).testTag("room")) {
                        com.elad.faceblur.ui.PhoneSheetLayout(
                            state = state, keyboard = true,
                            topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                            video = { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) },
                            transport = { Box(Modifier.fillMaxWidth().height(48.dp)) },
                            timeline = { _, _ -> Box(Modifier.fillMaxSize()) },
                            alert = { com.elad.faceblur.ui.AlertStrip(alerts) },
                            stageExtra = { if (bar) Box(Modifier.fillMaxWidth().height(40.dp).testTag("test.bar")) },
                            groups = { Box(Modifier.fillMaxSize()) },
                            body = { Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }
        fun scrollRange(n: androidx.compose.ui.semantics.SemanticsNode): androidx.compose.ui.semantics.ScrollAxisRange? =
            (if (androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange in n.config) n.config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange] else null) ?: n.children.firstNotNullOfOrNull { scrollRange(it) }
        fun range() = scrollRange(rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode())
            ?: throw AssertionError("the strip has no vertical scroll range")
        fun whole(tag: String): Boolean {
            val strip = rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode()
            val h = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            return h.positionInRoot.y >= strip.positionInRoot.y - 1f && h.positionInRoot.y + h.size.height <= strip.positionInRoot.y + strip.size.height + 1f
        }
        fun settle() { rule.waitForIdle(); Thread.sleep(600); rule.waitForIdle() }
        settle()
        if (range().maxValue() <= 0f) fail("the strip has nothing to scroll: it is not at its cap")
        if (!whole("alert.mask")) fail("the mask warning is not whole at the start")
        // A progress alert comes in behind the mask warning, then its percent ticks: nothing moves.
        rule.runOnIdle { alerts = alerts + find(11) }
        settle()
        for (p in 12..15) { rule.runOnIdle { alerts = alerts.dropLast(1) + find(p) }; settle() }
        if (range().value() != 0f) fail("a progress tick moved the strip (${range().value()})")
        if (!whole("alert.mask")) fail("a progress tick pushed the mask warning out of view")
        // A prompt comes in beside the mask warning: it does not push it out of view.
        rule.runOnIdle { alerts = alerts + alert("alert.add", "הקש על הפנים שצריך לטשטש") }
        settle()
        if (!whole("alert.mask")) fail("a prompt pushed the mask warning out of view")
        // A plain message (a gate, but not a privacy one) comes in behind the mask warning, which is settled and whole: the mask warning stays whole.
        rule.runOnIdle { alerts = listOf(mask, fast, selfie, extra) }
        settle()
        if (!whole("alert.mask")) fail("the mask warning is not whole before the message")
        rule.runOnIdle { alerts = alerts + notice }
        settle()
        if (!whole("alert.mask")) fail("a plain message that came in pushed the mask warning out of view")
        // When the message goes away the mask warning is still whole.
        rule.runOnIdle { alerts = listOf(mask, fast, selfie, extra) }
        settle()
        if (!whole("alert.mask")) fail("the mask warning is not whole after the message went")
        // A privacy gate comes in behind the mask warning and is brought into view (it may push the mask warning out): when it goes away the mask warning is brought back.
        rule.runOnIdle { alerts = alerts + people }
        settle()
        if (!whole("alert.peopleblock")) fail("the privacy gate that came in is not in view")
        if (whole("alert.mask")) fail("the strip did not scroll away from the mask warning (the test's set-up)")
        rule.runOnIdle { alerts = alerts.dropLast(1) }
        settle()
        if (!whole("alert.mask")) fail("the mask warning was not brought back when the gate that pushed it out went away")
        // An export try is a new arrival of the block: scrolled away by a finger, it is brought into view again.
        val tries0 = alert("alert.peopleblock", "הרקע של האנשים לא מוכן: אי אפשר לייצא", gate = true, ident = "alert.peopleblock#0")
        rule.runOnIdle { alerts = alerts + tries0 }
        settle()
        rule.onNodeWithTag("sheet.alert").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, 2000f), 80L); up() }
        settle()
        if (whole("alert.peopleblock")) fail("the strip did not scroll away from the block (the test's set-up)")
        rule.runOnIdle { alerts = alerts.dropLast(1) + alert("alert.peopleblock", "הרקע של האנשים לא מוכן: אי אפשר לייצא", gate = true, ident = "alert.peopleblock#1") }
        settle()
        if (!whole("alert.peopleblock")) fail("an export try did not bring the block back into view")
        // A privacy gate comes in during a drag, then a progress alert: the gate is brought into view when the finger lifts.
        rule.runOnIdle { alerts = listOf(mask, fast, selfie, extra) }
        settle()
        rule.onNodeWithTag("sheet.alert").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(0f, -40f), 50L) }
        rule.runOnIdle { alerts = alerts + people }
        Thread.sleep(300)
        rule.runOnIdle { alerts = alerts + find(30) }
        Thread.sleep(300)
        rule.onNodeWithTag("sheet.alert").performTouchInput { up() }
        settle()
        if (!whole("alert.peopleblock")) fail("the privacy gate that came in during a drag is not in view")
        // The selected clip's bar: outside the strip, and its height comes off the cap.
        rule.runOnIdle { alerts = listOf(mask, fast, selfie, extra) }
        settle()
        val capBefore = rule.onNodeWithTag("sheet.alert").fetchSemanticsNode().size.height / d
        rule.runOnIdle { bar = true }
        settle()
        val strip = rule.onNodeWithTag("sheet.alert").fetchSemanticsNode()
        val b = rule.onNodeWithTag("test.bar", useUnmergedTree = true).fetchSemanticsNode()
        val stripBottom = strip.positionInRoot.y + strip.size.height
        if (b.positionInRoot.y < stripBottom - 1f) fail("the clip's bar is inside the strip")
        val capAfter = strip.size.height / d
        if (capAfter > capBefore - 40f + 1f) fail("the bar's 40 dp did not come off the strip's cap ($capBefore -> $capAfter)")
    }

    /**
     * A privacy card taller than the strip (a 48 dp strip at font 2.0): a plain message that comes in behind it never scrolls its headline out of view
     * (the part in view is kept, not only how much of it).
     */
    @Test
    fun plainMessageNeverMovesTheMaskHeadlineOfATallCard() {
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val mask = com.elad.faceblur.ui.StripAlert("alert.mask", "ייתכן שמילה מצופצפת תופיע בכתוביות במקום אחד או יותר בסרטון", severe = true, gate = true, privacy = true)
        val notice = com.elad.faceblur.ui.StripAlert("alert.notice", "שינוי הקול נכשל", severe = true, gate = true)
        var alerts by mutableStateOf(listOf(mask))
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, 2f),
                ) {
                    val scroll = androidx.compose.foundation.rememberScrollState()
                    val strip = androidx.compose.runtime.remember(scroll) { com.elad.faceblur.ui.StripScroll(scroll) }
                    Box(Modifier.size(360.dp, 48.dp).testTag("tiny").onGloballyPositioned { strip.viewport = it }) {
                        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                            CompositionLocalProvider(com.elad.faceblur.ui.LocalStripScroll provides strip) { com.elad.faceblur.ui.AlertStrip(alerts) }
                        }
                    }
                }
            }
        }
        fun settle() { rule.waitForIdle(); Thread.sleep(600); rule.waitForIdle() }
        fun headlineY() = rule.onNodeWithTag("alert.mask.headline", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        settle()
        val before = headlineY()
        rule.runOnIdle { alerts = listOf(mask, notice) }
        settle()
        // (The strip's own 12 px of padding may scroll off: the headline's start must stay in view.)
        val top = rule.onNodeWithTag("tiny", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        val h = rule.onNodeWithTag("alert.mask.headline", useUnmergedTree = true).fetchSemanticsNode()
        if (h.positionInRoot.y < top - 1f) fail("a plain message took the mask warning's headline out of view ($before -> ${headlineY()}, strip top $top)")
    }

    /** The strip of the phone sheet alone, 360 x 640 with the keyboard up at font 2.0, with a bar of [barDp] dp under it (stageExtra). */
    private fun setStripContent(alerts: () -> List<com.elad.faceblur.ui.StripAlert>, barDp: () -> Int) {
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val state = com.elad.faceblur.ui.SheetState(com.elad.faceblur.ui.SheetSnap.FULL)
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d, 2f),
                ) {
                    Box(Modifier.size(360.dp, (640 - 48 - 300).dp).testTag("room")) {
                        com.elad.faceblur.ui.PhoneSheetLayout(
                            state = state, keyboard = true,
                            topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                            video = { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) },
                            transport = { Box(Modifier.fillMaxWidth().height(48.dp)) },
                            timeline = { _, _ -> Box(Modifier.fillMaxSize()) },
                            alert = { com.elad.faceblur.ui.AlertStrip(alerts()) },
                            stageExtra = { if (barDp() > 0) Box(Modifier.fillMaxWidth().height(barDp().dp).testTag("test.bar")) },
                            groups = { Box(Modifier.fillMaxSize()) },
                            body = { Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }
    }

    /** How much of a node (by tag) is in the strip, in px. */
    private fun visibleInStrip(tag: String): Float {
        val strip = rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode()
        val n = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val top = n.positionInRoot.y - strip.positionInRoot.y
        return maxOf(0f, minOf(top + n.size.height, strip.size.height.toFloat()) - maxOf(top, 0f))
    }

    /**
     * Opening a tool's sheet is one glide: with the clock stepped by hand, a frame at a time, the video (the stage) only shrinks, the transport row
     * stays glued to its bottom and the timeline's bottom to the sheet's top in every frame (they move together, never apart), no frame moves the
     * stage by more than a fifth of the whole way (no step), it settles at the sheet's final size, and closing is the same in reverse. Changing
     * the tool's content with the sheet at rest (switching tools) moves nothing.
     */
    @Test
    fun sheetOpensAndClosesInOneGlideAndSwitchingToolsMovesNothing() = sheetGlide(reduced = false)

    /** With reduced motion (the CI emulator runs with animations off) the sheet changes in one jump, and the parts are still glued to each other. */
    @Test
    fun sheetWithReducedMotionJumpsOnceAndStaysGlued() = sheetGlide(reduced = true)

    private fun sheetGlide(reduced: Boolean) {
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val state = com.elad.faceblur.ui.SheetState(com.elad.faceblur.ui.SheetSnap.PEEK)
        var tool by mutableStateOf("a")
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, com.elad.faceblur.ui.LocalReducedMotion provides reduced) {
                    Box(Modifier.size(360.dp, 752.dp)) {
                        com.elad.faceblur.ui.PhoneSheetLayout(
                            state = state, keyboard = false,
                            topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                            video = { m -> Box(m.background(androidx.compose.ui.graphics.Color.Black)) },
                            transport = { Box(Modifier.fillMaxWidth().height(48.dp)) },
                            timeline = { _, _ -> Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.DarkGray)) },
                            alert = {},
                            groups = { Box(Modifier.fillMaxSize()) },
                            body = { androidx.compose.material3.Text(tool, Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }
        // [top, bottom] in dp, unclipped.
        fun span(tag: String): FloatArray {
            val n = rule.onNodeWithTag(tag).fetchSemanticsNode()
            val y = n.positionInRoot.y / d
            return floatArrayOf(y, y + n.size.height / d)
        }
        class Frame(val videoH: Float, val gap1: Float, val gap2: Float)
        fun frame(): Frame {
            val v = span("sheet.video"); val tr = span("sheet.transport"); val tl = span("sheet.timeline"); val sh = span("sheet.sheet")
            return Frame(v[1] - v[0], tr[0] - v[1], sh[0] - tl[1])
        }
        fun glide(to: com.elad.faceblur.ui.SheetSnap): List<Frame> {
            rule.mainClock.autoAdvance = false
            rule.runOnIdle { state.snap = to }
            val frames = ArrayList<Frame>()
            repeat(40) { rule.mainClock.advanceTimeByFrame(); frames += frame() }
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            return frames
        }
        fun checkGlide(label: String, from: Float, frames: List<Frame>, shrinks: Boolean) {
            val end = frames.last().videoH
            val way = Math.abs(end - from)
            if (way < 20f) fail("$label: the stage did not change size ($from -> $end)")
            var prev = from
            for ((i, f) in frames.withIndex()) {
                if (reduced) {
                    // One jump: every frame is already the settled one, and the parts are glued.
                    if (Math.abs(f.gap1) > 1f || Math.abs(f.gap2) > 1f) fail("$label frame $i: the parts are apart (${f.gap1}, ${f.gap2})")
                    // The first frame or two may still be the old size (the change is not composed yet); then it is the final one, at once.
                    val atOld = Math.abs(f.videoH - from) <= 1f
                    val atEnd = Math.abs(f.videoH - end) <= 1f
                    if (atOld && i > 2) fail("$label frame $i: still at the old size")
                    if (!atOld && !atEnd) fail("$label frame $i: with reduced motion the stage is between the two sizes (${f.videoH}, $from -> $end)")
                    continue
                }
                if (Math.abs(f.gap1) > 1f) fail("$label frame $i: the transport row is ${f.gap1} dp from the video's bottom (they move apart)")
                if (Math.abs(f.gap2) > 1f) fail("$label frame $i: the timeline's bottom is ${f.gap2} dp from the sheet's top")
                val step = f.videoH - prev
                if (shrinks && step > 1f) fail("$label frame $i: the stage grew while it shrinks ($prev -> ${f.videoH})")
                if (!shrinks && step < -1f) fail("$label frame $i: the stage shrank while it grows ($prev -> ${f.videoH})")
                if (Math.abs(step) > way / 5f) fail("$label frame $i: the stage jumped by $step dp of $way")
                prev = f.videoH
            }
            // Settled: the last frames are the same.
            if (!reduced && Math.abs(frames[frames.size - 1].videoH - frames[frames.size - 4].videoH) > 0.5f) fail("$label: the stage had not settled")
        }
        rule.waitForIdle()
        val peekH = frame().videoH
        val open = glide(com.elad.faceblur.ui.SheetSnap.HALF)
        checkGlide("open", peekH, open, shrinks = true)
        val half = open.last().videoH
        // Switching tools: the content changes with the sheet at rest; the stage stays.
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { tool = "b" }
        repeat(10) {
            rule.mainClock.advanceTimeByFrame()
            if (Math.abs(frame().videoH - half) > 0.5f) fail("switching tools moved the stage ($half -> ${frame().videoH})")
        }
        rule.mainClock.autoAdvance = true
        // On to full (a bigger sheet: one more glide), then all the way back.
        val full = glide(com.elad.faceblur.ui.SheetSnap.FULL)
        checkGlide("bigger", half, full, shrinks = true)
        val close = glide(com.elad.faceblur.ui.SheetSnap.PEEK)
        checkGlide("close", full.last().videoH, close, shrinks = false)
        if (Math.abs(close.last().videoH - peekH) > 1f) fail("closing did not return to the peek's stage ($peekH -> ${close.last().videoH})")
    }

    /**
     * The people tiles in the privacy panel hold a privacy toggle (a person off un-blurs every stretch of it): a tap turns exactly that one
     * off and back on; "merge by hand" joins two stretches into one person (one tile), and turning that person off un-blurs both stretches
     * and nothing else; "separate" gives the stretches their own tiles again.
     */
    @Test
    fun peopleTilesToggleMergeAndSeparate() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val info = probeSample()
        val settings = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, settings) {} }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        try {
            val ctrl = EditorController(EditSession(info, settings, analysis, 0), scope)
            // Two blurs of our own, one at each end of the clip (never on screen together), whatever the detector found.
            val a = ctrl.model.add(0, 0.3f, 0.3f, 0.1f, 0.1f)
            val b = ctrl.model.add(ctrl.frameCount - 1, 0.6f, 0.6f, 0.1f, 0.1f)
            // A third, on screen together with the first: the two are never one person.
            val c = ctrl.model.add(0, 0.7f, 0.2f, 0.1f, 0.1f)
            if (ctrl.model.track(a)!!.end >= ctrl.model.track(b)!!.start) fail("the sample is too short for two blurs apart")
            rule.setContent {
                EditorTheme {
                    Box(Modifier.size(360.dp, 700.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) { com.elad.faceblur.ui.FacesList(ctrl) }
                }
            }
            rule.waitForIdle()
            // A tile is found by its label (what a screen reader says), not by its place in the list.
            fun tileOf(id: Int): androidx.compose.ui.test.SemanticsNodeInteraction {
                val k = ctrl.model.people().indexOfFirst { p -> p.tracks.any { it.id == id } }
                val many = ctrl.model.people()[k].tracks.size
                val label = if (many > 1) com.elad.faceblur.i18n.t("אדם %d").format(k + 1) else com.elad.faceblur.i18n.t("טשטוש %d").format(id)
                // The label begins with the name and its number (what follows, a count or a state, may change): "1" is not "10".
                val re = Regex("^" + Regex.escape(label) + "(?!\\d)")
                val named = androidx.compose.ui.test.SemanticsMatcher("content description starts with \"$label\"") { n ->
                    androidx.compose.ui.semantics.SemanticsProperties.ContentDescription in n.config && n.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].any { d -> re.containsMatchIn(d) }
                }
                return rule.onNode(named and androidx.compose.ui.test.hasTestTag(Tags.FACE_TILE))
            }
            fun off(id: Int) = ctrl.model.track(id)!!.off
            val others = ctrl.model.tracks.map { it.id }.filter { it != a && it != b && it != c }
            val othersOff = others.associateWith { off(it) }
            val people0 = ctrl.model.people().size
            fun othersUntouched() { for (o in others) if (off(o) != othersOff[o]) fail("a tile changed blur $o, which nobody tapped") }

            tileOf(a).performScrollTo().performClick(); rule.waitForIdle()
            if (!off(a) || off(b)) fail("a tap on a tile must turn exactly its blur off (a=${off(a)}, b=${off(b)})")
            othersUntouched()
            tileOf(a).performScrollTo().performClick(); rule.waitForIdle()
            if (off(a)) fail("a second tap must turn the blur back on")

            // Merge by hand: two stretches on screen together are refused (nothing joins), then pick the right two and merge.
            rule.onNodeWithText(com.elad.faceblur.i18n.t("מזג והפרד ידנית")).performScrollTo().performClick(); rule.waitForIdle()
            tileOf(a).performScrollTo().performClick(); rule.waitForIdle()
            tileOf(c).performScrollTo().performClick(); rule.waitForIdle()
            rule.onNodeWithText(com.elad.faceblur.i18n.t("מזג")).performScrollTo().performClick(); rule.waitForIdle()
            if (ctrl.model.people().size != people0) fail("merging two blurs on screen together joined them")
            if (ctrl.model.track(a)!!.personKey == ctrl.model.track(c)!!.personKey) fail("merging two blurs on screen together made one person")
            tileOf(a).performScrollTo().performClick(); rule.waitForIdle()
            tileOf(c).performScrollTo().performClick(); rule.waitForIdle()
            tileOf(a).performScrollTo().performClick(); rule.waitForIdle()
            tileOf(b).performScrollTo().performClick(); rule.waitForIdle()
            rule.onNodeWithText(com.elad.faceblur.i18n.t("מזג")).performScrollTo().performClick(); rule.waitForIdle()
            if (ctrl.model.people().size != people0 - 1) fail("merge: ${ctrl.model.people().size} people, expected ${people0 - 1}")
            if (ctrl.model.track(a)!!.personKey != ctrl.model.track(b)!!.personKey) fail("merge: the two stretches are not one person")
            // Done editing, then the merged person's tile is a privacy toggle for both stretches.
            rule.onNodeWithText(com.elad.faceblur.i18n.t("סיום מיזוג")).performScrollTo().performClick(); rule.waitForIdle()
            tileOf(a).performScrollTo().performClick(); rule.waitForIdle()
            if (!off(a) || !off(b)) fail("turning the merged person off must un-blur both stretches (a=${off(a)}, b=${off(b)})")
            othersUntouched()
            tileOf(a).performScrollTo().performClick(); rule.waitForIdle()
            if (off(a) || off(b)) fail("turning the merged person on must blur both stretches again")

            // Separate: pick the merged person, separate.
            rule.onNodeWithText(com.elad.faceblur.i18n.t("מזג והפרד ידנית")).performScrollTo().performClick(); rule.waitForIdle()
            tileOf(a).performScrollTo().performClick(); rule.waitForIdle()
            rule.onNodeWithText(com.elad.faceblur.i18n.t("הפרד")).performScrollTo().performClick(); rule.waitForIdle()
            if (ctrl.model.people().size != people0) fail("separate: ${ctrl.model.people().size} people, expected $people0")
            if (ctrl.model.track(a)!!.personKey == ctrl.model.track(b)!!.personKey) fail("separate: the stretches are still one person")
            if (off(a) || off(b)) fail("separate must not un-blur anything")
        } finally {
            scope.cancel()
        }
    }

    /**
     * The tool sheet closing by a path that clears the panel first (the system Back: [EditorController.closePanel]) glides down still showing the
     * panel (not an empty sheet), takes no touch while it does, and a drag up from peek afterwards shows no old panel.
     */
    @Test
    fun closingSheetKeepsItsPanelTakesNoTouchAndADragUpShowsNone() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        com.elad.faceblur.ui.SheetFlag.on = true
        val info = probeSample()
        val settings = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
        val analysis = runBlocking(Dispatchers.Main) { FaceBlurProcessor(ctx).analyze(info, settings) {} }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var shown = Int.MAX_VALUE
        try {
            val ctrl = EditorController(EditSession(info, settings, analysis, 0), scope)
            rule.setContent {
                // (The CI emulator runs with animations off: the glide is asked for.)
                EditorTheme { CompositionLocalProvider(com.elad.faceblur.ui.LocalReducedMotion provides false) { Box(Modifier.size(360.dp, 752.dp)) { EditorScreen(ctrl, onClose = {}, onExport = {}) } } }
            }
            rule.waitForIdle()
            Thread.sleep(2000)
            // How many different colors the sheet's body shows: an empty sheet is one.
            fun colors(): Int {
                val bmp = rule.onNodeWithTag("sheet.body").captureToImage().asAndroidBitmap()
                val seen = HashSet<Int>()
                for (y in 0 until bmp.height step 3) for (x in 0 until bmp.width step 3) seen += bmp.getPixel(x, y)
                return seen.size
            }
            rule.onNodeWithTag(Tags.group("FACES")).performClick()
            rule.waitForIdle()
            Thread.sleep(600)
            if (ctrl.panel == null) fail("the panel did not open")
            if (colors() < 6) fail("the open panel shows nothing (${colors()} colors)")
            val add = rule.onNodeWithTag(Tags.ADD_BLUR).fetchSemanticsNode()
            val body0 = rule.onNodeWithTag("sheet.body").fetchSemanticsNode()
            val rel = add.boundsInRoot.center - body0.boundsInRoot.topLeft
            // Close the way the system Back does: the panel goes first, the snap follows a frame later.
            rule.mainClock.autoAdvance = false
            rule.runOnIdle { ctrl.closePanel() }
            for (k in 0 until 8) {
                rule.mainClock.advanceTimeByFrame()
                if (colors() < 6) fail("closing frame $k: the sheet glides down empty")
                // Once the snap has followed (a frame or two): the closing panel is only for the eye, its buttons are gone from the semantics.
                if (k >= 3 && rule.onAllNodesWithTag(Tags.ADD_BLUR).fetchSemanticsNodes().isNotEmpty()) fail("closing frame $k: the closing panel is still in the semantics")
            }
            // A touch on where the panel's "Add blur" is does nothing while it closes.
            rule.onNodeWithTag("sheet.body").performTouchInput { click(rel) }
            rule.mainClock.advanceTimeByFrame()
            if (ctrl.addMode) fail("a tap on the closing panel acted")
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            Thread.sleep(600)
            // A drag up from peek: the sheet comes up with nothing in it (not the panel that was closed).
            rule.mainClock.autoAdvance = false
            rule.onNodeWithTag("sheet.sheet").performTouchInput {
                down(Offset(width * 0.3f, 12.dp.toPx()))
                moveBy(Offset(0f, -90.dp.toPx()))
            }
            repeat(4) { rule.mainClock.advanceTimeByFrame() }
            shown = colors()
            rule.onNodeWithTag("sheet.sheet").performTouchInput { up() }
            rule.mainClock.autoAdvance = true
        } finally {
            scope.cancel()
        }
        if (shown > 2) fail("a drag up from peek shows an old panel ($shown colors)")
    }

    /**
     * A gate that is not whole (the strip is at its 48 dp floor under a 200 dp bar, so the mask warning is cut) is not taken further out of view by a
     * prompt that comes in; and a scroll the finger took (it dragged during the bring) is the end of that arrival: an alert that then goes away
     * does not send the strip back to it.
     */
    @Test
    fun sheetStripKeepsAGateThatIsNotWholeInViewAndLetsTheFingerWin() {
        fun alert(tag: String, text: String, gate: Boolean = false) = com.elad.faceblur.ui.StripAlert(tag, text, severe = gate, gate = gate, privacy = tag == "alert.mask")
        val mask = alert("alert.mask", "ייתכן שמילה מצופצפת תופיע בכתוביות", gate = true)
        val fast = alert("alert.fast", "זיהוי מהיר: בקהל כדאי לבדוק")
        val selfie = alert("alert.selfie", "סלפי: פנים רחוקות עלולות לא להיטשטש")
        val extra = alert("alert.extra", "התראה נוספת שלא נכנסת למסך הקטן")
        var alerts by mutableStateOf(listOf(mask, fast, selfie))
        var bar by mutableStateOf(200)
        setStripContent({ alerts }, { bar })
        rule.waitForIdle(); Thread.sleep(600); rule.waitForIdle()
        val strip = rule.onNodeWithTag("sheet.alert").fetchSemanticsNode()
        val d = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        if (strip.size.height / d > 60f) fail("the strip is ${strip.size.height / d} dp: not at its floor")
        val maskFull = rule.onNodeWithTag("alert.mask", useUnmergedTree = true).fetchSemanticsNode().size.height.toFloat()
        val before = visibleInStrip("alert.mask")
        if (before >= maskFull - 1f) fail("the mask warning is whole in a strip at its floor: the case is not made")
        rule.runOnIdle { alerts = alerts + alert("alert.add", "הקש על הפנים שצריך לטשטש") }
        rule.waitForIdle(); Thread.sleep(800); rule.waitForIdle()
        val after = visibleInStrip("alert.mask")
        if (after < before - 1f) fail("a prompt took the mask warning further out of view ($before -> $after px)")
        // The finger takes the scroll during the bring of a gate that comes in; an alert then goes away: the strip does not go back.
        rule.runOnIdle { bar = 0; alerts = listOf(mask, fast, selfie, extra) }
        rule.waitForIdle(); Thread.sleep(600); rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { alerts = alerts + alert("alert.notice", "שינוי הקול נכשל", gate = true) }
        rule.mainClock.advanceTimeBy(80)
        rule.onNodeWithTag("sheet.alert").performTouchInput { swipeDown() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle(); Thread.sleep(600); rule.waitForIdle()
        fun value(n: androidx.compose.ui.semantics.SemanticsNode): Float? {
            val p = androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange
            return (if (p in n.config) n.config[p].value() else null) ?: n.children.firstNotNullOfOrNull { value(it) }
        }
        val v = value(rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode()) ?: 0f
        rule.runOnIdle { alerts = alerts.filter { it.tag != "alert.extra" } }
        rule.waitForIdle(); Thread.sleep(800); rule.waitForIdle()
        val v2 = value(rule.onNodeWithTag("sheet.alert", useUnmergedTree = true).fetchSemanticsNode()) ?: 0f
        if (v2 > v + 1f) fail("the strip went back to the gate after the finger took the scroll ($v -> $v2)")
    }

    /**
     * A privacy gate that is pending (it came in below the fold and is still being brought into view) is not replaced by a plain message that
     * comes in behind it (every plain message is a gate too, but not a privacy one): the privacy gate is the one that ends up in view.
     */
    @Test
    fun aPendingPrivacyGateIsNotReplacedByAPlainNotice() {
        fun alert(tag: String, text: String, gate: Boolean = false, privacy: Boolean = false) =
            com.elad.faceblur.ui.StripAlert(tag, text, severe = gate, gate = gate, privacy = privacy)
        val fillers = (1..4).map { alert("alert.fill$it", "התראה למילוי מספר $it שלא נכנסת למסך הקטן") }
        var alerts by mutableStateOf(fillers)
        setStripContent({ alerts }, { 0 })
        rule.waitForIdle(); Thread.sleep(600); rule.waitForIdle()
        val privacy = alert("alert.mask", "ייתכן שמילה מצופצפת תופיע בכתוביות", gate = true, privacy = true)
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { alerts = alerts + privacy }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { alerts = alerts + alert("alert.notice", "מוזגו לאדם אחד", gate = true) }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle(); Thread.sleep(900); rule.waitForIdle()
        val full = rule.onNodeWithTag("alert.mask", useUnmergedTree = true).fetchSemanticsNode().size.height.toFloat()
        val seen = visibleInStrip("alert.mask")
        if (seen < full - 1f) fail("a plain notice that came in behind a pending privacy gate took it out of view ($seen of $full px)")
    }

    private fun <T> android.app.Instrumentation.onMain(block: () -> T): T {
        var r: Any? = null
        runOnMainSync { r = block() }
        @Suppress("UNCHECKED_CAST")
        return r as T
    }

    private fun screen(dir: File, name: String) {
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * The content laid out as on a 1280x800 dp landscape tablet (scaled down to fit the
     * emulator) when [on]. The same composition either way, so switching is like turning a
     * device on its side: what's on screen is moved, not rebuilt.
     */
    @Composable
    private fun Tablet(on: Boolean, content: @Composable () -> Unit) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val base = LocalConfiguration.current
            val density = LocalDensity.current
            val scale = if (on) minOf(maxWidth.value / 1280f, maxHeight.value / 800f) else 1f
            val conf = remember(base, on) {
                android.content.res.Configuration(base).apply {
                    if (on) {
                        screenWidthDp = 1280
                        screenHeightDp = 800
                        smallestScreenWidthDp = 800
                        orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    }
                }
            }
            CompositionLocalProvider(LocalConfiguration provides conf, LocalDensity provides Density(density.density * scale, density.fontScale)) {
                Box(Modifier.testTag("tablet").then(if (on) Modifier.size(1280.dp, 800.dp) else Modifier.fillMaxSize())) { content() }
            }
        }
    }

    private fun tabletShot(dir: File, name: String) {
        val bmp = rule.onNodeWithTag("tablet").captureToImage().asAndroidBitmap()
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shot(dir: File, name: String) {
        // The app's own window, even if a system dialog or a sheet left another one open.
        val bmp = rule.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
