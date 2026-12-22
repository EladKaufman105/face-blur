package com.elad.faceblur.ui

import com.elad.faceblur.i18n.t
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.elad.faceblur.LivePreview
import com.elad.faceblur.MainViewModel
import com.elad.faceblur.batch.BatchMath
import com.elad.faceblur.batch.BatchState
import com.elad.faceblur.UiState
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.VideoInfo
import kotlin.math.roundToInt

@Composable
fun MainScreen(vm: MainViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (vm.state is UiState.Relink) vm.relink(uri) else vm.load(uri)
    }
    val pick = {
        // A delete waiting for its Undo happens first, so it can't take back the access to what is picked now.
        vm.commitDeletes()
        if (!vm.blockedByBatch()) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }
    val batchPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(BatchMath.MAX_VIDEOS)) { uris ->
        if (uris.isNotEmpty()) vm.pickedForBatch(uris)
    }
    val pickBatch = {
        vm.commitDeletes()
        if (!vm.blockedByBatch()) batchPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }
    val state = vm.state
    val working = state is UiState.Working
    var saveTemplate by remember { mutableStateOf(false) }
    var templateSheet by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    // The manager was open when a template was opened for editing: it comes back after.
    var backToManager by remember { mutableStateOf(false) }
    // The settings page, over whatever is on screen (kept while a template is edited from it).
    var showSettings by rememberSaveable { mutableStateOf(false) }
    // How far the projects were opened ("Show more", the folders): kept while the editor is open.
    val homeList = rememberHomeListState()

    // "Download on mobile data?" and "model ready", over every screen (the editor's too).
    ModelQuestionHost()

    val view = LocalView.current
    DisposableEffect(working) {
        view.keepScreenOn = working
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(enabled = working) { /* keep the export alive */ }
    // The batch's screens: back goes home (a running batch goes on in the background).
    BackHandler(enabled = state is UiState.BatchSetup || state is UiState.BatchRun) {
        if (state is UiState.BatchRun) vm.leaveBatch() else vm.reset()
    }

    // A new template (Settings): the same editor, on a template that is saved only from it.
    vm.newTemplateDraft?.let { draft ->
        TemplateEditorScreen(
            vm.templates, draft,
            onClose = {
                vm.closeTemplateEditor()
                if (backToManager) { backToManager = false; showTemplates = true }
            },
            onSaved = vm::templateSaved,
            isNew = true,
        )
        return
    }

    // The template editor takes the whole screen (opened from Settings, the Ready screen or the batch setup).
    vm.editingTemplate?.let { id ->
        val tpl = vm.templates.find(id)
        if (tpl == null) {
            // The template is gone: leave the editor (not while composing).
            LaunchedEffect(id) { vm.closeTemplateEditor() }
        } else {
            TemplateEditorScreen(
                vm.templates, tpl,
                onClose = {
                    vm.closeTemplateEditor()
                    if (backToManager) { backToManager = false; showTemplates = true }
                },
                onSaved = vm::templateSaved,
            )
            return
        }
    }

    if (state is UiState.Editing) {
        EditorTheme(vm.prefs.palette) {
            EditorScreen(
                state.editor,
                onClose = vm::closeEditor,
                onExport = vm::export,
                export = vm.exportOptions,
                onExportChange = vm::changeExport,
                subStyle = vm.subtitleStyle,
                onSubStyleChange = vm::changeSubStyle,
                onSaveTemplate = { saveTemplate = true },
                onTemplates = { templateSheet = true },
                hint = vm.hintPending,
                onHintSeen = vm::dismissHint,
                srtSaved = vm.sessionExport?.saveSrt == true,
                audioOnly = vm.exportAudioOnly,
                onAudioOnly = { vm.exportAudioOnly = it },
            )
            if (templateSheet) {
                val ctrl = state.editor
                TemplateSheet(
                    (vm.templates.user + vm.templates.builtIns).map { templateRow(it) },
                    missingFor = { vm.templateMissingPacks(ctrl, it) },
                    onApply = { vm.applyTemplate(ctrl, it) },
                    onSave = { saveTemplate = true },
                    onDismiss = { templateSheet = false },
                )
            }
            if (saveTemplate) {
                val inUse = remember(state.editor) { vm.categoriesInUse(state.editor) }
                SaveTemplateDialog(
                    inUse,
                    onSave = { name, keep ->
                        vm.saveEditorAsTemplate(state.editor, name, keep)
                        saveTemplate = false
                    },
                    onDismiss = { saveTemplate = false },
                )
            }
        }
        return
    }
    // First launch: "ONIT's models", once (after older versions' files were checked, so it marks
    // what's already there), on the home screen; not when every model is already on the device.
    var introClosed by rememberSaveable { mutableStateOf(false) }
    val everythingThere = vm.modelStore.statuses.values.all { it.usable || it.installed == com.elad.faceblur.models.Installed.PENDING }
    if (!introClosed && !vm.downloads.prefs.introSeen && vm.modelStore.migrated && state is UiState.Empty && !showSettings && !everythingThere) {
        ModelsIntroSheet(onDismiss = { introClosed = true })
    }
    if (showTemplates) {
        TemplateManagerSheet(
            vm.templates,
            onEdit = { showTemplates = false; backToManager = true; vm.editTemplate(it.id) },
            onNew = { showTemplates = false; backToManager = true; vm.startNewTemplate() },
            onRestored = vm::templateSaved,
            onDismiss = { showTemplates = false },
        )
    }
    vm.crashReport?.let { report -> CrashDialog(report, onClose = vm::dismissCrash) }

    // A tablet (or a phone on its side): two columns, content not stretched across the screen.
    val wide = isWide()
    Box(if (showSettings) Modifier.clearAndSetSemantics {} else Modifier) {
    if (state is UiState.Empty) {
        HomeRoute(vm, onPick = pick, onBatch = pickBatch, onSettings = { showSettings = true }, listState = homeList)
    } else if (state is UiState.Done) {
        DoneRoute(
            state,
            srtCtrl = if (state.canEdit) vm.doneEditor() else null,
            onEdit = vm::edit,
            onHome = vm::reset,
            onNew = { vm.reset(); pick() },
            backEnabled = !showSettings,
        )
    } else if (state is UiState.AudioDone) {
        AudioDoneRoute(state, onEdit = vm::edit, onHome = vm::reset, onNew = { vm.reset(); pick() }, backEnabled = !showSettings)
    } else if (state is UiState.Failed && state.canEdit) {
        FailedExportRoute(state, onEdit = vm::edit, onRetry = vm::export, backEnabled = !showSettings)
    } else Scaffold(containerColor = MaterialTheme.colorScheme.background) { insets ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(insets),
        ) {
            Box(Modifier.padding(horizontal = if (wide) Space.XL else Space.L)) { Header(onSettings = { showSettings = true }) }
            AnimatedContent(
                targetState = state,
                contentKey = { it::class },
                transitionSpec = {
                    (fadeIn(tween(260, delayMillis = 80)) + slideInVertically(tween(320, delayMillis = 80)) { it / 12 }) togetherWith
                        fadeOut(tween(140))
                },
                modifier = Modifier.weight(1f),
                label = "screen",
            ) { s ->
                if (s is UiState.Working) {
                    // Fills the screen: the video as it's processed, the progress under it.
                    WorkingScreen(s, vm.livePreview, vm.exportStats, onCancel = vm::cancel, wide = wide)
                    return@AnimatedContent
                }
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) Space.XL else Space.L, vertical = Space.L),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                Column(
                    Modifier
                        .widthIn(max = if (!wide) (if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) 680.dp else androidx.compose.ui.unit.Dp.Unspecified) else if (s is UiState.Empty) 1200.dp else 760.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Space.L),
                ) {
                    when (s) {
                        UiState.Empty -> Unit
                        is UiState.Relink -> MessageCard(
                            title = t("הסרטון של הפרויקט לא נמצא"),
                            body = if (s.wrong) t("זה לא אותו סרטון (האורך שונה). בחר את הסרטון המקורי של \"%s\".").format(s.project.name)
                            else t("ייתכן שהוא הועבר או נמחק, או שההרשאה אליו פגה. בחר אותו שוב כדי להמשיך לערוך את \"%s\".").format(s.project.name),
                            primary = t("בחר את הסרטון") to { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                            secondary = t("חזרה") to vm::reset,
                        )
                        UiState.Loading -> Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) {
                            LogoMark(64.dp)
                        }
                        is UiState.Working, is UiState.Editing -> Unit
                        is UiState.BatchSetup -> BatchSetupContent(vm, s, onAddMore = pickBatch, onBack = vm::reset)
                        UiState.BatchRun -> {
                            val batch = BatchState.current
                            if (batch != null) BatchRunContent(vm, batch) else androidx.compose.runtime.LaunchedEffect(Unit) { vm.leaveBatch() }
                        }
                        // Their own screen, without the header.
                        is UiState.Done, is UiState.AudioDone -> Unit
                        // A video or project that can't be opened (a failed export has its own screen).
                        is UiState.Failed -> {
                            s.info?.let { VideoCard(it, onReplace = pick) }
                            MessageCard(
                                title = t("משהו השתבש"),
                                body = s.message,
                                primary = t("בחר סרטון אחר") to { vm.reset(); pick() },
                                secondary = if (s.info != null) t("חזרה") to vm::reset else null,
                                details = s.details,
                            )
                        }
                    }
                    Spacer(Modifier.height(Space.S))
                }
                }
            }
        }
    }
    }
    if (showSettings) {
        SettingsRoute(vm.prefs, onClose = { showSettings = false }, onTemplates = { showTemplates = true })
    }
}

