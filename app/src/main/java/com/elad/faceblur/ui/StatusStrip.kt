package com.elad.faceblur.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.IconButton
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.BlurStatus
import com.elad.faceblur.edit.EditorTask
import com.elad.faceblur.edit.TaskStop
import com.elad.faceblur.edit.detectionTask
import com.elad.faceblur.edit.sortedTasks
import com.elad.faceblur.edit.StripFix
import com.elad.faceblur.edit.detectingText
import com.elad.faceblur.i18n.t

/**
 * What stands right under the video: every background task in one strip ([TaskStrip]; a face detection leads it) and the line that
 * says what face blur is doing ([StatusLine]). A warning is never hidden by a task; "off" and "protected" make way for one.
 */
@Composable
internal fun StatusStrip(
    status: BlurStatus,
    onFix: (StripFix) -> Unit,
    modifier: Modifier = Modifier,
    tasks: List<EditorTask> = emptyList(),
    onStop: (TaskStop) -> Unit = { if (it == TaskStop.DETECTION) onFix(StripFix.STOP) },
    /** The line's own words are said elsewhere (see saidByTheNotices): only the tasks show. */
    hideStatus: Boolean = false,
) {
    val detect = status as? BlurStatus.Detecting
    val all = if (detect != null && tasks.none { it.id == "detect" }) {
        sortedTasks(tasks + detectionTask(if (detect.preparing) 0f else detect.progress))
    } else {
        tasks
    }
    val line = !hideStatus && detect == null && !(all.isNotEmpty() && (status == BlurStatus.Off || status is BlurStatus.Ok))
    Column(modifier) {
        if (all.isNotEmpty()) TaskStrip(all, onStop)
        if (line) StatusLine(status, onFix)
    }
}

/**
 * One line right under the video, never over it: what face blur is doing now, one state at a time, with at most one button.
 * (As the web app's `StatusStrip`.) The text wraps and is never cut.
 */
@Composable
private fun StatusLine(status: BlurStatus, onFix: (StripFix) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (text, action, fix) = when (status) {
        BlurStatus.Off -> Triple(t("טשטוש כבוי"), t("הפעל"), StripFix.DETECT)
        is BlurStatus.Detecting -> Triple(detectingText(status), t("ביטול"), StripFix.STOP)
        is BlurStatus.Ok -> Triple(t("מוגן: %d מתוך %d פנים מטושטשות").format(status.blurred, status.total), null, null)
        is BlurStatus.Check -> Triple(status.text, status.action, status.fix)
        is BlurStatus.Blocked -> Triple(status.text, status.action, status.fix)
    }
    val tint = when (status) {
        is BlurStatus.Ok -> Feature.FACES.tint
        is BlurStatus.Check -> scheme.warn
        is BlurStatus.Blocked -> scheme.error
        is BlurStatus.Detecting -> Feature.FACES.tint
        BlurStatus.Off -> scheme.onSurfaceVariant
    }
    val kind = when (status) {
        BlurStatus.Off -> "off"
        is BlurStatus.Detecting -> "detecting"
        is BlurStatus.Ok -> "ok"
        is BlurStatus.Check -> "check"
        is BlurStatus.Blocked -> "blocked"
    }
    Surface(
        color = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(Radius.Card),
        // A state that asks for something is outlined in its color, as on the web.
        border = if (status is BlurStatus.Check || status is BlurStatus.Blocked) BorderStroke(1.dp, tint) else null,
        modifier = modifier.fillMaxWidth().padding(horizontal = Space.S, vertical = Space.XS).testTag(Tags.STATUS_STRIP).semantics { stateDescription = kind },
    ) {
        Row(
            Modifier.heightIn(min = MinTouch).padding(start = Space.M, end = Space.XS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            Box(Modifier.size(20.dp), Alignment.Center) {
                when (status) {
                    is BlurStatus.Detecting ->
                        if (status.preparing) CircularProgressIndicator(Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
                        else CircularProgressIndicator(progress = { status.progress }, modifier = Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
                    BlurStatus.Off -> Icon(AppIcons.FacesLine, null, tint = tint, modifier = Modifier.size(20.dp))
                    is BlurStatus.Ok -> Icon(AppIcons.ShieldLine, null, tint = tint, modifier = Modifier.size(20.dp))
                    is BlurStatus.Check -> Icon(AppIcons.WarnLine, null, tint = tint, modifier = Modifier.size(20.dp))
                    is BlurStatus.Blocked -> Icon(AppIcons.ShieldAlertLine, null, tint = tint, modifier = Modifier.size(20.dp))
                }
            }
            // While it runs, how far it is stands out (and is not read over and over: the change of state is what is announced).
            val percent = (status as? BlurStatus.Detecting)?.takeIf { !it.preparing }?.let { (it.progress * 100).toInt().coerceIn(0, 99) }
            if (percent != null) Text("\u2066$percent%\u2069", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
            Text(
                if (percent != null) t("מזהה פנים…") else text,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = Space.S)
                    .semantics { liveRegion = if (status is BlurStatus.Blocked) LiveRegionMode.Assertive else LiveRegionMode.Polite },
            )
            if (action != null && fix != null) {
                TextButton(
                    onClick = { onFix(fix) },
                    modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.STATUS_FIX).then(
                        if (status == BlurStatus.Off) Modifier.semantics { contentDescription = t("הפעל טשטוש פנים") } else Modifier,
                    ),
                ) { StripAction(action) }
            }
            if (status is BlurStatus.Check && status.closable) {
                IconButton(onClick = { onFix(StripFix.CLOSE_CHECK) }, modifier = Modifier.size(MinTouch).testTag(Tags.STATUS_CLOSE)) {
                    Icon(Icons.Filled.Close, t("סגור"), tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** The line's one action, as the web draws it: in the text's color, bold and underlined. */
@Composable
internal fun StripAction(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline),
        color = MaterialTheme.colorScheme.onSurface,
    )
}
