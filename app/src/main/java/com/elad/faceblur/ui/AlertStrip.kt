package com.elad.faceblur.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.i18n.t
import com.elad.faceblur.subs.SubtitleEngine
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * One thing the editor says that the user must see (a privacy notice): a headline, which opens to the full [text] on a tap, and
 * the [action] it offers, under the text. No limit on lines: the text is never cut short.
 */
internal class StripAlert(
    val tag: String,
    val headline: String,
    /** What the headline opens to; null: the headline says it all. */
    val text: String? = null,
    val action: String? = null,
    val onAction: () -> Unit = {},
    /** A leak (a bleeped word may show), not a reminder: drawn in the error colors. */
    val severe: Boolean = false,
    /** The action's button sits in the headline's row (Stop, Undo, Cancel: a short word that acts), not under the text. */
    val actionInline: Boolean = false,
)

/** The scroll of the phone sheet's alert strip and its viewport (null scroll elsewhere): [AlertStrip] brings an alert that comes in into view. */
internal class StripScroll(val state: ScrollState) {
    var viewport: LayoutCoordinates? = null
}

internal val LocalStripScroll = staticCompositionLocalOf<StripScroll?> { null }

/**
 * The editor's alert strip: full width, under the video and above the timeline (never over the video, whose frame can be narrow),
 * one card per alert. The redesigned editor's alert strip shows the same items.
 */
@Composable
internal fun AlertStrip(alerts: List<StripAlert>, modifier: Modifier = Modifier) {
    val strip = LocalStripScroll.current
    val reduced = reducedMotion()
    // What an alert is: its tag and its message (a notice replaced under the same tag, the rerun's Undo, came in).
    val keys = alerts.map { it.tag + "|" + it.headline }
    val before = remember { arrayOf(emptyList<String>()) }
    // The alert to bring into view, until its scroll has finished (a change of the alerts meanwhile must not lose it).
    val pending = remember { arrayOf<String?>(null) }
    val cards = remember { HashMap<String, LayoutCoordinates>() }
    // An alert that comes in is brought into view, whole: at the start when it is the first, else scrolled so that its top meets the strip's top where
    // it is not whole in view. A privacy alert behind the ones already there is never left below the fold; nothing moves when alerts only go away. A finger on the strip is waited for (a scroll
    // in progress would cancel this one).
    LaunchedEffect(keys) {
        val old = before[0]
        before[0] = keys
        val fresh = alerts.indices.firstOrNull { keys[it] !in old }?.let { keys[it] }
            ?: pending[0]?.takeIf { it in keys }
        if (fresh == null) { pending[0] = null; return@LaunchedEffect }
        pending[0] = fresh
        if (strip == null) { pending[0] = null; return@LaunchedEffect }
        withFrameNanos { }
        withFrameNanos { }
        snapshotFlow { strip.state.isScrollInProgress }.first { !it }
        if (keys.first() == fresh) {
            strip.state.scrollTo(0)
        } else {
            val vp = strip.viewport?.takeIf { it.isAttached }
            val card = cards[fresh]?.takeIf { it.isAttached }
            if (vp != null && card != null) {
                val top = card.positionInRoot().y - vp.positionInRoot().y
                if (top < -1f || top + card.size.height > vp.size.height + 1f) {
                    if (reduced) strip.state.scrollBy(top) else strip.state.animateScrollBy(top)
                }
            }
        }
        pending[0] = null
    }
    if (alerts.isEmpty()) return
    // Every headline is always in view; only an opened alert's text is held to a tenth of the room its parent gives, and scrolls.
    Column(modifier.fillMaxWidth().padding(horizontal = Space.S, vertical = Space.XS), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
        for (a in alerts) key(a.tag) { Box(Modifier.fillMaxWidth().onGloballyPositioned { cards[a.tag + "|" + a.headline] = it }) { AlertCard(a) } }
    }
}

