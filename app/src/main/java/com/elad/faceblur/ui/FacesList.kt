package com.elad.faceblur.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.heightIn
import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import kotlin.math.min
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.FaceThumbs
import com.elad.faceblur.i18n.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Every face as a tile, in the privacy panel: tap one to turn its blur off or back on, All / None
 * for everyone at once. Each is one undo step. In a session opened without face detection it
 * offers "Find faces" in their place.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun FacesList(ctrl: EditorController) {
    @Suppress("UNUSED_VARIABLE") val v = ctrl.version
    val tracks = ctrl.model.tracks
    if (ctrl.session.subtitlesOnly) {
        DetectionCard(ctrl)
        if (tracks.isEmpty()) return
    }
    if (tracks.isEmpty()) {
        if (ctrl.session.subtitlesOnly) return
        Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Text(t("לא נמצאו פנים בסרטון."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!ctrl.session.subtitlesOnly) {
                ctrl.findFacesProgress?.let { DetectionProgress(ctrl, it) }
                PanelActions { RerunAction(ctrl) }
            }
        }
        return
    }
    val context = LocalContext.current
    val ids = tracks.map { it.id }
    // The pictures come from the video, once for the set of blurs.
    val pictures by produceState<Map<Int, Bitmap>>(emptyMap(), ctrl.session, ids) {
        // Where each face is, read here; the pictures are cut on another thread, which stops if this is left.
        val specs = FaceThumbs.specs(ctrl.model, ids)
        val uri = ctrl.session.info.uri
        value = withContext(Dispatchers.IO) { FaceThumbs.load(context, uri, specs, isActive = { isActive }) }
    }
    val people = ctrl.model.people()
    val grouped = people.size < tracks.size
    var editing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var picked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(listOf<Int>()) }
    val peopleProgress = ctrl.peopleProgress
    val canGroup = !ctrl.session.subtitlesOnly && tracks.size > 1
    val grouping = canGroup && peopleProgress == null
    // Merging by hand is a mode of its own: the tiles choose people, and only its hint and its buttons are under them.
    val merging = canGroup && editing
    // With one blur left the mode ends for good. Never when a comparison starts by itself: a tap meant to choose would turn a blur off.
    LaunchedEffect(canGroup) { if (!canGroup) { editing = false; picked = emptyList() } }
    LaunchedEffect(grouping) { picked = emptyList() }
    // Its row is at the foot of the list: the tiles to choose from come into view.
    val top = remember { BringIntoViewRequester() }
    LaunchedEffect(merging) { if (merging) { withFrameNanos {}; top.bringIntoView() } }
    val hint: @Composable () -> Unit = {
        Text(
            if (merging) t("בחר שני אנשים שהם אותו אדם, או אדם אחד כדי להפריד אותו.")
            else t("הקש על פנים כדי לבטל או להחזיר את הטשטוש שלהן."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(
            if (grouped) t("%d מתוך %d אנשים מטושטשים").format(ctrl.model.peopleOn, people.size)
            else t("%d מתוך %d מטושטשות").format(ctrl.model.blursOn, tracks.size),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.bringIntoViewRequester(top),
        )
        if (merging) hint()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            people.forEachIndexed { k, p ->
                val tr = p.tracks.first()
                val many = p.tracks.size
                FaceTile(
                    picture = pictures[tr.id],
                    label = if (many > 1) t("אדם %d").format(k + 1) + " \u2066×" + many + "\u2069"
                    else if (tr.manual) t("טשטוש %d").format(tr.id) else t("פנים %d").format(k + 1),
                    off = p.allOff,
                    manual = many == 1 && tr.manual,
                    partly = !p.allOn && !p.allOff,
                    many = many,
                    picked = merging && p.key in picked,
                    onToggle = {
                        if (merging) picked = if (p.key in picked) picked - p.key else (picked + p.key).takeLast(2)
                        else if (many == 1) ctrl.toggleBlurOff(tr.id) else ctrl.togglePersonOff(p.key)
                    },
                )
            }
        }
        if (!merging) hint()
        if (merging) {
            val one = picked.singleOrNull()?.let { k -> people.firstOrNull { it.key == k } }
            // Not while the faces are compared: its result makes people of its own.
            if (!grouping) TaskPointer()
            PanelPair {
                PanelButton(t("מזג"), { if (ctrl.mergePeople(picked[0], picked[1])) picked = emptyList() }, enabled = grouping && picked.size == 2)
                PanelButton(t("הפרד"), { one?.let { ctrl.unmergePerson(it.key) }; picked = emptyList() }, enabled = grouping && one != null && one.tracks.size > 1)
            }
            PanelQuiet(t("סיום מיזוג"), { editing = false; picked = emptyList() })
            if (!ctrl.session.subtitlesOnly) ctrl.findFacesProgress?.let { DetectionProgress(ctrl, it) }
        } else {
            PanelPair {
                PanelButton(t("הכל"), { ctrl.setAllBlursOff(false) }, Modifier.testTag(Tags.FACE_ALL))
                PanelButton(t("אף אחד"), { ctrl.setAllBlursOff(true) }, Modifier.testTag(Tags.FACE_NONE))
            }
            if (canGroup && peopleProgress != null) TaskPointer()
            if (grouping && !ctrl.identityReady) {
                if (ctrl.groupPending && identityWaitsForWifi()) GroupingWaitsForWifi()
                // Not this menu's main job: the tonal button.
                ModelCard(com.elad.faceblur.models.PackId.IDENTITY, primary = false)
            }
            if (!ctrl.session.subtitlesOnly) ctrl.findFacesProgress?.let { DetectionProgress(ctrl, it) }
            if (grouping || !ctrl.session.subtitlesOnly) {
                PanelActions {
                    if (grouping) {
                        ActionItem(AppIcons.Person, t("אחד פנים של אותו אדם"), ctrl::groupFaces, enabled = ctrl.identityReady, tint = Feature.FACES.tint)
                        ActionItem(AppIcons.MergeDown, t("מזג והפרד ידנית"), { editing = true; picked = emptyList() }, opens = true, tint = Feature.FACES.tint)
                    }
                    if (!ctrl.session.subtitlesOnly) RerunAction(ctrl)
                }
            }
        }
    }
}