@Composable
internal fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    ClipCard(modifier) { content() }
}

/**
 * The progress screen: the video as it's being processed (faces as they're found, then the
 * finished frames as they're saved, like a render preview), the progress of the whole job and
 * the time left.
 */
@Composable
private fun WorkingScreen(state: UiState.Working, live: LivePreview?, exportStats: com.elad.faceblur.pipeline.ExportStats?, onCancel: () -> Unit, wide: Boolean = false) {
    val eta = rememberEta()
    val left = eta.smooth(eta.remainingMs(state.stage, state.progress))
    val exporting = state.stage == 2
    // A tap on the percentage shows how the export is doing (for tuning on a device).
    var showExportStats by remember { mutableStateOf(false) }
    val frame: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier, contentAlignment = Alignment.Center) {
            LiveFrame(
                live?.frame ?: state.info.thumbnail,
                isLive = live != null,
                label = if (exporting) t("תצוגה חיה של הייצוא") else null,
            )
        }
    }
    val progress: @Composable () -> Unit = {
        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
                WorkHeader(
                    icon = if (state.stage == 3) AppIcons.Music else AppIcons.Download,
                    tint = MaterialTheme.colorScheme.primary,
                    title = if (state.stage == 3) t("ממיר את הסאונד ל-MP3") else t("מייצא"),
                    elapsedMs = android.os.SystemClock.elapsedRealtime() - eta.startedAt,
                    leftMs = left,
                    percent = (state.progress * 100).roundToInt(),
                    onPercent = { if (exporting) showExportStats = !showExportStats },
                )
                ExportStatsPanel(
                    visible = showExportStats && exporting,
                    stats = exportStats,
                    percent = (state.progress * 100).roundToInt(),
                    elapsedMs = android.os.SystemClock.elapsedRealtime() - eta.startedAt,
                    leftMs = left,
                )
                WorkBar(state.progress)
                KeepOpenRow(onCancel)
            }
        }
    }
    if (wide) {
        // Side by side: the video as tall as the screen allows, the progress beside it.
        Row(
            Modifier.fillMaxSize().padding(horizontal = Space.XL, vertical = Space.L),
            horizontalArrangement = Arrangement.spacedBy(Space.XL),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            frame(Modifier.weight(1f).fillMaxHeight())
            // Scrolls when the stats panel makes it taller than the screen.
            Box(Modifier.width(400.dp).verticalScroll(rememberScrollState())) { progress() }
        }
    } else {
        // The frame and the progress together, in the middle: a wide video leaves no hole between them.
        Column(
            Modifier.fillMaxSize().padding(horizontal = Space.XL, vertical = Space.L),
            verticalArrangement = Arrangement.spacedBy(Space.L, Alignment.CenterVertically),
        ) {
            frame(Modifier.fillMaxWidth().weight(1f, fill = false))
            // Scrolls when the stats panel makes it taller than the screen (the frame gives way first).
            Box(Modifier.verticalScroll(rememberScrollState())) { progress() }
        }
    }
}

