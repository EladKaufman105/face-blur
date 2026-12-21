package com.elad.faceblur.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.elad.faceblur.audio.SfxLibrary
import com.elad.faceblur.audio.VoiceFx
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.EditorPanel
import com.elad.faceblur.edit.ExportAspect
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.subs.SubtitleEngine
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Messages, and the progress of work that runs in the background (following a face, making
 * subtitles): off the faces, at the video's bottom edge. Never on the timeline.
 */
@Composable
internal fun EditorMessages(ctrl: EditorController, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(Space.XS),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        if (ctrl.addMode) {
            Banner(t("הקש על הפנים שצריך לטשטש"), action = t("ביטול")) { ctrl.addMode = false }
        } else if (ctrl.model.tracks.isEmpty() && !ctrl.session.subtitlesOnly && ctrl.notice == null && ctrl.panel == null) {
            Banner(t("לא זוהו פנים"), action = t("הוסף טשטוש")) { ctrl.pauser(); ctrl.addMode = true }
        }
        ctrl.notice?.let { msg ->
            LaunchedEffect(msg) {
                // A message with technical details stays long enough to be read (or captured).
                delay(noticeMillis(msg))
                if (ctrl.notice == msg) ctrl.notice = null
            }
        }
        AnimatedContent(
            ctrl.notice,
            transitionSpec = { (fadeIn(tween(Motion.STATE)) + slideInVertically(tween(Motion.STATE)) { it / 2 }) togetherWith fadeOut(tween(Motion.CONTENT)) },
            label = "notice",
        ) { msg -> if (msg != null) Banner(msg) }
        // "Run detection again" came in: what it did, with Undo, for as long as nothing else is edited.
        ctrl.rerunToast?.let { toast ->
            @Suppress("UNUSED_VARIABLE") val v = ctrl.version
            if (ctrl.model.version == toast.token) {
                LaunchedEffect(toast) {
                    delay(6000)
                    if (ctrl.rerunToast === toast) ctrl.rerunToast = null
                }
                Box(Modifier.testTag(Tags.RERUN_UNDO)) {
                    Banner(toast.text, action = t("בטל")) { ctrl.rerunToast = null; ctrl.undo() }
                }
            }
        }
        ctrl.trackingProgress?.let { p ->
            ProgressPill(t("עוקב אחרי הפנים…"), p, ctrl::cancelTracking)
        }
        ctrl.findFacesProgress?.let { p ->
            ProgressPill(t("מזהה פנים… %d%%").format((p * 100).roundToInt()), p, ctrl::cancelFindFaces)
        }
        if (!ctrl.subsSheet) {
            ctrl.speakersProgress?.let { p -> ProgressPill(t("מזהה דוברים…"), p, ctrl::cancelSpeakers) }
        }
        if (!ctrl.bgPanel) {
            ctrl.segmentProgress?.let { p -> ProgressPill(t("מזהה אנשים…"), p, ctrl::cancelFindPeople) }
        }
        if (!ctrl.subsSheet) {
            // A model download goes on by itself (its card and the notification show it).
            val sp = ctrl.subsProgress
            val eta = rememberEta()
            if (sp != null) {
                val determinate = sp.first != SubtitleEngine.Stage.PACK
                val left = if (determinate) etaText(eta.remainingMs(sp.first, sp.second)) else null
                ProgressPill(
                    subsStageText(sp.first, sp.second, ctrl.subsChunks) + (left?.let { " · $it" } ?: ""),
                    if (determinate) sp.second else null, ctrl::cancelSubtitles,
                )
            }
        }
    }
}

/**
 * What the editor floats over the video (the pills and banners) is drawn with a plain background and no pointer input: a touch
 * goes through to the video (a face to tap, a handle to drag) and to what is under it. Only a button in one takes touches.
 * About two thirds opaque, so the picture shows through.
 */
private val OverlayBg = Color.Black.copy(alpha = 0.66f)
private val OverlayShape = RoundedCornerShape(10.dp)

