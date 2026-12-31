package com.elad.faceblur

import com.elad.faceblur.i18n.t
import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.os.SystemClock
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.subs.ModelManager
import androidx.media3.transformer.ExportException
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.FaceBlurProcessor
import com.elad.faceblur.pipeline.Outcome
import com.elad.faceblur.pipeline.ProcessingErrors
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.pipeline.Watermark
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.plus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.snapshotFlow
import android.os.Handler
import android.os.Looper
import com.elad.faceblur.audio.AudioEdit
import com.elad.faceblur.edit.SplitRule
import com.elad.faceblur.project.ProjectMeta
import com.elad.faceblur.project.DeleteUndo
import com.elad.faceblur.project.ProjectPicture
import com.elad.faceblur.project.ProjectStore
import com.elad.faceblur.project.Tombstones
import com.elad.faceblur.project.UNDO_MS
import com.elad.faceblur.project.thumbCover
import com.elad.faceblur.project.projectFields
import com.elad.faceblur.project.seenHolesOf
import com.elad.faceblur.subs.SubtitleStyle
import com.elad.faceblur.subs.SpeechModel
import com.elad.faceblur.template.BuiltInTemplates
import com.elad.faceblur.template.Template
import com.elad.faceblur.template.TemplateCategory
import com.elad.faceblur.template.TemplateChoice
import com.elad.faceblur.template.TemplateRunner
import com.elad.faceblur.template.TemplateSettings
import com.elad.faceblur.template.TemplateStore
import com.elad.faceblur.template.applyAll
import com.elad.faceblur.template.blankTemplate
import com.elad.faceblur.template.fitSpeechModel
import com.elad.faceblur.batch.BatchOwnFiles
import com.elad.faceblur.batch.Batch
import com.elad.faceblur.batch.BatchItem
import com.elad.faceblur.batch.BatchTranslation
import com.elad.faceblur.batch.BatchMath
import com.elad.faceblur.batch.BatchService
import com.elad.faceblur.batch.BatchState
import com.elad.faceblur.template.toTemplate
import org.json.JSONObject
import com.elad.faceblur.analysis.MaskStore
import com.elad.faceblur.effects.Background
import java.io.File
import java.util.concurrent.Executors

/**
 * What the progress screen shows: a small copy of the frame being processed, and faces found on it.
 * @param stats how the analysis is doing (where detection runs, times), shown on a tap.
 */
class LivePreview(val frame: android.graphics.Bitmap)

sealed interface UiState {
    data object Empty : UiState
    data object Loading : UiState
    /**
     * @param stage 2 export, 3 MP3 (face detection runs in the editor, not here).
     */
    data class Working(
        val info: VideoInfo,
        val stage: Int,
        val progress: Float,
        val subsOnly: Boolean = false,
        /** The export waits for the translations made again after a bleep. */
        val waitingTranslation: Boolean = false,
    ) : UiState
    data class Editing(val info: VideoInfo, val editor: EditorController) : UiState
    data class Done(val info: VideoInfo, val result: Outcome.Saved, val canEdit: Boolean, val subsOnly: Boolean = false, /** The faces were found with fast detection: its warning stays on the result. */ val fast: Boolean = false, /** The same for selfie detection. */ val selfie: Boolean = false, /** Sentences whose translation was not ready, and is not in the video. */ val translationsLeft: Int = 0) : UiState
    /** A saved project whose video can't be read any more: pick it again. [wrong]: the last pick was another video. */
    data class Relink(val project: ProjectMeta, val wrong: Boolean = false) : UiState
    /**
     * [message]: what happened, in words to act on; [details]: the technical part, for a report;
     * [canEdit]: the editor is still there to go back to (an export that failed).
     */
    data class Failed(val info: VideoInfo?, val message: String, val details: String? = null, val canEdit: Boolean = false, val retry: Boolean = true) : UiState
    /** A video's sound saved as an MP3. */
    data class AudioDone(val info: VideoInfo, val result: com.elad.faceblur.audio.Mp3Export.Result, val canEdit: Boolean = false) : UiState
    /** Several videos picked for a batch: choose the template and check the time and space before starting. */
    data class BatchSetup(val videos: List<VideoInfo>) : UiState
    /** The batch's queue (and, when it's done, its results): the batch itself is in [BatchState]. */
    data object BatchRun : UiState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private var stateValue by mutableStateOf<UiState>(UiState.Empty)
    var state: UiState
        get() = stateValue
        private set(v) { stateValue = v }

    var mode by mutableStateOf(BlurMode.BLUR)
    var strength by mutableStateOf(0.6f)
    var padding by mutableStateOf(1.6f)
    var sensitive by mutableStateOf(false)
    /** Fast detection (the hybrid: YuNet at full size + the fused pass); off whenever [sensitive] is on (see [detectMode]). */
    var fast by mutableStateOf(false)
    /** Selfie detection (BlazeFace on every frame); off whenever [sensitive] or [fast] is on (see [detectMode]). */
    var selfie by mutableStateOf(false)
    /** 0..1: more faces blurred, never fewer (see [com.elad.faceblur.analysis.DetectTuning]). */
    var sensitivity by mutableStateOf(0f)

    /** Normal, extended, fast or selfie: one of four, set together. */
    var detectMode: com.elad.faceblur.analysis.DetectMode
        get() = com.elad.faceblur.analysis.DetectMode.of(sensitive, fast, selfie)
        set(v) {
            sensitive = v == com.elad.faceblur.analysis.DetectMode.EXTENDED
            fast = v == com.elad.faceblur.analysis.DetectMode.FAST
            selfie = v == com.elad.faceblur.analysis.DetectMode.SELFIE
        }
    /** Language, theme and export choices (persisted). */
    val prefs = AppPrefs(app)

    /** On-device speech models for subtitles. */
    val models = ModelManager(app)

    /** Every downloadable model, checked; and their downloads (only ever after a tap). */
    val modelStore = com.elad.faceblur.models.ModelStore.get(app)
    val downloads = com.elad.faceblur.models.ModelDownloads.get(app)

    /** The pack is installed and usable (reads the screens' state, so composables recompose). */
    fun packReady(id: com.elad.faceblur.models.PackId): Boolean = modelStore.statuses[id]?.usable == true

    /** The user's templates (and the built-in looks, in [BuiltInTemplates]). */
    val templates = TemplateStore(app)

    /**
     * The export options of this video alone (an applied template's, or a reopened project's). Null:
     * the user's own, in [prefs]. A template never writes to [prefs]: later videos stay as they were.
     */
    var sessionExport by mutableStateOf<com.elad.faceblur.pipeline.ExportOptions?>(null)
        private set
    /** The subtitle look of this video alone (a chosen template's); null: the user's own, in [prefs]. */
    var sessionSubStyle by mutableStateOf<SubtitleStyle?>(null)
        private set

    /** The export options in use now. */
    val exportOptions: com.elad.faceblur.pipeline.ExportOptions get() = baseExport.let { editor?.shownExport(it) ?: it }
    private val baseExport get() = sessionExport ?: prefs.export
    /** The subtitle look in use now. */
    val subtitleStyle: SubtitleStyle get() = sessionSubStyle ?: prefs.subStyle

