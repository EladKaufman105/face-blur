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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlin.math.max
import kotlin.math.min
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
    /** Closes the alert: an X at the end of the headline's row, drawn over the card's own padding, so that it hardly takes height or width from the headline (a short screen at a large font keeps its timeline). */
    val onClose: (() -> Unit)? = null,
    /** What the alert is, for what has come in: by default its tag and its headline (a replaced message is a new alert); a progress alert whose headline changes with each tick is its tag. */
    val ident: String? = null,
    /** A gate (the mask warning, a plain message): never left out of view by an arrival that is not a gate; a plain message is a gate, but only a [privacy] gate is kept in view against another gate's arrival. */
    val gate: Boolean = false,
    /** A privacy gate (the mask warning, the people background's block): ranks above every other gate, and the arrival of an alert that is not one never takes any part of it out of view. */
    val privacy: Boolean = false,
) {
    val id: String get() = ident ?: (tag + "|" + headline)
}

/** The scroll of the phone sheet's alert strip and its viewport (null scroll elsewhere): [AlertStrip] brings an alert that comes in into view. */
internal class StripScroll(val state: ScrollState) {
    var viewport: LayoutCoordinates? = null
}

internal val LocalStripScroll = staticCompositionLocalOf<StripScroll?> { null }

/** The room (dp) the phone sheet gives its alert strip before it scrolls (null elsewhere): the strip's own constraints are unbounded inside its scroll, so this is what "short" and an opened text's cap go by. */
internal val LocalStripCap = compositionLocalOf<Float?> { null }

/**
 * The editor's alert strip: full width, under the video and above the timeline (never over the video, whose frame can be narrow),
 * one card per alert. The redesigned editor's alert strip shows the same items.
 */