@Composable
private fun ProgressPill(text: String, progress: Float?, onStop: () -> Unit) {
    Row(Modifier.background(OverlayBg, OverlayShape).padding(start = Space.S, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (progress != null) {
            CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White, trackColor = Color.White.copy(alpha = 0.3f))
        } else {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
        }
        Spacer(Modifier.width(Space.S))
        Text(text, style = MaterialTheme.typography.labelMedium.tnum(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        OverlayButton(t("עצור"), onStop)
    }
}

/** A text button for an overlay: light on the dark pill, the usual touch size. */
@Composable
private fun OverlayButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFFFD0C7))) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun Banner(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        Modifier.background(OverlayBg, OverlayShape).padding(start = Space.S, end = if (action != null) 2.dp else Space.S, top = if (action == null) Space.XS else 0.dp, bottom = if (action == null) Space.XS else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = Color.White, modifier = Modifier.weight(1f, fill = false))
        if (action != null) OverlayButton(action, onAction)
    }
}

/** How far the timeline is zoomed (pixels per second): kept by the editor, changed by a pinch or the buttons. */
@Stable
internal class TimelineZoom(initial: Float, val min: Float, val max: Float) {
    val pxPerSec = mutableFloatStateOf(initial)

    /** Zoomed once to fit a short video; after that, the zoom is the user's. */
    var fitted = false

    fun target(factor: Float) = (pxPerSec.floatValue * factor).coerceIn(min, max)
}

@Composable
internal fun rememberTimelineZoom(key: Any): TimelineZoom {
    val d = LocalDensity.current
    return remember(key) { with(d) { TimelineZoom(56.dp.toPx(), 8.dp.toPx(), 900.dp.toPx()) } }
}

/**
 * The exported frame: the video as it is, or 9:16, 1:1 or 4:5 with the frame following the faces
 * like a camera operator. Shown on the video while editing.
 */
@Composable
internal fun FramePanel(export: ExportOptions, onChange: (ExportOptions) -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
        PanelHeader(t("פורמט"), Feature.BACKGROUND.tint, onDone)
        Column(
            Modifier
                .fillMaxWidth()
                .then(panelBody(200.dp, upTo = true))
                .verticalScroll(rememberScrollState())
                .padding(start = Space.L, end = Space.L, bottom = Space.L),
            verticalArrangement = Arrangement.spacedBy(Space.M),
        ) {
            Segments(
                listOf(
                    ExportAspect.ORIGINAL to t("מקור"),
                    ExportAspect.VERTICAL to "9:16",
                    ExportAspect.SQUARE to "1:1",
                    ExportAspect.PORTRAIT to "4:5",
                ),
                export.aspect,
            ) { onChange(export.copy(aspect = it)) }
            Text(
                if (export.aspect == ExportAspect.ORIGINAL) t("הסרטון יישמר בצורה המקורית שלו.")
                else t("המסגרת עוקבת אחרי הפנים, כמו צלם. רואים אותה על הסרטון."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "Add blur" for the privacy panel: a blur where you tap on the video, then follows the face. */
@Composable
internal fun AddBlurButton(ctrl: EditorController, busy: Boolean) {
    TextButton(
        onClick = {
            ctrl.pauser()
            ctrl.addMode = true
            // On a phone the panel makes way for the video.
            if (!ctrl.sidePanels) ctrl.blurPanel = false
        },
        enabled = !busy,
        modifier = Modifier.testTag(Tags.ADD_BLUR),
    ) {
        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
        Spacer(Modifier.width(Space.XS))
        Text(t("הוסף טשטוש"))
    }
}

/**
 * A phone's panel takes the timeline's place: this thin scrubber stays over it, so moving through
 * the video (to set a time, to see a change somewhere else) never means closing the panel.
 */
@Composable
internal fun MiniScrubber(ctrl: EditorController, busy: Boolean) {
    val last = (ctrl.frameCount - 1).coerceAtLeast(1)
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            androidx.compose.material3.Slider(
                value = ctrl.frame.toFloat(),
                onValueChange = {
                    if (ctrl.playing) ctrl.pauser()
                    ctrl.seek(it.roundToInt())
                },
                valueRange = 0f..last.toFloat(),
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.L).testTag(Tags.SCRUBBER),
            )
        }
    }
}
