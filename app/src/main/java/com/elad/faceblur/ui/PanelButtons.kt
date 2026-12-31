package com.elad.faceblur.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/*
 * The buttons inside a tool's menu (a panel or a sheet), as the web's PanelButtons.tsx. A menu has:
 * - at most one primary ([PanelPrimary]): its main job;
 * - equal alternatives side by side ([PanelPair] of [PanelButton]s);
 * - nothing else bare on the background: controls stand in cards ([MenuCard] of [CardBlock]s, or [PanelActions]' rows);
 * - every other action as a row of one grouped card ([PanelActions] of [ActionItem]s);
 * - choices of one of several in [Segments] (chips when there are more than four).
 * All with the same corners ([Radius.Card]; a chosen segment inside its track a step tighter, chips [Radius.Control]). Text buttons stay for a quiet cancel beside something.
 */

/** The corners of every button of a menu (also those inside its cards). */
internal val PanelCorners = RoundedCornerShape(Radius.Card)

/** The chosen segment or tab inside a track of [PanelCorners]: one step tighter, to sit in it. */
internal val PanelInnerCorners = RoundedCornerShape(9.dp)

/** Chips and number cells (Material's chips have this shape already). */
internal val PanelChipCorners = RoundedCornerShape(Radius.Control)

/** The menu's main job: filled, the whole width. */
@Composable
internal fun PanelPrimary(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    Button(onClick = onClick, enabled = enabled, shape = PanelCorners, modifier = modifier.fillMaxWidth().heightIn(min = MinTouch)) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(Space.S))
        }
        Text(text, style = dirStyle(MaterialTheme.typography.titleSmall), textAlign = TextAlign.Center)
    }
}

/**
 * A tonal button of the menu's one shape, for [PanelPair] (and the whole width where it stands alone in a form). [on]: the one of the
 * two that goes on from here (outlined in [tint]). [danger]: it takes something away.
 */
@Composable
internal fun PanelButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    on: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.primary,
    danger: Boolean = false,
    /** A card of the same tone under it: the raised one, so the button still shows. */
    onCard: Boolean = LocalOnCard.current,
    icon: ImageVector? = null,
    iconTint: Color = tint,
) {
    val colors = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = PanelCorners,
        // An outline too: on a card of its own tone (the themes have few) only the words would be left, and nothing would look pressable.
        border = BorderStroke(1.dp, if (on && enabled) tint else if (onCard) colors.outline else colors.outlineVariant),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (onCard) raisedColor else colors.surfaceContainerHigh,
            contentColor = if (danger) colors.error else if (on) tint else colors.onSurface,
        ),
        contentPadding = PaddingValues(horizontal = Space.M, vertical = Space.S),
        modifier = modifier.heightIn(min = MinTouch),
    ) {
        if (icon != null) {
            // (Greyed with the words when off.)
            Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) iconTint else LocalContentColor.current)
            Spacer(Modifier.width(Space.S))
        }
        Text(text, style = dirStyle(MaterialTheme.typography.titleSmall), textAlign = TextAlign.Center)
    }
}

/**
 * Text that runs the way the app does, not the phone: also when it starts with a file name or a number, and in a button measured
 * by its own size before it is laid out (in a sheet of its own window such a label ran left to right: "Wi-Fi" ahead of the Hebrew).
 */
@Composable
internal fun dirStyle(style: TextStyle): TextStyle =
    style.copy(textDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextDirection.Rtl else TextDirection.Ltr)

/** The quiet button that leaves a mode: outlined, the whole width. */
@Composable
internal fun PanelQuiet(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        shape = PanelCorners,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        modifier = modifier.fillMaxWidth().heightIn(min = MinTouch),
    ) { Text(text, style = dirStyle(MaterialTheme.typography.titleSmall), textAlign = TextAlign.Center) }
}

/**
 * Equal alternatives side by side, the whole width, all as wide and as tall as each other. Where one's name does not fit its share on
 * one line (large text, a narrow screen) they go one under the other, each the whole width.
 */
@Composable
internal fun PanelPair(modifier: Modifier = Modifier, wrap: Boolean = false, content: @Composable () -> Unit) {
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        if (measurables.isEmpty()) return@Layout layout(constraints.minWidth, 0) {}
        val gap = Space.S.roundToPx()
        val n = measurables.size
        val width = constraints.maxWidth
        val share = (width - gap * (n - 1)) / n
        // [wrap]: a name may take two lines side by side; only a single word that does not fit puts them one under the other.
        val side = measurables.all { (if (wrap) it.minIntrinsicWidth(Constraints.Infinity) else it.maxIntrinsicWidth(Constraints.Infinity)) <= share }
        if (side) {
            val height = measurables.maxOf { it.maxIntrinsicHeight(share) }
            val placed = measurables.map { it.measure(Constraints.fixed(share, height)) }
            layout(width, height) { placed.forEachIndexed { i, p -> p.placeRelative(i * (share + gap), 0) } }
        } else {
            val placed = measurables.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            layout(width, placed.sumOf { it.height } + gap * (n - 1)) {
                var y = 0
                for (p in placed) {
                    p.placeRelative(0, y)
                    y += p.height + gap
                }
            }
        }
    }
}

/** True inside a card: a button there is drawn in the raised tone. */
internal val LocalOnCard = staticCompositionLocalOf { false }

/**
 * The one card of a menu's controls and actions: its rows ([ActionItem]s and [CardBlock]s) with hairlines between them (the card's
 * color shows through the gaps). In the light theme the card and what is under it are both near white, so it has an outline.
 */
@Composable
internal fun PanelActions(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .testTag(Tags.MENU_CARD)
            .clip(PanelCorners)
            .background(colors.outlineVariant)
            .then(if (colors.isLight) Modifier.border(1.dp, colors.outlineVariant, PanelCorners) else Modifier),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) { CompositionLocalProvider(LocalOnCard provides true) { content() } }
}

/** A row of a card that is not an action: a control with its name, a note, a grid. */
@Composable
internal fun CardBlock(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = Space.M, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(Space.S),
        content = content,
    )
}

/** A card with one [CardBlock]. */
@Composable
internal fun MenuCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = PanelActions(modifier) { CardBlock(content = content) }

/**
 * A row of [PanelActions]: the icon in the group's color, the name at the start, a line under it. [opens]: it opens another page, sheet
 * or mode (a chevron); an action that acts at once has none. [on]: the mode it opened is open.
 */
@Composable
internal fun ActionItem(
    icon: ImageVector?,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    enabled: Boolean = true,
    opens: Boolean = false,
    on: Boolean = false,
    danger: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.primary,
    noteColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    /** The picture the row is about (a chosen image), in the icon's place. */
    thumb: (@Composable () -> Unit)? = null,
    /** A value at the end of the row. */
    end: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else 0.4f
    val back = if (on) tint.copy(alpha = 0.14f).compositeOver(colors.surfaceContainerHigh) else colors.surfaceContainerHigh
    Row(
        modifier
            .fillMaxWidth()
            .background(back)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (on) selected = true }
            .heightIn(min = 52.dp)
            .padding(horizontal = Space.M, vertical = Space.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (thumb != null) thumb() else Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, null, tint = (if (danger) colors.error else tint).copy(alpha = alpha), modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(label, style = dirStyle(MaterialTheme.typography.titleSmall), color = (if (danger) colors.error else colors.onSurface).copy(alpha = alpha))
            if (note != null) Text(note, style = dirStyle(MaterialTheme.typography.bodySmall), color = noteColor.copy(alpha = alpha))
        }
        end?.invoke()
        if (opens) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = colors.onSurfaceVariant.copy(alpha = alpha))
    }
}