@Composable
internal fun AlertStrip(alerts: List<StripAlert>, modifier: Modifier = Modifier) {
    val strip = LocalStripScroll.current
    val reduced = reducedMotion()
    val ids = alerts.map { it.id }
    val before = remember { arrayOf(emptyList<String>()) }
    // The alert to bring into view, until its scroll has finished (a change of the alerts meanwhile must not lose it).
    val pending = remember { arrayOf<String?>(null) }
    val cards = remember { HashMap<String, LayoutCoordinates>() }
    // The privacy gates that the arrival of another privacy gate pushed out of view (by id): brought back when what came in goes away. A finger on the strip clears it.
    val displaced = remember { HashSet<String>() }
    if (strip != null) LaunchedEffect(strip) {
        strip.state.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) displaced.clear() }
    }
    // An alert that comes in is brought into view, whole: at the start when it is the first, else scrolled so that its top meets the strip's top where
    // it is not whole in view. A privacy alert behind the ones already there is never left below the fold. Of what came in and what is still pending
    // a gate ranks first, a privacy gate (the mask warning, the people block) before a plain message; among privacy gates the pending one, then the
    // topmost; among the rest what is new, then the place in the strip. The arrival of an alert that is not a privacy gate never takes any part of
    // a privacy gate out of view (a plain message is a gate, yet it does not outrank one), and what is not a gate also keeps every other gate in
    // view: where the whole move would, a gate moves only as far as keeps them and the rest not at all (a move never takes any part of a guarded gate out of view). When alerts
    // only go away, nothing moves, except that a privacy gate they had pushed out of view is brought back. A finger on the strip is waited for
    // (a scroll in progress would cancel this one).
    LaunchedEffect(ids) {
        val old = before[0]
        before[0] = ids
        cards.keys.retainAll(ids.toSet())
        val news = alerts.indices.filter { ids[it] !in old }
        val pend = pending[0]?.let { ids.indexOf(it) }?.takeIf { it >= 0 }
        var pick = (news + listOfNotNull(pend)).distinct().minWithOrNull(
            compareBy<Int>({ !alerts[it].gate }, { !alerts[it].privacy }, { if (alerts[it].privacy) it != pend else it !in news }, { it }),
        )
        displaced.retainAll(ids.toSet())
        // Alerts went away and none came in: the first privacy gate that an arrival pushed out of view is brought back (where it is whole already, nothing moves).
        if (pick == null && old.any { it !in ids }) pick = alerts.indices.firstOrNull { alerts[it].privacy && ids[it] in displaced }
        if (pick == null) { pending[0] = null; return@LaunchedEffect }
        pending[0] = ids[pick]
        if (strip == null) { pending[0] = null; return@LaunchedEffect }
        try {
            withFrameNanos { }
            withFrameNanos { }
            snapshotFlow { strip.state.isScrollInProgress }.first { !it }
            val vp = strip.viewport?.takeIf { it.isAttached }
            if (vp != null) {
                val cur = strip.state.value.toFloat()
                val vpTop = vp.positionInRoot().y
                val vpH = vp.size.height.toFloat()
                // How far the strip would move: to the start for the first alert, else to bring the card's top to the strip's top where it is not whole.
                val want = if (pick == 0) -cur else {
                    val card = cards[ids[pick]]?.takeIf { it.isAttached }
                    val top = if (card != null) card.positionInRoot().y - vpTop else 0f
                    if (card == null || (top >= -1f && top + card.size.height <= vpH + 1f)) 0f else top
                }
                val delta = (cur + want).coerceIn(0f, strip.state.maxValue.toFloat()) - cur
                // Which gates the move must not take any part out of view: a privacy pick guards none; a plain message (a gate) guards the privacy gates;
                // what is not a gate guards every gate.
                fun vis(t: Float, h: Float) = max(0f, min(t + h, vpH) - max(t, 0f))
                val picked = alerts[pick]
                val guarded = alerts.indices.filter { i -> !picked.privacy && (if (picked.gate) alerts[i].privacy else alerts[i].gate) }
                    .mapNotNull { i -> cards[ids[i]]?.takeIf { it.isAttached }?.let { g -> (g.positionInRoot().y - vpTop) to g.size.height.toFloat() } }
                // Each guarded gate keeps the range of it that is in view (which part, not only how much: a card taller than the strip keeps its headline).
                fun keeps(d: Float) = guarded.all { (t0, h) ->
                    if (vis(t0, h) <= 0f) return@all true
                    val t1 = t0 - d
                    max(0f, -t1) <= max(0f, -t0) + 1f && min(h, vpH - t1) >= min(h, vpH - t0) - 1f
                }
                // The whole move where it keeps them; else, for a gate, the largest move (a pixel at a time, toward the whole one) that does; what is not a gate
                // (a progress tick, a prompt) does not move the strip at all where the whole move would not keep them.
                var move = delta
                if (picked.gate) while (kotlin.math.abs(move) >= 1f && !keeps(move)) move -= if (move > 0f) 1f else -1f
                else if (!keeps(move)) move = 0f
                if (kotlin.math.abs(move) < 1f) move = 0f
                if (move != 0f) {
                    // A privacy gate that this move takes (some of) out of view is told, to be brought back when this arrival goes.
                    if (picked.privacy) for (i in alerts.indices) if (i != pick && alerts[i].privacy) {
                        val g = cards[ids[i]]?.takeIf { it.isAttached } ?: continue
                        val t0 = g.positionInRoot().y - vpTop
                        val h = g.size.height.toFloat()
                        if (vis(t0 - move, h) < vis(t0, h) - 1f) displaced.add(ids[i])
                    }
                    if (pick == 0 && move == delta) strip.state.scrollTo(0) else if (reduced) strip.state.scrollBy(move) else strip.state.animateScrollBy(move)
                }
            }
        } catch (e: CancellationException) {
            // The finger took the scroll (this coroutine is alive): that is the end of this arrival. Cancelled by a change of the alerts: it is kept pending.
            if (!currentCoroutineContext().isActive) throw e
        }
        pending[0] = null
        if (alerts[pick].privacy) displaced.remove(ids[pick])
    }
    if (alerts.isEmpty()) return
    // Every headline is always in view; only an opened alert's text is held to a tenth of the room its parent gives (to about two lines where that room is under 360 dp), and scrolls.
    // A short room (a phone held sideways: the column under the top bar is some 270 dp) packs each card tighter: the opened text and its
    // action share one short scrolling box, so the headlines, the transport and the timeline all stay on the screen at a large font.
    val cap = LocalStripCap.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val short = (cap ?: maxHeight.value) < 360f
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.S, vertical = Space.XS), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
            for (a in alerts) key(a.tag) { Box(Modifier.fillMaxWidth().onGloballyPositioned { cards[a.id] = it }) { AlertCard(a, short, cap) } }
        }
    }
}

