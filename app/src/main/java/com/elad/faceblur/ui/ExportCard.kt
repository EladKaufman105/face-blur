package com.elad.faceblur.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.t

// The progress card's lines (as the web's export card): the time line and the note are one line each on a small phone, in even-width figures.

/** "0:02 · about 0:16 left"; only the time so far while there is no estimate. */
internal fun workTimeText(elapsedMs: Long, leftMs: Long?): String =
    if (leftMs != null) t("%s · עוד כ-%s").format(ltr(mmss(elapsedMs)), ltr(mmss(leftMs))) else t("עברו %s").format(ltr(mmss(elapsedMs)))

/** The card's first row: the job's icon, its name over the time line, and the big percent. */
@Composable
internal fun WorkHeader(icon: ImageVector, tint: Color, title: String, elapsedMs: Long, leftMs: Long?, percent: Int, onPercent: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FeatureTile(icon, tint, 44.dp)
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                workTimeText(elapsedMs, leftMs),
                style = MaterialTheme.typography.bodyMedium.tnum(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(Tags.WORK_TIME),
            )
        }
        Spacer(Modifier.width(Space.S))
        Text(
            ltr("$percent%"),
            style = MaterialTheme.typography.headlineMedium.tnum(),
            color = tint,
            modifier = Modifier.clickable(onClick = onPercent).testTag(Tags.PROGRESS_PERCENT),
        )
    }
}

/** The card's last row: the note that the app should stay open, and Cancel. */
@Composable
internal fun KeepOpenRow(onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            t("השאירו את האפליקציה פתוחה"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).testTag(Tags.WORK_NOTE),
        )
        Spacer(Modifier.width(Space.M))
        FilledTonalButton(
            onClick = onCancel,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.outlineVariant, contentColor = MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.heightIn(min = MinTouch),
        ) { Text(t("ביטול")) }
    }
}

/** The card's bar: plain, in the text color (the web's). */
@Composable
internal fun WorkBar(progress: Float) {
    val p = progress.coerceIn(0f, 1f)
    Box(
        Modifier
            .testTag("work.bar")
            .fillMaxWidth()
            .height(8.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(p, 0f..1f) },
    ) {
        Box(Modifier.fillMaxWidth(p.coerceAtLeast(0.02f)).fillMaxHeight().clip(CircleShape).background(MaterialTheme.colorScheme.onSurface))
    }
}
