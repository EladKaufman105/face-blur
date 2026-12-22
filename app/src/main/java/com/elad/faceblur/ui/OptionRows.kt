package com.elad.faceblur.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.i18n.t

/** One choice of a list of full-width options: its name, the size at the other end, and a line about it. */
internal data class OptionRow<T>(val value: T, val name: String, val size: String?, val note: String? = null)

/**
 * A choice as a list, one full-width option a row (radio style): name and size on one line, a short line under it,
 * and [warning] in its own full-width lines under the chosen option (as the web's model list).
 */
@Composable
internal fun <T> OptionRows(
    group: String,
    options: List<OptionRow<T>>,
    selected: T,
    tag: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    warning: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = group },
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        for (o in options) {
            val on = o.value == selected
            Surface(
                shape = RoundedCornerShape(Radius.Card),
                color = if (on) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(tag(o.value))
                    .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { onSelect(o.value) },
            ) {
                Row(Modifier.heightIn(min = MinTouch).padding(horizontal = Space.M, vertical = Space.S), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = on, onClick = null, enabled = enabled, colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.onSurface))
                    Column(Modifier.weight(1f).padding(start = Space.M)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalAlignment = Alignment.CenterVertically) {
                            Text(o.name, style = AppType.Body, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (o.size != null) {
                                Text(o.size, style = AppType.Body.copy(fontSize = 13.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (o.note != null) Text(o.note, style = AppType.Body.copy(fontSize = 13.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (on && warning != null) warning()
        }
    }
}

/** How many speak: "Automatic" across the row, and the numbers under it as equal circles (as the web's). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpeakerCountChips(count: Int?, max: Int, onCount: (Int?) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = t("כמה מדברים בסרטון?") },
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        CountChip(on = count == null, modifier = Modifier.fillMaxWidth().testTag(Tags.speakerCount(null)), onClick = { onCount(null) }) {
            if (count == null) {
                Icon(Icons.Filled.Check, null, Modifier.size(18.dp))
                Text(" ", style = AppType.Body)
            }
            Text(t("אוטומטי"), style = AppType.Body, fontWeight = FontWeight.SemiBold)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            for (n in 2..max) {
                CountChip(on = count == n, modifier = Modifier.width(MinTouch).testTag(Tags.speakerCount(n)), onClick = { onCount(n) }) {
                    Text(ltr("$n"), style = AppType.Body, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CountChip(on: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        shape = CircleShape,
        color = if (on) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
        border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.selectable(selected = on, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(Modifier.heightIn(min = MinTouch), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { content() }
    }
}