@Composable
private fun FaceTile(picture: Bitmap?, label: String, off: Boolean, manual: Boolean, partly: Boolean, many: Int, picked: Boolean, onToggle: () -> Unit) {
    val state = if (off) t("גלוי") else if (partly) t("חלקי") else t("מטושטש")
    Box(
        Modifier
            .size(72.dp)
            .clip(RoundedCornerShape(Radius.Control))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .border(if (picked) 4.dp else 2.dp, if (picked) MaterialTheme.colorScheme.tertiary else if (off) MaterialTheme.colorScheme.outlineVariant else Feature.FACES.tint, RoundedCornerShape(Radius.Control))
            .toggleable(value = !off, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics { contentDescription = label; stateDescription = state }
            .testTag(Tags.FACE_TILE),
    ) {
        if (picture != null) {
            Image(picture.asImageBitmap(), null, Modifier.fillMaxSize().alpha(if (off) 0.4f else 1f), contentScale = ContentScale.Crop)
        }
        Text(
            if (off) t("גלוי") else if (partly) t("חלקי") else if (many > 1) "\u2066×$many\u2069" else if (manual) t("ידני") else t("מטושטש"),
            // One line that fits the tile: large text grows it only so far.
            style = MaterialTheme.typography.labelSmall.copy(fontSize = with(LocalDensity.current) { min(11.sp.toPx(), 14.dp.toPx()).toSp() }),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.75f))
                .padding(vertical = 1.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/**
 * Faces never searched (or the first detection running): what a detection would do, how to look, and the button that starts it; while
 * it runs, how far it is and Cancel. Where face blur was asked for and never finished, a deliberate way to go on without it.
 */
@Composable
private fun DetectionCard(ctrl: EditorController) {
    val progress = ctrl.findFacesProgress
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        if (progress != null) {
            DetectionProgress(ctrl, progress)
            Text(
                t("אפשר להמשיך לערוך. הזיהוי רץ ברקע על המכשיר, והייצוא יתאפשר כשהוא מסתיים."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }
        Text(
            t("הפנים בסרטון עוד לא זוהו. אפשר לזהות ולטשטש אותן עכשיו; הכתוביות, הסאונד וסימן המים יישארו."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Never without the whole pack of the detection chosen (selfie mode: its own): the "download to use" card first.
        val pack = if (ctrl.session.settings.detect == com.elad.faceblur.analysis.DetectMode.SELFIE) com.elad.faceblur.models.PackId.SELFIE else com.elad.faceblur.models.PackId.FACES
        ModelCard(pack)
        var how by rememberSaveable { mutableStateOf(false) }
        val s = ctrl.session.settings
        Fold(t("זיהוי"), how, { how = !how }, Modifier.testTag(Tags.BLUR_SETTINGS), value = detectionSummary(s.detect, s.sensitivity)) {
            DetectionControls(
                s.detect, s.sensitivity,
                onDetect = { ctrl.chooseDetection(it, ctrl.session.settings.sensitivity) },
                onSensitivity = { ctrl.chooseDetection(ctrl.session.settings.detect, it) },
            )
        }
        // The choice's own warning stays in view with the settings folded.
        if (!how && s.fast) FastDetectionWarning()
        if (!how && s.selfie) SelfieDetectionWarning()
        PanelPrimary(t("זהה פנים"), ctrl::findFaces, Modifier.testTag(Tags.FIND_FACES), enabled = ctrl.segmentProgress == null)
        if (ctrl.session.faceBlurPending) {
            TextButton(onClick = ctrl::dropFaceBlur, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch).testTag(Tags.DROP_BLUR)) { Text(t("בלי טשטוש פנים")) }
        }
    }
}

/**
 * A running detection: how far it is and Cancel, with no bar of its own (the strip under the video draws the progress). A tap on the
 * percentage shows how the detection is doing (for tuning on a device). As the web's detection card.
 */
@Composable
private fun DetectionProgress(ctrl: EditorController, progress: Float) {
    var stats by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(
            if (progress <= 0f) t("טוען את מנוע הזיהוי…") else t("מזהה פנים…"),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        val percent = (progress * 100).toInt().coerceIn(0, 99)
        TextButton(onClick = { stats = !stats }, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.PROGRESS_PERCENT)) { Text("\u2066$percent%\u2069") }
        TextButton(onClick = ctrl::cancelFindFaces, modifier = Modifier.heightIn(min = MinTouch)) { Text(t("ביטול")) }
    }
    AnalysisStatsPanel(
        visible = stats,
        stats = ctrl.detectStats,
        info = ctrl.session.info,
        percent = (progress * 100).toInt(),
        elapsedMs = { android.os.SystemClock.elapsedRealtime() - ctrl.detectStartedAt },
    )
}

/** Grouping into people is on and its model is queued for Wi-Fi. */
@Composable
private fun identityWaitsForWifi(): Boolean {
    val d = rememberDownloads()
    val job = d.store.statuses[com.elad.faceblur.models.PackId.IDENTITY]?.job
    return d.prefs.identityWanted && job is com.elad.faceblur.models.Job.Waiting && job.wifi
}
