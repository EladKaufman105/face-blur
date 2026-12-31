package com.elad.faceblur.edit

import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.i18n.t
import com.elad.faceblur.ui.ltr
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.DetectMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.track.FaceTimeline
import com.elad.faceblur.subs.LongVideoPolicy
import com.elad.faceblur.subs.ModelManager
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.subs.Translator
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.subs.SpeechModel
import com.elad.faceblur.subs.SpeechTier
import com.elad.faceblur.subs.SpeechVariant
import com.elad.faceblur.subs.SubLanguages
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.PcmFile
import com.elad.faceblur.subs.SpeakerDetector
import com.elad.faceblur.subs.SubtitleJobs
import com.elad.faceblur.audio.AudioEdit
import com.elad.faceblur.audio.BleepLevel
import com.elad.faceblur.audio.VoiceDsp
import com.elad.faceblur.audio.VoiceFx
import com.elad.faceblur.analysis.MaskStore
import com.elad.faceblur.effects.Background
import com.elad.faceblur.effects.BackgroundState
import com.elad.faceblur.pipeline.FaceBlurProcessor
import com.elad.faceblur.audio.SfxLibrary
import com.elad.faceblur.audio.SfxPlay
import com.elad.faceblur.audio.SfxPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

fun AnalysisResult.toEditModel() = EditModel(times, cuts, motion, aspect, dets, fps, tracks, guesses, pieceFrom)

/** One video between analysis and export: the analysis data and the user's edits. */
class EditSession(
    val info: VideoInfo,
    initialSettings: Settings,
    analysis: AnalysisResult,
    val analysisMs: Long,
    /** Opened for subtitles only: no face detection was run (until "Find faces" does). */
    subtitlesOnly: Boolean = false,
) : Closeable {
    var analysis: AnalysisResult = analysis
        private set
    val model = analysis.toEditModel().also { if (subtitlesOnly) it.markUnsearched() }

    /** Faces were not looked for (or the first detection was undone): nothing here may say they are blurred. */
    val subtitlesOnly: Boolean get() = !model.searched

    /**
     * Face blur was turned on and not turned off on purpose. Never in the undo history: a failed, stopped or undone detection
     * leaves it on, so the video is reported as unfinished and never as simply without blur.
     */
    var blurWanted by androidx.compose.runtime.mutableStateOf(!subtitlesOnly)

    /** Face blur was asked for and no detection finished: the faces are NOT blurred (kept in project.json). */
    val faceBlurPending: Boolean get() = blurWanted && subtitlesOnly

    /** analysis.bin of the project is the analysis in [analysis] (false from a first detection until it is written whole). */
    @Volatile var analysisOnDisk = true

    /** The last detection ended in an error (this session only). */
    var detectFailed by androidx.compose.runtime.mutableStateOf(false)

    /**
     * The first face detection comes into a session opened without one: its blurs and frames come in, and everything else edited so
     * far (subtitles, bleeps, sounds, cuts, hand-made blurs) stays, as one undo step (see [EditModel.takeDetection]).
     */
    fun adoptDetection(found: AnalysisResult, ran: RerunMerge.Detection? = null) {
        val old = analysis
        // Not on disk until the project's writer says so: no save may call the faces searched before that.
        analysisOnDisk = false
        model.takeDetection(found.toEditModel(), ran)
        analysis = found
        blurWanted = true
        detectFailed = false
        checkDone = false
        okDone = false
        seenHoles = emptyList()
        lighterNoteClosed = false
        old.close()
    }

    /** The "check these faces" notice of a lighter detection was closed. Never in the undo history; a new detection takes it back. */
    var checkDone by androidx.compose.runtime.mutableStateOf(false)

    /** The "protected" line was thrown away. Never in the undo history; a new detection takes it back. */
    var okDone by androidx.compose.runtime.mutableStateOf(false)

    /** The suspected holes gone to, or closed (groups of their keys, see [com.elad.faceblur.analysis.holesStillThere]). A new detection takes them back. */
    var seenHoles by androidx.compose.runtime.mutableStateOf(emptyList<List<Int>>())

    /** The fast or selfie detection's own notice was closed (the export sheet still says it). A new detection takes it back. */
    var lighterNoteClosed by androidx.compose.runtime.mutableStateOf(false)

    /** The blur's look (style, strength, area): chosen before detection, changeable in the editor. */
    var settings by androidx.compose.runtime.mutableStateOf(initialSettings)

    /** The project's folder (masks and such are kept there), once it has one. */
    @Volatile var projectDir: java.io.File? = null

    /** Person masks for background removal, once found. */
    @Volatile var masks: MaskStore? = null

    override fun close() {
        analysis.close()
        masks?.close()
    }
}

/**
 * Editor UI state and actions over an [EditSession]. Lives in the view model so a running
 * "track" survives recomposition. All methods are called on the main thread.
 */
