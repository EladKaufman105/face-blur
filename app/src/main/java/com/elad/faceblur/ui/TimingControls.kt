package com.elad.faceblur.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.SubTiming
import com.elad.faceblur.gen.CueConst
import com.elad.faceblur.i18n.t

/** A shift of the subtitles in words. */
internal fun shiftText(ms: Int): String {
    if (ms == 0) return t("ללא שינוי")
    val secs = ltr(String.format(java.util.Locale.US, "%.2f", kotlin.math.abs(ms) / 1000f))
    return (if (ms < 0) t("%s שנ׳ מוקדם יותר") else t("%s שנ׳ מאוחר יותר")).format(secs)
}

/**
 * All the subtitles earlier or later: a slider with a step button on each side. Laid out left to right in both languages, as the timeline
 * is (earlier on the left), and the ends say which is which.
 */
@Composable
internal fun TimingControls(shiftMs: Int, onChange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val title = t("תזמון הכתוביות")
    val value = shiftText(shiftMs)
    val step = CueConst.CUE_SHIFT_STEP_MS
    val max = CueConst.CUE_SHIFT_MAX_MS
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
        // As tall with Reset as without, so nothing below moves.
        Row(Modifier.fillMaxWidth().heightIn(min = MinTouch), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Caption(title)
                Text(value, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.testTag(Tags.SHIFT_VALUE))
            }
            // Not a TextButton: its words end at the margin, where the controls end (a button's minimum width centers them).
            if (shiftMs != 0) {
                Box(
                    Modifier.testTag(Tags.SHIFT_RESET).heightIn(min = MinTouch).widthIn(min = MinTouch).clickable(role = Role.Button) { onChange(0) },
                    contentAlignment = Alignment.CenterEnd,
                ) { Text(t("איפוס"), style = MaterialTheme.typography.labelLarge, color = colors.onSurface) }
            }
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                val earlier = t("מוקדם יותר")
                val later = t("מאוחר יותר")
                PanelButton("−", { onChange(SubTiming.snapShift(shiftMs - step.toFloat())) }, Modifier.width(MinTouch).testTag(Tags.SHIFT_EARLIER).semantics { contentDescription = earlier }, enabled = shiftMs > -max)
                Slider(
                    value = shiftMs.toFloat(),
                    onValueChange = { onChange(SubTiming.snapShift(it)) },
                    valueRange = -max.toFloat()..max.toFloat(),
                    modifier = Modifier.weight(1f).testTag(Tags.SHIFT_SLIDER).semantics {
                        contentDescription = title
                        stateDescription = value
                    },
                )
                PanelButton("+", { onChange(SubTiming.snapShift(shiftMs + step.toFloat())) }, Modifier.width(MinTouch).testTag(Tags.SHIFT_LATER).semantics { contentDescription = later }, enabled = shiftMs < max)
            }
            // Under the slider's ends, not under the step buttons.
            Row(Modifier.fillMaxWidth().padding(horizontal = MinTouch + Space.S), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                Text(t("מוקדם יותר"), Modifier.weight(1f).testTag(Tags.SHIFT_END_EARLIER), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Text(t("מאוחר יותר"), Modifier.weight(1f).testTag(Tags.SHIFT_END_LATER), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, textAlign = TextAlign.End)
            }
        }
    }
}

/** Each subtitle stays until the next one appears. */
@Composable
internal fun NoGapsSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    SwitchRow(t("בלי רווחים בין כתוביות"), on, t("חוץ משקט של שנייה"), Modifier.testTag(Tags.NO_GAPS).heightIn(min = MinTouch), onChange)
}