    /** A change to the export options: kept for this video if a template or project set them, else remembered. */
    fun changeExport(v: com.elad.faceblur.pipeline.ExportOptions) {
        val kept = editor?.changedExport(v, baseExport) ?: v
        if (sessionExport != null) sessionExport = kept else prefs.updateExport(kept)
    }

    /** A change to the subtitle look: kept for this video if a template set it, else remembered. */
    fun changeSubStyle(v: SubtitleStyle) {
        if (sessionSubStyle != null) sessionSubStyle = v else prefs.updateSubStyle(v)
    }

    /** A batch is being processed: it owns the temp files and the models, so a single video waits. */
    val batchRunning: Boolean get() = BatchState.current?.finished == false

    /** The id of the batch being processed now (its folder is locked), or null. */
    val runningBatchId: String? get() = BatchState.current?.takeIf { !it.finished }?.id

    /** True (with a notice) when [batchId] is the batch being processed: its projects can't be renamed or deleted yet. */
    private fun lockedByBatch(batchId: String?): Boolean {
        if (batchId == null || batchId != runningBatchId) return false
        android.widget.Toast.makeText(getApplication(), t("אי אפשר לשנות שם או למחוק בזמן שהעיבוד רץ"), android.widget.Toast.LENGTH_LONG).show()
        return true
    }

    /** True (with a notice) while a batch runs: starting any other processing waits for it. */
    fun blockedByBatch(): Boolean {
        if (!batchRunning) return false
        android.widget.Toast.makeText(getApplication(), t("אצווה רצה כרגע. אפשר להמשיך כשהיא תסתיים."), android.widget.Toast.LENGTH_LONG).show()
        return true
    }

    /** The next video starts with the user's own export options and subtitle look. */
    private fun resetSessionLook() {
        sessionExport = null
        sessionSubStyle = null
    }

    /** The one-time hint ("all the tools are down here") is due in the open editor: a video just picked, never a reopened project. */
    var hintPending by mutableStateOf(false)
        private set

    fun dismissHint() {
        if (!hintPending) return
        hintPending = false
        prefs.hintSeen()
    }

    private var job: Job? = null
    private var editor: EditorController? = null
    /** The editor behind the done screen (for "Save subtitles (SRT)"), null when it is gone. */
    fun doneEditor(): EditorController? = editor

    /** Saved projects, last edited first. */
    var projects by mutableStateOf<List<ProjectMeta>>(emptyList())
        private set
    /** The project of the open session. */
    private var projectId: String? = null
    private var autosave: Job? = null
    /** Writes projects one at a time, also after the screen is gone. */
    private val saver = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** The frame being processed right now (progress screen); null before the first one. */
    /** The last crash's report (shown once, to send to the developer), or null. */
    var crashReport by mutableStateOf<String?>(runCatching { CrashLog.pending(app) }.getOrNull())
        private set

    fun dismissCrash() {
        crashReport = null
        CrashLog.clear(getApplication())
    }