/** A frame fitted into the space, with the faces found on it outlined and a small label. */
@Composable
private fun LiveFrame(frame: android.graphics.Bitmap?, isLive: Boolean, label: String?) {
    if (frame == null) return
    val image = remember(frame) { frame.asImageBitmap() }
    val a = frame.width.toFloat() / frame.height.coerceAtLeast(1)
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val w = if (maxHeight != androidx.compose.ui.unit.Dp.Infinity && maxWidth / maxHeight > a) maxHeight * a else maxWidth
        val h = w / a
        Box(
            Modifier
                .size(w, h)
                .clip(MaterialTheme.shapes.large)
                .background(Color.Black),
        ) {
            Image(
                image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                alpha = if (isLive) 1f else 0.55f,
            )
            if (label != null && isLive) {
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(Space.M)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = Space.M, vertical = Space.XS),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(Brand.Coral))
                    Spacer(Modifier.width(Space.S))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageCard(
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>?,
    icon: ImageVector = Icons.Filled.Warning,
    color: Color = MaterialTheme.colorScheme.error,
    /** Technical details, folded away (to send if it keeps happening). */
    details: String? = null,
) {
    ClipCard(accent = color) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FeatureTile(icon, color, 44.dp)
                Spacer(Modifier.width(Space.M))
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            }
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            GradientButton(primary.first, primary.second, Modifier.fillMaxWidth(), height = 52.dp)
            if (secondary != null) {
                AccentOutlinedButton(secondary.first, secondary.second, Modifier.fillMaxWidth(), accent = MaterialTheme.colorScheme.onSurfaceVariant, height = 48.dp)
            }
            if (details != null) TechnicalDetails(details)
        }
    }
}

/** What went wrong last time, to send (the app can't send anything on its own). */
@Composable
private fun CrashDialog(report: String, onClose: () -> Unit) {
    val context = LocalContext.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("משהו השתבש")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
                Text(t("האפליקציה נתקלה בשגיאה. שלח את הפרטים כדי שאפשר יהיה לתקן אותה."), style = MaterialTheme.typography.bodyMedium)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        report,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .verticalScroll(rememberScrollState())
                            .padding(Space.M),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                runCatching { context.startActivity(Intent.createChooser(send, null)) }
                onClose()
            }) { Text(t("שלח")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(t("סגור")) } },
    )
}
