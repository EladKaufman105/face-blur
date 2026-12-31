package com.elad.faceblur.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * A collapsed section (the web's `<details>`): its name, what it holds now ([value]) and a chevron;
 * a tap opens it in place.
 */
@Composable
internal fun Fold(
    title: String,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    /** The row's mark, in the group's color. */
    icon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    /** Given: the fold is a row of a card around it, which has the shape and the outline. Null: a card of its own. */
    shape: Shape? = null,
    /** The content is rows of its own (with their padding and hairlines), not one padded block. */
    rows: Boolean = false,
    /** Held open: the header only names it, a tap does nothing. */
    locked: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(Motion.STATE), label = "fold")
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = shape ?: MaterialTheme.shapes.medium,
        border = if (shape == null && MaterialTheme.colorScheme.isLight) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        modifier = modifier.fillMaxWidth().then(if (shape == null) Modifier.testTag(Tags.MENU_CARD) else Modifier),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (locked) Modifier else Modifier.clickable(role = Role.Button, onClick = onToggle))
                    .semantics(mergeDescendants = true) {
                        heading()
                        if (!locked) { if (open) collapse { onToggle(); true } else expand { onToggle(); true } }
                    }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = Space.M, vertical = Space.S),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                if (icon != null) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), tint = tint) }
                    Spacer(Modifier.width(Space.XS))
                }
                FoldHead(title, value.orEmpty(), Modifier.weight(1f))
                if (!locked) Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp).rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AnimatedVisibility(open, enter = FoldIn, exit = FoldOut) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CompositionLocalProvider(LocalOnCard provides true) {
                        Column(
                            if (rows) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().padding(horizontal = Space.M, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(if (rows) 0.dp else Space.M),
                            content = content,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The name at the start and the value at the end; where the two don't fit one line (measured: a narrow phone, large text, a long
 * language), the value goes under the name and wraps. Neither is ever cut.
 */
@Composable
private fun FoldHead(title: String, value: String, modifier: Modifier) {
    val style = MaterialTheme.typography.bodySmall
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Layout(
        {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(value, style = style, color = quiet)
        },
        modifier,
    ) { (name, held), constraints ->
        val width = constraints.maxWidth
        val gap = if (value.isEmpty()) 0 else Space.S.roundToPx()
        val beside = name.maxIntrinsicWidth(Constraints.Infinity) + gap + held.maxIntrinsicWidth(Constraints.Infinity) <= width
        val free = Constraints(maxWidth = width)
        val n = name.measure(free)
        val v = held.measure(free)
        if (beside) {
            val height = maxOf(n.height, v.height)
            layout(width, height) {
                n.placeRelative(0, (height - n.height) / 2)
                v.placeRelative(width - v.width, (height - v.height) / 2)
            }
        } else {
            layout(width, n.height + v.height) {
                n.placeRelative(0, 0)
                v.placeRelative(0, n.height)
            }
        }
    }
}