    /** A failure in the editor's background work: shown with its details, not a crash. */
    private val editorErrors = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("ONIT", "editor task failed", e)
        val sw = java.io.StringWriter()
        e.printStackTrace(java.io.PrintWriter(sw))
        main.post { crashReport = "editor task\n\n" + sw.toString().take(20_000) }
    }
    private val editorScope get() = viewModelScope + editorErrors

    var livePreview by mutableStateOf<LivePreview?>(null)
        private set

    /** How the export is doing (the progress screen's stats panel); null until it knows what it is making. */
    var exportStats by mutableStateOf<com.elad.faceblur.pipeline.ExportStats?>(null)
        private set

    /** [snapshot] goes into [history] (one per analysis run) on the main thread. */
    private fun showLive(frame: android.graphics.Bitmap) {
        main.post { if (state is UiState.Working) livePreview = LivePreview(frame) }
    }

    /** The delete that can still be undone (the toast); null: none. */
    var undoable by mutableStateOf<String?>(null)
        private set
    /** How long Undo is offered: longer for who told the system they need more time to read and act. */
    var undoMs by mutableStateOf(UNDO_MS)
        private set
    private var undoTimer: Job? = null

    private val deletes = DeleteUndo(
        object : Tombstones {
            private val sp = app.getSharedPreferences("pending-delete", android.content.Context.MODE_PRIVATE)
            private var ids: Set<String>? = null
            override fun read(): Set<String> = ids ?: sp.getStringSet("ids", null)?.toSet().orEmpty().also { ids = it }
            // Written off the main thread, on the queue that erases: the id is on disk before its project goes.
            override fun write(ids: Set<String>) {
                this.ids = ids
                val edit = sp.edit().putStringSet("ids", ids)
                if (saver.isShutdown) edit.apply() else saver.execute { edit.commit() }
            }
        },
    ) { id, gone ->
        val context = getApplication<Application>()
        saver.execute {
            // Never the open project.
            val open = id == projectId
            if (!open) runCatching { ProjectStore.delete(context, id) }
            val left = !open && ProjectStore.dir(context, id).exists()
            main.post {
                if (!left) gone()
                refreshProjects()
            }
        }
    }

    /** Hides the project now and erases it after [UNDO_MS], unless [undoDelete]. The video itself is never touched. */
    fun requestDelete(id: String): Boolean {
        if (id == projectId) return false
        val p = projects.firstOrNull { it.id == id } ?: return false
        if (lockedByBatch(p.batchId)) return false
        projects = projects.filter { it.id != id }
        deletes.schedule(id)
        undoable = id
        undoTimer?.cancel()
        undoMs = getApplication<Application>().getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            ?.getRecommendedTimeoutMillis(
                UNDO_MS.toInt(),
                android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS,
            )?.toLong() ?: UNDO_MS
        undoTimer = viewModelScope.launch {
            delay(undoMs)
            commitDeletes()
        }
        return true
    }

    fun undoDelete() {
        undoTimer?.cancel()
        undoable = null
        if (deletes.undo()) refreshProjects()
    }

    /** The delete waiting for an undo happens now (the time is up, or the app left the screen). */
    fun commitDeletes() {
        undoTimer?.cancel()
        undoable = null
        deletes.commit()
    }

    init {
        deletes.finishLeftovers()
        refreshProjects()
        // Nothing is downloaded here: every model comes after the user's tap (first-launch sheet,
        // a feature's "download to use" card, or Settings › Models).
    }

    // Only the newest listing is shown: an older one finishing late (say, from before a rename)
    // must not overwrite it.
    private var listing = 0

    fun refreshProjects() {
        val n = ++listing
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { ProjectStore.list(getApplication()) }
            if (n == listing) {
                val hidden = deletes.hidden()
                projects = list.filter { it.id !in hidden }
            }
            // Saved before project.json kept what the list shows: kept now (not the open one, its
            // saves keep it), so listing doesn't read their edits again.
            val app = getApplication<Application>()
            for (p in list) {
                if (!p.countsFromEdits || p.id == projectId) continue
                saver.execute { if (p.id != projectId) runCatching { ProjectStore.keepCounts(app, p.id) } }
            }
        }
    }



    // ------------------------------------------------------------------ batch

    /** The template choice of the batch being set up, and what it comes to. */
    var batchChoice by mutableStateOf(TemplateChoice())
        private set
    var batchSettings by mutableStateOf(TemplateSettings())
        private set
    /** Short notices from the chosen template (a font or picture that's gone). */
    var batchNotes by mutableStateOf<List<String>>(emptyList())
        private set

    private fun idsOf(choice: TemplateChoice): List<String> = listOfNotNull(choice.id)

    /** The user's own say on creating subtitles for the template chosen (null: as the template says). Reset when another is chosen. */
    private var batchSubsOverride: Boolean? = null

    private fun TemplateSettings.withSubs(o: Boolean?) = if (o == null) this else copy(createSubs = o)

    /**
     * [TemplateSettings.neededPacks] with the speech pack of the tier this phone would run (only q8_0 installed: no Standard needed). With no tier of the
     * model installed, the pack a download would fetch (the phone's default tier), so an Accurate-default phone asks for Accurate, not Standard.
     */
    private fun TemplateSettings.packsOnThisPhone(): List<com.elad.faceblur.models.PackId> {
        val run = models.runVariant(speechModel)
        // The download pack is read off the main thread ([refreshDownloadPacks]: it asks the free space); until it is there, Standard as before.
        return neededPacksFor(if (models.isReady(run)) run.pack else downloadPacks[speechModel] ?: run.pack)
    }

    /** The pack a download of each speech model would fetch on this phone (its default tier), kept in state so the screens never ask the disk while composing. */
    private val downloadPacks = androidx.compose.runtime.mutableStateMapOf<SpeechModel, com.elad.faceblur.models.PackId>()

    /** Reads [downloadPacks] again, off the main thread (when the template or the batch changes). */
    private fun refreshDownloadPacks() {
        viewModelScope.launch(Dispatchers.IO) {
            for (m in SpeechModel.entries) runCatching { models.downloadVariant(m, null).pack }.getOrNull()?.let { p -> withContext(Dispatchers.Main) { downloadPacks[m] = p } }
        }
    }

    /**
     * With subtitles to create and the template's speech model not on the phone but the other one
     * there, the other one is used when it can do the job (see [fitSpeechModel]), instead of holding
     * "blur and save directly" back for a download.
     */
    private fun TemplateSettings.fitted(): TemplateSettings = fitSpeechModel(this) { m -> models.isReady(models.runVariant(m)) }

    /** Turns subtitle creation on or off for the batch being set up (the template had it the other way). */
    fun setBatchSubtitles(on: Boolean) {
        batchSubsOverride = on
        recomputeBatch()
    }

    /** The settings a batch's template is laid over (and the previews). */
    fun previewBase(): TemplateSettings = currentSettings()

    private fun recomputeBatch() {
        // A batch never inherits the weaker detections (fast, selfie) chosen for one video: only a template can make a batch use them.
        val base = previewBase().copy(fast = false, selfie = false)
        val notes = ArrayList<String>()
        val chosen = idsOf(batchChoice).mapNotNull { templates.find(it) }.map { templates.usable(it, notes) }
        batchSettings = applyAll(base, chosen).withSubs(batchSubsOverride).fitted()
        batchNotes = notes
        refreshDownloadPacks()
    }

    fun chooseBatchTemplates(choice: TemplateChoice) {
        if (choice != batchChoice) batchSubsOverride = null
        batchChoice = choice
        recomputeBatch()
    }

    /** Videos picked from the gallery for a batch (up to [BatchMath.MAX_VIDEOS] in all; more can be added on the setup screen). */
    fun pickedForBatch(uris: List<Uri>) {
        if (uris.isEmpty() || state is UiState.Working || blockedByBatch()) return
        commitDeletes()
        val existing = (state as? UiState.BatchSetup)?.videos.orEmpty()
        if (existing.isEmpty()) {
            closeSession()
            resetSessionLook()
            batchChoice = TemplateChoice()
            batchSubsOverride = null
            recomputeBatch()
        }
        state = UiState.Loading
        viewModelScope.launch {
            val app = getApplication<Application>()
            val room = (BatchMath.MAX_VIDEOS - existing.size).coerceAtLeast(0)
            val probed = withContext(Dispatchers.IO) {
                uris.filter { u -> existing.none { it.uri == u } }.take(room).mapNotNull { u -> runCatching { VideoInfo.probe(app, u) }.getOrNull() }
            }
            val all = existing + probed
            state = if (all.isEmpty()) UiState.Failed(null, t("לא ניתן לפתוח את הסרטונים שנבחרו")) else UiState.BatchSetup(all)
        }
    }

    fun removeBatchVideo(info: VideoInfo) {
        val setup = state as? UiState.BatchSetup ?: return
        val left = setup.videos.filter { it !== info }
        state = if (left.isEmpty()) UiState.Empty else UiState.BatchSetup(left)
    }

    /** Learned speeds of this phone, for the time estimate. */
    fun batchSpeeds(): BatchMath.Speeds {
        val m = batchSettings.speechModel
        return BatchMath.Speeds(prefs.analysisRatio, prefs.renderRatio, models.expectedSpeed(models.runVariant(m)))
    }

    /** The packs the batch needs and doesn't have (it doesn't start without them). */
    val batchMissingPacks: List<com.elad.faceblur.models.PackId> get() = batchSettings.packsOnThisPhone().filter { !packReady(it) }

    /** The batch waiting for the answer about its translation pack. */
    private var batchAsking: kotlinx.coroutines.Job? = null

    /**
     * Starts the batch. A translating template's pack is asked for first, once: the batch then runs,
     * with it or without translation. Closing the question without an answer doesn't start it.
     */
    fun startBatch() {
        if (batchAsking?.isActive == true || state !is UiState.BatchSetup) return
        if (blockedByBatch()) return
        batchAsking = viewModelScope.launch {
            val answer = BatchTranslation.ask(
                com.elad.faceblur.models.ModelDownloads.get(getApplication()),
                BatchTranslation.packs(batchSettings),
                com.elad.faceblur.models.MeteredQuestion.Without.VIDEOS,
            )
            if (answer != BatchTranslation.Answer.CLOSED) launchBatch()
        }
    }

    /** Starts the batch in a foreground service (it goes on with the screen off) and shows its queue. */
    private fun launchBatch() {
        val setup = state as? UiState.BatchSetup ?: return
        if (blockedByBatch()) return
        // Never a batch with face blur but no face model (it would fail on every video), or without a model it needs.
        if (batchSettings.packsOnThisPhone().any { !modelStore.isUsable(it) }) return
        // A subtitle run of the user's going in the background: the batch does not start (it would make no subtitles, or wait for hours).
        if (batchSettings.createSubs && com.elad.faceblur.subs.SubtitleJobs.current?.running == true) {
            android.widget.Toast.makeText(getApplication(), t("כתוביות של סרטון אחר עדיין נוצרות ברקע. אפשר להתחיל את האצווה כשהן יסתיימו, או לעצור אותן."), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val items = setup.videos.mapIndexed { i, v ->
            val thumb = v.thumbnail?.let { b ->
                val k = 320f / maxOf(b.width, b.height, 1)
                if (k < 1f) android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
            }
            BatchItem(i, v.uri, v.name, v.durationMs, thumb)
        }
        val name = idsOf(batchChoice).mapNotNull { templates.find(it) }.joinToString(" + ") { if (it.builtIn) t(it.name) else it.name }
        val batchId = com.elad.faceblur.project.ProjectStore.newId()
        // The batch keeps its own copy of the template's logo and picture: editing the template meanwhile changes nothing in it.
        val s = runCatching {
            BatchOwnFiles.own(batchSettings, BatchOwnFiles.dir(getApplication<Application>().filesDir), batchId)
        }.getOrDefault(batchSettings)
        BatchState.current = Batch(items, s, name.ifEmpty { t("בלי תבנית") }, batchId).also { it.speeds = batchSpeeds() }
        BatchService.start(getApplication())
        state = UiState.BatchRun
    }

    /** Back to the batch's queue or results (from the home screen). */
    fun showBatch() {
        if (BatchState.current == null || state is UiState.Working) return
        closeSession()
        state = UiState.BatchRun
    }

    /** Leaves the queue screen; the batch goes on in the background. */
    fun leaveBatch() {
        batchAsking?.cancel()
        state = UiState.Empty
    }

    /** Done with the results list. */
    fun closeBatch() {
        BatchState.current?.takeIf { it.finished }?.let { BatchState.current = null }
        state = UiState.Empty
    }

    /** "Check": opens the video's project in the editor. */
    fun checkBatchItem(item: BatchItem) {
        if (blockedByBatch()) return
        item.projectId?.let { openProject(it) }
    }

    // ------------------------------------------------------------------ templates

    /** The template open in the full-screen editor (null: none). */
    var editingTemplate by mutableStateOf<String?>(null)
        private set

    fun editTemplate(id: String) {
        newTemplateDraft = null
        editingTemplate = id
    }

    /** A new template open in the editor, not saved yet (null: none). It is kept only when the editor saves it. */
    var newTemplateDraft by mutableStateOf<Template?>(null)
        private set

    /** "New template" (Settings): the editor opens on a template from scratch (the default settings). */
    fun startNewTemplate() {
        editingTemplate = null
        newTemplateDraft = blankTemplate(templates.newId(), t("תבנית חדשה"))
    }

    fun closeTemplateEditor() {
        editingTemplate = null
        newTemplateDraft = null
    }

    /** A template was saved or restored: a batch being set up with it takes its settings again. */
    fun templateSaved(tpl: Template) {
        if (batchChoice.id == tpl.id) chooseBatchTemplates(batchChoice)
    }

    /** The settings as they stand now, for a batch's template to lay over. */
    private fun currentSettings() = TemplateSettings(
        mode = mode, strength = strength, padding = padding, sensitive = sensitive, fast = fast, selfie = selfie, sensitivity = sensitivity,
        translate = prefs.subsTranslate, translateTo = prefs.translateTarget, subStyle = prefs.subStyle, export = prefs.export,
    )

    /** The packs applying template [id] to [ctrl] needs, beside the faces (subtitles, people), and doesn't have. */
    fun templateMissingPacks(ctrl: EditorController, id: String): List<com.elad.faceblur.models.PackId> {
        val tpl = templates.find(id) ?: return emptyList()
        return templateSteps(ctrl, tpl).packsOnThisPhone()
            .filter { it != com.elad.faceblur.models.PackId.FACES && it != com.elad.faceblur.models.PackId.SELFIE && !packReady(it) }
    }

    /**
     * What applying [tpl] to the open video comes to: the video as it is, with the template's parts over it. Only what the template
     * asks for runs (subtitles, cuts, background and steadying start off in the base, so none is done again by itself).
     */
    private fun templateSteps(ctrl: EditorController, tpl: Template): TemplateSettings {
        val base = settingsOf(ctrl).copy(
            blurOff = false, createSubs = false, cutSilences = false, cutFillers = false,
            background = com.elad.faceblur.effects.Background(), stabilize = 0,
        )
        return applyAll(base, listOf(tpl)).fitted()
    }

    /**
     * The template sheet's "apply": the look comes into the open video, its face detection (if it blurs) starts in the background
     * beside the editing, and its other steps run. A template without face blur never takes blur away.
     * One that translates asks for a missing translation pack first ([BatchTranslation.ask]); closing that question applies nothing.
     */
    fun applyTemplate(ctrl: EditorController, id: String) {
        templateAsking?.cancel()
        val s = templates.find(id)?.let { templateSteps(ctrl, templates.usable(it, ArrayList())) }
        // (Without a ready speech model no subtitles are made, so nothing to translate.)
        val speaks = s != null && ctrl.models?.let { it.isReady(it.runVariant(s.speechModel)) } == true
        val packs = if (speaks) BatchTranslation.packs(s!!).filter { !modelStore.isUsable(it) } else emptyList()
        if (packs.isEmpty()) return startTemplate(ctrl, id)
        templateAsking = editorScope.launch {
            val downloads = com.elad.faceblur.models.ModelDownloads.get(getApplication())
            val answer = BatchTranslation.ask(downloads, packs, com.elad.faceblur.models.MeteredQuestion.Without.VIDEO)
            if (answer != BatchTranslation.Answer.CLOSED && ctrl === editor) startTemplate(ctrl, id, answer == BatchTranslation.Answer.WITHOUT)
        }
    }

    /** @param withoutPack "Continue without translation" was answered: the translating step doesn't ask again. */
    private fun startTemplate(ctrl: EditorController, id: String, withoutPack: Boolean = false) {
        val found = templates.find(id) ?: return
        val notes = ArrayList<String>()
        val tpl = templates.usable(found, notes)
        val s = templateSteps(ctrl, tpl)
        // Only for this video: the user's own export options and subtitle look stay as they are.
        if (tpl.export != null) sessionExport = s.export
        // The template's choice of what is burned in, over an earlier one of this video.
        tpl.subs?.burn?.let {
            ctrl.subsShow = it
            ctrl.subsPicked = false
        }
        if (tpl.subs != null) sessionSubStyle = s.subStyle
        // Said and saved before anything waits: leaving at once leaves a project that knows face blur was asked for.
        if (tpl.blursFaces) {
            ctrl.session.blurWanted = true
            saveProject(ctrl)
        }
        // A template applied over one still running takes its place.
        ctrl.endTemplate()
        templateJob?.cancel()
        ctrl.templateRunning = true
        ctrl.askForTranslationPacks = !withoutPack
        templateJob = editorScope.launch {
            val me = coroutineContext[Job]
            try {
            val dir = ctrl.session.projectDir
            sessionExport?.let { e ->
                if (dir != null && e.watermark.logo != null) {
                    sessionExport = withContext(Dispatchers.IO) { runCatching { e.copy(watermark = Watermark.withOwnCopy(e.watermark, dir)) }.getOrDefault(e) }
                }
            }
            if (ctrl !== editor) return@launch
            // What face blur could not start with (a model that is missing) is what the person reads at the end.
            var missing: String? = null
            if (tpl.blursFaces) {
                val now = ctrl.session.settings
                ctrl.session.settings = Settings(s.mode, s.strength, s.padding, now.sensitive, now.fast, now.sensitivity, now.selfie)
                ctrl.rebuildPreview()
                missing = ctrl.detectWith(s.detect, s.sensitivity)
                // The model is not on the phone yet: its "download to use" card is in the faces panel.
                if (ctrl.awaitingPack != null) ctrl.openPanel(com.elad.faceblur.edit.EditorPanel.BLUR)
            }
            saveProject(ctrl)
            if (s.hasProcessing) applyTemplateAsync(ctrl, s, missing)
            else (missing ?: notes.firstOrNull())?.let { ctrl.notice = it }
            } finally {
                // (A template applied over this one keeps it on.)
                if (templateJob === me || templateJob?.isActive != true) {
                    ctrl.templateRunning = false
                    ctrl.askForTranslationPacks = true
                }
            }
        }
    }

    /** The editor's current choices as settings (for "Save as template"). */
    fun settingsOf(ctrl: EditorController): TemplateSettings {
        val st = ctrl.session.settings
        val model = if (models.isReady(models.runVariant(SpeechModel.HEBREW)) || !models.isReady(models.runVariant(SpeechModel.MULTILINGUAL))) SpeechModel.HEBREW else SpeechModel.MULTILINGUAL
        return TemplateSettings(
            blurOff = ctrl.session.subtitlesOnly,
            mode = st.mode, strength = st.strength, padding = st.padding, sensitive = st.sensitive, fast = st.fast, selfie = st.selfie, sensitivity = st.sensitivity,
            createSubs = ctrl.model.cues.isNotEmpty(),
            speechModel = model, language = model.language,
            translate = ctrl.translateOnCreate,
            translateTo = ctrl.translateTo ?: com.elad.faceblur.subs.SubLanguages.NONE.takeUnless { ctrl.translateAuto },
            subStyle = subtitleStyle,
            split = ctrl.split,
            noGaps = ctrl.subTiming.noGaps,
            audio = ctrl.audio.copy(gainDb = 0f),
            cutSilences = ctrl.cutCount > 0, cutFillers = ctrl.cutCount > 0 && ctrl.model.cues.isNotEmpty(),
            background = ctrl.background,
            stabilize = ctrl.stabilizeLevel,
            export = exportOptions,
        )
    }

    /** Which categories the editor has something in (the ones "Save as template" offers on). */
    fun categoriesInUse(ctrl: EditorController): Set<TemplateCategory> = buildSet {
        add(TemplateCategory.EXPORT)
        if (!ctrl.session.subtitlesOnly) add(TemplateCategory.BLUR)
        if (ctrl.model.cues.isNotEmpty()) add(TemplateCategory.SUBTITLES)
        val a = ctrl.audio
        if (a.voice != com.elad.faceblur.audio.VoiceFx.NONE || a.denoise > 0 || a.enhance || a.loud) add(TemplateCategory.VOICE)
        if (ctrl.cutCount > 0) add(TemplateCategory.CUTS)
        if (ctrl.background.active) add(TemplateCategory.BACKGROUND)
        if (ctrl.stabilizeLevel > 0) add(TemplateCategory.STABILIZE)
    }

    /** Saves the editor's choices as the user's template [name], with the [keep] categories (the files are copied off the main thread). */
    fun saveEditorAsTemplate(ctrl: EditorController, name: String, keep: Set<TemplateCategory>) {
        val id = templates.newId()
        var s = settingsOf(ctrl)
        // A template made now never carries the old automatic: with no language picked it is saved without the translation, and that is said.
        // What the menu shows as chosen is what is saved (the old automatic's language, or the one the translations are in, too).
        val shown = ctrl.chosenTarget(ctrl.spokenLanguage)
        val noTarget = s.translate && shown == null
        if (s.translate) s = s.copy(translate = shown != null, translateTo = shown)
        val tpl0 = s.toTemplate(id, name.trim().take(60).ifBlank { t("תבנית חדשה") }, keep)
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    var tpl = tpl0
                    tpl.background?.let { b -> tpl = tpl.copy(background = templates.withOwnImage(b, id)) }
                    tpl = templates.withOwnLogo(tpl)
                    templates.save(tpl)
                    tpl
                }.getOrNull()
            }
            ctrl.notice = when {
                saved == null -> t("התבנית לא נשמרה")
                noTarget && TemplateCategory.SUBTITLES in keep -> t("התבנית נשמרה בלי תרגום: לא נבחרה שפת תרגום")
                else -> t("התבנית נשמרה")
            }
        }
    }

    /** Runs the chosen template's processing on the open editor session (the editor is on screen): part of [templateJob], which goes with the editor. */
    private suspend fun applyTemplateAsync(ctrl: EditorController, s: TemplateSettings, first: String? = null) {
        first?.let { ctrl.notice = it }
        // (The strip under the video says it runs, with Cancel: the same job.)
        val me = currentCoroutineContext()[Job]
        ctrl.templateJob = me
        try {
            val notes = TemplateRunner.applyProcessing(ctrl, s) { ctrl.templateStep = it }
            ctrl.notice = notes.message(first, t("התבנית הוחלה"))
        } finally {
            if (ctrl.templateJob === me) {
                ctrl.templateJob = null
                ctrl.templateStep = null
            }
        }
    }

    /** Every new editing session is saved as a project. */
    private suspend fun beginProject(ctrl: EditorController) {
        val s = ctrl.session
        val id = ProjectStore.newId()
        projectId = id
        val dir = ProjectStore.dir(getApplication(), id)
        s.projectDir = dir
        // A logo a template brought is copied into the project: it stays when the template changes or goes.
        sessionExport?.let { e ->
            if (e.watermark.logo != null) {
                sessionExport = withContext(Dispatchers.IO) {
                    runCatching { e.copy(watermark = Watermark.withOwnCopy(e.watermark, dir)) }.getOrDefault(e)
                }
            }
        }
        val json = ctrl.projectFields(subtitleStyle, sessionExport)
            .put("v", 1)
            .put("name", s.info.name)
            .put("uri", s.info.uri.toString())
            .put("created", System.currentTimeMillis())
            .put("durationMs", s.info.durationMs)
            .put("subtitlesOnly", s.subtitlesOnly)
            .put("analysisMs", s.analysisMs)
        val edits = ctrl.model.exportState().let { if (s.subtitlesOnly) it.withTimes(s.analysis.times) else it }
        val picture = pictureOf(ctrl)
        val app = getApplication<Application>()
        saver.execute {
            runCatching { ProjectStore.create(app, id, s.analysis, picture, json, edits) }
                .onFailure { android.util.Log.w("ONIT", "project not saved", it) }
            main.post { refreshProjects() }
        }
        startAutosave(ctrl)
    }

    /** The project's picture as the editor is now: the video's frame and the blurs over it ([ProjectStore.save] decides what of it is stored). */
    private fun pictureOf(ctrl: EditorController) = ProjectPicture(
        ctrl.session.info.thumbnail,
        thumbCover(ctrl.model, ctrl.session.settings.padding),
    )

    /** "Find faces" ran in a subtitles-only project: its analysis is saved again, then the edits. */
    private fun persistFaces(ctrl: EditorController) {
        val id = projectId ?: return
        if (ctrl !== editor) return
        val app = getApplication<Application>()
        val analysis = ctrl.session.analysis
        val fields = ctrl.projectFields(subtitleStyle, sessionExport)
        val edits = ctrl.model.exportState()
        // Called as the detection ends, so its blurs are all there (the progress is not cleared yet).
        val picture = ProjectPicture(ctrl.session.info.thumbnail, thumbCover(ctrl.model, ctrl.session.settings.padding))
        val session = ctrl.session
        saver.execute {
            runCatching { ProjectStore.saveDetection(app, id, fields, edits, picture, analysis) { session.analysisOnDisk = true } }
                .onFailure { android.util.Log.w("ONIT", "project not saved", it) }
            main.post { if (state !is UiState.Editing) refreshProjects() }
        }
    }

    private fun startAutosave(ctrl: EditorController) {
        ctrl.onFacesFound = { persistFaces(ctrl) }
        ctrl.onBlurChanged = { if (ctrl === editor) saveProject(ctrl) }
        ctrl.onCompared = { if (ctrl === editor) saveProject(ctrl) }
        ctrl.onFindFaces = {
            if (ctrl === editor) {
                saveProject(ctrl)
                // The queue runs in order: once an empty task has run, the save before it has.
                withContext(saver.asCoroutineDispatcher()) {}
            }
        }
        autosave?.cancel()
        autosave = viewModelScope.launch {
            snapshotFlow { listOf(ctrl.version, ctrl.audio, ctrl.split, ctrl.subTiming, subtitleStyle, sessionExport, ctrl.background, ctrl.masksReady, ctrl.session.settings, ctrl.stabilizeLevel, ctrl.translateTo, ctrl.subsShow, ctrl.subsPicked, ctrl.safeZoneOn, ctrl.safePlatform, ctrl.safeMirrored, ctrl.session.blurWanted, ctrl.session.checkDone, ctrl.session.okDone, ctrl.session.seenHoles, ctrl.session.lighterNoteClosed) }
                .drop(1)
                .collectLatest {
                    delay(1500)
                    saveProject(ctrl)
                }
        }
    }

    /** Saves the open project now (its state is copied here; written in the background). */
    fun saveProject(ctrl: EditorController? = editor) {
        val id = projectId ?: return
        if (ctrl == null) return
        val fields = ctrl.projectFields(subtitleStyle, sessionExport)
        val edits = ctrl.model.exportState()
        val picture = pictureOf(ctrl)
        val app = getApplication<Application>()
        val session = ctrl.session
        val times = session.analysis.times
        val unsearched = session.subtitlesOnly
        val wanted = session.blurWanted
        saver.execute {
            // Read here, after any write of the analysis queued before this save.
            val held = !session.analysisOnDisk
            runCatching { ProjectStore.save(app, id, if (held) ProjectStore.heldBack(fields, wanted) else fields, if (held || unsearched) edits.withTimes(times) else edits, picture) }
                .onFailure { android.util.Log.w("ONIT", "project not saved", it) }
            main.post { if (state !is UiState.Editing) refreshProjects() }
        }
    }

    /** The "subtitles ready" notification was tapped: its project opens, unless an editor is already open. */
    fun openFromNotification(id: String) {
        // A notification of a project that was deleted meanwhile opens nothing.
        if (editor == null && ProjectStore.exists(getApplication(), id)) openProject(id)
    }

    /** Opens a saved project. [resume]: an unfinished face detection starts again by itself ("open and continue"). */
    fun openProject(id: String, resume: Boolean = false) {
        if (state is UiState.Working || blockedByBatch()) return
        // A project being opened is not deleted from under its editor.
        deletes.cancel(id)
        if (undoable == id) undoable = null
        job?.cancel()
        closeSession()
        resetSessionLook()
        hintPending = false
        state = UiState.Loading
        job = viewModelScope.launch {
            val app = getApplication<Application>()
            val loaded = try {
                withContext(Dispatchers.IO) { ProjectStore.load(app, id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Errors too (a native library that didn't load): reported, not a crash.
                android.util.Log.w("ONIT", "project not loaded", e)
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                crashReport = "loading project $id\n\n" + sw.toString().take(20_000)
                state = UiState.Failed(null, t("לא ניתן לפתוח את הפרויקט"))
                return@launch
            }
            val info = try {
                withContext(Dispatchers.IO) { VideoInfo.probe(app, loaded.meta.uri) }
            } catch (e: CancellationException) {
                loaded.analysis.close()
                throw e
            } catch (e: Exception) {
                loaded.analysis.close()
                state = UiState.Relink(loaded.meta)
                return@launch
            }
            // Anything that goes wrong from here (an old or damaged project) is reported, not a crash.
            try {
            val j = loaded.json
            val sj = j.optJSONObject("settings") ?: JSONObject()
            val settings = Settings(
                runCatching { BlurMode.valueOf(sj.optString("mode")) }.getOrDefault(BlurMode.BLUR),
                sj.optDouble("strength", 0.6).toFloat(),
                sj.optDouble("padding", 1.6).toFloat(),
                sj.optBoolean("sensitive"),
                sj.optBoolean("fast"),
                sj.optDouble("sensitivity", 0.0).toFloat(),
                sj.optBoolean("selfie"),
            )
            val session = EditSession(info, settings, loaded.analysis, j.optLong("analysisMs"), j.optBoolean("subtitlesOnly"))
            loaded.edits?.let { session.model.restore(it) }
            session.blurWanted = j.optBoolean("faceBlurPending") || !session.subtitlesOnly
            session.checkDone = j.optBoolean("checkDone")
            session.okDone = j.optBoolean("okDone")
            session.seenHoles = seenHolesOf(j)
            session.lighterNoteClosed = j.optBoolean("lighterNoteClosed")
            val dir = ProjectStore.dir(app, id)
            session.projectDir = dir
            session.masks = withContext(Dispatchers.IO) { MaskStore.open(File(dir, "masks.bin"), File(dir, "masks.bin.idx")) }
            val ctrl = EditorController(session, editorScope, app, models, prefs)
            // A project made from a template (it has its own export) keeps the template's export and
            // subtitle look for this session only; the user's own settings stay as they are.
            val style = j.optString("style").takeIf { it.isNotBlank() }?.let { SubtitleStyle.fromJson(it) }
            val ownExport = j.optJSONObject("export")?.let { com.elad.faceblur.pipeline.ExportOptions.fromJson(it) }
            if (ownExport != null) {
                sessionExport = ownExport
                sessionSubStyle = style ?: prefs.subStyle
            } else {
                style?.let { prefs.updateSubStyle(it) }
            }
            val sp = j.optJSONObject("split")
            ctrl.restore(
                SplitRule(sp?.optInt("words") ?: 0, sp?.optInt("chars") ?: 0),
                AudioEdit.fromJson(j.optJSONObject("audio")),
                j.optInt("frame"),
                Background.fromJson(j.optJSONObject("background")),
                when (val st = j.opt("stabilize")) { is Boolean -> if (st) 2 else 0; is Number -> st.toInt(); else -> 0 },
                com.elad.faceblur.project.subTimingOf(j),
            )
            ctrl.restoreTranslateTo(j.optString("translateTo"))
            ctrl.subsShow = com.elad.faceblur.project.subsShowOf(j)
            ctrl.subsPicked = j.optBoolean("subsPicked")
            j.optJSONArray("grouped")?.let { a -> for (i in 0 until a.length()) ctrl.model.compared.add(a.optInt(i)) }
            // The safe zone's view aid, as it was left with this project (older projects have none: off).
            j.optJSONObject("safeZone")?.let { z ->
                ctrl.safeZoneOn = z.optBoolean("on", false)
                ctrl.safeMirrored = z.optBoolean("mirrored", false)
                runCatching { com.elad.faceblur.template.Platform.valueOf(z.optString("platform")) }.getOrNull()?.let { ctrl.restoreSafePlatform(it) }
            }
            editor = ctrl
            ctrl.baseSubs = { baseExport.subs }
            ctrl.projectIdOf = { projectId }
            ctrl.attachSubtitleJob()
            projectId = id
            startAutosave(ctrl)
            state = UiState.Editing(info, ctrl)
            if (resume && session.faceBlurPending) {
                ctrl.findFaces()
                // Without the model the download's card is what there is to do: the faces panel opens on it.
                if (ctrl.awaitingPack != null) ctrl.openPanel(com.elad.faceblur.edit.EditorPanel.BLUR)
            }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("ONIT", "project not opened", e)
                runCatching { loaded.analysis.close() }
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                crashReport = "opening project $id\n\n" + sw.toString().take(20_000)
                state = UiState.Failed(null, t("לא ניתן לפתוח את הפרויקט"))
            }
        }
    }

    /** The project's video, picked again. */
    fun relink(uri: Uri) {
        if (blockedByBatch()) return
        val project = (state as? UiState.Relink)?.project ?: return
        commitDeletes()
        state = UiState.Loading
        viewModelScope.launch {
            val app = getApplication<Application>()
            val info = try {
                withContext(Dispatchers.IO) { VideoInfo.probe(app, uri) }
            } catch (e: Exception) {
                state = UiState.Relink(project, wrong = true)
                return@launch
            }
            if (project.durationMs > 0 && kotlin.math.abs(info.durationMs - project.durationMs) > 1500) {
                state = UiState.Relink(project, wrong = true)
                return@launch
            }
            withContext(Dispatchers.IO) { ProjectStore.relink(app, project.id, uri) }
            openProject(project.id)
        }
    }

    fun deleteProject(id: String) {
        if (lockedByBatch(projects.firstOrNull { it.id == id }?.batchId)) return
        val app = getApplication<Application>()
        projects = projects.filter { it.id != id }
        saver.execute {
            ProjectStore.delete(app, id)
            main.post { refreshProjects() }
        }
    }

    /** Deletes a batch's folder: its projects (not the videos saved in the gallery). */
    fun deleteBatchFolder(batchId: String) {
        if (lockedByBatch(batchId)) return
        val app = getApplication<Application>()
        // A project of the folder whose Undo is showing stays: its own delete decides, so Undo really brings it back.
        val keep = deletes.hidden()
        projects = projects.filter { it.batchId != batchId }
        saver.execute {
            runCatching { ProjectStore.deleteBatch(app, batchId, keep) }
            main.post { refreshProjects() }
        }
    }

    fun renameBatchFolder(batchId: String, name: String) {
        if (lockedByBatch(batchId)) return
        val n = name.trim().take(80)
        val app = getApplication<Application>()
        saver.execute {
            runCatching { ProjectStore.renameBatch(app, batchId, n) }
            main.post { refreshProjects() }
        }
    }

    fun renameProject(id: String, name: String) {
        if (lockedByBatch(projects.firstOrNull { it.id == id }?.batchId)) return
        val n = name.trim().take(80)
        if (n.isEmpty()) return
        val app = getApplication<Application>()
        saver.execute {
            runCatching { ProjectStore.rename(app, id, n) }
            main.post { refreshProjects() }
        }
    }

    /** Closes the editor (the project is saved) and goes home. */
    fun closeEditor() {
        job?.cancel()
        closeSession()
        state = UiState.Empty
        refreshProjects()
    }

    /** A video was picked (or shared): the editor opens on it at once, with no face detection (face blur is turned on from there). */
    fun load(uri: Uri) {
        if (state is UiState.Working || blockedByBatch()) return
        // A delete still waiting happens first: erasing it later could take back the access to a video picked again.
        commitDeletes()
        job?.cancel()
        closeSession()
        resetSessionLook()
        hintPending = false
        state = UiState.Loading
        job = viewModelScope.launch {
            val info = try {
                withContext(Dispatchers.IO) { VideoInfo.probe(getApplication(), uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = UiState.Failed(null, e.message ?: t("לא ניתן לפתוח את הסרטון"))
                return@launch
            }
            guard(info, onCancel = { state }) {
                val analysis = withContext(Dispatchers.IO) { FaceBlurProcessor.framesOnly(getApplication(), info) }
                val session = EditSession(info, Settings(mode, strength, padding, sensitive, fast, sensitivity, selfie), analysis, 0, subtitlesOnly = true)
                val ctrl = EditorController(session, editorScope, getApplication(), models, prefs)
                editor = ctrl
                ctrl.baseSubs = { baseExport.subs }
                ctrl.projectIdOf = { projectId }
                ctrl.attachSubtitleJob()
                beginProject(ctrl)
                ctrl.autoPlay = true
                hintPending = !prefs.wasHintSeen
                state = UiState.Editing(info, ctrl)
            }
        }
    }

    /** Opens the editor on the current session (after export, or with no faces found). */
    fun edit() {
        val ctrl = editor ?: return
        state = UiState.Editing(ctrl.session.info, ctrl)
    }

    /** The export sheet's "sound only (MP3)": the editor's export saves the sound, with its edits, as an MP3. */
    var exportAudioOnly by mutableStateOf(false)

    fun export() {
        val ctrl = editor ?: return
        if (blockedByBatch()) return
        // While faces are being found the blurs are not all there yet: nothing is exported then.
        if (ctrl.findFacesProgress != null) {
            ctrl.notice = t("הייצוא יתאפשר כשזיהוי הפנים יסתיים")
            return
        }
        // Nor while a blur is being followed: it would be exported half followed (video and MP3 alike). The button is off then; this
        // holds for every other way here.
        if (ctrl.trackingProgress != null) {
            ctrl.notice = t("הייצוא יתאפשר כשהמעקב אחרי הפנים יסתיים")
            return
        }
        ctrl.pauser()
        ctrl.cancelSubtitles()
        // Nothing is grouped while an export runs, and no detector stays made beside it.
        ctrl.endGroupingForNow()
        ctrl.dropPreparedDetector()
        val info = ctrl.session.info
        if (exportAudioOnly) {
            exportMp3(ctrl)
            return
        }
        // The people background has no masks (yet): saving would leave it out without a word.
        if (com.elad.faceblur.edit.MaskPolicy.exportBlocked(ctrl.background, ctrl.peopleMasksOk)) {
            ctrl.notice = t("הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע.")
            ctrl.peopleBlockTries++
            return
        }
        state = UiState.Working(info, 2, 0f)
        job = viewModelScope.launch {
            guard(info, onCancel = { UiState.Editing(info, ctrl) }) { render(ctrl) }
        }
    }

    /**
     * The sound as an MP3 with the same edits as the video export (voice change, cuts, bleeps,
     * sound effects, cleanup). If they can't be applied the export fails: the original sound is
     * never saved instead (the voice change is for anonymity).
     */
    private fun exportMp3(ctrl: EditorController) {
        val info = ctrl.session.info
        state = UiState.Working(info, 3, 0f)
        job = viewModelScope.launch {
            guard(info, onCancel = { UiState.Editing(info, ctrl) }) {
                val audio = ctrl.audio
                val route = com.elad.faceblur.audio.Mp3Plan.route(audio, ctrl.model.bleeps.size, ctrl.model.sfx.size, !ctrl.model.cutMap().isEmpty)
                val base = info.name.substringBeforeLast('.') + "_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                fun progress(from: Float, span: Float) = { p: Float ->
                    viewModelScope.launch(Dispatchers.Main) { if (state is UiState.Working) state = UiState.Working(info, 3, from + span * p) }
                    Unit
                }
                val r = when (route) {
                    com.elad.faceblur.audio.Mp3Plan.Route.NO_SOUND -> throw com.elad.faceblur.pipeline.MutedSoundException()
                    com.elad.faceblur.audio.Mp3Plan.Route.RAW -> withContext(Dispatchers.IO) {
                        com.elad.faceblur.audio.Mp3Export.convert(getApplication(), info.uri, base, isActive = { isActive }, onProgress = progress(0f, 1f))
                    }
                    com.elad.faceblur.audio.Mp3Plan.Route.EDITED -> {
                        val edited = FaceBlurProcessor(getApplication()).renderAudio(info, ctrl.model, audio, ctrl.decodedSound, progress(0f, 0.5f))
                        try {
                            withContext(Dispatchers.IO) {
                                com.elad.faceblur.audio.Mp3Export.convert(getApplication(), Uri.fromFile(edited), base, isActive = { isActive }, onProgress = progress(0.5f, 0.5f))
                            }
                        } finally {
                            edited.delete()
                        }
                    }
                }
                state = UiState.AudioDone(info, r, canEdit = true)
            }
        }
    }

    private suspend fun render(ctrl: EditorController) {
        val s = ctrl.session
        // Never save without a people background that is set up (also for templates and batches).
        if (com.elad.faceblur.edit.MaskPolicy.exportBlocked(ctrl.background, ctrl.peopleMasksOk)) throw com.elad.faceblur.pipeline.MissingMasksException()
        // Nothing is saved while faces are being found (every way here, whatever asked for it).
        check(ctrl.findFacesProgress == null)
        // What the screens after it need, read before the work starts.
        val subsOnly = s.subtitlesOnly
        livePreview = null
        exportStats = null
        val counters = com.elad.faceblur.pipeline.ExportCounters()
        val history = com.elad.faceblur.pipeline.ExportHistory()
        // The progress screen speaks of subtitles only where that is what is being made.
        val words = subsOnly && ctrl.model.cues.isNotEmpty()
        // Translations on their way after a bleep are waited for; one that does not come is left out, never the old one.
        val confirmed = ctrl.maskGate()
        if (ctrl.autoTranslate.coming.isNotEmpty()) state = UiState.Working(s.info, 2, 0f, words, waitingTranslation = true)
        val translationsLeft = ctrl.settleThenCheck(confirmed)
        if (translationsLeft == null) {
            ctrl.notice = t("בזמן ההמתנה משהו השתנה ואולי תיראה מילה מצופצפת. בדוק ואשר שוב.")
            ctrl.askExportAgain = true
            state = UiState.Editing(s.info, ctrl)
            return
        }
        state = UiState.Working(s.info, 2, 0f, words)
        saveProject(ctrl)
        // An export from the editor does not save .srt files by itself (there is no switch): "Save subtitles (SRT)"
        // is an action of the subtitles panel and of the done screen. A template's choice (also after editing the video) is kept.
        val export = exportOptions.forEditorExport(ownedBySession = sessionExport != null)
        // Whatever way it ends (saved, failed, cancelled), the stats go.
        val saved = try {
            FaceBlurProcessor(getApplication()).render(
                s.info, s.settings, s.analysis, s.model, s.analysisMs, export, subtitleStyle, ctrl.audio,
                ctrl.background, s.masks,
                stabilizer = ctrl.stabilizer,
                onPreview = { frame -> showLive(frame) },
                counters = counters,
                sound = ctrl.decodedSound,
            ) { p ->
                state = UiState.Working(s.info, 2, p, words)
                // The progress comes several times a second (the stats sample about five): the counters are read with it.
                history.add(counters.snapshot(android.os.SystemClock.elapsedRealtime()))?.let { exportStats = it }
            }
        } finally {
            exportStats = null
        }
        if (s.analysisMs > 0 && saved.renderMs > 0) prefs.renderRatio = saved.renderMs.toFloat() / s.analysisMs
        state = UiState.Done(s.info, saved, canEdit = true, subsOnly = subsOnly, fast = !subsOnly && s.settings.fast, selfie = !subsOnly && s.settings.selfie, translationsLeft = translationsLeft)
    }

    private suspend fun guard(info: VideoInfo, onCancel: () -> UiState, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            state = onCancel()
            throw e
        } catch (e: Exception) {
            android.util.Log.w("FaceBlur", "processing failed", e)
            state = UiState.Failed(info, ProcessingErrors.friendly(e), ProcessingErrors.technical(e), canEdit = editor != null, retry = e !is com.elad.faceblur.pipeline.MissingMasksException)
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }

    fun reset() {
        job?.cancel()
        closeSession()
        state = UiState.Empty
    }

    /** A template being applied to the open editor. */
    private var templateJob: Job? = null

    /** A template waiting for the answer about its translation pack. */
    private var templateAsking: Job? = null

    private fun closeSession() {
        batchAsking?.cancel()
        exportAudioOnly = false
        autosave?.cancel()
        autosave = null
        editor?.let { saveProject(it) }
        // "Find faces" stops with the editor (the project keeps saying it is not finished).
        editor?.cancelFindFaces()
        editor?.forgetTemplate()
        templateJob?.cancel()
        templateJob = null
        templateAsking?.cancel()
        // An editor with no project to come back to: its decoded sound (the original voice) is not kept.
        editor?.markClosed()
        if (projectId == null) editor?.let { e ->
            val app = getApplication<Application>()
            val u = e.session.info.uri
            val key = e.soundKey
            saver.execute { com.elad.faceblur.subs.SoundCleanup.forget(app, u, key) }
        }
        projectId = null
        editor?.cancelTracking()
        // A subtitle run goes on without the editor (its service keeps it alive); it is picked up when the video is opened again.
        editor?.detachSubtitles()
        editor?.cancelMotion()
        editor?.session?.close()
        editor = null
    }

    override fun onCleared() {
        closeSession()
        commitDeletes()
        saver.shutdown()
    }
}