class EditorController(
    val session: EditSession,
    private val scope: CoroutineScope,
    private val appContext: Context? = null,
    /** Speech models for subtitles (null: subtitles unavailable). */
    val models: ModelManager? = null,
    private val prefs: AppPrefs? = null,
) {
    val model get() = session.model
    val padding get() = session.settings.padding
    val frameCount get() = model.frameCount

    /** Mirrors [EditModel.version]: read it to recompose on edits. */
    var version by mutableIntStateOf(0)
        private set
    var frame by mutableIntStateOf(0)
        private set
    var selectedId by mutableStateOf<Int?>(null)
        private set
    var addMode by mutableStateOf(false)
    var playing by mutableStateOf(false)

    /** The full-screen preview is open (the editor's video moved to fill the screen, the exported picture without editing marks). */
    var fullPreview: Boolean
        get() = fullState
        set(v) {
            if (v == fullState) return
            fullState = v
            if (v) {
                // Opening inside a cut: the preview is the export, which has no such time (it shows the first kept time after it).
                fullSnapFrom = null
                if (frameCut(frame)) {
                    fullSnapFrom = frame
                    seekKept(frame)
                    fullSnapTo = frame
                }
            } else {
                // Leaving: the editor gets its own time back if the preview only snapped to kept time and nothing moved it since.
                val from = fullSnapFrom
                fullSnapFrom = null
                if (from != null && frame == fullSnapTo && !playing) seek(from)
            }
            // The preview is the export: the live blur is on in it whatever the eye says (the eye comes back on leaving).
            preview?.enabled = previewOn || v
            cutBarMs = null
            if (!playing) refresher()
        }
    private var fullState by mutableStateOf(false)
    private var fullSnapFrom: Int? = null
    private var fullSnapTo = -1
    var trackingProgress by mutableStateOf<Float?>(null)
        internal set
    private var noticeState by mutableStateOf<String?>(null)
    /** The notice is the one posted when the live blur's effect failed for good (level 2): the full-screen preview says the same itself, so it does not repeat it. */
    var noticeIsEffectFailure by mutableStateOf(false)
        private set
    /** How many times an export was tried while the people background had no masks: each is a new arrival of the block's strip alert. */
    var peopleBlockTries by mutableIntStateOf(0)
    var notice: String?
        get() = noticeState
        set(v) {
            noticeState = v
            noticeIsEffectFailure = false
        }

    /** Posts the notice of an effect that failed for good. */
    fun postEffectFailure(msg: String) {
        notice = msg
        noticeIsEffectFailure = true
    }
    /** Frame shown while dragging a clip's edge (the playhead itself stays put). */
    var peekFrame by mutableStateOf<Int?>(null)
        private set
    /** Show the real blur in the player (vs. outlines only). */
    var previewOn by mutableStateOf(true)
        private set
    var previewAvailable by mutableStateOf(true)
    /** Draw the platform's safe zone over the preview (a view aid for vertical frames; never in the export). */
    var safeZoneOn by mutableStateOf(false)
    /** The guides' menu (the platforms, mirror, close) is open over the video; closing it keeps the guides on. */
    var safeMenu by mutableStateOf(false)
    private var safeMenuSeen = false

    /** The guides button: see [guidesAfterTap]. */
    fun tapGuides() {
        val after = guidesAfterTap(safeZoneOn, safeMenuSeen)
        safeZoneOn = after
        safeMenu = after
        safeMenuSeen = true
    }
    /** The platform whose zone is drawn. */
    var safePlatform by mutableStateOf(
        runCatching { com.elad.faceblur.template.Platform.valueOf(prefs?.safePlatform.orEmpty()) }.getOrDefault(com.elad.faceblur.template.Platform.TIKTOK),
    )
        private set

    /** The platform picked in the chooser: kept for new projects too. */
    fun chooseSafePlatform(p: com.elad.faceblur.template.Platform) {
        safePlatform = p
        prefs?.safePlatform = p.name
    }

    /** Sets the platform a saved project had, without making it the one new projects start with. */
    fun restoreSafePlatform(p: com.elad.faceblur.template.Platform) {
        safePlatform = p
    }
    /** The zone and the mock mirrored, for an app in a right-to-left language (the button column at the left). */
    var safeMirrored by mutableStateOf(false)

    /**
     * How far the player's GPU effects were cut back after failing on this device: 0 all of them
     * (background, blur, steadying), 1 the live blur alone, 2 none (plain video and outlines).
     */
    var effectsLevel by mutableIntStateOf(0)

    /**
     * The tool panel that's open, if any: one at a time, so opening one closes the one before
     * (they never pile up). Each also has its own flag below, for the code that opens and closes it.
     */
    var panel by mutableStateOf<EditorPanel?>(null)
        private set

    /** A newly picked video starts playing once its editor is up (as the web does); a reopened project does not. */
    var autoPlay = false
    private fun showPanel(p: EditorPanel, open: Boolean) {
        val was = panel
        panel = if (open) p else if (panel == p) null else panel
        if (was != panel) {
            // Each visit opens the bleeps section again when it holds a word with no subtitle.
            seenOrphans = emptySet()
            if (was == EditorPanel.VOICE) SfxPlayer.stop()
        }
    }
    /** Opens [p] in place of whichever panel is open (a tool group's tab). */
    fun openPanel(p: EditorPanel) = showPanel(p, true)

    /** The frame panel (9:16, 1:1, 4:5, following the faces) is open. */
    var framePanel: Boolean
        get() = panel == EditorPanel.FRAME
        set(v) = showPanel(EditorPanel.FRAME, v)

    /** Closes whichever panel is open. */
    fun closePanel() {
        panel?.let { showPanel(it, false) }
    }

    /** Panels beside the video (a tablet): one stays open, so finishing a task doesn't close it. */
    var sidePanels = false

    /** The cuts panel (silences, filler words, cutting by the text) is open. */
    var cutPanel: Boolean
        get() = panel == EditorPanel.CUT
        set(v) = showPanel(EditorPanel.CUT, v)

    /** The watermark panel is open. */
    var watermarkPanel: Boolean
        get() = panel == EditorPanel.WATERMARK
        set(v) = showPanel(EditorPanel.WATERMARK, v)
    var sizePanel by mutableStateOf(false)
    var selectedCueId by mutableStateOf<Int?>(null)
        private set
    /** Subtitle generation stage and progress, while it runs. */
    var subsProgress by mutableStateOf<Pair<SubtitleEngine.Stage, Float>?>(null)
        private set
    /** The subtitles panel (make them, what to do with them, how they're exported). */
    var subsSheet: Boolean
        get() = panel == EditorPanel.SUBTITLES
        set(v) = showPanel(EditorPanel.SUBTITLES, v)
    var cueEditor by mutableStateOf(false)
    /** The subtitle look panel is open (in place of the timeline). */
    var stylePanel: Boolean
        get() = panel == EditorPanel.STYLE
        set(v) = showPanel(EditorPanel.STYLE, v)
    /** The list of all subtitles is open (in place of the timeline). */
    var listEditor: Boolean
        get() = panel == EditorPanel.LIST
        set(v) = showPanel(EditorPanel.LIST, v)
    /** The words / characters per subtitle choice is open above the tools. */
    var splitPanel by mutableStateOf(false)
    /** How the sentences are cut into subtitles now. */
    var split by mutableStateOf(SplitRule())
        private set
    /** Translate new subtitles when they're created (remembered). */
    var translateOnCreate by mutableStateOf(prefs?.subsTranslate ?: false)
        private set

    /**
     * What subtitles are translated into: "he", "en", "ar" or "ru". Null: none is picked, or, with [translateAuto], the old automatic.
     * Starts with the last pick; a pick is remembered ([changeTranslateTo]), a template's is this session's only.
     */
    var translateTo by mutableStateOf(prefs?.translateTarget?.takeIf { SubLanguages.translatable(it) })
        private set

    /**
     * A project or a template saved when the target could be left "automatic": it translates as that did (English, and
     * English speech to Hebrew) until a language is chosen.
     */
    var translateAuto by mutableStateOf(prefs?.subsTranslate == true && prefs?.translateTarget == null)
        private set
    private var pendingTextSnapshot = false
    private var subsJob: Job? = null

    /** Voice change and bleep settings. */
    var audio by mutableStateOf(AudioEdit())
        private set
    /** The voice panel is open (in place of the timeline). */
    var voicePanel: Boolean
        get() = panel == EditorPanel.VOICE
        set(v) = showPanel(EditorPanel.VOICE, v)
    /** The line of the subtitles list that is open for editing (kept here: it stays open over a layout change and a visit elsewhere). */
    var openLineId by mutableStateOf<Int?>(null)
    /** "Split and timing" at the top of the text list is open. */
    var splitFoldOpen by mutableStateOf(false)

    /** The bleep settings at the top of the list are open. */
    var bleepFoldOpen by mutableStateOf(false)
    /** The bleep settings are to be opened and scrolled into view (the list or Subtitles > Create takes it). */
    var bleepReveal by mutableStateOf(false)
    /** The words with no subtitle the bleep settings have already opened for. */
    var seenOrphans: Set<Int> = emptySet()
    /** Counts the requests to scroll the list to the open line (so the same line is scrolled to again). */
    var lineReveal by mutableIntStateOf(0)
        private set

    fun showBleeps() {
        bleepFoldOpen = true
        bleepReveal = true
    }

    /** Bleeps and robot sound for the player, rebuilt on changes (read on the audio thread). */
    @Volatile var voiceDsp: VoiceDsp? = null
        private set
    private var dspVersion = -1
    /** Set by the player UI: applies [audio]'s pitch / mute to the player. */
    var voiceApplier: () -> Unit = {}

    /** Frame the player and the overlay show. */
    val shownFrame get() = peekFrame ?: frame

    /** Set by the player UI: shows frame [f]. */
    var seeker: (Int) -> Unit = {}
    /**
     * Set by the player UI. Whoever pauses (also by opening a panel or the export) means it to stay paused: nothing that was
     * about to start by itself (after the faces came in, on this player or a new one) does after that.
     */
    var pauser: () -> Unit = {}
        get() = { dropAutoStart(); field() }
    /** Set by the player UI. */
    var playToggler: () -> Unit = {}
        get() = { dropAutoStart(); field() }
    /** Set by the player UI: starts playing (never pauses), from where it is. */
    var starter: () -> Unit = {}
    /** Set by the player UI: re-renders the paused frame (after an edit, for the live blur). */
    var refresher: () -> Unit = {}

    /** Live blur for the editor player; set by the player UI. */
    var preview: PreviewSource? = null
        set(value) {
            field = value
            value?.enabled = previewOn || fullPreview
            rebuildPreview()
        }

    internal var trackJob: Job? = null // (tests stand a following in)
    private val main = Handler(Looper.getMainLooper())
    private var sliderGesture = false
    private var rebuildPending = false

    /** Translations on their way after a change of the bleeps. */
    val autoTranslate by lazy { AutoTranslate(this, appContext, scope) { sync() } }

    private fun sync() {
        autoTranslate.review()
        version = model.version
        rebuildVoice()
        if (selectedId != null && model.track(selectedId!!) == null) selectedId = null
        if (selectedCueId != null && model.cue(selectedCueId!!) == null) selectedCueId = null
        if (selectedSfxId != null && model.sfxClip(selectedSfxId!!) == null) selectedSfxId = null
        // The cut's bar goes when its cut does (an undo, a redo, a restore).
        if (cutBarMs != null && !model.removed.containsKey(cutBarMs!!)) cutBarMs = null
        schedulePreview()
    }

    private fun schedulePreview() {
        if (rebuildPending || preview == null) return
        rebuildPending = true
        main.postDelayed({
            rebuildPending = false
            rebuildPreview()
            if (!playing) refresher()
        }, 120)
    }

    /** The blur panel is open. */
    var blurPanel: Boolean
        get() = panel == EditorPanel.BLUR
        set(v) = showPanel(EditorPanel.BLUR, v)

    private var redrawQueued = false

    /**
     * A new look for every blur: [mode], [strength] and the area around the face ([padding]). The style and the strength are read
     * for each frame, so only the area needs the timeline built again; a strength dragged alone redraws the paused frame at most
     * every 120 ms.
     */
    fun setBlur(mode: BlurMode = session.settings.mode, strength: Float = session.settings.strength, padding: Float = session.settings.padding) {
        val s = session.settings
        if (mode == s.mode && strength == s.strength && padding == s.padding) return
        session.settings = Settings(mode, strength, padding, s.sensitive, s.fast, s.sensitivity, s.selfie)
        if (padding != s.padding) rebuildPreview()
        if (mode == s.mode && padding == s.padding) {
            if (redrawQueued) return
            redrawQueued = true
            main.postDelayed({
                redrawQueued = false
                if (!playing) refresher()
            }, 120)
        } else if (!playing) {
            refresher()
        }
    }

    fun rebuildPreview() {
        val p = preview ?: return
        val a = session.analysis
        p.timeline = FaceTimeline.build(
            model.renderTracks(), a.times, a.cuts.map { a.times[it] }.toLongArray(),
            a.uprightW, a.uprightH, a.rotation, padding,
        )
    }

    fun togglePreview() {
        previewOn = !previewOn
        preview?.enabled = previewOn || fullPreview
        if (!playing) refresher()
    }

    val selected get() = selectedId?.let { model.track(it) }

    // ------------------------------------------------------------------ playback

    /**
     * From the player while it plays (or after a seek over a cut lands). A frame inside a cut starts
     * one seek past it (to the first kept frame, over cuts that touch, or a stop when the cut runs
     * to the end); until it lands, the frames still arriving from the cut start nothing and the
     * time shown is where playback is going, not the cut.
     */
    fun onFrameShown(f: Int) {
        if (!playing && !skips.pending) return
        val shown = f.coerceIn(0, frameCount - 1)
        if (handleCut(shown)) return
        skips.cleared()
        frame = shown
    }

    /**
     * From the playback clock: only meets a cut (seeks past it, or stops at the end). It never sets the
     * frame shown and never clears the guard, so it can't fight the frames the player reports.
     */
    fun checkCutAt(f: Int) {
        if (!playing && !skips.pending) return
        handleCut(f.coerceIn(0, frameCount - 1))
    }

    /** If frame [shown] is inside a cut, deals with it and returns true. */
    private fun handleCut(shown: Int): Boolean {
        if (model.removed.isEmpty()) return false
        val endMs = CutSkip.skipEndMs(model.removed, msAtRelUs(timeOf(shown)))
        if (endMs < 0) return false
        val to = keptFrameAfter(endMs)
        when (val step = skips.onCutFrame(to, frameCount, android.os.SystemClock.uptimeMillis())) {
            is CutSkipStep.Seek -> { frame = step.frame; seeker(step.frame) }
            CutSkipStep.Finish -> {
                frame = lastKeptFrame()
                pauser()
                seeker(frame)
            }
            CutSkipStep.None -> Unit
        }
        return true
    }

    /**
     * The first kept frame at or after [endMs]. A gap too short to hold a frame doesn't count: a cut that
     * starts at the frame found is jumped whole, one cut at a time. frameCount if the cut runs to the end.
     */
    private fun keptFrameAfter(endMs: Long): Int {
        var to = firstFrameFrom(cueRelUs(endMs))
        while (to < frameCount) {
            val e = CutSkip.skipEndMs(model.removed, msAtRelUs(timeOf(to)))
            if (e < 0) break
            to = firstFrameFrom(cueRelUs(e))
        }
        return to
    }

    /** Ends a jump over a cut (the player was paused or sought by the user). */
    fun cancelSkip() = skips.cleared()

    /** The frame to play from: the current one, or the first kept one after the cut it is paused in. */
    fun resumeFrame(): Int {
        if (!frameCut(frame)) return frame
        val endMs = CutSkip.skipEndMs(model.removed, msAtRelUs(timeOf(frame)))
        val to = keptFrameAfter(endMs)
        return if (to >= frameCount) firstKeptFrame() else to
    }
    private val skips = CutSkipGuard()

    /** A jump over a cut is under way (the player may report "not playing" for a moment while it buffers). */
    val skipPending: Boolean get() = skips.pending

    /** Whether the frame [f] is inside a cut. */
    private fun frameCut(f: Int): Boolean = model.removed.isNotEmpty() && model.cutAt(msAtRelUs(timeOf(f))) != null

    /** The last frame that isn't cut (the last one when nothing at the end is cut). */
    fun lastKeptFrame(): Int {
        var f = frameCount - 1
        while (f > 0 && frameCut(f)) f--
        return f.coerceAtLeast(0)
    }

    /** The first frame that isn't cut (where playing from the start begins). */
    fun firstKeptFrame(): Int {
        var f = 0
        while (f < frameCount - 1 && frameCut(f)) f++
        return f
    }
    /** The first frame at or after [us] (from the first frame); frameCount if none. */
    fun firstFrameFrom(us: Long): Int {
        val t = model.times
        if (t.isEmpty()) return 0
        val target = t[0] + us
        var lo = 0
        var hi = t.size
        while (lo < hi) {
            val m = (lo + hi) ushr 1
            if (t[m] < target) lo = m + 1 else hi = m
        }
        return lo
    }

    fun seek(f: Int) {
        // A seek of the user's own ends any jump over a cut.
        skips.cleared()
        val c = f.coerceIn(0, frameCount - 1)
        if (c == frame && peekFrame == null) return
        frame = c
        seeker(c)
    }

    /** The player draws nothing before [first] (see the player's own skip): a playhead there is at [first]. */
    fun noFramesBefore(first: Int) {
        if (!playing && frame < first) frame = first.coerceAtMost(frameCount - 1)
    }

    /** Frame index at a time (µs from the first frame), nearest. */
    fun frameAt(us: Long): Int {
        val t = model.times
        if (t.isEmpty()) return 0
        val target = t[0] + us
        var lo = 0
        var hi = t.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (t[mid] <= target) lo = mid else hi = mid
        }
        return if (kotlin.math.abs(t[hi] - target) < kotlin.math.abs(t[lo] - target)) hi else lo
    }

    /** Time of a frame in µs from the first frame. */
    fun timeOf(f: Int): Long {
        val t = model.times
        if (t.isEmpty()) return 0
        return t[f.coerceIn(0, t.size - 1)] - t[0]
    }

    val frameUs: Long get() = (1_000_000f / max(1f, model.fps)).toLong()

    fun step(d: Int) {
        if (playing) pauser()
        seek(frame + d)
    }

    fun select(id: Int?) {
        selectedId = id
        if (id != null) { selectedCueId = null; selectedSfxId = null; sfxGainPanel = false; cutBarMs = null }
    }

    /** Select a blur and, if the playhead isn't on it, jump to its first frame. */
    fun focus(id: Int) {
        cutBarMs = null
        selectedId = id
        selectedCueId = null
        selectedSfxId = null
        val t = model.track(id) ?: return
        if (frame !in t.start..t.end) seek(t.start)
    }

    // ------------------------------------------------------------------ edits

    fun undo() {
        if (trackingProgress != null) return
        stopSplit()
        model.undo()
        model.detectionToShow?.let { applyDetection(it) }
        sync()
    }

    fun redo() {
        if (trackingProgress != null) return
        stopSplit()
        model.redo()
        // A redo that brings the first detection back is face blur asked for again: undoing it then reads "not finished", never "off".
        if (model.searched) session.blurWanted = true
        model.detectionToShow?.let { applyDetection(it) }
        sync()
    }

    fun deleteSelected() {
        val id = selectedId ?: return
        model.delete(id)
        selectedId = null
        sync()
    }

    fun splitSelected() {
        val id = selectedId ?: return
        val t = model.track(id) ?: return
        if (frame <= t.start || frame > t.end) {
            notice = t("כדי לפצל, הזז את הסמן לתוך טווח הטשטוש")
            return
        }
        model.split(id, frame)?.let { selectedId = it }
        sync()
    }

    fun startHere() {
        val id = selectedId ?: return
        model.setStart(id, frame)
        sync()
    }

    fun endHere() {
        val id = selectedId ?: return
        model.setEnd(id, frame)
        sync()
    }

    /** Dragging a clip edge on the timeline: one undo step per drag. */
    fun beginTrim() {
        model.beginGesture()
    }

    /** @param start true for the clip's start edge. Shows the edge's frame in the player. */
    fun trimTo(id: Int, start: Boolean, f: Int) {
        val c = f.coerceIn(0, frameCount - 1)
        if (start) model.setStart(id, c, undoable = false) else model.setEnd(id, c, undoable = false)
        val t = model.track(id) ?: return
        val shown = if (start) t.start else t.end
        if (peekFrame != shown) {
            peekFrame = shown
            seeker(shown)
        }
        sync()
    }

    fun endCueTrim() = endTrim()

    /** The selected blur now starts (or ends) at the playhead. */
    fun setSelectedEdgeHere(start: Boolean) {
        val id = selectedId ?: return
        if (start) model.setStart(id, frame) else model.setEnd(id, frame)
        sync()
    }

    /** The selected subtitle now starts (or ends) at the playhead. */
    fun setSelectedCueEdgeHere(start: Boolean) {
        val id = selectedCueId ?: return
        if (handTimesRefused()) return
        model.beginGesture()
        model.setCueEdge(id, start, nowMs)
        sync()
    }

    fun endTrim() {
        if (peekFrame != null) {
            peekFrame = null
            seeker(frame)
        }
    }

    /** At the start of a drag / pinch: false if the selected blur isn't on this frame. */
    fun beginGesture(): Boolean {
        val t = selected ?: return false
        if (frame !in t.start..t.end) return false
        model.beginGesture()
        return true
    }

    fun moveSelected(dx: Float, dy: Float) {
        val id = selectedId ?: return
        model.moveBy(id, frame, dx, dy)
        sync()
    }

    fun deselect() {
        cutBarMs = null
        selectedId = null
        selectedCueId = null
        selectedSfxId = null
        sizePanel = false
        sfxGainPanel = false
    }

    // ------------------------------------------------------------------ subtitles

    val selectedCue get() = selectedCueId?.let { model.cue(it) }

    private var timingState by mutableStateOf(session.model.timing)

    /** All the subtitles moved, and no gaps between them (saved with the project; like the look, not part of undo). */
    val subTiming: SubTiming get() = timingState

    fun changeTiming(t: SubTiming) {
        model.timing = t
        timingState = model.timing
        if (!model.handTimesLocked) timesRefused = false
    }

    /** A hand edit of a subtitle's times was asked for while they are shifted: the message with "Reset" is up. */
    var timesRefused by mutableStateOf(false)

    private fun handTimesRefused(): Boolean {
        if (!model.handTimesLocked) return false
        timesRefused = true
        return true
    }

    /** The message's "Reset": the shift back to 0. The edit is not made: the person looks again and taps. */
    fun resetShift() = changeTiming(timingState.copy(shiftMs = 0))

    /** When [c] shows (read in a composition it follows the edits and [subTiming]). */
    fun shown(c: Cue): ShownCue {
        @Suppress("UNUSED_VARIABLE") val t = timingState
        return model.shown(c)
    }

    fun shownCueAt(ms: Long): Cue? {
        @Suppress("UNUSED_VARIABLE") val t = timingState
        return model.shownCueAt(ms)
    }

    /** Timeline µs (from the first frame) of a media time in ms, and back. */
    fun cueRelUs(ms: Long): Long = ms * 1000 - (model.times.firstOrNull() ?: 0L)
    fun msAtRelUs(us: Long): Long = (us + (model.times.firstOrNull() ?: 0L)) / 1000

    /** Media time (ms) of the playhead. */
    val nowMs get() = msAtRelUs(timeOf(shownFrame))

    fun selectCue(id: Int?) {
        selectedCueId = id
        if (id != null) {
            cutBarMs = null
            selectedId = null
            selectedSfxId = null
        }
        sizePanel = false
    }

    fun focusCue(id: Int) {
        selectCue(id)
        val c = model.cue(id) ?: return
        val s = shown(c)
        if (nowMs !in s.startMs until s.endMs) seek(frameAt(cueRelUs(s.startMs)))
    }

    fun deleteSelectedCue() {
        val id = selectedCueId ?: return
        model.deleteCue(id)
        selectedCueId = null
        sync()
    }

    fun editSelectedCue(he: String, en: String) {
        val id = selectedCueId ?: return
        model.editCue(id, he, en)
        sync()
    }

    /** From the text editor: the spoken-language text and the translation. */
    fun editSelectedCueTexts(spoken: String, translation: String) {
        val id = selectedCueId ?: return
        model.editCueTexts(id, spoken, translation)
        sync()
    }

    /** A new, empty subtitle at the playhead, opened for typing (in a dialog, or in the list). */
    fun addCueHere(dialog: Boolean = true): Int {
        // Into the free time at the playhead (after the subtitle that's there, if any).
        if (handTimesRefused()) return -1
        val id = model.addCueInGap(nowMs, msAtRelUs(timeOf(frameCount - 1) + frameUs))
        if (id < 0) {
            notice = t("אין כאן מקום לכתובית חדשה. אפשר לפצל כתובית קיימת.")
            return -1
        }
        // In the language most of the subtitles are in.
        model.cue(id)?.src = model.cues.filter { it.src != "" }.groupingBy { it.src }.eachCount().maxByOrNull { it.value }?.key ?: "he"
        sync()
        selectCue(id)
        if (dialog) cueEditor = true
        return id
    }

    /** A drag of a subtitle's edge begins: false (with the message) when times are not set by hand now. */
    fun beginCueTrim(): Boolean {
        if (handTimesRefused()) return false
        model.beginGesture()
        return true
    }

    fun trimCueTo(id: Int, start: Boolean, relUs: Long) {
        if (model.handTimesLocked) return
        model.setCueEdge(id, start, msAtRelUs(relUs))
        val c = model.cue(id) ?: return
        val s = shown(c)
        val f = frameAt(cueRelUs(if (start) s.startMs else s.endMs - 1))
        if (peekFrame != f) {
            peekFrame = f
            seeker(f)
        }
        sync()
    }

    /**
     * Transcribes the video with [m], once it is downloaded (the panel shows the model's download
     * card until then). [lang]: the spoken language the person picked for the multilingual model
     * ("he", "ar", "en", "ru"; null or "auto": detect it); the Hebrew model is always Hebrew.
     */
    fun makeSubtitles(m: SpeechModel, lang: String? = null, tier: SpeechTier = SpeechTier.STANDARD) {
        val mm = models ?: return
        if (subsJob?.isActive == true) return
        val v = SpeechVariant.of(m, tier, SubLanguages.speechCode(lang)) ?: SpeechVariant.of(m, SpeechTier.STANDARD) ?: return
        if (!mm.isReady(v)) return
        val path = mm.file(v).absolutePath
        // Speech needs the room a detector made ahead takes.
        dropPreparedDetector()
        val ctx = appContext ?: return generateSubtitles(m, lang, tier)
        scope.launch {
            val v = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { longVideoVerdict(ctx, path) }
            when (v) {
                is LongVideoPolicy.Verdict.Block -> notice = blockNotice(v)
                is LongVideoPolicy.Verdict.Warn -> { longWarn = v; longWarnStart = { generateSubtitles(m, lang, tier) } }
                else -> generateSubtitles(m, lang, tier)
            }
        }
    }

    /** Some word of the subtitles has times from a small model: a bleep over it covers generously, and the word list says so. */
    val looseWords: Boolean
        get() {
            version
            return model.words.any { it.t.loose }
        }

    /**
     * What "make the subtitles again" runs for such subtitles: the best installed tier above Fast for their language (Accurate where
     * the phone can hold it, else Standard), the Hebrew model for Hebrew and the multilingual one (the language forced) otherwise, or
     * for Hebrew when only it is installed. Null: none is installed.
     */
    fun betterSpeech(): Pair<SpeechVariant, String>? {
        val mm = models ?: return null
        val lang = model.cues.map { it.src }.filter { it == "he" || it == "ar" || it == "ru" || it == "fa" }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return null
        val families = if (lang == "he") listOf(SpeechModel.HEBREW, SpeechModel.MULTILINGUAL) else listOf(SpeechModel.MULTILINGUAL)
        for (m in families) for (tier in listOf(SpeechTier.ACCURATE, SpeechTier.STANDARD)) {
            val v = SpeechVariant.of(m, tier) ?: continue
            if (mm.isReady(v) && com.elad.faceblur.subs.TierRules.canHold(v, mm.ramBytes, 0L, true)) return v to lang
        }
        return null
    }

    /** A long run waiting for "Continue" (see [LongVideoPolicy]): the card shows it before Create. */
    var longWarn by mutableStateOf<LongVideoPolicy.Verdict.Warn?>(null)
        private set
    private var longWarnStart: (() -> Unit)? = null

    fun confirmLongRun() {
        val go = longWarnStart
        longWarn = null
        longWarnStart = null
        go?.invoke()
    }

    fun dismissLongRun() {
        longWarn = null
        longWarnStart = null
    }

    /** What the policy says about a subtitle run of this video with the model at [modelPath] (reads the disk: off the main thread). */
    private fun longVideoVerdict(ctx: Context, modelPath: String): LongVideoPolicy.Verdict {
        val audioSec = session.info.durationMs / 1000
        // A sound already decoded needs no space.
        val have = liveSound() != null || com.elad.faceblur.subs.AudioDecoder.cachedFile(ctx, session.info.uri) != null
        val free = if (have) Long.MAX_VALUE else runCatching { com.elad.faceblur.subs.AudioDecoder.soundDir(ctx).also { it.mkdirs() }.usableSpace }.getOrDefault(Long.MAX_VALUE)
        return LongVideoPolicy.check(audioSec, speedFor(modelPath), free)
    }

    /** "5 h 10 min", "3 h", "40 min" (rounded to the minute). */
    fun durText(sec: Long): String {
        val (h, m) = LongVideoPolicy.hm(sec)
        return when {
            h == 0 -> t("%d דק׳").format(m)
            m == 0 -> t("%d ש׳").format(h)
            else -> t("%d ש׳ ו-%d דק׳").format(h, m)
        }
    }

    /** The message of a refused run: the reason, the limit and this video's own number. */
    private fun blockNotice(b: LongVideoPolicy.Verdict.Block): String = when (b.reason) {
        LongVideoPolicy.Reason.AUDIO_TOO_LONG ->
            t("הסרטון הוא %s. המקסימום ליצירת כתוביות הוא כ-%s.").format(durText(b.audioSec), durText(b.limitSec))
        LongVideoPolicy.Reason.ESTIMATE_TOO_LONG ->
            t("הסרטון הוא %s. במכשיר הזה אפשר ליצור כתוביות לכ-%s לכל היותר.").format(durText(b.audioSec), durText(b.limitSec))
        LongVideoPolicy.Reason.STORAGE ->
            t("אין מספיק מקום פנוי באחסון לעיבוד הקול של הסרטון: צריך %d MB, פנוי %d MB").format(b.needBytes shr 20, b.freeBytes shr 20)
    }

    /** True while subtitles or speakers are being made (a model download goes on by itself). */
    val subsBusy get() = subsProgress != null || speakersProgress != null

    /**
     * Work a template waits for: subtitles, speakers, loudness, cuts, finding the people, measuring the camera's motion.
     * Face detection is not in it (it runs beside the editing and the template's other steps; see [awaitDetection]).
     */
    val busy get() = subsBusy || loudnessBusy || cutBusy || splitJob.active || segmentProgress != null || stabilizeProgress != null

    /** Suspends until the background work ([busy]) is done: for a template applied with no editor on screen. */
    suspend fun awaitIdle(timeoutMs: Long = IDLE_TIMEOUT_MS) {
        val start = android.os.SystemClock.elapsedRealtime()
        // The hour counts only while no subtitle run goes on (a subtitle run of a long video has its own, longer limit).
        var quietSince = start
        while (busy) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (subsBusy) quietSince = now
            if (now - quietSince > timeoutMs || now - start > SUBS_IDLE_TIMEOUT_MS.coerceAtLeast(timeoutMs)) {
                // Don't hang a batch forever: stop what runs and say so (a failure, not a cancellation).
                cancelSubtitles()
                cancelMotion()
                stopSplit()
                throw com.elad.faceblur.pipeline.WorkTimeoutException()
            }
            kotlinx.coroutines.delay(120)
        }
    }

    /** The app's context (null in tests that have none). */
    val context: Context? get() = appContext

    /** Whether new subtitles are translated, for this session only (a template's choice; not remembered). */
    fun setTranslateTransient(v: Boolean, target: String? = null) {
        translateOnCreate = v
        if (v) {
            translateTo = target?.takeIf { SubLanguages.translatable(it) }
            translateAuto = target.isNullOrEmpty()
            translationOff = target == SubLanguages.NONE
        }
    }

    /** A template or a batch that translates with no language picked: it translates nothing, also over translations already there. */
    private var translationOff = false

    /** Its run is over: what the person makes from here goes by what the menu shows. */
    fun endTemplateTranslation() { translationOff = false }

    /** Why the [lines] new subtitles that should be translated can't be (null: they can, or none should). */
    internal fun untranslatable(lines: Int): String? = when {
        !translateOnCreate || translateAuto -> null
        translateTo == null -> t("לא נבחרה שפת תרגום")
        translateTo == spokenLanguage -> t("נוצרו %d כתוביות, בלי תרגום: צריך לבחור שפה אחרת משפת הדיבור.").format(lines)
        else -> null
    }

    /** Transcribes the video with [m] (downloaded) at [tier] and fills the subtitles. */
    fun generateSubtitles(m: SpeechModel, lang: String? = null, tier: SpeechTier = SpeechTier.STANDARD) {
        val v = SpeechVariant.of(m, tier, SubLanguages.speechCode(lang)) ?: SpeechVariant.of(m, SpeechTier.STANDARD) ?: return
        val path = models?.file(v)?.takeIf { models.isReady(v) }?.absolutePath ?: return
        generateSubtitles(path, if (m == SpeechModel.HEBREW) m.language else SubLanguages.speechCode(lang))
    }

    /** Seconds of work per second of sound to expect with the model file at [path]: learned for it, else the Standard speed times its size factor. */
    private fun speedFor(path: String): Float {
        val mm = models ?: return 0.6f
        return SpeechVariant.ofFile(java.io.File(path).name)?.let { mm.expectedSpeed(it) } ?: mm.speed(path)
    }

    fun generateSubtitles(modelPath: String, lang: String, resume: Boolean = false, background: Boolean = true) {
        translationNote = null
        translationNeedsPack = false
        val ctx = appContext ?: return
        if (playing) pauser()
        // The limits hold for every start (the sheet, a resume, a template); the storage is checked by the sheet and by the decode itself. The warning is only the sheet's: it asks before it starts.
        (LongVideoPolicy.check(session.info.durationMs / 1000, speedFor(modelPath)) as? LongVideoPolicy.Verdict.Block)?.let { notice = blockNotice(it); return }
        subsJob?.cancel()
        resumeInfo = null
        subsProgress = SubtitleEngine.Stage.AUDIO to 0f
        if (detectionRunning && lowMemory(ctx)) {
            // Both would not fit in memory: the speech run starts when the detection is done (stopping the subtitles stops the wait).
            // (ATOMIC: the finally runs even if the wait is stopped before it starts.)
            subsJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
                val me = coroutineContext[Job]
                var handedOver = false
                try {
                    awaitDetection()
                    ensureActive()
                    handedOver = true
                    generateSubtitles(modelPath, lang, resume, background)
                } finally {
                    // Stopped while it waited: nothing is running, and nothing may go on saying it is.
                    if (!handedOver && subsJob === me) subsProgress = null
                }
            }
            return
        }
        // The run is the app's (SubtitleJobs, kept alive by a foreground service): closing or leaving the editor does not stop it.
        val job = SubtitleJobs.start(
            ctx,
            SubtitleJobs.Request(
                session.info.uri, modelPath, lang,
                speed = speedFor(modelPath),
                resume = resume,
                onSpeed = { v -> models?.learnSpeed(modelPath, v) },
                projectId = projectIdOf(),
                background = background,
            ),
        )
        if (job == null) {
            subsProgress = null
            notice = t("כתוביות של סרטון אחר עדיין נוצרות. אפשר לעצור אותן ולהתחיל כאן.")
            return
        }
        watch(job)
    }

    /** The run this editor watches, if any. */
    private var watched: SubtitleJobs.Job? = null

    /** Goes on watching a subtitle run of this video that was started before this editor opened (or while it was closed), and looks for a journal to continue. Call once, when the editor opens. */
    fun attachSubtitleJob() {
        val job = SubtitleJobs.forVideo(session.info.uri)
        // The run's sound is this video's (also when it ended while the editor was closed): the project saves its name, so deleting the project deletes it.
        job?.key?.let { lastSoundKey = it }
        if (job != null && job.status != SubtitleJobs.Status.STOPPED && job.status != SubtitleJobs.Status.FAILED) {
            subsProgress = job.stage to job.progress
            watch(job)
        } else {
            job?.let { SubtitleJobs.consume(it) }
            refreshResume()
        }
    }

    /** The project of this video, for the notification of a finished run to open (set by the screen that holds the project). */
    var projectIdOf: () -> String? = { null }

    /** Watches [job]: shows its progress; when it ends, sets the subtitles (or says why not). Its own coroutine, so it can be cancelled without stopping the run. */
    private fun watch(job: SubtitleJobs.Job) {
        val ctx = appContext ?: return
        subsJob?.cancel()
        watched = job
        subsJob = scope.launch {
            try {
                while (job.running) {
                    job.key?.let { lastSoundKey = it }
                    subsProgress = job.stage to job.progress
                    subsChunks = if (job.chunks > 1) job.chunk to job.chunks else null
                    kotlinx.coroutines.delay(200)
                }
                job.key?.let { lastSoundKey = it }
                job.error?.let { throw it }
                if (job.status == SubtitleJobs.Status.STOPPED) {
                    refreshResume()
                    notice = t("העיבוד נעצר. אפשר להמשיך מאיפה שעצר.")
                    return@launch
                }
                val r = job.result ?: return@launch
                // Keep the transcription even if translating fails or is stopped.
                splitJob.cancel()
                // The language of the translations these lines replace.
                val translatedInto = documentTarget(null)
                model.setSentences(r.lines.map { NewCue(it.startMs, it.endMs, it.he, it.en, it.src, it.words) })
                split = SplitRule()
                splitApplied = split
                sync()
                // The subtitles are set: the run is done with, and so is its journal.
                SubtitleJobs.consume(job)
                job.key?.let { k -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SubtitleJobs.journal(ctx).delete(k) } }
                if (r.lines.isEmpty()) {
                    notice = t("לא נמצא דיבור בסרטון")
                    return@launch
                }
                if (!sidePanels) subsSheet = false
                // None was picked and the menu showed the old translations' language: the new lines get it (not remembered).
                if (translateOnCreate && !translateAuto && !translationOff && translateTo == null) translateTo = translatedInto
                val why = untranslatable(r.lines.size)
                if (why != null) {
                    // The note too: a template's or batch's video gives it as the reason.
                    translationNote = why
                    notice = why
                } else if (translateOnCreate) {
                    notice = t("נוצרו %d כתוביות. מתרגם…").format(r.lines.size)
                    translateMissing()
                } else {
                    notice = t("נוצרו %d כתוביות. אפשר לערוך כל אחת בהקשה.").format(r.lines.size)
                }
            } catch (e: SubtitleEngine.NoAudioException) {
                notice = t("אין קול בסרטון")
            } catch (e: com.elad.faceblur.subs.AudioDecoder.TooLongException) {
                notice = t("הסרטון ארוך מדי ליצירת כתוביות במכשיר הזה")
            } catch (e: com.elad.faceblur.subs.NotEnoughMemoryException) {
                notice = t("אין מספיק זיכרון ליצירת כתוביות במכשיר הזה")
            } catch (e: com.elad.faceblur.subs.AudioDecoder.NotEnoughStorageException) {
                notice = storageNotice(e)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.elad.faceblur.models.ModelMissing) {
                notice = t("כדי ליצור כתוביות צריך את מודל הדיבור")
            } catch (e: SubtitleEngine.ModelLoadException) {
                // The model file did not load. Never another model by itself (a run in another language must not change model): if it was the
                // Hebrew Accurate one and the Standard one is installed, the message says so and the user decides.
                val failed = SpeechVariant.ofFile(java.io.File(job.request.modelPath).name)
                val std = SpeechVariant.HE_STANDARD
                notice = t("יצירת הכתוביות נכשלה: %s").format(e.message ?: e.javaClass.simpleName) +
                    if (failed == SpeechVariant.HE_ACCURATE && models?.isReady(std) == true) " " + t("אפשר לנסות את המודל הרגיל.") else ""
            } catch (e: Exception) {
                notice = t("יצירת הכתוביות נכשלה: %s").format(e.message ?: e.javaClass.simpleName)
            } finally {
                if (job.status != SubtitleJobs.Status.RUNNING) SubtitleJobs.consume(job)
                if (watched === job) watched = null
                subsProgress = null
                subsChunks = null
                sync()
            }
        }
    }

    /** Chunks done and in all of the subtitle run being watched (null: a short video, one pass). */
    var subsChunks by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** An interrupted run of this video that can go on (see [refreshResume]). */
    class ResumeInfo(val percent: Int, val model: SpeechVariant, val lang: String)

    var resumeInfo by mutableStateOf<ResumeInfo?>(null)
        private set

    /**
     * Looks for the journal of an interrupted run of this video that is still good: the same video (it opens, same key), the same
     * model file, the same plan numbers. A journal that is not good is deleted (start over). Sets [resumeInfo].
     */
    fun refreshResume() {
        val ctx = appContext ?: return
        val mm = models ?: return
        scope.launch {
            val info = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val journal = SubtitleJobs.journal(ctx)
                    journal.sweep(keep = com.elad.faceblur.subs.SoundCleanup.inUse())
                    val key = com.elad.faceblur.subs.AudioDecoder.fileKey(ctx, session.info.uri) ?: return@runCatching null
                    val job = journal.read(key) ?: return@runCatching null
                    val m = SpeechVariant.ofFile(job.model)
                    val file = m?.let { mm.file(it) }?.takeIf { m != null && mm.isReady(m) }
                    val opens = runCatching { ctx.contentResolver.openFileDescriptor(session.info.uri, "r")?.use { true } ?: false }.getOrDefault(false)
                    val v = journal.verdict(job, com.elad.faceblur.subs.SubtitleJournal.Now(key, opens, file?.name, file?.length() ?: 0L, com.elad.faceblur.subs.ChunkPlan.constants))
                    if (v != com.elad.faceblur.subs.SubtitleJournal.Verdict.OK || m == null) { journal.delete(key); return@runCatching null }
                    val done = journal.readChunks(key)
                    if (done.isEmpty()) { journal.delete(key); return@runCatching null }
                    ResumeInfo(journal.percent(job, done), m, job.lang)
                }.getOrNull()
            }
            if (subsProgress == null) resumeInfo = info
        }
    }

    /** "Continue": goes on from the journal, with the model and language it was made with. */
    fun continueSubtitles() {
        val info = resumeInfo ?: return
        val path = models?.file(info.model)?.takeIf { models.isReady(info.model) }?.absolutePath ?: return
        generateSubtitles(path, info.lang, resume = true)
    }

    /** "Start over": the journal is deleted. */
    fun discardResume() {
        val ctx = appContext ?: return
        resumeInfo = null
        scope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.elad.faceblur.subs.AudioDecoder.fileKey(ctx, session.info.uri)?.let { SubtitleJobs.journal(ctx).delete(it) }
            }
        }
    }

    /** Why the last translation left subtitles untranslated, for a template's notes; null: it didn't. */
    var translationNote: String? = null
        private set

    /**
     * This video's own choice of which subtitles are shown, over the export options' (never written to the user's default):
     * what a translation arrived to, what the person picked since, or a template's. Null: the options'. Kept with the project.
     */
    var subsShow by mutableStateOf<SubLang?>(null)

    /** The person picked [subsShow] while the video had a translation: "as spoken" then stays through later ones. */
    var subsPicked by mutableStateOf(false)

    /** The export options' choice without [subsShow] (the screen sets it: a template's or the user's own). */
    var baseSubs: () -> SubLang = { prefs?.export?.subs ?: SubLang.ORIGINAL }

    /** False while a template runs: its translation doesn't change what is burned in. */
    var showNewTranslations = true

    /** [base] as this video shows it. */
    fun shownExport(base: ExportOptions): ExportOptions = subsShow?.let { base.copy(subs = it) } ?: base

    /** The export options changed to [v] on this video's screens (they were [base] under [shownExport]): what to keep in [base]'s place. */
    fun changedExport(v: ExportOptions, base: ExportOptions): ExportOptions {
        if (v.subs == shownExport(base).subs) return v.copy(subs = base.subs)
        if (subsShow != null || hasTranslation) subsShow = v.subs
        if (hasTranslation) subsPicked = true
        return v
    }

    /**
     * A translation the person asked for put lines in: "as spoken" becomes "both", unless they picked it, and what shows
     * is kept as this video's choice. Returns what to add to the notice.
     */
    private fun showTranslation(): String? {
        var shown = subsShow ?: baseSubs()
        if (shown == SubLang.ORIGINAL && !subsPicked) shown = SubLang.BOTH
        subsShow = shown
        if (shown == SubLang.NONE) return t("התרגום לא מוצג בסרטון, כי נבחר \"בלי\" כתוביות. אפשר לשנות בלוח הכתוביות, תחת \"כתוביות בסרטון המיוצא\".")
        return null
    }

    /** The last translation failed for want of its pack (waiting for Wi-Fi, or not downloaded): the panel offers to download it. */
    var translationNeedsPack by mutableStateOf(false)
        private set

    /** False in a batch, and in a template applied without its pack: both asked about it when they started. */
    var askForTranslationPacks = true

    /** What needs translating now (see [EditModel.translationJobs]). */
    private fun jobs() = model.translationJobs(audio.maskWords)

    /** Sentences with a spoken text and no translation yet. */
    val untranslatedCount get() = jobs().count { !it.overwrites }

    /** Sentences whose translation is hidden over bleeped words (they translate again from the masked text). */
    val staleCount get() = jobs().count { it.overwrites }

    private var persianVersion = -1
    private var persianDocumentNow = false

    /** [EditModel.isPersian], with the document's decision worked out once per [version]. */
    fun isPersian(c: Cue): Boolean {
        val v = version
        if (v != persianVersion) {
            persianDocumentNow = model.persianDocument()
            persianVersion = v
        }
        return model.isPersian(c, persianDocumentNow)
    }

    /** Whether [c]'s translation is hidden in the video: it may carry a bleeped word (see [EditModel.translationShown]). */
    fun translationHidden(c: Cue) = c.otherText.isNotBlank() && !model.translationShown(c, audio.maskWords)

    /** A line editor's Save: its draft, one undo step. */
    fun saveLine(draft: EditModel.LineDraft) {
        if (model.saveDraft(draft)) sync()
    }

    /** Split from a line editor: the draft is saved and split before word [k], in one undo step. False: it can't be split there. */
    fun saveAndSplit(draft: EditModel.LineDraft, k: Int): Boolean {
        val done = model.saveThen(draft) { model.splitCueAtWord(draft.id, k) >= 0 }
        sync()
        if (!done) notice = t("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
        return done
    }

    /** Merge from a line editor, with the one before or after: the draft is saved and merged, in one undo step. */
    fun saveAndMerge(draft: EditModel.LineDraft, previous: Boolean) {
        model.saveThen(draft) { if (previous) model.mergeWithPrevious(draft.id) else model.mergeWithNext(draft.id) }
        sync()
    }

    // ------------------------------------------------------------------ one sentence ("Translate" under a line edited by hand)

    /** What the "Translate" button of a subtitle's line does now. */
    enum class LineTranslate {
        /** Nothing to translate: no button. */
        HIDDEN,
        READY,
        RUNNING,

        /** Another subtitle or translation job runs. */
        BLOCKED,
    }

    /** The sentence (group) being translated by its own button. */
    private var translatingGroup by mutableStateOf<Int?>(null)

    /** "Translate" on one line with no language chosen: the question of which is open, for speech in this one. */
    var askTargetFrom by mutableStateOf<String?>(null)
        private set

    fun closeTargetAsk() { askTargetFrom = null }

    /** [draft]: what a line editor holds that is not saved yet. */
    fun lineTranslate(id: Int, draft: EditModel.LineDraft? = null): LineTranslate {
        val c = model.cue(id) ?: return LineTranslate.HIDDEN
        if (!hasTranslation) return LineTranslate.HIDDEN
        if (translatingGroup == c.group && subsProgress != null) return LineTranslate.RUNNING
        if (draft == null && c.group in autoTranslate.coming) return LineTranslate.RUNNING
        val needs = if (draft == null) model.needsTranslation(id, audio.maskWords) else model.withDraft(draft) { model.needsTranslation(id, audio.maskWords) } == true
        return when {
            !needs -> LineTranslate.HIDDEN
            subsBusy -> LineTranslate.BLOCKED
            else -> LineTranslate.READY
        }
    }

    /** Translates the sentence of subtitle [id] again, from its masked text; one undo step brings the old translation back. */
    fun translateLine(id: Int) {
        val job = model.sentenceJob(id, audio.maskWords) ?: return
        val pick = model.translationTarget(job, translateTo, translateAuto)
        if (pick == null) {
            askTargetFrom = model.sourceLanguage(job)
            return
        }
        translateSentence(job, pick) { out ->
            if (model.fillAsStep(job, out, audio.maskWords)) sync()
        }
    }

    /**
     * The same for a line editor's [draft]: [onDone] gets the translation, for the draft (nothing is changed here), or why there is none.
     * Returns the run, for the editor to cancel when it closes; null when none started.
     */
    fun translateDraft(draft: EditModel.LineDraft, onDone: (EditModel.Fill?, String?) -> Unit): Job? {
        val mask = audio.maskWords
        val job = model.withDraft(draft) { model.sentenceJob(draft.id, mask) } ?: return null
        val pick = model.withDraft(draft) { model.translationTarget(job, translateTo, translateAuto) }
        if (pick == null) {
            askTargetFrom = model.sourceLanguage(job)
            return null
        }
        return translateSentence(job, pick, { onDone(null, it) }) { out ->
            model.withDraft(draft) { model.fillOf(job, out) }?.let { onDone(it, null) }
        }
    }

    /** One sentence through the engine, as [translateMissing] does them all: it asks about a missing pack, then goes on by itself. */
    private fun translateSentence(job: EditModel.TranslationJob, pick: String, onFailed: (String) -> Unit = {}, onLine: (String) -> Unit): Job? {
        val ctx = appContext ?: return null
        if (subsJob?.isActive == true) return null
        translatingGroup = job.group
        subsProgress = SubtitleEngine.Stage.TRANSLATE to 0f
        // (Atomic: a run cancelled before it starts still takes its progress down.)
        return scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            try {
                val skipped = SubtitleEngine.translateLines(
                    ctx,
                    listOf(job.pair),
                    listOf(job.src),
                    pick,
                    { st, p -> main.post { if (subsProgress != null) subsProgress = st to p } },
                    true,
                    model.persianDocument(),
                ) { _, he, en ->
                    val out = if (job.pair.first.isBlank()) he else en
                    main.post { if (translatingGroup == job.group) onLine(out) }
                }
                // The post above, before the run is over.
                kotlinx.coroutines.suspendCancellableCoroutine<Unit> { c -> main.post { c.resumeWith(Result.success(Unit)) } }
                if (skipped > 0) {
                    notice = TranslationNotes.skipped(skipped)
                    onFailed(TranslationNotes.skipped(skipped))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val why = translationFailed(e)
                notice = why
                onFailed(why)
                android.util.Log.w("FaceBlur", "translation failed", e)
            } finally {
                translatingGroup = null
                subsProgress = null
                sync()
            }
        }.also { subsJob = it }
    }

    /** "I checked, show it" under a hidden translation. */
    fun approveTranslation(id: Int) {
        if (model.approveTranslation(id, audio.maskWords)) sync()
    }

    /** Translates the subtitles that have only one language (again, after a failure). */
    fun translateSubtitles() {
        if (subsJob?.isActive == true || jobs().isEmpty()) return
        subsJob = scope.launch {
            try {
                // Always a tap: it asks about the pack, also after a batch's or a template's run.
                translateMissing(ask = true)
            } finally {
                subsProgress = null
                sync()
            }
        }
    }

    /** Whole sentences translate better than pieces of them: one per group. */
    private suspend fun translateMissing(ask: Boolean = askForTranslationPacks) {
        // Read once: a template's run may end while this translation is still unwinding.
        val show = showNewTranslations
        translationNote = null
        translationNeedsPack = false
        // Lines that really got a translation (not one with no letters, kept as it is), and those that came too late.
        var done = 0
        var filled = 0
        val dropped = ArrayList<Int>()
        val todo = jobs()
        val ctx = appContext ?: return
        if (todo.isEmpty()) {
            // Persian speech with "add translation": say why there is none.
            val persian = model.persianDocument()
            if (model.cues.any { it.otherText.isBlank() && model.isPersian(it, persian) }) {
                // The note too: a template's or batch's video gives it as the reason.
                translationNote = TranslationNotes.persian()
                notice = translationNote
            }
            return
        }
        // What the menu shows as chosen; null only for the old automatic.
        val target = if (translateAuto) null else chosenTarget(spokenLanguage)
        if (!translateAuto && target == null) {
            translationNote = t("לא נבחרה שפת תרגום")
            notice = translationNote
            return
        }
        subsProgress = SubtitleEngine.Stage.TRANSLATE to 0f
        // Translations that were typed by hand and are hidden get replaced: one step brings them back.
        if (todo.any { it.overwrites }) model.beginTranslationBatch()
        try {
            val skipped = SubtitleEngine.translateLines(
                ctx,
                todo.map { it.pair },
                todo.map { it.src },
                target,
                { st, p -> main.post { if (subsProgress != null) subsProgress = st to p } },
                ask,
                // Only the lines that need it are sent: Arabic or Persian is decided by all of them.
                model.persianDocument(),
            ) { i, he, en ->
                val job = todo[i]
                val out = if (job.pair.first.isBlank()) he else en
                if (out != job.source) done++
                main.post {
                    if (model.fillIfUnchanged(job, out, audio.maskWords)) {
                        filled++
                        sync()
                    } else dropped += job.group
                }
            }
            // The posts above, before their drops are counted.
            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { c -> main.post { c.resumeWith(Result.success(Unit)) } }
            // (A sentence that was deleted, or got a translation by hand, was not left in the spoken language.)
            val left = skipped + jobs().count { it.group in dropped }
            translationNote = if (left > 0) TranslationNotes.skipped(left) else null
            val hidden = if (show && filled > 0) showTranslation() else null
            notice = listOfNotNull(translationNote ?: t("הכתוביות מוכנות: %d. אפשר לערוך כל אחת בהקשה.").format(model.cues.size), hidden).joinToString(" ")
        } catch (e: kotlinx.coroutines.CancellationException) {
            translationNote = TranslationNotes.stopped(partly = done > 0)
            val hidden = if (show && filled > 0) showTranslation() else null
            notice = listOfNotNull(t("התרגום נעצר. אפשר להמשיך מתפריט הכתוביות."), hidden).joinToString(" ")
            throw e
        } catch (e: Exception) {
            val hidden = if (show && filled > 0) showTranslation() else null
            notice = listOfNotNull(translationFailed(e), hidden).joinToString(" ")
            val reason = (e as? Translator.Failed)?.reason
            translationNeedsPack = reason == Translator.Reason.WIFI || reason == Translator.Reason.NOT_DOWNLOADED
            translationNote = TranslationNotes.failed(reason, partly = done > 0)
            android.util.Log.w("FaceBlur", "translation failed", e)
        }
    }

    private fun translationFailed(e: Exception): String = when ((e as? Translator.Failed)?.reason) {
        Translator.Reason.OFFLINE -> t("אין חיבור לאינטרנט להורדת חבילת התרגום. ההורדה תתחיל כשיהיה חיבור, ואז אפשר לתרגם מתפריט הכתוביות.")
        Translator.Reason.WIFI -> t("חבילת התרגום ממתינה ל-Wi-Fi. אחרי שתרד אפשר לתרגם מתפריט הכתוביות.")
        Translator.Reason.NOT_DOWNLOADED -> t("כדי לתרגם צריך להוריד את חבילת התרגום. אפשר לנסות שוב מתפריט הכתוביות.")
        Translator.Reason.DOWNLOAD -> t("הורדת חבילת התרגום לא הצליחה. אפשר לנסות שוב מתפריט הכתוביות.")
        else -> t("התרגום לא הצליח. אפשר לנסות שוב מתפריט הכתוביות.")
    }

    /** Re-cuts the subtitles (from their whole sentences, so nothing is lost). */
    /** Puts back a saved project's choices (no edits recorded). */
    fun restore(rule: SplitRule, audio: AudioEdit, frame: Int, background: Background = Background(), stabilize: Int = 0, timing: SubTiming = SubTiming()) {
        splitJob.cancel()
        split = rule
        splitApplied = rule
        changeTiming(timing)
        this.audio = audio
        if (stabilize > 0) chooseStabilize(stabilize)
        this.background = background
        bgState.background = background
        this.frame = frame.coerceIn(0, max(0, frameCount - 1))
        sync()
    }

    // ------------------------------------------------------------------ voice

    fun changeAudio(a: AudioEdit) {
        if (a == audio) return
        val masking = a.maskWords != audio.maskWords
        audio = a
        if (masking) {
            autoTranslate.review()
            version = model.version
        }
        dspVersion = -1
        rebuildVoice()
        voiceApplier()
    }

    /** The sound file whose read for the bleep levels failed (see [rebuildVoice]). */
    @Volatile private var levelsFailedFor: com.elad.faceblur.subs.PcmFile? = null

    private fun rebuildVoice() {
        if (dspVersion == model.version) return
        dspVersion = model.version
        val b = model.bleeps.map { (x, y) -> longArrayOf(x, y) }
        // Only sounds already decoded; the others are decoded in the background, then this runs again.
        val ctx = appContext
        val missing = model.sfx.map { it.sound }.distinct().filter { SfxLibrary.peek(it) == null }
        if (ctx != null && missing.isNotEmpty()) {
            scope.launch {
                withContext(Dispatchers.IO) { for (id in missing) SfxLibrary.load(ctx, id) }
                dspVersion = -1
                rebuildVoice()
            }
        }
        val sfx = model.sfx.mapNotNull { c -> SfxLibrary.peek(c.sound)?.let { SfxPlay(c.startMs * 1000, it, c.gain) } }
        val cuts = model.removed.map { (x, y) -> longArrayOf(x, y) }
        // Each beep as loud as the speech it replaces: needs the sound decoded (once, kept; until then the fallback level).
        val needLevels = audio.tone && b.isNotEmpty()
        // A sound that can't be read (an IOException) is the fallback level, as when it was never decoded: never a crash; a file that failed is not read again until it changes.
        val levels = if (needLevels) liveSound()?.let { s ->
            if (s === levelsFailedFor) null else try {
                BleepLevel.levels(s, b, audio.gain)
            } catch (e: java.io.IOException) {
                android.util.Log.w("ONIT", "bleep levels: the sound could not be read, beeps use the fallback level", e)
                levelsFailedFor = s
                null
            }
        } else null
        if (needLevels && levels == null && liveSound() == null && !levelsBusy && levelTries < 2 && ctx != null) {
            // One decode at a time; a failure (a busy decoder) or a video with no sound counts as a try, and there are two.
            levelsBusy = true
            scope.launch {
                val ok = try {
                    withContext(Dispatchers.IO) {
                        runCatching { ensureSound(ctx, { isActive }) }.onFailure { android.util.Log.w("ONIT", "bleep levels: decode failed", it) }.getOrNull() != null
                    }
                } finally {
                    levelsBusy = false
                }
                if (!ok) levelTries++
                dspVersion = -1
                rebuildVoice()
            }
        }
        voiceDsp = VoiceDsp(
            b, audio.voice, audio.tone, pitchAfter = audio.voice.pitch, sfx = sfx,
            denoise = audio.denoise, enhance = audio.enhance, gain = audio.gain, cuts = cuts, bleepLevels = levels,
        ).takeIf { it.active }
    }

    // ------------------------------------------------------------------ the strip's tasks

    /** The sound is being read, measured or searched for silences (the strip's "sound" task). */
    val soundBusy get() = loudnessBusy || cutBusy || levelsBusy

    /** A subtitle run that waits for the face detection (a low-memory phone runs one of them at a time). */
    val subsWaitForFaces get() = subsProgress?.first == SubtitleEngine.Stage.AUDIO && findFacesProgress != null && watched == null

    /** A detection that waits for a subtitle run to end, on a low-memory phone. */
    val detectWaitsForSpeech get() = findFacesProgress == 0f && watched?.running == true && appContext?.let { lowMemory(it) } == true

    /** A detection that waits for the people pass to end. */
    val detectWaitsForPeople get() = findFacesProgress == 0f && segmentProgress != null

    /** A detection that waits for a blur being followed to end. */
    val detectWaitsForFollow get() = findFacesProgress == 0f && trackingProgress != null

    /** A template's processing, while it runs (the job, and which step it is at). */
    var templateJob by mutableStateOf<Job?>(null)
    var templateStep by mutableStateOf<String?>(null)

    /** Undoes what the template's running step started (never what the user started). */
    private var stepStop: (() -> Unit)? = null

    /**
     * One step of a template: [block] starts the work and waits for it. If the template is cancelled meanwhile, [stop] undoes what the
     * step started. The work runs in its own coroutines, so cancelling the waiting alone would let it land afterwards.
     */
    internal suspend fun <T> templateStepRun(stop: () -> Unit, block: suspend () -> T): T {
        stepStop = stop
        try {
            return block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (stepStop === stop) stopStep()
            throw e
        } finally {
            if (stepStop === stop) stepStop = null
        }
    }

    private fun stopStep() {
        val stop = stepStop
        stepStop = null
        stop?.invoke()
    }

    /** The template's processing stops, its running step's work too, at once (before that work could land); what earlier steps did stays. */
    fun endTemplate() {
        val job = templateJob
        templateJob = null
        templateStep = null
        stopStep()
        job?.cancel()
    }

    /** The editor goes: the template ends with it, and what it started is left as closing the editor leaves it (a subtitle run goes on). */
    fun forgetTemplate() {
        stepStop = null
        templateJob = null
        templateStep = null
    }

    /** The strip's Cancel on a template. */
    fun stopTemplate() {
        if (templateJob == null) return
        endTemplate()
        notice = t("התבנית בוטלה")
    }

    /** The strip's Cancel, per card: each stops its own task and nothing else (the model download is not this video's: see TaskStatus.kt). */
    internal fun stopTask(stop: TaskStop) {
        when (stop) {
            TaskStop.DETECTION -> cancelFindFaces()
            TaskStop.GROUPING -> cancelGroupFaces()
            TaskStop.TRACKING -> cancelTracking()
            TaskStop.TEMPLATE -> stopTemplate()
            TaskStop.PEOPLE -> cancelFindPeople()
            // (Choosing "off" stops the pass, as the web's Cancel.)
            TaskStop.MOTION -> chooseStabilize(0)
            TaskStop.SUBTITLES -> stopSubtitleRun()
            TaskStop.SPEAKERS -> cancelSpeakers()
            TaskStop.DOWNLOAD -> Unit
        }
    }

    /** For the tests: [job] stands for the running task that [stop] cancels. */
    internal fun standIn(stop: TaskStop, job: Job) {
        when (stop) {
            TaskStop.DETECTION -> findJob = job
            TaskStop.GROUPING -> peopleJob = job
            TaskStop.TRACKING -> trackJob = job
            TaskStop.TEMPLATE -> templateJob = job
            TaskStop.PEOPLE -> segmentJob = job
            TaskStop.MOTION -> motionJob = job
            TaskStop.SUBTITLES -> subsJob = job
            TaskStop.SPEAKERS -> speakersJob = job
            TaskStop.DOWNLOAD -> Unit
        }
    }

    /** For the tests: the video's sound, as if it had been decoded. */
    internal fun holdSound(sound: PcmFile) {
        soundFile = sound
    }

    // ------------------------------------------------------------------ voice cleanup

    /** Measuring the loudness (for "social-media level"). */
    var loudnessBusy by mutableStateOf(false)
        private set

    /** 0 off, 1 light, 2 medium, 3 strong. */
    fun setDenoise(level: Int) = changeAudio(audio.copy(denoise = level.coerceIn(0, 3)))

    fun setEnhance(on: Boolean) = changeAudio(audio.copy(enhance = on))

    /** Turns the loudness levelling on (measuring the video once) or off. */
    fun setLoud(on: Boolean) {
        startLoud(on)
    }

    /** [setLoud]; returns the measurement this call started (null: none, also when one already runs). */
    internal fun startLoud(on: Boolean): Job? {
        if (!on) {
            changeAudio(audio.copy(loud = false))
            return null
        }
        if (audio.gainDb != 0f) {
            changeAudio(audio.copy(loud = true))
            return null
        }
        val ctx = appContext ?: return null
        if (loudnessBusy) return null
        loudnessBusy = true
        // ATOMIC: the finally runs (the busy flag is cleared) even if cancelled before it starts.
        return scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            try {
                val (sound, ch) = try {
                    withContext(Dispatchers.IO) { ensureSound(ctx, { isActive }) to channelCount(ctx) }
                } catch (e: com.elad.faceblur.subs.AudioDecoder.NotEnoughStorageException) {
                    notice = storageNotice(e)
                    return@launch
                }
                // Read from the file in blocks and measured as a stream: no copy of the sound is held.
                val lufs = sound?.let { withContext(Dispatchers.Default) { com.elad.faceblur.audio.Loudness.measure(it, ch) } }
                // Cancelled: nothing is applied.
                ensureActive()
                if (lufs == null) {
                    notice = t("לא נמצא דיבור למדידה")
                } else {
                    val g = com.elad.faceblur.audio.Loudness.gainDb(lufs)
                    changeAudio(audio.copy(loud = true, gainDb = if (g == 0f) 0.01f else g))
                    notice = t("העוצמה: %s ← %s").format(ltr("%.1f LUFS".format(lufs)), ltr("%.1f LUFS".format(lufs + g)))
                }
            } finally {
                loudnessBusy = false
            }
        }
    }

    /** The video's sound as a file (mono, 16 kHz): made once, by the subtitles or by the first tool that needs it, and shared (silences, loudness, bleep levels, speakers, the export). */
    @Volatile private var soundFile: PcmFile? = null
        set(v) { if (v !== field) levelsFailedFor = null; field = v }
    /** A decode for the beeps' levels is running (only one at a time). */
    private var levelsBusy by mutableStateOf(false)
    /** How often that decode failed (a failed one gets one more try). */
    private var levelTries = 0
    /** The video's sound if it is already decoded here (an export reuses it). */
    val decodedSound: PcmFile? get() = liveSound()

    /** The name of this video's decoded sound file in the cache (also its journal's name), once it is known: saved in the project so deleting the project deletes the sound. */
    val soundKey: String? get() = soundFile?.file?.nameWithoutExtension ?: lastSoundKey
    @Volatile private var lastSoundKey: String? = null

    /** The editor was closed: its background decodes stop instead of writing a sound file nobody will delete. */
    @Volatile var closed = false
        private set

    fun markClosed() {
        closed = true
        engine.drop()
        splitJob.cancel()
        lastSoundKey?.let { com.elad.faceblur.subs.SoundCleanup.release(it) }
    }

    /** The held sound file if it is still on disk (the system may clear the cache meanwhile: then it is decoded again when needed). */
    private fun liveSound(): PcmFile? = soundFile?.takeIf { it.alive() }.also { if (it == null) soundFile = null }

    /** The sound file of the video: the one held, else the one in the cache, else decoded now (blocking; call it off the main thread). Null for a video with no sound. */
    private fun ensureSound(ctx: Context, isActive: () -> Boolean = { !closed }, onProgress: (Float) -> Unit = {}): PcmFile? {
        liveSound()?.let { return it }
        val x = com.elad.faceblur.subs.AudioDecoder.decodeToFile(ctx, session.info.uri, { isActive() && !closed }, onProgress)
        if (closed) { x?.let { com.elad.faceblur.subs.PcmFile.remove(it.file.parentFile!!, it.file.nameWithoutExtension) }; throw kotlinx.coroutines.CancellationException("editor closed") }
        soundFile = x
        lastSoundKey = x?.file?.nameWithoutExtension
        lastSoundKey?.let { com.elad.faceblur.subs.SoundCleanup.hold(it) }
        return x
    }

    /** The message for a sound that needs more free storage than the phone has. */
    private fun storageNotice(e: com.elad.faceblur.subs.AudioDecoder.NotEnoughStorageException) =
        t("אין מספיק מקום פנוי באחסון לעיבוד הקול של הסרטון: צריך %d MB, פנוי %d MB").format(e.needBytes * 3 / 2 shr 20, e.freeBytes shr 20)

    private fun channelCount(ctx: Context): Int = runCatching {
        val ex = android.media.MediaExtractor()
        try {
            ex.setDataSource(ctx, session.info.uri, null)
            (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) ?: 1
        } finally {
            ex.release()
        }
    }.getOrDefault(1)

    // ------------------------------------------------------------------ cuts

    /** Where a cut by hand starts (ms), while one is being marked. */
    var cutStartMs by mutableStateOf<Long?>(null)
    /** Finding silences / filler words. */
    var cutBusy by mutableStateOf(false)
        private set

    val cutCount get() = model.removed.size
    val cutTotalMs get() = model.removed.entries.sumOf { it.value - it.key }
    /** The cut stretch at the playhead, if it's in one. */
    val cutHere get() = model.cutAt(nowMs)

    /** Cuts the recording's word [k], or brings it back (a chip of an open line). */
    fun toggleCutRecorded(k: Int) {
        model.toggleCutRecorded(k)
        sync()
    }

    fun toggleCutLine(id: Int) {
        model.toggleCutLine(id)
        sync()
    }

    fun startCutHere() {
        pauser()
        cutStartMs = nowMs
    }

    fun endCutHere() {
        val a = cutStartMs ?: return
        val b = nowMs
        cutStartMs = null
        model.cut(min(a, b), max(a, b))
        sync()
    }

    fun restoreCutHere() {
        if (model.restoreCutAt(nowMs)) sync()
    }

    /**
     * The cut stretch (its start, ms) the user tapped on the timeline: its bar offers to bring it back. Only a tap opens it: the playhead
     * passing over a cut (scrubbing, playing) shows nothing, so the video never changes size then. Cleared by [deselect], by playing, and by a tap elsewhere.
     */
    var cutBarMs by mutableStateOf<Long?>(null)

    /** A seek of the full-screen preview: a frame inside a cut goes to the first kept frame after it (the export has no such frame). */
    fun seekKept(f: Int) {
        val c = f.coerceIn(0, frameCount - 1)
        if (!frameCut(c)) { seek(c); return }
        val to = keptFrameAfter(CutSkip.skipEndMs(model.removed, msAtRelUs(timeOf(c))))
        seek(if (to >= frameCount) lastKeptFrame() else to)
    }

    /** Where frame [f] is in the exported video (µs): its time less the cuts before it. */
    fun exportedUs(f: Int): Long {
        val ms = msAtRelUs(timeOf(f))
        var cut = 0L
        for ((a, b) in model.removed) if (ms > a) cut += (minOf(ms, b) - a)
        return (timeOf(f) - cut * 1000).coerceAtLeast(0L)
    }

    /** The exported video's length (µs). */
    fun exportedTotalUs(): Long = maxOf(session.info.durationMs * 1000 - cutTotalMs * 1000, exportedUs(frameCount - 1))

    /** Seeks to the exported video's time [us] (the first frame at or after it; a time that falls in a cut goes on to the kept time after it). */
    fun seekExportedUs(us: Long) {
        var lo = 0
        var hi = frameCount - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (exportedUs(mid) >= us) hi = mid else lo = mid + 1
        }
        seekKept(lo)
    }

    /** Whether the live blur is what the player shows (not outlines or solid shapes): it is available and its effect did not fail here. */
    val liveBlur get() = liveBlurRunning(previewAvailable, effectsLevel)

    /** Whether the bar's cut is still there (an undo or a restore elsewhere can remove it). */
    val cutBarOpen get() = cutBarMs?.let { model.removed.containsKey(it) } == true

    fun showCutBar(startMs: Long) {
        deselect()
        cutBarMs = startMs
    }

    /** Brings the bar's cut back (one undo step) and closes the bar. */
    fun restoreCutBar() {
        val ms = cutBarMs ?: return
        cutBarMs = null
        if (model.restoreCutStartingAt(ms)) sync()
    }

    fun clearCuts() {
        model.clearCuts()
        sync()
    }

    /**
     * Cuts the pauses longer than [minPauseMs] (keeping a breath at each side), found in the
     * sound's level; spoken words (when there are subtitles) are never cut.
     */
    fun cutSilences(minPauseMs: Long) {
        startCutSilences(minPauseMs)
    }

    /** [cutSilences]; returns the search this call started (null: none, also when one already runs). */
    internal fun startCutSilences(minPauseMs: Long): Job? {
        val ctx = appContext ?: return null
        if (cutBusy) return null
        cutBusy = true
        return scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            try {
                val sound = try {
                    withContext(Dispatchers.IO) { ensureSound(ctx, { isActive }) }
                } catch (e: com.elad.faceblur.subs.AudioDecoder.NotEnoughStorageException) {
                    notice = storageNotice(e)
                    return@launch
                }
                if (sound == null) {
                    notice = t("אין סאונד בסרטון")
                    return@launch
                }
                val words = model.cues.flatMap { c ->
                    Subtitles.words(c.srcText).indices.map { i -> Subtitles.protectSpanMs(c, i).let { (a, b) -> longArrayOf(a, b) } }
                }
                // The decoded sound starts at media time 0, like the subtitles' times.
                val ranges = withContext(Dispatchers.Default) {
                    SilenceFinder.find(sound.envelope(), minPauseMs, words)
                }
                // Cancelled: nothing is cut.
                ensureActive()
                val n = model.addCuts(ranges)
                sync()
                notice = if (n == 0) t("לא נמצאו שתיקות ארוכות") else t("נחתכו %d שתיקות · %.1f שנ׳").format(n, ranges.sumOf { it[1] - it[0] } / 1000f)
            } finally {
                cutBusy = false
            }
        }
    }

    /** Cuts the filler sounds ("אממ", "אה", "um") found in the subtitles' words. */
    fun cutFillers() {
        val ranges = ArrayList<LongArray>()
        for (c in model.cues) {
            val ws = Subtitles.words(c.srcText)
            ws.forEachIndexed { i, w ->
                if (SilenceFinder.isFiller(w)) {
                    val (a, b) = Subtitles.rawSpanMs(c, i)
                    if (b > a) ranges += longArrayOf(a, b)
                }
            }
        }
        val n = model.addCuts(ranges)
        sync()
        notice = if (n == 0) t("לא נמצאו מילות מילוי בכתוביות") else t("נחתכו %d מילות מילוי").format(n)
    }

    // ------------------------------------------------------------------ stabilization

    /** How much the camera is steadied: 0 off, 1 light, 2 medium, 3 strong. */
    var stabilizeLevel by mutableIntStateOf(0)
        private set
    val stabilize get() = stabilizeLevel > 0
    /** Measuring the camera's motion (a video opened without face detection), while it runs. */
    var stabilizeProgress by mutableStateOf<Float?>(null)
        private set
    /** What the player's stabilize effect reads (on its own thread). */
    @Volatile var stabilizer: Stabilizer? = null
        private set
    /** The camera's motion: from the face analysis, or measured on demand. */
    private var motion: Stabilizer.Motion? = null
    private var motionJob: Job? = null

    /** The stabilizer's panel is open. */
    var stabilizePanel: Boolean
        get() = panel == EditorPanel.STABILIZE
        set(v) = showPanel(EditorPanel.STABILIZE, v)

    fun chooseStabilize(level: Int) {
        startStabilize(level)
    }

    /** [chooseStabilize]; returns the motion pass this call started (null: none, also when one already runs). */
    internal fun startStabilize(level: Int): Job? {
        if (level <= 0) {
            motionJob?.cancel()
            stabilizeProgress = null
            stabilizeLevel = 0
            stabilizer = null
            refresher()
            return null
        }
        stabilizeLevel = level.coerceAtMost(3)
        val known = motion ?: session.analysis.let { a -> Stabilizer.Motion(a.times, a.motion, a.cuts, a.aspect, a.fps, a.rotation) }.takeIf { it.measured }
        if (known != null) {
            motion = known
            applyStabilizer()
            return null
        }
        // No face detection ran: measure the camera's motion first (a quick pass).
        val ctx = appContext ?: return null
        if (motionJob?.isActive == true) return null
        stabilizeProgress = 0f
        motionJob = scope.launch {
            try {
                motion = FaceBlurProcessor(ctx).measureMotion(session.info) { p -> stabilizeProgress = p }
                if (stabilizeLevel > 0) applyStabilizer()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ONIT", "motion pass failed", e)
                notice = t("מדידת תנועת המצלמה נכשלה")
                stabilizeLevel = 0
            } finally {
                stabilizeProgress = null
            }
        }
        return motionJob
    }

    private fun applyStabilizer() {
        val s = motion?.stabilizer(stabilizeLevel)
        stabilizer = s
        if (s == null) notice = t("המצלמה כבר יציבה: אין מה לייצב")
        refresher()
    }

    /** How much of the picture the current level enlarges (percent), or null. */
    val stabilizeZoomPercent get() = stabilizer?.let { ((it.zoom - 1f) * 100).roundToInt() }

    /** Cancels the motion pass if the editor goes away. */
    fun cancelMotion() {
        motionJob?.cancel()
        findJob?.cancel()
    }

    // ------------------------------------------------------------------ faces

    /** Face detection run from the editor (a session opened without it): 0..1 while it runs. */
    var findFacesProgress by mutableStateOf<Float?>(null)
        internal set // (tests stand a detection in)

    /** Bumped when the player must be made again (the video's frame times changed, or there was no blur effect yet). */
    var playerEpoch by mutableIntStateOf(0)
        private set

    /** Called once detection found faces and they were taken in (the project is saved again). */
    var onFacesFound: (() -> Unit)? = null
    /** Called before "Find faces" starts: returns once the project says detection is not finished. */
    var onFindFaces: (suspend () -> Unit)? = null
    /** Called when face blur is turned on or off with no detection starting: the project is saved at once. */
    var onBlurChanged: (() -> Unit)? = null
    private var findJob: Job? = null

    /** The model pack face blur waits for: the detection starts by itself once it is on the device ([packArrived]). */
    var awaitingPack by mutableStateOf<com.elad.faceblur.models.PackId?>(null)
        private set

    /** A detection runs on a video whose faces were never found: what is on screen is not protected. */
    val firstSearch: Boolean get() = findFacesProgress != null && session.subtitlesOnly

    /** The player failed during the first search: paused until it is done. */
    var searchPlayerFailed by mutableStateOf(false)
        private set
    private var searchRetried = false

    /** Nothing plays: a first search on a low-memory phone (it takes all the room), or one whose player failed. */
    val playLocked: Boolean get() = firstSearch && (searchPlayerFailed || appContext?.let { lowMemory(it) } == true)

    /**
     * The preview player failed during a first search (a second video decoder may not open beside the search's): it is made again
     * once, then stays paused; the search goes on, and nothing is given up on for later (no effect is turned off). False when no
     * first search runs.
     */
    fun onSearchPlayerError(): Boolean {
        if (!firstSearch) return false
        pauser()
        if (!searchRetried) {
            searchRetried = true
            playerEpoch++
        } else {
            searchPlayerFailed = true
        }
        return true
    }

    /** Play was asked for while it is locked: it says why. */
    fun sayPlayLocked() {
        notice = t("עדיין מחפש פנים · הנגינה תחזור בסיום")
    }

    /** The player was just replaced after a search: an error now may come from the two overlapping. */
    private var handover = false

    /** True once, for a player error at that moment: the player is made again with the same effects. */
    fun retryAfterHandover(): Boolean {
        if (!handover) return false
        handover = false
        playerEpoch++
        return true
    }

    /** The player numbered [epoch] has drawn a frame: the one after the search ends the hand-over (the old one's last does not). */
    fun handoverDone(epoch: Int) {
        if (findFacesProgress == null && epoch == playerEpoch) handover = false
    }

    /** The first search is over (done, stopped or failed): a player that failed during it is made again. */
    private fun endSearchPlayer() {
        searchRetried = false
        if (!searchPlayerFailed) return
        searchPlayerFailed = false
        handover = true
        playerEpoch++
    }

    /** Playback that stopped for the faces to come in goes on once a frame with them is drawn. */
    private var resumeWhenBlurred = false

    /**
     * A first detection's faces came in and the preview has not yet drawn a frame with them: the picture stays covered until it
     * does ([blurredFrameShown]), so no bare frame is ever on screen under "protected". [coverSerial] counts the requests.
     */
    var awaitingBlurredFrame by mutableStateOf(false)
        private set
    var coverSerial by mutableIntStateOf(0)
        private set

    /** The editor left the screen (the app was left): nothing starts playing by itself on the way back. */
    fun leftScreen() = dropAutoStart()

    private fun dropAutoStart() {
        resumeWhenBlurred = false
        autoPlay = false
    }

    fun blurredFrameShown(serial: Int) {
        if (serial != coverSerial) return
        awaitingBlurredFrame = false
        if (resumeWhenBlurred) {
            resumeWhenBlurred = false
            starter()
        }
    }

    /** How the running detection is doing (for tuning on a device; shown on a tap in the faces panel). */
    var detectStats by mutableStateOf<com.elad.faceblur.analysis.AnalysisStats?>(null)
        private set
    var detectStartedAt = 0L
        private set

    /** The download the detection waited for finished. */
    fun packArrived() {
        if (awaitingPack == null) return
        awaitingPack = null
        findFaces()
    }

    /** How faces will be looked for (before the first detection); a detection waiting for its model waits for the new one's. */
    fun chooseDetection(detect: DetectMode, sensitivity: Float) {
        if (!session.subtitlesOnly || findFacesProgress != null) return
        applyDetection(RerunMerge.Detection(detect, sensitivity))
        if (awaitingPack != null) {
            awaitingPack = detectPack(detect)
            if (detectionReady(detect)) packArrived()
        }
    }

    /** "Without face blur": face blur asked for and never finished is turned off, on an explicit tap only. */
    fun dropFaceBlur() {
        if (!session.subtitlesOnly) return
        cancelFindFaces()
        session.blurWanted = false
        session.detectFailed = false
        onBlurChanged?.invoke()
    }

    /** What the strip, the export and the done screen read of face blur. */
    fun blurFacts(): BlurFacts {
        val searched = !session.subtitlesOnly
        val people = model.people()
        val open = if (searched) openHoles() else emptyList()
        return BlurFacts(
            searched = searched,
            wanted = session.blurWanted,
            detecting = findFacesProgress,
            failed = session.detectFailed,
            blurs = model.tracks.size,
            blursOn = model.blursOn,
            people = people.size,
            peopleBlurred = people.count { it.allOn },
            lowConfidence = searched && (session.settings.fast || session.settings.selfie),
            holes = open.size,
            places = if (searched) openKeys() else emptyList(),
            checkDone = session.checkDone,
            okDone = session.okDone,
        )
    }

    private var holesOf: AnalysisResult? = null
    private var holesAt = -1
    private var holesPadding = 0f
    private var foundHoles = emptyList<com.elad.faceblur.analysis.Hole>()
    /** The place gone to last. */
    private var holeLast = -1

    /** The suspected holes of the blurs that are on, as they are now (worked out once per change of the blurs). */
    private fun holeFrames(): List<com.elad.faceblur.analysis.Hole> {
        val a = session.analysis
        val at = version
        val area = padding
        if (holesOf !== a || holesAt != at || holesPadding != area) {
            val tracks = model.tracks.filter { !it.off }.map { t ->
                com.elad.faceblur.analysis.HoleTrack(
                    t.start, (t.start..t.end).mapNotNull { model.rawBox(t, it) }, t.manual,
                    model.drawnGuess(t).map { r -> com.elad.faceblur.analysis.HoleTrack(r.firstKey(), r.values.toList()) },
                    t.scale,
                )
            }
            val soft = a.softCuts.toHashSet()
            foundHoles = com.elad.faceblur.analysis.suspectedHoles(tracks, a.cuts.filter { it !in soft }.toIntArray(), a.fps, a.aspect, area)
            holesOf = a
            holesAt = at
            holesPadding = area
            // A hole that is gone is forgotten, with those gone to together with it (see holesStillThere).
            val kept = com.elad.faceblur.analysis.holesStillThere(session.seenHoles, foundHoles)
            if (kept.size != session.seenHoles.size) session.seenHoles = kept
        }
        return foundHoles
    }

    private fun openHoles(): List<com.elad.faceblur.analysis.Place> = com.elad.faceblur.analysis.unseenHoles(holeFrames(), session.seenHoles, session.analysis.fps)

    /** Every suspected hole not seen yet (a [com.elad.faceblur.analysis.Place] names only those of its first frame). */
    private fun openKeys(): List<Int> {
        val there = holeFrames()
        val seen = session.seenHoles.flatten().toHashSet()
        return there.map { it.key }.filter { it !in seen }
    }

    /** The notice's "check": to the next suspected hole not seen yet; after the last one the notice is done. */
    fun nextHole() {
        val to = com.elad.faceblur.analysis.nextHolePlace(openHoles(), holeLast) ?: return
        pauser()
        seek(to.frame)
        holeLast = to.frame
        session.seenHoles = session.seenHoles + listOf(to.keys)
    }

    /**
     * The notice's close button: on the holes, every place there is now; on a lighter detection's line, that line. [shown]: the places
     * the notice on screen was about (none: the lighter detection's line). A place that came since was never said, and stays open.
     */
    fun closeCheck(shown: List<Int>? = null) {
        val open = openKeys()
        if (shown?.isEmpty() ?: open.isEmpty()) {
            session.checkDone = true
            return
        }
        val unsaid = if (shown == null) emptySet() else open.toSet() - shown.toSet()
        session.seenHoles = holeFrames().map { it.key }.filter { it !in unsaid }.map { listOf(it) }
    }

    /** The "protected" line was swiped away or closed: nothing but that line is hidden by it. */
    fun closeOk() {
        session.okDone = true
    }

    /**
     * Turns face blur on: the first detection of a video opened without one runs beside the editing. The project is marked
     * unfinished before anything runs ([detectMarked]); the blurs come in next to what was edited, as one undo step.
     */
    fun findFaces() {
        val ctx = appContext ?: return
        if (!session.subtitlesOnly || findJob?.isActive == true) return
        session.blurWanted = true
        session.detectFailed = false
        // Never without the whole pack of the detection chosen (the selfie pack in selfie mode, else the faces; never a weaker way instead).
        val pack = detectPack(session.settings.detect)
        if (!detectionReady(session.settings.detect)) {
            awaitingPack = pack
            notice = missingPackText(pack)
            onBlurChanged?.invoke()
            return
        }
        awaitingPack = null
        if (groupingAuto) endGroupingForNow()
        pauser()
        addMode = false
        rerunToast = null
        findFacesProgress = 0f
        detectStats = null
        detectStartedAt = android.os.SystemClock.elapsedRealtime()
        val history = com.elad.faceblur.analysis.StatsHistory()
        val before = findJob
        // What is asked for now is what runs, and what is recorded.
        val asked = session.settings
        running = RerunMerge.Detection(asked.detect, asked.sensitivity)
        searchRetried = false
        searchPlayerFailed = false
        // ATOMIC: the body (and its finally) runs even if cancelled before it starts, so the progress is always cleared.
        findJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            val me = coroutineContext[Job]
            // What the analysis made and nobody took (stopped as it finished) is closed.
            var made: AnalysisResult? = null
            try {
                val found = detectMarked(
                    // (Wanted since above; a tap that turns it off again must not be undone here.)
                    mark = { },
                    save = { onFindFaces?.invoke() },
                ) {
                    awaitRoomToDetect(ctx, before)
                    analyze(ctx, asked, { snap -> if (me?.isActive == true) detectStats = history.add(snap) }) { p -> if (me?.isActive == true) findFacesProgress = p }
                        .also { made = it }
                }
                ensureActive()
                made = null
                takeIn(found, RerunMerge.Detection(asked.detect, asked.sensitivity))
                val took = android.os.SystemClock.elapsedRealtime() - detectStartedAt
                if (session.info.durationMs > 0) prefs?.analysisRatio = took.toFloat() / session.info.durationMs
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.elad.faceblur.models.ModelMissing) {
                awaitingPack = pack
                notice = missingPackText(pack)
            } catch (e: Exception) {
                android.util.Log.w("ONIT", "finding faces failed", e)
                session.detectFailed = true
                notice = t("זיהוי הפנים נכשל")
            } finally {
                made?.close()
                if (findJob === me) {
                    endSearchPlayer()
                    findFacesProgress = null
                }
                windDown(before)
            }
        }
    }

    /**
     * What a detection waits for before its pass: every earlier run winding down, a blur being followed (never cancelled for a
     * detection: only the person's Cancel or closing the editor ends it, so the blur is whole when the faces come in) and heavy
     * work that would not fit beside it. The time of the pass counts from here.
     */
    private suspend fun awaitRoomToDetect(ctx: android.content.Context, before: Job?) {
        before?.join()
        trackJob?.join()
        while (segmentProgress != null || segmentJob?.isCompleted == false || (lowMemory(ctx) && watched != null)) kotlinx.coroutines.delay(300)
        detectStartedAt = android.os.SystemClock.elapsedRealtime()
    }

    /** A run stopped while it waited is not done before the run it waited for is: the next one waits for them all. */
    private suspend fun windDown(before: Job?) {
        if (before != null && !before.isCompleted) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { before.join() }
    }

    /** For tests: stands in for the analysis pass. */
    internal var analyzeOverride: (suspend (Settings) -> AnalysisResult)? = null

    private suspend fun analyze(
        ctx: android.content.Context, asked: Settings, onStats: (com.elad.faceblur.analysis.StatsSnapshot) -> Unit,
        onProgress: (Float) -> Unit,
    ): AnalysisResult {
        analyzeOverride?.let { return it(asked) }
        val processor = FaceBlurProcessor(ctx)
        try {
            // The one made ahead, if it was made for these choices (a failure while it is waited for is this detection's failure).
            processor.prepared = engine.take(engineKey(asked))
            enginePreparing = processor.prepared == null
            return processor.analyze(session.info, asked, onPreview = { _, _, _, snap -> main.post { enginePreparing = false; onStats(snap) } }) { p ->
                main.post { if (p > 0f) enginePreparing = false; onProgress(p) }
            }
        } finally {
            enginePreparing = false
        }
    }

    /** The face detector is being made (before a detection's first frame, or ahead of one). */
    var enginePreparing by mutableStateOf(false)
        private set

    private data class EngineKey(val mode: DetectMode, val sensitivity: Float, val fps: Float)
    private val engine = Warmup<EngineKey, com.elad.faceblur.analysis.FaceAnalyzer> { k ->
        com.elad.faceblur.analysis.FaceAnalyzer(appContext!!, k.mode, k.fps, k.sensitivity).also {
            try {
                it.warm()
            } catch (t: Throwable) {
                it.close()
                throw t
            }
        }
    }

    private fun engineKey(st: Settings) = EngineKey(st.detect, st.sensitivity, session.info.fps)

    /**
     * Face blur is wanted (its tool is open) and nothing was searched: the detector is made ahead, off the main thread, so turning it
     * on does not wait for it. Never for someone who only edits, on a low-memory phone, or without the whole model pack. A failure
     * here is silent: turning blur on makes its own, and is blocked if that fails.
     */
    fun prepareDetector() {
        val ctx = appContext ?: return
        if (closed || !session.subtitlesOnly || findFacesProgress != null || lowMemory(ctx) || !detectionReady(session.settings.detect)) return
        val job = engine.prepare(engineKey(session.settings)) ?: return
        enginePreparing = true
        job.invokeOnCompletion { main.post { if (findFacesProgress == null) enginePreparing = false } }
    }

    /** The detector made ahead is let go (an export needs the room, or the editor closes). */
    fun dropPreparedDetector() {
        engine.drop()
        if (findFacesProgress == null) enginePreparing = false
    }

    /** A detection runs, or one that was stopped has not wound down yet. */
    private val detectionRunning get() = findFacesProgress != null || findJob?.isCompleted == false

    /** The detection running now. */
    private var running: RerunMerge.Detection? = null

    /**
     * A template with face blur: its detection starts in the background. One running with another choice starts over with this one
     * (so what is recorded is what ran); a video whose faces were found is searched again and only gains blurs.
     */
    fun detectWith(detect: DetectMode, sensitivity: Float): String? {
        val now = running
        if (findFacesProgress != null) {
            if (now != null && now.mode == detect && now.sensitivity == sensitivity) return null
            cancelFindFaces()
        }
        if (session.subtitlesOnly) {
            applyDetection(RerunMerge.Detection(detect, sensitivity))
            findFaces()
            return awaitingPack?.let { missingPackText(it) }
        }
        if (appContext != null && !detectionReady(detect)) {
            return missingPackText(detectPack(detect)).also { notice = it }
        }
        rerunDetection(detect, sensitivity, RerunMode.ADD)
        return null
    }

    /** The found faces come in: what was edited while the detection ran stays, and so do the playhead's moment and the selection. */
    private fun takeIn(found: AnalysisResult, ran: RerunMerge.Detection) {
        // The editor is gone: nothing of it, or of its project's files, is touched.
        if (closed) {
            found.close()
            return
        }
        // The playhead's moment (both lists are read by the frames' own times, as the preview and the export read them).
        val at = model.times.getOrElse(frame) { 0L }
        val sameTimes = session.analysis.times.contentEquals(found.times)
        val keep = session.masks != null && MaskPolicy.keepMasks(session.analysis.times, found.times)
        session.adoptDetection(found, ran)
        applyDetection(ran)
        if (!keep) {
            // What was made from the old frames goes: the people's masks, and the background's frame times.
            val old = session.masks
            session.masks = null
            bgState.masks = null
            old?.close()
            session.projectDir?.let { d -> java.io.File(d, "masks.bin").delete(); java.io.File(d, "masks.bin.idx").delete() }
            masksReady = false
        }
        // The player that stays has its background effect on this very object, so it is kept and filled again; a new one
        // is made only along with a new player (other frame times).
        if (sameTimes) {
            bgState.background = background
            bgState.masks = session.masks
        } else {
            bgState = BackgroundState(background, session.masks, session.analysis.times)
        }
        val hadPreview = previewAvailable
        previewAvailable = effectsLevel < 2
        if (!sameTimes) frame = (model.times.indexOfFirst { it >= at }.takeIf { it >= 0 } ?: (model.frameCount - 1))
        if (selectedId?.let { model.track(it) } == null) selectedId = null
        sync()
        groupPending = true
        val wasPlaying = playing
        val newPlayer = !hadPreview || !sameTimes
        endSearchPlayer()
        rebuildPreview()
        if (previewAvailable && model.tracks.any { !it.off }) {
            awaitingBlurredFrame = true
            coverSerial++
            // Playing: held for the moment the cover takes (a frame made before the blurs must not stay on screen), then on.
            if (wasPlaying && !newPlayer) {
                pauser()
                resumeWhenBlurred = true
            }
        }
        if (newPlayer) {
            // A new player has the blurs from its first frame: it may play at once.
            if (wasPlaying) autoPlay = true
            handover = true
            playerEpoch++
        } else {
            refresher()
        }
        onFacesFound?.invoke()
        val count = model.peopleOn
        rerunToast = if (count > 0) RerunToast(if (count == 1) t("נמצא פנים אחד") else t("נמצאו %d פנים").format(count), model.version) else null
        if (MaskPolicy.rerunPeople(background, keep)) {
            // The people background can't be drawn without masks for these frames: find them again.
            findFacesProgress = null
            findPeople()
            notice = t("הפריימים השתנו, אז האנשים מזוהים מחדש בשביל הרקע")
        }
    }

    private fun missingPackText(pack: com.elad.faceblur.models.PackId) =
        if (pack == com.elad.faceblur.models.PackId.SELFIE) t("כדי להשתמש במצב סלפי צריך את מודל הסלפי") else t("כדי לטשטש פנים צריך את מודל זיהוי הפנים")

    /** For tests: the phone taken to be low on memory, or not. */
    internal var lowMemoryOverride: Boolean? = null

    /** A phone sold with 4 GB or less: the speech model and the detection run one after the other. */
    private fun lowMemory(ctx: android.content.Context): Boolean {
        lowMemoryOverride?.let { return it }
        val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return false
        val mi = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return am.isLowRamDevice || mi.totalMem in 1 until (5L shl 30)
    }

    /** Suspends while a face detection runs. */
    suspend fun awaitDetection() {
        while (detectionRunning) kotlinx.coroutines.delay(120)
    }

    /** Stops the detection. Face blur stays wanted: the video is reported as unfinished. */
    fun cancelFindFaces() {
        awaitingPack = null
        findJob?.cancel()
        // Said at once: a run asked for right away starts (it waits for this one to wind down).
        endSearchPlayer()
        findFacesProgress = null
        running = null
        detectStats = null
    }

    /** The remembered choices (null in a session made without preferences, as in tests). */
    val choices get() = prefs?.choices

    /** The message after "Run detection again": its text, and the model's version when it came (it goes when anything else changes: undo, redo or an edit). */
    class RerunToast(val text: String, val token: Int)

    var rerunToast by mutableStateOf<RerunToast?>(null)

    /** For tests: the pack taken to be on the device, or not. */
    internal var packReadyOverride: Boolean? = null

    /** Whether the whole model pack of [detect] is on the device (the selfie pack for selfie mode, else the faces pack). */
    fun detectionReady(detect: DetectMode): Boolean {
        packReadyOverride?.let { return it }
        val ctx = appContext ?: return false
        return com.elad.faceblur.models.ModelStore.get(ctx).isUsable(detectPack(detect))
    }

    private fun detectPack(detect: DetectMode) =
        if (detect == DetectMode.SELFIE) com.elad.faceblur.models.PackId.SELFIE else com.elad.faceblur.models.PackId.FACES

    /**
     * "Run detection again": the existing analysis pipeline runs on the same video with [detect] and [sensitivity] (never without the
     * model pack of that mode: a way to detect weaker is never swapped in). Only when it is done, the faces it found come in by [merge]'s
     * rules as one undo step; Stop (or leaving) changes nothing. The project's detection (its notices) follows, never getting weaker
     * by an Add ([RerunMerge.detectAfter]). Progress and Stop are the ones "Find faces" shows.
     */
    fun rerunDetection(detect: DetectMode, sensitivity: Float, merge: RerunMode) {
        val ctx = appContext ?: return
        if (session.subtitlesOnly || findJob?.isActive == true || findFacesProgress != null) return
        if (!detectionReady(detect)) {
            notice = if (detect == DetectMode.SELFIE) t("כדי להשתמש במצב סלפי צריך את מודל הסלפי") else t("כדי לטשטש פנים צריך את מודל זיהוי הפנים")
            return
        }
        if (segmentProgress != null || segmentJob?.isActive == true) {
            notice = t("אי אפשר לזהות פנים בזמן שהאנשים מזוהים. חכה שהזיהוי יסתיים או בטל אותו.")
            return
        }
        if (groupingAuto) endGroupingForNow()
        pauser()
        addMode = false
        rerunToast = null
        findFacesProgress = 0f
        detectStats = null
        detectStartedAt = android.os.SystemClock.elapsedRealtime()
        val history = com.elad.faceblur.analysis.StatsHistory()
        running = RerunMerge.Detection(detect, sensitivity)
        val before = findJob
        val look = session.settings
        val asked = Settings(look.mode, look.strength, look.padding, detect == DetectMode.EXTENDED, detect == DetectMode.FAST, sensitivity, detect == DetectMode.SELFIE)
        // ATOMIC: the body (and its finally) runs even if cancelled before it starts, so the progress is always cleared.
        findJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            val me = coroutineContext[Job]
            try {
                awaitRoomToDetect(ctx, before)
                val found = analyze(ctx, asked, { snap -> if (me?.isActive == true) detectStats = history.add(snap) }) { p -> if (me?.isActive == true) findFacesProgress = p }
                try {
                    // The blurs are read as they are now (what was edited while it ran stays), on this model's frames.
                    val had = model.tracks.size
                    ensureActive()
                    val faces = found.tracks.map { RerunMerge.remap(it, found.times, model.times) }
                    val guesses = found.guesses.map { runs -> runs.map { RerunMerge.remap(it, found.times, model.times) } }
                    val now = session.settings
                    val kept = RerunMerge.detectAfter(now.detect, detect, merge)
                    val after = RerunMerge.Detection(kept, RerunMerge.sensitivityAfter(now.sensitivity, sensitivity, merge))
                    // The undo step puts the old detection back with the blurs ([applyDetection] after undo and redo).
                    model.detection = RerunMerge.Detection(now.detect, now.sensitivity)
                    val r = model.rerun(faces, merge, after, guesses, found.pieceFrom)
                    if (r.added > 0) groupPending = true
                    // A new detection: its notices are said again.
                    session.checkDone = false
                    session.okDone = false
                    session.seenHoles = emptyList()
                    holeLast = -1
                    session.lighterNoteClosed = false
                    // (With no change in the blurs there is no undo step; the model raised its detection, undo and redo steps too.)
                    applyDetection(after)
                    sync()
                    if (had == 0 && model.tracks.isNotEmpty()) playerEpoch++
                    if (r.added == 0 && r.removed == 0) {
                        notice = t("לא נמצאו פנים נוספים")
                    } else {
                        rerunToast = RerunToast(rerunText(merge, r), model.version)
                    }
                } finally {
                    found.close()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.elad.faceblur.models.ModelMissing) {
                notice = if (detect == DetectMode.SELFIE) t("כדי להשתמש במצב סלפי צריך את מודל הסלפי") else t("כדי לטשטש פנים צריך את מודל זיהוי הפנים")
            } catch (e: Exception) {
                android.util.Log.w("ONIT", "running detection again failed", e)
                notice = t("זיהוי הפנים נכשל")
            } finally {
                if (findJob === me) findFacesProgress = null
                windDown(before)
            }
        }
    }

    /** The project's detection set to [d] (extended, fast and selfie are flags in [Settings]). */
    private fun applyDetection(d: RerunMerge.Detection) {
        val now = session.settings
        session.settings = Settings(now.mode, now.strength, now.padding, d.mode == DetectMode.EXTENDED, d.mode == DetectMode.FAST, d.sensitivity, d.mode == DetectMode.SELFIE)
    }

    private fun rerunText(merge: RerunMode, r: RerunMerge.Result): String = when {
        merge == RerunMode.ADD -> if (r.added == 1) t("נמצאו פנים נוספים: אחד") else t("נמצאו %d פנים נוספים").format(r.added)
        r.added == 0 -> t("הוחלף: לא נמצאו פנים")
        r.added == 1 -> t("הוחלף: פנים אחד")
        else -> t("הוחלף: %d פנים").format(r.added)
    }

    /** Turns a face's blur off or back on (one undo step). */
    fun toggleBlurOff(id: Int) {
        model.toggleOff(id)
        sync()
    }

    /** Turns every face's blur on or off (one undo step). */
    fun setAllBlursOff(off: Boolean) {
        model.setAllOff(off)
        sync()
    }

    // ------------------------------------------------------------------ sound effects

    /** The sound panel's tab: 2 cleanup (the first), 1 voice, 0 sound effects (see ui.SoundTab). */
    var soundTab by mutableIntStateOf(2)
    var selectedSfxId by mutableStateOf<Int?>(null)
        private set
    val selectedSfx get() = selectedSfxId?.let { model.sfxClip(it) }
    var sfxGainPanel by mutableStateOf(false)

    /** Adds a library sound at the playhead (decoded first, off the main thread). */
    fun addSfx(sound: String) {
        val ctx = appContext ?: return
        val at = nowMs
        scope.launch {
            val dur = withContext(Dispatchers.IO) { SfxLibrary.durationMs(ctx, sound) }
            if (dur <= 0) return@launch
            model.addSfx(sound, at, dur)
            sync()
            notice = t("נוסף: %s").format(t(SfxLibrary.name(sound)))
        }
    }

    fun selectSfx(id: Int?) {
        selectedSfxId = id
        if (id != null) {
            cutBarMs = null
            selectedId = null
            selectedCueId = null
        }
        sizePanel = false
        sfxGainPanel = false
    }

    fun deleteSelectedSfx() {
        val id = selectedSfxId ?: return
        model.deleteSfx(id)
        selectSfx(null)
        sync()
    }

    fun moveSelectedSfxHere() {
        val id = selectedSfxId ?: return
        model.placeSfx(id, nowMs)
        sync()
    }

    fun setSelectedSfxGain(g: Float) {
        val id = selectedSfxId ?: return
        model.setSfxGain(id, g)
        sync()
    }

    /** Plays the selected sound effect where it is in the video. */
    fun playSelectedSfx() {
        val c = selectedSfx ?: return
        seek(frameAt(cueRelUs(max(0L, c.startMs - 300))))
        starter()
    }

    fun beginSfxDrag() = model.beginGesture()

    fun dragSfxTo(id: Int, ms: Long) {
        model.dragSfx(id, ms)
        sync()
    }

    /** Bleeps the recording's word [k] or puts it back. Returns true when it stays bleeped because a neighbour's bleep covers it. */
    fun toggleBleepWord(k: Int): Boolean {
        val was = k in model.bleepedSet()
        val typed = model.cues.filter { it.trm == null && it.otherText.isNotBlank() && !translationHidden(it) }.mapTo(HashSet()) { it.id }
        val on = model.toggleBleepWord(k)
        sync()
        // Tapped off, but a neighbour's bleep covers the word: it stays bleeped.
        if (was && on) return true
        // Translations typed by hand that this tap hides: said, so that it is no surprise.
        val hid = model.cues.count { it.id in typed && it.pend == 0 && translationHidden(it) }
        val says = listOfNotNull(
            if (on && audio.voice == VoiceFx.NONE && model.bleeps.size == 1) t("המילה תצפצף בייצוא. אפשר לשמוע בנגן.") else null,
            when {
                hid == 0 -> null
                hid == 1 -> t("תרגום אחד שערכת ביד מוסתר עד שתבדוק אותו")
                else -> t("%d תרגומים שערכת ביד מוסתרים עד שתבדוק אותם").format(hid)
            },
        )
        if (says.isNotEmpty()) notice = says.joinToString("\n")
        return false
    }

    /** Restores a bleeped word that has no subtitle; says so when a neighbour's bleep still covers it. */
    fun restoreBleep(k: Int) {
        if (toggleBleepWord(k)) notice = t("המילה מצופצפת כי הצפצוף של מילה סמוכה מכסה אותה.")
    }

    fun clearBleeps() {
        model.clearBleeps()
        sync()
    }

    /** Takes the bleeps of these words off (one undo step). */
    fun unbleepWords(ks: List<Int>) {
        model.unbleepWords(ks)
        sync()
    }

    /** Subtitles from an SRT file in place of the present ones (and their bleeps): one undoable step. */
    fun importSubtitles(list: List<NewCue>) {
        if (list.isEmpty()) return
        // A regrouping still waiting for the sound would rebuild the imported subtitles from the recording's words when it landed.
        stopSplit()
        model.importCues(list)
        // The file's times are the ones on screen: taken as they are, with the shift back at 0.
        resetShift()
        selectCue(null)
        sync()
        list.minOfOrNull { it.startMs }?.let { first -> seek(frameAt(cueRelUs(first + 10))) }
    }

    /**
     * Subtitles that may show a bleeped word (their text was edited, or recognized again, so that it is in none of their words; see
     * [EditModel.maskWarned]), while hiding bleeped words is on. Read in a composition (it follows [version]).
     */
    val maskWarned: List<Cue> get() {
        @Suppress("UNUSED_VARIABLE") val v = version
        return if (audio.maskWords) model.maskWarned() else emptyList()
    }

    /** Selects the first subtitle that may show a bleeped word and goes to it (with the list open: opens that line). */
    fun goToMaskWarned() {
        val c = maskWarned.minByOrNull { it.startMs } ?: return
        // With the list open the line opens in it (selecting it would put its properties in the list's place on a tablet);
        // nothing stays selected over the list, and the list scrolls to the line even when it is the open one already.
        deselect()
        if (listEditor) {
            openLineId = c.id
            lineReveal++
        } else selectCue(c.id)
        seek(frameAt(cueRelUs(shown(c).startMs + 10)))
    }

    /** Words bleeped in all subtitles. */
    val bleepedCount get() = model.cues.sumOf { model.soundBleepedWords(it).size }

    /** The unmasked copy for editing: every subtitle and word as typed, at the time it shows (only ever saved after asking). */
    fun srtEditFiles(): List<com.elad.faceblur.subs.Srt.SrtFile> = com.elad.faceblur.subs.Srt.files(
        model.cues.sortedBy { it.startMs }.map { c -> c.copy().also { m -> val s = shown(c); m.startMs = s.startMs; m.endMs = s.endMs } },
    )

    /** The .srt files the export would save now (the same text, hidden words and times), one per language. */
    fun srtFiles(): List<com.elad.faceblur.subs.Srt.SrtFile> = com.elad.faceblur.subs.Srt.files(model.srtCues(audio.maskWords))

    /** How many subtitles the automatic .srt files (saved by the export) leave out because they may show a bleeped word. */
    val srtLeftOut: Int get() {
        @Suppress("UNUSED_VARIABLE") val v = version
        return model.automaticSrtLeftOut()
    }

    /** What of the video may show a bleeped word now: asked about before an export or a save, and again when the wait is over. */
    fun maskGate() = MaskGate(
        warned = maskWarned.mapTo(HashSet()) { "${it.id}\n${it.he}\n${it.en}" },
        shown = if (audio.maskWords) emptySet() else model.bleeps.map { it.key to it.value }.toSet(),
    )

    /**
     * Waits for the translations on their way, then asks again of what will be written.
     * @return how many are left out, or null when it may show more than [confirmed] was asked about: then nothing is written.
     */
    suspend fun settleThenCheck(confirmed: MaskGate): Int? {
        val left = autoTranslate.settle()
        return left.takeUnless { maskGate().worseThan(confirmed) }
    }

    /** A video export held back because of [settleThenCheck]: the export sheet opens again. */
    var askExportAgain by mutableStateOf(false)

    /** "Save SRT" of the panel: here, so that it goes on when the panel is closed. */
    var srtWaiting by mutableStateOf(false)
        private set

    /** How many subtitles the question before saving is about (0: bleeped words shown as they are); null: not asked. */
    var srtAsk by mutableStateOf<Int?>(null)

    /** What was saved (ok, what to say), or null. */
    var srtResult by mutableStateOf<Pair<Boolean, String>?>(null)
    private var srtJob: kotlinx.coroutines.Job? = null

    fun askSrt() {
        val warned = maskWarned.size
        if (warned > 0 || srtShowsBleeps) srtAsk = warned
    }

    /**
     * Saves the .srt files with [write] once the translations on their way are in; [confirmed]: what the person said yes to.
     * [leftOut] words the note about translations that did not come.
     */
    fun saveSrtNow(confirmed: MaskGate, leftOut: (Int) -> String, write: suspend (String, List<com.elad.faceblur.subs.Srt.SrtFile>) -> Pair<Boolean, String>) {
        srtAsk = null
        if (srtJob?.isActive == true) return
        srtJob = scope.launch {
            srtWaiting = autoTranslate.coming.isNotEmpty()
            val left = try { settleThenCheck(confirmed) } finally { srtWaiting = false }
            if (left == null) {
                srtAsk = maskWarned.size
                return@launch
            }
            // Read in the same breath as the question was asked again.
            val files = srtFiles()
            val name = srtSaveName
            srtResult = if (files.isEmpty()) {
                false to t("אין טקסט בכתוביות לשמירה.")
            } else {
                val saved = write(name, files)
                if (left > 0) saved.first to saved.second + "\n" + leftOut(left) else saved
            }
        }
    }

    fun cancelSrt() {
        srtJob?.cancel()
        srtWaiting = false
    }

    /** Bleeped words would be in the .srt files as they are: hiding them in the subtitles is switched off. */
    val srtShowsBleeps get() = !audio.maskWords && model.bleeps.isNotEmpty()

    /** What the .srt files saved now are named by: the video's name. */
    val srtBaseName get() = session.info.name

    /** The name "Save subtitles" uses: a file with the bleeped words in it (hiding switched off) says so. */
    val srtSaveName get() = if (srtShowsBleeps) "$srtBaseName-unmasked" else srtBaseName

    // ------------------------------------------------------------------ background

    /** Background removal settings. */
    var background by mutableStateOf(Background())
        private set
    /** The background panel is open (in place of the timeline). */
    var bgPanel: Boolean
        get() = panel == EditorPanel.BACKGROUND
        set(v) = showPanel(EditorPanel.BACKGROUND, v)
    /** Progress of finding the people, while it runs. */
    var segmentProgress by mutableStateOf<Float?>(null)
        private set
    /** The people have been found in every frame. */
    var masksReady by mutableStateOf(session.masks != null)
        private set
    /** What the player's background effect draws (changed live). */
    var bgState = BackgroundState(Background(), session.masks, session.analysis.times)
        private set
    private var segmentJob: Job? = null

    fun changeBackground(b: Background) {
        if (b == background) return
        background = b
        bgState.background = b
        if (!playing) refresher()
    }

    /** Masks loaded with a saved project. */
    fun masksLoaded() {
        bgState.masks = session.masks
        masksReady = session.masks != null
        if (!playing) refresher()
    }

    /** Finds the people in every frame (a pass over the video, on the device). */
    fun findPeople() {
        startFindPeople()
    }

    /** [findPeople]; returns the pass this call started (null: none, also when one already runs). */
    internal fun startFindPeople(): Job? {
        // (A closed editor's masks file is never touched.)
        val ctx = appContext ?: return null
        if (closed) return null
        if (segmentJob?.isActive == true) return null
        if (findFacesProgress != null) {
            notice = t("אי אפשר לזהות אנשים בזמן שהפנים מזוהות. חכה שהזיהוי יסתיים או בטל אותו.")
            return null
        }
        // Checked before the old masks go: without the people model they stay as they are.
        if (!com.elad.faceblur.models.ModelStore.get(ctx).isUsable(com.elad.faceblur.models.PackId.PEOPLE)) {
            notice = t("כדי להסיר רקע צריך את מודל האנשים")
            return null
        }
        pauser()
        // The old index must not outlive the masks it described.
        session.projectDir?.let { d -> java.io.File(d, "masks.bin.idx").delete() }
        // Set before the launch: awaitIdle() must see the work as started.
        segmentProgress = 0f
        // ATOMIC: the body (and its finally) runs even if cancelled before it starts, so the progress is always cleared.
        segmentJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            try {
                val dir = session.projectDir ?: java.io.File(ctx.cacheDir, "masks").apply { mkdirs() }
                val old = session.masks
                session.masks = null
                bgState.masks = null
                masksReady = false
                old?.close()
                val store = FaceBlurProcessor(ctx).segment(session.info, session.analysis, java.io.File(dir, "masks.bin")) { p ->
                    main.post { if (segmentProgress != null) segmentProgress = p }
                }
                if (!isActive) {
                    store.close()
                    return@launch
                }
                session.masks = store
                masksLoaded()
                notice = t("האנשים בסרטון זוהו")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.elad.faceblur.models.ModelMissing) {
                notice = t("כדי להסיר רקע צריך את מודל האנשים")
            } catch (e: Exception) {
                android.util.Log.w("ONIT", "segmentation failed", e)
                notice = t("זיהוי האנשים נכשל: %s").format(e.message ?: e.javaClass.simpleName)
            } finally {
                segmentProgress = null
                masksReady = session.masks != null
            }
        }
        return segmentJob
    }

    /** Whether a people background could be drawn right now (the masks are there and not being redone). */
    val peopleMasksOk get() = session.masks != null && masksReady && segmentProgress == null

    fun cancelFindPeople() {
        segmentJob?.cancel()
    }

    // ------------------------------------------------------------------ vertical / square frame

    private var reframeCache: Triple<Int, ExportAspect, Pair<FloatArray, FloatArray>>? = null
    private var reframeAt = 0L

    /**
     * The window a vertical / square export shows at frame [f] (normalized, top-left origin),
     * or null for the frame as shot.
     */
    fun reframeWindow(aspect: ExportAspect, f: Int): android.graphics.RectF? {
        if (aspect == ExportAspect.ORIGINAL || frameCount == 0) return null
        val a = session.analysis
        val (cw, ch) = Reframer.cropFraction(a.uprightW, a.uprightH, aspect.ratio)
        var c = reframeCache
        val now = android.os.SystemClock.uptimeMillis()
        // While dragging, the path is worked out again at most a few times a second.
        if (c == null || c.second != aspect || (c.first != model.version && now - reframeAt > 400)) {
            c = Triple(model.version, aspect, model.reframePath(padding, cw, ch))
            reframeCache = c
            reframeAt = now
        }
        val (x, y) = c.third
        val i = f.coerceIn(0, x.size - 1)
        return android.graphics.RectF(x[i] - cw / 2, y[i] - ch / 2, x[i] + cw / 2, y[i] + ch / 2)
    }

    // ------------------------------------------------------------------ speakers

    fun setSpeaker(id: Int, speaker: Int, wholeSentence: Boolean = true) {
        model.setSpeaker(id, speaker, wholeSentence)
        sync()
    }

    /** Speakers in use (1..). */
    val speakersUsed get() = model.cues.map { it.speaker.coerceAtLeast(1) }.toSortedSet()

    /** The regrouping that waits for the sound's envelope (see [changeSplit]). */
    private val splitJob = LatestJob(scope)

    /** The rule the subtitles on screen were cut with: the one [split] goes back to when a waiting regrouping is cancelled by another change. */
    private var splitApplied = SplitRule()

    /** Cancels a regrouping that still waits for the sound, and puts the chips back to the rule the subtitles really have. */
    internal fun stopSplit() {
        if (!splitJob.active) return
        splitJob.cancel()
        split = splitApplied
    }

    fun changeSplit(rule: SplitRule) {
        split = rule
        if (model.cues.isEmpty()) { splitApplied = rule; return }
        splitJob.cancel()
        val sound = liveSound()
        if (sound == null) { regroupWith(rule, null, null); return }
        // The envelope is read from a file and its speech level sorted: off the main thread, the regrouping on it (as the silence cut does).
        splitJob.launch {
            val env = withContext(Dispatchers.IO) { try { sound.envelope() } catch (e: Exception) { null } }
            val thr = env?.takeIf { it.isNotEmpty() }?.let { withContext(Dispatchers.Default) { SilenceFinder.quietBelow(it) } }
            regroupWith(rule, env, thr)
        }
    }

    private fun regroupWith(rule: SplitRule, env: FloatArray?, thr: Float?) {
        if (model.cues.isEmpty()) return
        splitApplied = rule
        val kept = model.regroup(rule, envelope = env, thr = thr)
        sync()
        if (kept > 0) notice = if (kept == 1) t("משפט אחד לא פוצל כדי שמילה מצופצפת תישאר מוסתרת") else t("%d משפטים לא פוצלו כדי שמילה מצופצפת תישאר מוסתרת").format(kept)
    }

    /** The person picks what subtitles are translated into; remembered for the next video. */
    fun changeTranslateTo(v: String) {
        if (!SubLanguages.translatable(v)) return
        translateTo = v
        translateAuto = false
        translationOff = false
        prefs?.updateTranslateTarget(v)
    }

    /**
     * The language shown chosen for speech in [from] (null: not known); null: none is, so there is nothing to translate into.
     * With none picked yet, a video that has translations goes on in their language.
     */
    fun chosenTarget(from: String?): String? = when {
        translateAuto -> SubLanguages.target(from ?: SubLanguages.HEBREW, null)
        translateTo == null -> documentTarget(from)
        else -> translateTo?.takeIf { it != from }
    }

    /** The language most of the translations are in, never [from] (null: there is none). */
    private fun documentTarget(from: String?): String? = model.cues
        .mapNotNull { c -> c.otherText.takeIf { it.isNotBlank() }?.let(SubLanguages::scriptLang) }
        .filter { SubLanguages.translatable(it) && it != from }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    /** What a saved project keeps: a language, "" for the old automatic, "none" for not chosen. */
    val savedTranslateTo: String get() = translateTo ?: if (translateAuto) "" else "none"

    fun restoreTranslateTo(saved: String) {
        translateAuto = saved.isEmpty()
        translationOff = false
        translateTo = if (translateAuto) null else saved.takeIf { SubLanguages.translatable(it) } ?: prefs?.translateTarget?.takeIf { SubLanguages.translatable(it) }
    }

    /** The language most of the subtitles are spoken in (null: there are none). */
    val spokenLanguage: String?
        get() = model.cues.map { c ->
            c.src.takeIf { SubLanguages.translatable(it) } ?: SubLanguages.scriptLang(c.srcText)
        }.filter { SubLanguages.translatable(it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    fun changeTranslateOnCreate(v: Boolean) {
        if (v && !translateOnCreate) {
            // Turned on now: never the old automatic. With no pick, that is what is kept, so nothing later reads it as one.
            if (translateAuto) translateTo = prefs?.translateTarget?.takeIf { SubLanguages.translatable(it) }
            translateAuto = false
            if (prefs != null && prefs.translateTarget == null) prefs.updateTranslateTarget(SubLanguages.NONE)
        }
        translationOff = false
        translateOnCreate = v
        prefs?.updateSubsTranslate(v)
    }

    /** Some subtitle has a translation. */
    val hasTranslation get() = model.cues.any { it.otherText.isNotBlank() }

    fun deleteCue(id: Int) {
        model.deleteCue(id)
        sync()
    }

    fun mergeCueWithNext(id: Int) {
        if (model.mergeWithNext(id)) sync()
    }

    fun mergeCueWithPrevious(id: Int) {
        if (model.mergeWithPrevious(id)) sync()
    }

    /** Joins the selected subtitle with the next one (or the one before, if it's the last). */
    fun mergeSelectedCue() {
        val id = selectedCueId ?: return
        if (model.mergeWithNext(id) || model.mergeWithPrevious(id)) {
            sync()
            model.cues.firstOrNull { it.id == id }?.let { selectCue(it.id) }
        }
    }

    /** Splits the selected subtitle at the word nearest to the playhead. */
    fun splitSelectedCue() {
        val id = selectedCueId ?: return
        val r = model.splitCueAtTime(id, model.storedMs(nowMs))
        if (r < 0) {
            notice = t("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
            return
        }
        sync()
        selectCue(id)
    }

    /** Splits so spoken word [k] starts a new subtitle. */
    fun splitCueAtWord(id: Int, k: Int) {
        if (model.splitCueAtWord(id, k) >= 0) sync() else notice = t("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
    }

    /** Splits at the cursor in the spoken text (-1: in the middle). */
    fun splitCueAtCaret(id: Int, offset: Int) {
        if (model.splitCueAtChar(id, offset) >= 0) sync() else notice = t("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
    }

    /** Find and replace in every subtitle; returns how many were replaced. */
    fun replaceInSubtitles(find: String, replace: String): Int {
        val n = model.replaceAll(find, replace)
        if (n > 0) sync()
        return n
    }

    /** A text field of a subtitle got focus: its first change will be one undo step. */
    fun beginTextEdit() {
        pendingTextSnapshot = true
    }

    /** Typing in a subtitle (from the list): its spoken text and translation. */
    fun typeCueText(id: Int, spoken: String, translation: String) {
        model.typeCueTexts(id, spoken, translation, fresh = pendingTextSnapshot)
        pendingTextSnapshot = false
        sync()
    }

    /** Stops the subtitle run (or its translation) alone: what it finished is kept in its journal, to continue. */
    fun stopSubtitleRun() {
        // The run of this video, watched here or not (a batch skip or cancel must not leave one behind).
        val w = watched ?: appContext?.let { SubtitleJobs.forVideo(session.info.uri) }
        if (w != null && w.running) SubtitleJobs.stop(w) else subsJob?.cancel()
    }

    /** Everything heavy at once (closing, a batch, a timeout): the subtitle run, the speakers and the cutting out of people. */
    fun cancelSubtitles() {
        stopSubtitleRun()
        speakersJob?.cancel()
        segmentJob?.cancel()
    }

    /** [cancelSubtitles], then waits (a little) for the run to be over, so a next one does not start while it is still unwinding. */
    suspend fun cancelSubtitlesAndWait() {
        val w = watched ?: appContext?.let { SubtitleJobs.forVideo(session.info.uri) }
        cancelSubtitles()
        if (w != null) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { kotlinx.coroutines.withTimeoutOrNull(30_000) { w.coroutine?.join() } }
    }

    /** Leaves a subtitle run alone: this editor stops watching it (it goes on, kept alive by its service) and its other work stops. */
    fun detachSubtitles() {
        // A run made for a template or a batch (not in the background) is this editor's own: nobody else would stop it.
        watched?.takeIf { it.running && !it.request.background }?.let { SubtitleJobs.stop(it) }
        subsJob?.cancel()
        speakersJob?.cancel()
        segmentJob?.cancel()
    }

    // ------------------------------------------------------------------ the same person

    /** Progress 0..1 while the faces are compared to find the blurs of one person. */
    var peopleProgress by mutableStateOf<Float?>(null)
        private set
    private var peopleJob: Job? = null

    /** The comparison model is installed (reads the screens' state). */
    val identityReady: Boolean
        get() = appContext?.let { com.elad.faceblur.models.ModelStore.get(it).statuses[com.elad.faceblur.models.PackId.IDENTITY]?.usable } == true

    /**
     * Finds the blurs that are one person (on the device: a few crops of each face are compared) and labels them, so the list and the
     * timeline show one person once. Only labels: no blur gains or loses a frame. Not an undo step.
     */
    fun groupFaces() {
        if (peopleJob?.isActive == true || model.tracks.size < 2) return
        if (!identityReady) {
            notice = t("כדי למזג פנים של אותו אדם צריך את מודל ההשוואה")
            return
        }
        pauser()
        startGrouping(auto = false)
    }

    /** A template is being applied: nothing is grouped by itself meanwhile (the template's own step does it, [groupAsLastStep]). */
    var templateRunning by mutableStateOf(false)
    /**
     * A detection ended and its faces are not grouped yet. A project that is only opened never is: grouping by itself belongs to
     * the detection, later it is the button.
     */
    var groupPending by mutableStateOf(false)
        internal set
    /** Called when the record of what was grouped or stopped changed: the project is saved at once. */
    var onCompared: (() -> Unit)? = null
    /** The running grouping started by itself (not a tap). */
    private var groupingAuto = false
    /** For tests: stands in for the face comparison (the groups it finds). */
    internal var groupOverride: (suspend () -> List<List<Int>>)? = null
    /** For tests: automatic grouping wanted and its model here, or not. */
    internal var identityOverride: Boolean? = null

    /** Automatic grouping is on (Settings, Models; on unless it was turned off) and can run here. */
    private val groupsByItself: Boolean
        get() = identityOverride ?: (appContext != null && com.elad.faceblur.models.ModelDownloads.get(appContext).prefs.identityWanted && identityReady)

    /** Blurs found by detection that are in no person yet and that no grouping has looked at. */
    private fun ungrouped(): Boolean {
        val found = model.tracks.filter { !it.manual }
        return found.size > 1 && found.any { it.person < 0 && !it.off && it.id !in model.compared }
    }

    private fun mayGroupByItself(): Boolean = !closed && !session.subtitlesOnly && groupPending && findFacesProgress == null && !detectionRunning &&
        trackJob?.isActive != true && trackingProgress == null && !model.canRedo && ungrouped() && groupsByItself

    /**
     * Grouping as part of face detection: the faces are blurred already, this only says which blurs are one person. Asked again
     * whenever something it waits for changes (the detection ending, the model arriving, redo steps ending); it never brings back
     * a grouping that was undone, and never runs while a template is applied.
     */
    fun groupByItself() {
        if (templateRunning || peopleJob?.isActive == true || !mayGroupByItself()) return
        startGrouping(auto = true)
    }

    /** The grouping as the last step of a detection that something waits for (a template, a batch); returns when it is done. */
    suspend fun groupAsLastStep() {
        peopleJob?.join()
        if (mayGroupByItself()) {
            startGrouping(auto = true)
            peopleJob?.join()
        }
    }

    /** An export or a new detection begins: a grouping that runs is ended, nothing of it is applied and it is not counted as tried. */
    fun endGroupingForNow() {
        groupingAuto = false
        peopleJob?.cancel()
        peopleProgress = null
    }

    private fun startGrouping(auto: Boolean) {
        groupingAuto = auto
        peopleJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            val me = coroutineContext[Job]
            peopleProgress = 0f
            var heldFaces = false
            var heldId = false
            val store = appContext?.let { com.elad.faceblur.models.ModelStore.get(it) }
            try {
                ensureActive()
                // Read here, on the main thread: the edit may change while the crops are taken.
                val prints = model.tracks.associate { it.id to model.fingerprint(it.id) }
                val groups = groupOverride?.invoke() ?: run {
                    val ctx = appContext ?: return@launch
                    val files = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val f = store!!.acquire(com.elad.faceblur.models.PackId.FACES).also { heldFaces = true }
                        val i = store.acquire(com.elad.faceblur.models.PackId.IDENTITY).also { heldId = true }
                        (f[com.elad.faceblur.analysis.FaceDetector.YUNET_MODEL]?.path to i["face_recognition_sface_2021dec.onnx"]?.path)
                    }
                    val yunet = files.first ?: throw com.elad.faceblur.models.ModelMissing(com.elad.faceblur.models.PackId.FACES)
                    val sface = files.second ?: throw com.elad.faceblur.models.ModelMissing(com.elad.faceblur.models.PackId.IDENTITY)
                    val rot = session.info.rotation
                    val upW = if (rot == 90 || rot == 270) session.info.height else session.info.width
                    val upH = if (rot == 90 || rot == 270) session.info.width else session.info.height
                    val plan = com.elad.faceblur.analysis.FaceEmbedder.plan(model, upW, upH)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.elad.faceblur.analysis.FaceEmbedder.group(ctx, session.info.uri, plan, yunet, sface, { me?.isActive == true }) { p ->
                            main.post { if (peopleProgress != null && peopleJob === me) peopleProgress = p }
                        }
                    }
                }
                ensureActive()
                // By itself: an Undo came meanwhile, and a grouping step would clear the redo. Dropped, to be tried again after.
                if (auto && model.canRedo) return@launch
                // Hand edits stay: people already made are kept, and pairs separated by hand are never joined again. The blurs may have been
                // edited meanwhile: only blurs still there are joined, and never two on screen together.
                // Only blurs exactly as they were when the run began, and the rest of a group when some of it was edited or deleted.
                val unchanged = groups.map { g -> g.filter { id -> prints[id] != null && model.fingerprint(id) == prints[id] } }.filter { it.size > 1 }
                // The count is taken at the moment of the join, and the notice goes by what addPeople says it did (blurs deleted meanwhile are no merge).
                val before = model.people().size
                val joined = model.addPeople(unchanged, auto)
                noteCompared(prints.keys.filter { model.fingerprint(it) == prints[it] })
                groupPending = false
                sync()
                val after = model.people().size
                if (auto) {
                    if (joined && after < before) notice = t("פנים מוזגו לאנשים. אפשר לבטל.")
                } else {
                    notice = if (joined && after < before) t("%d פנים מוזגו ל-%d אנשים").format(before, after) else t("לא נמצאו פנים של אותו אדם")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.elad.faceblur.models.ModelMissing) {
                if (!auto) notice = t("כדי למזג פנים של אותו אדם צריך את מודל ההשוואה") else gaveUpGrouping()
            } catch (e: Throwable) {
                android.util.Log.w("ONIT", "grouping faces failed", e)
                // By itself a failure says nothing and is not retried in a loop: the blurs stay as they are, the button stays.
                if (auto) gaveUpGrouping()
                else notice = t("מיזוג הפנים נכשל: %s").format(e.message ?: e.javaClass.simpleName)
            } finally {
                if (heldFaces) store?.release(com.elad.faceblur.models.PackId.FACES)
                if (heldId) store?.release(com.elad.faceblur.models.PackId.IDENTITY)
                if (peopleJob === me) peopleProgress = null
            }
        }
    }

    private fun noteCompared(ids: Collection<Int>) {
        if (model.compared.addAll(ids)) onCompared?.invoke()
    }

    private fun gaveUpGrouping() {
        groupPending = false
        noteCompared(model.tracks.map { it.id })
    }

    /** The person's Cancel: the faces stay blurred and ungrouped, and are not grouped by themselves again. */
    fun cancelGroupFaces() {
        gaveUpGrouping()
        peopleJob?.cancel()
        peopleProgress = null
    }

    /** Turns a person's blurs (every stretch) off, or back on (one undo step). */
    fun togglePersonOff(key: Int) {
        model.togglePersonOff(key)
        sync()
    }

    /** Joins two people by hand (one undo step); false, with a notice, when they are on screen together. */
    fun mergePeople(a: Int, b: Int): Boolean {
        val ok = model.mergePeople(a, b)
        notice = if (ok) t("מוזגו לאדם אחד. אפשר לבטל.") else t("שני אלה מופיעים יחד בסרטון, אז הם לא אותו אדם")
        sync()
        return ok
    }

    /** Splits a person back into the blurs it was made of (one undo step). */
    fun unmergePerson(key: Int) {
        if (model.unmerge(key)) {
            notice = t("הקטעים הופרדו. אפשר לבטל.")
            sync()
        }
    }

    // ------------------------------------------------------------------ who speaks

    /** Speaker detection progress 0..1 while it runs. */
    var speakersProgress by mutableStateOf<Float?>(null)
        private set
    private var speakersJob: Job? = null

    /**
     * Finds who says each sentence (on the device) and gives each speaker a color.
     * @param count the number of speakers, if known (null: found automatically).
     */
    fun detectSpeakers(count: Int?) {
        val mm = models ?: return
        val ctx = appContext ?: return
        if (model.cues.isEmpty() || speakersJob?.isActive == true || subsBusy) return
        pauser()
        // The voice model is downloaded from its card in the panel, never on the way.
        if (!mm.speakerReady) {
            notice = t("כדי למצוא דוברים צריך את מודל הקולות")
            return
        }
        val speakerStore = com.elad.faceblur.models.ModelStore.get(ctx)
        speakersJob = scope.launch {
            speakersProgress = 0f
            var held = false
            try {
                // Checked (size and SHA-256) before it runs, and held while it runs.
                val speakerModel = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    speakerStore.acquire(com.elad.faceblur.models.PackId.SPEAKERS).also { held = true }[ModelManager.SPEAKER_FILE]
                } ?: throw com.elad.faceblur.models.ModelMissing(com.elad.faceblur.models.PackId.SPEAKERS)
                val groups = model.cues.sortedBy { it.startMs }.groupBy { it.group }.values.toList()
                val spans = groups.map { cs -> SpeakerDetector.Span(cs.minOf { it.startMs }, cs.maxOf { it.endMs }) }
                // The sound the subtitles already decoded (a file): nothing is decoded a second time.
                val sound = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ensureSound(ctx, { isActive }) { p -> main.post { if (speakersProgress != null) speakersProgress = p * 0.25f } }
                } ?: throw SubtitleEngine.NoAudioException()
                val labels = SpeakerDetector.detect(sound, speakerModel.path, spans, count) { p ->
                    main.post { if (speakersProgress != null) speakersProgress = p }
                }
                val map = HashMap<Int, Int>()
                groups.forEachIndexed { i, cs -> for (c in cs) map[c.id] = labels[i] }
                model.setSpeakers(map)
                sync()
                val n = labels.distinct().size
                notice = if (n <= 1) t("נמצא דובר אחד") else t("נמצאו %d דוברים, כל אחד בצבע משלו").format(n)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: SubtitleEngine.NoAudioException) {
                notice = t("אין קול בסרטון")
            } catch (e: com.elad.faceblur.subs.AudioDecoder.NotEnoughStorageException) {
                notice = storageNotice(e)
            } catch (e: com.elad.faceblur.models.ModelMissing) {
                notice = t("כדי למצוא דוברים צריך את מודל הקולות")
            } catch (e: Exception) {
                android.util.Log.w("ONIT", "speakers failed", e)
                notice = t("זיהוי הדוברים נכשל: %s").format(e.message ?: e.javaClass.simpleName)
            } finally {
                if (held) speakerStore.release(com.elad.faceblur.models.PackId.SPEAKERS)
                speakersProgress = null
            }
        }
    }

    fun cancelSpeakers() {
        speakersJob?.cancel()
    }

    fun scaleSelectedBy(f: Float) {
        val t = selected ?: return
        model.setScale(t.id, t.scale * f)
        sync()
    }

    /** Size slider: one undo step per slide. */
    fun setSelectedScale(s: Float) {
        val t = selected ?: return
        if (!sliderGesture) {
            model.beginGesture()
            sliderGesture = true
        }
        model.setScale(t.id, s)
        sync()
    }

    fun endSlider() {
        sliderGesture = false
    }

    fun hitTest(x: Float, y: Float): Int? = model.hitTest(frame, x, y, padding, HIT_RADIUS)

    /**
     * A tap on the video: the blur under it is selected; on nothing, or on the blur already selected (a close face can fill the
     * picture), the selection is cleared. [mayClear] false (a press held long): it only ever selects.
     */
    fun tap(x: Float, y: Float, mayClear: Boolean = true) {
        if (addMode) {
            addAt(x, y)
        } else {
            val id = hitTest(x, y)
            if (id != null && id != selectedId) select(id) else if (mayClear) deselect()
        }
    }

    /** New blur at a tapped point (sized from a detection there, if any), then tracked both ways. */
    fun addAt(x: Float, y: Float) {
        addMode = false
        val det = model.detectionAt(frame, x, y)
        val box = det ?: run {
            val w = DEFAULT_SIZE
            val h = w * 1.25f / model.aspect
            Box(x, y + 0.06f * h, w, h)
        }
        val id = model.add(frame, box.cx, box.cy, box.w, box.h)
        cutBarMs = null
        selectedId = id
        sync()
        track(id, 0, fresh = true)
    }

    /** Re-track the selected blur from the current frame: -1 backward, +1 forward. */
    fun trackSelected(dir: Int) {
        val id = selectedId ?: return
        track(id, dir, fresh = false)
    }

    private fun track(id: Int, dir: Int, fresh: Boolean) {
        // Never beside a detection (a blur placed by hand meanwhile stays where it was put).
        if (findFacesProgress != null) return
        val store = session.analysis.frames
        if (store == null) {
            notice = t("מעקב אוטומטי לא זמין לסרטון הזה")
            return
        }
        val t = model.track(id) ?: return
        val from = frame
        val init = model.rawBox(t, from)?.let { b -> Box(b.cx, b.cy, b.w * t.scale, b.h * t.scale) } ?: return
        val scale = t.scale
        if (playing) pauser()
        trackJob?.cancel()
        trackingProgress = 0f
        // ATOMIC: the finally runs even if stopped before it starts.
        trackJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            val me = coroutineContext[Job]
            try {
                val result = withContext(Dispatchers.Default) {
                    ManualTracker(store, model).track(from, init, dir, { isActive }) { p ->
                        main.post { if (me?.isActive == true) trackingProgress = p }
                    }
                }
                if (result.size <= 1) {
                    notice = t("לא הצלחתי לעקוב מכאן. אפשר להזיז את הטשטוש ולקבוע התחלה וסוף ידנית.")
                } else {
                    // The tracker works on the visible size; the path stores it without the user's factor.
                    val unscaled = java.util.TreeMap<Int, Box>()
                    result.forEach { (k, b) -> unscaled[k] = Box(b.cx, b.cy, b.w / scale, b.h / scale) }
                    model.applyTracking(id, unscaled, fresh, undoable = !fresh)
                    val tr = model.track(id)
                    if (tr != null) {
                        val secs = (tr.end - tr.start + 1) / max(1f, model.fps)
                        notice = t("הטשטוש עוקב %.1f שניות. בדוק וקצר אם צריך.").format(secs)
                    }
                }
            } finally {
                if (trackJob === me) trackingProgress = null
                sync()
            }
        }
    }

    fun cancelTracking() {
        trackJob?.cancel()
        trackingProgress = null
    }

    companion object {
        /**
         * The longest a template step is waited for with no editor on screen: a guard against a hang, longer than the longest subtitle run the app allows
         * ([com.elad.faceblur.subs.LongVideoPolicy.Limits.MAX_ESTIMATE_H] hours of work), so a 90 minute video in a batch is not stopped while it works.
         */
        const val IDLE_TIMEOUT_MS = 60L * 60 * 1000

        /** The longest a wait that includes a subtitle run is: the longest run the app allows ([com.elad.faceblur.subs.LongVideoPolicy.Limits.MAX_ESTIMATE_H] hours of work) and an hour, so a 90 minute video in a batch is not stopped while it works. */
        const val SUBS_IDLE_TIMEOUT_MS = (com.elad.faceblur.subs.LongVideoPolicy.Limits.MAX_ESTIMATE_H + 1) * 60L * 60 * 1000

        /** Minimum tap radius, in frame widths. */
        private const val HIT_RADIUS = 0.045f
        /** Width of a new blur when there's no detection under the tap, in frame widths. */
        private const val DEFAULT_SIZE = 0.12f
    }
}

/** The editor's tool panels (see [EditorController.panel]). */
enum class EditorPanel { BLUR, SUBTITLES, LIST, STYLE, VOICE, BACKGROUND, WATERMARK, CUT, STABILIZE, FRAME }

/** Whether the live blur is what the player shows: available, and its GPU effect has not failed here (effects level 2 is the plain video). */
internal fun liveBlurRunning(previewAvailable: Boolean, effectsLevel: Int) = previewAvailable && effectsLevel < 2


/**
 * Whether the guides are on after a tap on their button (their menu opens with them). Turning them off is this button's alone; but guides
 * that came on with the project, their menu not yet seen, get the menu first.
 */
internal fun guidesAfterTap(on: Boolean, menuSeen: Boolean): Boolean = !on || !menuSeen