@Composable
private fun AlertCard(a: StripAlert, short: Boolean, stripCap: Float?) {
    var open by rememberSaveable(a.tag) { mutableStateOf(false) }
    // The keyboard comes up in the tool sheet: an opened text closes (the headlines stay).
    if (LocalSheetKeyboard.current) LaunchedEffect(Unit) { open = false }
    val bg = if (a.severe) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (a.severe) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().testTag(a.tag).animateContentSize()) {
        Column(Modifier.padding(horizontal = Space.M, vertical = if (short) Space.XS else Space.S)) {
            val inRow = short && a.text != null && a.action != null && !a.actionInline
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
                // A short room: the action is an icon at the end of the headline row (its label is the description), never inside the scrolling text.
                if (inRow) IconButton(onClick = a.onAction, modifier = Modifier.testTag(a.tag + ".action")) { Icon(Icons.AutoMirrored.Filled.ArrowForward, a.action) }
                if (a.onClose != null) {
                    // The button reaches over the card's own padding: a full touch target (48 dp) that is the whole height of a one-line card, and leaves the headline the most width.
                    val over = if (short) Space.XS else Space.S
                    IconButton(
                        onClick = a.onClose,
                        modifier = Modifier
                            .layout { m, c ->
                                val p = m.measure(c.copy(minHeight = 0))
                                val o = over.roundToPx()
                                // (Relative: past the row's end, which is its left side in Hebrew.)
                                layout((p.width - Space.M.roundToPx()).coerceAtLeast(0), (p.height - 2 * o).coerceAtLeast(0)) { p.placeRelative(0, -o) }
                            }
                            .size(MinTouch)
                            .testTag(a.tag + ".close"),
                    ) { Icon(Icons.Filled.Close, t("סגור"), Modifier.size(20.dp)) }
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
                            var cap = if (c.hasBoundedHeight) (c.maxHeight * 0.1f).toInt().coerceAtLeast(minOf(c.maxHeight, 64.dp.roundToPx())) else if (stripCap != null) (stripCap * 0.4f).dp.roundToPx() else 4000.dp.roundToPx()
                            if (short) cap = minOf(cap, 40.dp.roundToPx())
                            val p = m.measure(c.copy(maxHeight = cap))
                            layout(p.width, p.height) { p.place(0, 0) }
                        }
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(a.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Space.XS).testTag(a.tag + ".text"))
                }
            }
            if (a.action != null && !a.actionInline && !inRow) {
                TextButton(onClick = a.onAction, modifier = Modifier.testTag(a.tag + ".action")) { Text(a.action, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

/** Why nothing happened when a subtitle's times were to be set by hand (see [com.elad.faceblur.edit.EditModel.handTimesLocked]). */
internal fun timesRefusedText(): String = t("כדי לקבוע זמנים ידנית צריך לאפס את תזמון הכתוביות")

/** How long a plain message stays: longer for a long one (it has to be read), 12 s with technical details. */
internal fun noticeMillis(msg: String): Long = if ('\n' in msg) 12000L else (4000L + msg.length * 60L).coerceAtMost(10000L)

/**
 * The editor's alert strip: the privacy notices (a subtitle that may show a bleeped word, said for as long as it is so: the export sheet
 * asks before exporting; the reminders after fast and selfie detection, said as long as the editor is open) and, with [sheet] (the phone's
 * tool sheet: nothing floats over the video or the timeline there), everything else the editor says: the add-a-face and cut prompts, a
 * plain message (never cut), the people background's export block (its own alert, held for as long as the block holds), the rerun's Undo and
 * the progress of work that goes on (with its Stop). A headline is never cut; only an opened text scrolls.
 * (As the web app's `DetectionNotice` and mask alert.)
 */
@Composable
internal fun EditorAlertStrip(
    ctrl: EditorController,
    modifier: Modifier = Modifier,
    sheet: Boolean = false,
    /** What face blur's status line says, while it has no room of its own (the sheet with the keyboard up). */
    blur: StripAlert? = null,
    /** The running tasks' Cancel, while the strip under the video has no room (the same). */
    tasks: List<StripAlert> = emptyList(),
) {
    val fast = ctrl.session.settings.fast && !ctrl.session.subtitlesOnly
    val selfie = ctrl.session.settings.selfie && !ctrl.session.subtitlesOnly
    val warned = ctrl.maskWarned
    // Privacy and gates first (the mask warning, the people background's block, then a plain message such as the failed sound step,
    // then the detection reminders), then the prompts, progress and the rest.
    val alerts = buildList {
        if (warned.isNotEmpty()) {
            add(StripAlert(Tags.MASK_WARN_ALERT, t("ייתכן שמילה מצופצפת תופיע בכתוביות"), maskWarnText(warned.size, export = false), t("עבור לכתובית"), { ctrl.goToMaskWarned() }, severe = true, gate = true, privacy = true))
        }
        if (blur != null) add(blur)
        if (sheet) addAll(sheetGateAlerts(ctrl))
        // Said once: closed, they stay closed until a new detection (the export sheet still says them).
        val closed = ctrl.session.lighterNoteClosed
        val close = { ctrl.session.lighterNoteClosed = true }
        if (fast && !closed) add(StripAlert(Tags.FAST_NOTICE, t("זיהוי מהיר: בקהל כדאי לבדוק"), onClose = close))
        if (selfie && !closed) add(StripAlert(Tags.SELFIE_NOTICE, t("סלפי: פנים רחוקות עלולות לא להיטשטש"), onClose = close))
        if (sheet) addAll(sheetAlerts(ctrl))
        addAll(tasks)
    }
    AlertStrip(alerts, modifier.testTag(Tags.DETECTION_NOTICES))
}

/** The notice that is shown as a plain message: the people background's block text from a try to export is not (the block's own alert says it, and it is not left behind when the block ends: with the sheet it is always hidden, blocked or not). */
@Composable
private fun shownNotice(ctrl: EditorController): String? {
    val msg = ctrl.notice ?: return null
    return if (msg == t("הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע.")) null else msg
}

/** The people background's block (a privacy gate) and the plain messages the editor says (a failed sound step...): gates, so they come before the reminders and the progress. */
@Composable
private fun sheetGateAlerts(ctrl: EditorController): List<StripAlert> {
    val items = mutableListOf<StripAlert>()
    // The people background has no masks (yet): said for as long as the block holds, as the web's `people-block` (not for a few seconds after a try to export).
    val peopleText = t("הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע.")
    val peopleBlocked = com.elad.faceblur.edit.MaskPolicy.exportBlocked(ctrl.background, ctrl.peopleMasksOk)
    // Each try to export is a new arrival of the block (its ident carries the count), so it is brought into view again where it was scrolled away.
    if (peopleBlocked) items += StripAlert("alert.peopleblock", t("הרקע של האנשים לא מוכן: אי אפשר לייצא"), text = peopleText, severe = true, gate = true, privacy = true, ident = "alert.peopleblock#" + ctrl.peopleBlockTries)
    // A subtitle's times asked to be set by hand while the subtitles are shifted.
    if (ctrl.timesRefused) {
        val msg = timesRefusedText()
        LaunchedEffect(Unit) { delay(noticeMillis(msg)); ctrl.timesRefused = false }
        items += StripAlert(Tags.TIMES_REFUSED, msg, action = t("איפוס"), onAction = { ctrl.resetShift() }, gate = true)
    }
    // The notice times out whether it is shown or not (one that is not shown must not appear later, when the block ends).
    ctrl.notice?.let { msg ->
        LaunchedEffect(msg) {
            delay(noticeMillis(msg))
            if (ctrl.notice == msg) ctrl.notice = null
        }
    }
    shownNotice(ctrl)?.let { msg ->
        // The first line is the headline, whole (it wraps); a message of several lines opens to all of them.
        val first = msg.lineSequence().first()
        // The block's own alert says it (the notice from a try to export is the same text): never shown twice, and not left behind when the block ends.
        items += StripAlert("alert.notice", first, text = if (msg.length > first.length) msg else null, severe = '\n' in msg, gate = true)
    }
    return items
}

/** What [EditorMessages] floats over the video, as strip cards: one line each, the button that acts in the line. */
@Composable
private fun sheetAlerts(ctrl: EditorController): List<StripAlert> {
    val items = mutableListOf<StripAlert>()
    // (Running tasks and the faces notice are not alerts: the strip under the video and the notice at the bottom say them.)
    fun inline(tag: String, headline: String, label: String, act: () -> Unit) =
        StripAlert(tag, headline, action = label, onAction = act, actionInline = true)
    if (ctrl.addMode) {
        items += inline("alert.add", t("הקש על הפנים שצריך לטשטש"), t("ביטול")) { ctrl.addMode = false }
    }
    return items
}
