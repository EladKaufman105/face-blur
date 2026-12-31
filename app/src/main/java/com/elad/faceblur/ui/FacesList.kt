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
import androidx.compose.material3.Icon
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
import com.elad.faceblur.models.Installed
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.Net
import com.elad.faceblur.models.PackId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * The faces panel's cards, in one order: what is running, the faces as tiles (tap one to turn its blur off or back on, All / None
 * for everyone at once; each is one undo step), [look] (the look of every blur) and then the other actions. In a session opened
 * without face detection it offers "Find faces" in the tiles' place. [addBlur] is the "add a blur" button, in the first card.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun FacesList(ctrl: EditorController, addBlur: (@Composable () -> Unit)? = null, look: @Composable () -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) { FacesCards(ctrl, addBlur, look) }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun FacesCards(ctrl: EditorController, addBlur: (@Composable () -> Unit)?, look: @Composable () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val v = ctrl.version
    val tracks = ctrl.model.tracks
    if (ctrl.session.subtitlesOnly) {
        // (The button is in one card only: the tiles' where there are tiles.)
        DetectionCard(ctrl, addBlur.takeIf { tracks.isEmpty() })
        if (tracks.isEmpty()) {
            look()
            return
        }
    }
    if (tracks.isEmpty()) {
        ctrl.findFacesProgress?.let { MenuCard { DetectionProgress(ctrl, it) } }
        MenuCard {
            Text(t("לא נמצאו פנים בסרטון."), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            addBlur?.invoke()
        }
        look()
        PanelActions { RerunAction(ctrl) }
        return
    }
    val context = LocalContext.current
    val ids = tracks.map { it.id }
    // The pictures come from the video, once for the set of blurs.
    val pictures by produceState<Map<Int, Bitmap>>(emptyMap(), ctrl.session, ids) {
        // Where each face is, read here; the pictures are cut on another thread, which stops if this is left.
        val specs = FaceThumbs.specs(ctrl.model, ids)
        val uri = ctrl.session.info.uri
        value = withContext(Dispatchers.IO) { FaceThumbs.load(context, uri, specs, isActive = { isActive }, onPass = { if (isActive) value = it }) }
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
    // What is running, over the tiles.
    if (!ctrl.session.subtitlesOnly) ctrl.findFacesProgress?.let { MenuCard { DetectionProgress(ctrl, it) } }
    // Not while the faces are compared: its result makes people of its own.
    if (canGroup && peopleProgress != null) TaskPointer()
    MenuCard {
        // The count and the button on one line, the button under it where large text leaves no room beside.
        FlowRow(
            Modifier.fillMaxWidth().bringIntoViewRequester(top),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (grouped) t("%d מתוך %d אנשים מטושטשים").format(ctrl.model.peopleOn, people.size)
                else t("%d מתוך %d מטושטשות").format(ctrl.model.blursOn, tracks.size),
                style = MaterialTheme.typography.titleSmall,
            )
            addBlur?.invoke()
        }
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
            PanelPair {
                PanelButton(t("מזג"), { if (ctrl.mergePeople(picked[0], picked[1])) picked = emptyList() }, enabled = grouping && picked.size == 2)
                PanelButton(t("הפרד"), { one?.let { ctrl.unmergePerson(it.key) }; picked = emptyList() }, enabled = grouping && one != null && one.tracks.size > 1)
            }
            PanelQuiet(t("סיום"), { editing = false; picked = emptyList() })
        } else {
            PanelPair {
                PanelButton(t("הכל"), { ctrl.setAllBlursOff(false) }, Modifier.testTag(Tags.FACE_ALL))
                PanelButton(t("אף אחד"), { ctrl.setAllBlursOff(true) }, Modifier.testTag(Tags.FACE_NONE))
            }
        }
    }
    look()
    if (merging) return
    // Without its model the comparison is one row with the download; while the model is on its way, its card with the progress.
    val downloads = rememberDownloads()
    val identity = downloads.store.statuses[PackId.IDENTITY]
    val needsModel = grouping && !ctrl.identityReady
    val offer = needsModel && identity != null && identity.job == null &&
        (identity.installed == Installed.MISSING || identity.installed == Installed.NEEDS_UPDATE)
    if (needsModel) {
        if (ctrl.groupPending && identityWaitsForWifi()) GroupingWaitsForWifi()
        // Not this menu's main job: the tonal button.
        if (!offer) ModelCard(PackId.IDENTITY, primary = false)
    }
    if (grouping || !ctrl.session.subtitlesOnly) {
        PanelActions {
            if (grouping) {
                if (offer) IdentityOffer(downloads, update = identity?.installed == Installed.NEEDS_UPDATE)
                else ActionItem(AppIcons.Person, t("מזג פנים של אותו אדם"), ctrl::groupFaces, enabled = ctrl.identityReady, tint = Feature.FACES.tint)
                ActionItem(AppIcons.MergeDown, t("מזג והפרד ידנית"), { editing = true; picked = emptyList() }, opens = true, tint = Feature.FACES.tint)
            }
            if (!ctrl.session.subtitlesOnly) RerunAction(ctrl)
        }
    }
}

