package com.elad.faceblur.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
)

/**
 * The editor's alert strip: full width, under the video and above the timeline (never over the video, whose frame can be narrow),
 * one card per alert. The redesigned editor's alert strip shows the same items.
 */
@Composable
internal fun AlertStrip(alerts: List<StripAlert>, modifier: Modifier = Modifier) {
    if (alerts.isEmpty()) return
    // Every headline is always in view; only an opened alert's text is held to a tenth of the room its parent gives (to about two lines where that room is under 360 dp), and scrolls.
    // A short room (a phone held sideways: the column under the top bar is some 270 dp) packs each card tighter: the opened text and its
    // action share one short scrolling box, so the headlines, the transport and the timeline all stay on the screen at a large font.
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val short = maxHeight < 360.dp
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.S, vertical = Space.XS), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
            for (a in alerts) AlertCard(a, short)
        }
    }
}

@Composable
private fun AlertCard(a: StripAlert, short: Boolean) {
    var open by rememberSaveable(a.tag) { mutableStateOf(false) }
    val bg = if (a.severe) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (a.severe) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().testTag(a.tag).animateContentSize()) {
        Column(Modifier.padding(horizontal = Space.M, vertical = if (short) Space.XS else Space.S)) {
            val inRow = short && a.text != null && a.action != null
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
                Text(a.headline, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                // A short room: the action is an icon at the end of the headline row (its label is the description), never inside the scrolling text.
                if (inRow) IconButton(onClick = a.onAction, modifier = Modifier.testTag(a.tag + ".action")) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, a.action) }
                if (expandable) {
                    Spacer(Modifier.width(Space.S))
                    Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp))
                }
            }
            if (open && a.text != null) {
                Column(
                    Modifier
                        .layout { m, c ->
                            var cap = if (c.hasBoundedHeight) (c.maxHeight * 0.1f).toInt().coerceAtLeast(minOf(c.maxHeight, 64.dp.roundToPx())) else 4000.dp.roundToPx()
                            if (short) cap = minOf(cap, 40.dp.roundToPx())
                            val p = m.measure(c.copy(maxHeight = cap))
                            layout(p.width, p.height) { p.place(0, 0) }
                        }
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(a.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Space.XS).testTag(a.tag + ".text"))
                }
            }
            if (a.action != null && !inRow) {
                TextButton(onClick = a.onAction, modifier = Modifier.testTag(a.tag + ".action")) { Text(a.action, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

/**
 * The editor's privacy notices, as the alert strip's cards: a subtitle that may show a bleeped word (said for as long as it is so: the
 * export sheet asks before exporting), and the reminders after fast and selfie detection (said as long as the editor is open).
 * (As the web app's `DetectionNotice` and mask alert.)
 */
@Composable
internal fun EditorAlertStrip(ctrl: EditorController, modifier: Modifier = Modifier) {
    val fast = ctrl.session.settings.fast && !ctrl.session.subtitlesOnly
    val selfie = ctrl.session.settings.selfie && !ctrl.session.subtitlesOnly
    val warned = ctrl.maskWarned
    if (!fast && !selfie && warned.isEmpty()) return
    val alerts = buildList {
        if (warned.isNotEmpty()) {
            add(StripAlert(Tags.MASK_WARN_ALERT, t("ייתכן שמילה מצופצפת תופיע בכתוביות"), maskWarnText(warned.size, export = false), t("עבור לכתובית"), { ctrl.goToMaskWarned() }, severe = true))
        }
        if (fast) add(StripAlert(Tags.FAST_NOTICE, t("זיהוי מהיר: בקהל כדאי לבדוק")))
        if (selfie) add(StripAlert(Tags.SELFIE_NOTICE, t("סלפי: פנים רחוקות עלולות לא להיטשטש")))
    }
    AlertStrip(alerts, modifier.testTag(Tags.DETECTION_NOTICES))
}