@Composable
private fun AlertCard(a: StripAlert) {
    var open by rememberSaveable(a.tag) { mutableStateOf(false) }
    // The keyboard comes up in the tool sheet: an opened text closes (the headlines stay).
    if (LocalSheetKeyboard.current) LaunchedEffect(Unit) { open = false }
    val bg = if (a.severe) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (a.severe) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().testTag(a.tag).animateContentSize()) {
        Column(Modifier.padding(horizontal = Space.M, vertical = Space.S)) {
            val expandable = a.text != null
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 24.dp)
                    .then(
                        if (expandable) Modifier.clickable(onClickLabel = if (open) t("הסתר פרטים") else t("הצג פרטים"), role = Role.Button) { open = !open }
                        else Modifier,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(a.headline, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).testTag(a.tag + ".headline"))
                if (a.action != null && a.actionInline) {
                    TextButton(onClick = a.onAction, modifier = Modifier.testTag(a.tag + ".action")) { Text(a.action, style = MaterialTheme.typography.labelLarge) }
                }
                if (expandable) {
                    Spacer(Modifier.width(Space.S))
                    Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp))
                }
            }
            if (open && a.text != null) {
                Column(
                    Modifier
                        .layout { m, c ->
                            val cap = if (c.hasBoundedHeight) (c.maxHeight * 0.1f).toInt().coerceAtLeast(minOf(c.maxHeight, 64.dp.roundToPx())) else 4000.dp.roundToPx()
                            val p = m.measure(c.copy(maxHeight = cap))
                            layout(p.width, p.height) { p.place(0, 0) }
                        }
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(a.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Space.XS).testTag(a.tag + ".text"))
                }
            }
            if (a.action != null && !a.actionInline) {
                TextButton(onClick = a.onAction, modifier = Modifier.testTag(a.tag + ".action")) { Text(a.action, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

/** How long a plain message stays: longer for a long one (it has to be read), 12 s with technical details. */
internal fun noticeMillis(msg: String): Long = if ('\n' in msg) 12000L else (4000L + msg.length * 60L).coerceAtMost(10000L)

/**
 * The editor's alert strip: the privacy notices (a subtitle that may show a bleeped word, said for as long as it is so: the export sheet
 * asks before exporting; the reminders after fast and selfie detection, said as long as the editor is open) and, with [sheet] (the phone's
 * tool sheet: nothing floats over the video or the timeline there), everything else the editor says: the add-a-face and cut prompts, a
 * plain message (the people background's export block among them: its whole text, never cut), the rerun's Undo and the progress of work
 * that goes on (with its Stop). A headline is never cut; only an opened text scrolls.
 * (As the web app's `DetectionNotice` and mask alert.)
 */
@Composable
internal fun EditorAlertStrip(ctrl: EditorController, modifier: Modifier = Modifier, sheet: Boolean = false) {
    val fast = ctrl.session.settings.fast && !ctrl.session.subtitlesOnly
    val selfie = ctrl.session.settings.selfie && !ctrl.session.subtitlesOnly
    val warned = ctrl.maskWarned
    // Privacy and gates first (the mask warning, then a plain message: the failed sound step and the people background's block among them,
    // then the detection reminders), then the prompts, progress and the rest.
    val alerts = buildList {
        if (warned.isNotEmpty()) {
            add(StripAlert(Tags.MASK_WARN_ALERT, t("ייתכן שמילה מצופצפת תופיע בכתוביות"), maskWarnText(warned.size, export = false), t("עבור לכתובית"), { ctrl.goToMaskWarned() }, severe = true))
        }
        if (sheet) addAll(sheetGateAlerts(ctrl))
        if (fast) add(StripAlert(Tags.FAST_NOTICE, t("זיהוי מהיר: בקהל כדאי לבדוק")))
        if (selfie) add(StripAlert(Tags.SELFIE_NOTICE, t("סלפי: פנים רחוקות עלולות לא להיטשטש")))
        if (sheet) addAll(sheetAlerts(ctrl))
    }
    AlertStrip(alerts, modifier.testTag(Tags.DETECTION_NOTICES))
}

/** The plain messages the editor says (a failed sound step, the people background's export block): gates, so they come before the reminders and the progress. */
@Composable
private fun sheetGateAlerts(ctrl: EditorController): List<StripAlert> {
    val items = mutableListOf<StripAlert>()
    ctrl.notice?.let { msg ->
        LaunchedEffect(msg) {
            delay(noticeMillis(msg))
            if (ctrl.notice == msg) ctrl.notice = null
        }
        // The first line is the headline, whole (it wraps); a message of several lines opens to all of them.
        val first = msg.lineSequence().first()
        items += StripAlert("alert.notice", first, text = if (msg.length > first.length) msg else null, severe = '\n' in msg)
    }
    return items
}

/** What [EditorMessages] floats over the video, as strip cards: one line each, the button that acts in the line. */
@Composable
private fun sheetAlerts(ctrl: EditorController): List<StripAlert> {
    val items = mutableListOf<StripAlert>()
    fun inline(tag: String, headline: String, label: String, act: () -> Unit) = StripAlert(tag, headline, action = label, onAction = act, actionInline = true)
    if (ctrl.addMode) {
        items += inline("alert.add", t("הקש על הפנים שצריך לטשטש"), t("ביטול")) { ctrl.addMode = false }
    } else if (!ctrl.playing && ctrl.cutHere != null) {
        items += inline("alert.cut", t("הקטע הזה נחתך מהסרטון"), t("החזר")) { ctrl.restoreCutHere() }
    } else if (ctrl.model.tracks.isEmpty() && !ctrl.session.subtitlesOnly && ctrl.notice == null && ctrl.panel == null) {
        items += inline("alert.nofaces", t("לא זוהו פנים"), t("הוסף טשטוש")) { ctrl.pauser(); ctrl.addMode = true }
    }
    ctrl.rerunToast?.let { toast ->
        @Suppress("UNUSED_VARIABLE") val v = ctrl.version
        if (ctrl.model.version == toast.token) {
            LaunchedEffect(toast) {
                delay(6000)
                if (ctrl.rerunToast === toast) ctrl.rerunToast = null
            }
            items += StripAlert(Tags.RERUN_UNDO, toast.text, action = t("בטל"), onAction = { ctrl.rerunToast = null; ctrl.undo() }, actionInline = true)
        }
    }
    ctrl.trackingProgress?.let { items += inline("alert.tracking", t("עוקב אחרי הפנים…"), t("עצור"), ctrl::cancelTracking) }
    ctrl.findFacesProgress?.let { p -> items += inline("alert.find", t("מזהה פנים… %d%%").format((p * 100).roundToInt()), t("עצור"), ctrl::cancelFindFaces) }
    if (!ctrl.subsSheet) ctrl.speakersProgress?.let { items += inline("alert.speakers", t("מזהה דוברים…"), t("עצור"), ctrl::cancelSpeakers) }
    if (!ctrl.bgPanel) ctrl.segmentProgress?.let { items += inline("alert.people", t("מזהה אנשים…"), t("עצור"), ctrl::cancelFindPeople) }
    if (!ctrl.subsSheet) {
        val sp = ctrl.subsProgress
        val eta = rememberEta()
        if (sp != null) {
            val determinate = sp.first != SubtitleEngine.Stage.PACK
            val left = if (determinate) etaText(eta.remainingMs(sp.first, sp.second)) else null
            items += inline("alert.subs", subsStageText(sp.first, sp.second) + (left?.let { " · $it" } ?: ""), t("עצור"), ctrl::cancelSubtitles)
        }
    }
    return items
}