/**
 * "Merge faces of the same person" before its model is on the phone: the row says what the download is (and that no picture leaves
 * the device) and has its button, under the words where large text leaves no room beside them.
 */
@Composable
private fun IdentityOffer(downloads: ModelDownloads, update: Boolean) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val offline = downloads.net == Net.NONE
    val under = LocalDensity.current.fontScale > 1.3f
    val button: @Composable () -> Unit = {
        SmallButton(
            if (update) t("עדכן") else t("הורד"),
            { requestPacks(context, downloads, listOf(PackId.IDENTITY)) },
            Modifier.testTag(Tags.modelDownload(PackId.IDENTITY)),
            enabled = !offline,
            icon = AppIcons.Download,
        )
    }
    Row(
        Modifier.fillMaxWidth().background(colors.surfaceContainerHigh).testTag(Tags.modelCard(PackId.IDENTITY)).semantics(mergeDescendants = true) {}.padding(horizontal = Space.M, vertical = Space.S),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Icon(AppIcons.Person, null, Modifier.size(22.dp), tint = Feature.FACES.tint) }
        Column(Modifier.weight(1f)) {
            Text(t("מזג פנים של אותו אדם"), style = MaterialTheme.typography.titleSmall)
            // A model that is too old says so: "one-time" would be untrue of a second download.
            val about = if (update) t("המודל במכשיר ישן מדי לגרסה הזו של ONIT") + ". " + t("ההשוואה נעשית על המכשיר, ושום תמונה לא יוצאת ממנו.")
                else t("הורדה חד-פעמית, 39 MB. ההשוואה נעשית על המכשיר, ושום תמונה לא יוצאת ממנו.")
            Text(about, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (offline) Text(t("אין חיבור לאינטרנט"), style = MaterialTheme.typography.bodySmall, color = colors.error)
            if (under) button()
        }
        if (!under) button()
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
            .border(if (picked) 4.dp else 2.dp, if (picked) MaterialTheme.colorScheme.onSurface else if (off) MaterialTheme.colorScheme.outlineVariant else Feature.FACES.tint, RoundedCornerShape(Radius.Control))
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
private fun DetectionCard(ctrl: EditorController, addBlur: (@Composable () -> Unit)?) {
    val progress = ctrl.findFacesProgress
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        if (progress != null) {
            MenuCard {
                DetectionProgress(ctrl, progress)
                Text(
                    t("אפשר להמשיך לערוך. הזיהוי רץ ברקע על המכשיר, והייצוא יתאפשר כשהוא מסתיים."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                addBlur?.invoke()
            }
            return@Column
        }
        MenuCard {
            Text(
                t("הפנים בסרטון עוד לא זוהו. אפשר לזהות ולטשטש אותן עכשיו; הכתוביות, הסאונד וסימן המים יישארו."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Never without the whole pack of the detection chosen (selfie mode: its own): the "download to use" card first.
        val pack = if (ctrl.session.settings.detect == com.elad.faceblur.analysis.DetectMode.SELFIE) com.elad.faceblur.models.PackId.SELFIE else com.elad.faceblur.models.PackId.FACES
        var how by rememberSaveable { mutableStateOf(false) }
        // With the settings open the card is under the types: choosing one there never moves what is above the finger.
        if (!how) ModelCard(pack)
        val s = ctrl.session.settings
        // The choice's own warning stays in view with the settings folded.
        if (!how && s.fast) FastDetectionWarning()
        if (!how && s.selfie) SelfieDetectionWarning()
        // The main button right under the words: in view on a half-open sheet. Adding by hand and the settings come after it.
        PanelPrimary(t("זהה פנים"), ctrl::findFaces, Modifier.testTag(Tags.FIND_FACES), enabled = ctrl.segmentProgress == null)
        if (addBlur != null) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { addBlur() }
        if (ctrl.session.faceBlurPending) {
            PanelQuiet(t("בלי טשטוש פנים"), ctrl::dropFaceBlur, Modifier.testTag(Tags.DROP_BLUR))
        }
        Fold(t("זיהוי"), how, { how = !how }, Modifier.testTag(Tags.BLUR_SETTINGS), value = detectionSummary(s.detect, s.sensitivity), icon = AppIcons.Face, tint = Feature.FACES.tint) {
            DetectionControls(
                s.detect, s.sensitivity,
                onDetect = { ctrl.chooseDetection(it, ctrl.session.settings.sensitivity) },
                onSensitivity = { ctrl.chooseDetection(ctrl.session.settings.detect, it) },
                underTypes = { ModelCard(pack) },
            )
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
