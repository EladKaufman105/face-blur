package com.elad.faceblur.ui

import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderColors
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The controls of the tool menus, one look for each job (the web's ui/controls.tsx and styles.css): [Segments] and [ChoiceChips]
 * (choose), [AmountRow] (how much), [SwitchRow] (on / off), [OptionCard] (choices with a line each), [SmallButton] and [WarnBox].
 * "Chosen" is a ring in the color of the text, everywhere; coral stays for the main action and for sliders and switches that are on.
 */

/** The ring around what is chosen. */
internal val chosenRing: BorderStroke
    @Composable get() = BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface)

/** The groove segments and tabs sit in: darker than both the panel and its cards. */
internal val trackColor: Color
    @Composable get() = MaterialTheme.colorScheme.let { if (it.isLight) it.outlineVariant else it.background }

/** The fill of the chosen segment or chip. */
internal val raisedColor: Color
    @Composable get() = MaterialTheme.colorScheme.let { if (it.isLight) it.surfaceContainerLowest else it.outlineVariant }

/** A slider's colors: on a card the default unfilled track is the card's own color, so it takes the groove's. */
@Composable
internal fun sliderColors(): SliderColors =
    if (LocalOnCard.current) SliderDefaults.colors(inactiveTrackColor = trackColor) else SliderDefaults.colors()

// ---------------------------------------------------------------------- choose one, or several

private val SegmentPadding = 3.dp
private val SegmentTextPadding = 4.dp

/**
 * Choose one of a few short names: a track with a marker that slides to the chosen one. Where a name does not fit its share on one
 * line (a longer language, large text, a narrow screen) they are [ChoiceChips] instead: a name is never cut.
 * [under]: a small second line under each name (the export's quality: its estimated size).
 * (Material's SegmentedButton mirrored its rounded ends in some layouts, and its check mark cut labels short.)
 */
@Composable
internal fun <T> Segments(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) = Segments(options, selected, onSelect, under = null)

/** [Segments] with the second lines. (Its own function: a lambda after the brackets has to be [onSelect].) */
@Composable
internal fun <T> Segments(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, under: ((T) -> String)?) {
    val nameStyle = LocalTextStyle.current.merge(MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold))
    val underStyle = LocalTextStyle.current.merge(MaterialTheme.typography.labelSmall.copy(fontSize = 13.sp, lineHeight = 16.sp).tnum())
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val share = with(LocalDensity.current) {
            (constraints.maxWidth - (SegmentPadding * 2).roundToPx()) / options.size.coerceAtLeast(1) - (SegmentTextPadding * 2).roundToPx()
        }
        val fits = !constraints.hasBoundedWidth || options.all { (v, label) ->
            measurer.measure(label, nameStyle, softWrap = false, maxLines = 1).size.width <= share &&
                (under == null || measurer.measure(under(v), underStyle, softWrap = false, maxLines = 1).size.width <= share)
        }
        if (fits) SegmentTrack(options, selected, onSelect, under, nameStyle, underStyle)
        else ChoiceChips(options, selected, onSelect, Modifier, under)
    }
}

@Composable
private fun <T> SegmentTrack(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    under: ((T) -> String)?,
    nameStyle: androidx.compose.ui.text.TextStyle,
    underStyle: androidx.compose.ui.text.TextStyle,
) {
    val idx = options.indexOfFirst { it.first == selected }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            // As tall as the names come out at the phone's font size, and never a smaller target than a finger needs.
            .heightIn(min = if (under == null) MinTouch else 52.dp)
            .clip(PanelCorners)
            .background(trackColor)
            .padding(SegmentPadding),
        propagateMinConstraints = true,
    ) {
        if (idx >= 0) {
            // The chosen one's pill: behind the row, at the size the row gives.
            BoxWithConstraints(Modifier.matchParentSize()) {
                val w = maxWidth / options.size.coerceAtLeast(1)
                val x by animateDpAsState(w * idx, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "segment")
                // offset() follows the layout direction, like the row's order.
                Box(Modifier.offset(x = x).width(w).fillMaxHeight().clip(PanelInnerCorners).background(raisedColor).border(chosenRing, PanelInnerCorners))
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup()) {
            options.forEach { (v, label) ->
                val sel = v == selected
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(PanelInnerCorners)
                        .selectable(selected = sel, role = Role.RadioButton, onClick = { onSelect(v) })
                        .padding(horizontal = SegmentTextPadding, vertical = Space.XS),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = dirStyle(nameStyle), color = if (sel) colors.onSurface else colors.onSurfaceVariant)
                        if (under != null) {
                            Text(under(v), maxLines = 1, overflow = TextOverflow.Ellipsis, style = underStyle, color = colors.onSurfaceVariant, modifier = Modifier.testTag("export.optionSize"))
                        }
                    }
                }
            }
        }
    }
}

/** Choose one of several: chips that wrap to more lines, 8 dp apart both ways. */
@Composable
internal fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) = ChoiceChips(options, selected, onSelect, Modifier)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier, under: ((T) -> String)? = null) {
    FlowRow(modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        for ((v, label) in options) {
            Chip(label, v == selected, Role.RadioButton, { onSelect(v) }, under = under?.invoke(v))
        }
    }
}

/** One thing a [ToggleChips] turns on or off. */
internal data class ChipToggle(val label: String, val on: Boolean, val onToggle: () -> Unit)

/** Choose several of a look: chips with a tick on those that are on. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ToggleChips(chips: List<ChipToggle>, modifier: Modifier = Modifier) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.S)) {
        for (c in chips) Chip(c.label, c.on, Role.Checkbox, c.onToggle, tick = c.on)
    }
}

/** 40 dp drawn in a 48 dp target (so two lines of chips are 8 dp apart, as two chips of a line are). */
@Composable
private fun Chip(label: String, on: Boolean, role: Role, onClick: () -> Unit, tick: Boolean = false, under: String? = null) {
    val colors = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .selectable(selected = on, interactionSource = source, indication = null, role = role, onClick = onClick)
            .padding(vertical = Space.XS),
    ) {
        Row(
            Modifier
                .heightIn(min = 40.dp)
                .widthIn(min = MinTouch)
                .clip(PanelChipCorners)
                .background(if (on) raisedColor else Color.Transparent)
                .border(if (on) chosenRing else BorderStroke(1.dp, colors.outline), PanelChipCorners)
                .indication(source, ripple())
                .padding(horizontal = Space.M, vertical = Space.XS),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tick) {
                Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = colors.onSurface)
                Spacer(Modifier.width(Space.XS))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val color = if (on) colors.onSurface else colors.onSurfaceVariant
                Text(label, style = dirStyle(MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp)), fontWeight = FontWeight.Bold, color = color, textAlign = TextAlign.Center)
                if (under != null) {
                    Text(under, style = MaterialTheme.typography.labelSmall.copy(fontSize = 13.sp, lineHeight = 16.sp).tnum(), color = colors.onSurfaceVariant, modifier = Modifier.testTag("export.optionSize"))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- how much

/**
 * A control's name at the start and its value in words (and [action]) at the end of the same line. Where the name's longest word
 * does not fit beside them (large text, a narrow screen) they go under it, at the end: a word is never broken.
 */
@Composable
internal fun AmountHeader(name: String, value: String?, modifier: Modifier = Modifier, valueModifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Layout(
        content = {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S)) {
                if (value != null) {
                    Text(value, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp).tnum(), fontWeight = FontWeight.SemiBold, modifier = valueModifier)
                }
                action?.invoke()
            }
        },
        modifier = modifier.fillMaxWidth(),
    ) { (label, end), constraints ->
        val width = constraints.maxWidth
        val trailing = end.measure(Constraints(maxWidth = width))
        val beside = width - trailing.width - Space.S.roundToPx()
        val oneLine = beside >= label.minIntrinsicWidth(Constraints.Infinity)
        val title = label.measure(Constraints(maxWidth = if (oneLine) beside else width))
        val height = (if (oneLine) maxOf(title.height, trailing.height) else title.height + trailing.height).coerceAtLeast(constraints.minHeight)
        layout(width, height) {
            title.placeRelative(0, if (oneLine) (height - title.height) / 2 else 0)
            trailing.placeRelative(width - trailing.width, if (oneLine) (height - trailing.height) / 2 else title.height)
        }
    }
}

/**
 * How much of something: [AmountHeader] with the slider under it. [onDone] is the finger let go (one undo step, one redraw).
 * The slider is read out by [name] and [value].
 */
@Composable
internal fun AmountRow(
    name: String,
    value: String,
    position: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    sliderModifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    onDone: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        AmountHeader(name, value)
        Slider(
            value = position,
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            valueRange = range,
            steps = steps,
            enabled = enabled,
            colors = sliderColors(),
            modifier = sliderModifier.fillMaxWidth().semantics {
                contentDescription = name
                stateDescription = value
            },
        )
    }
}

// ---------------------------------------------------------------------- on / off

/** A switch that acts at once, with its name (and a line about it). The whole row is the switch. */
@Composable
internal fun SwitchRow(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    onChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = MinTouch).padding(vertical = Space.XS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(Space.M))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = dirStyle(MaterialTheme.typography.titleSmall), color = colors.onSurface.copy(alpha = alpha))
            if (subtitle != null) Text(subtitle, style = dirStyle(MaterialTheme.typography.bodySmall), color = colors.onSurfaceVariant.copy(alpha = alpha))
        }
        Spacer(Modifier.width(Space.M))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

// ---------------------------------------------------------------------- choices with a line each

/** The one card of a list of choices: its rows with [OptionDivider]s between them. */
@Composable
internal fun OptionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(PanelCorners)
            .background(colors.surfaceContainerHigh)
            // In the light theme the card and the page are both near white.
            .then(if (colors.isLight) Modifier.border(1.dp, colors.outlineVariant, PanelCorners) else Modifier),
    ) { content() }
}

@Composable
internal fun OptionDivider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

// ---------------------------------------------------------------------- a small button, a warning

/** A button beside something (a value, a title): 40 dp drawn, 48 to touch, with a thin outline. */
@Composable
internal fun SmallButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null,
    /** Its outline and words in this color: something here needs the person (a video to check). */
    accent: Color? = null,
    /** Its words in red: it takes something away. */
    danger: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = PanelCorners,
        border = BorderStroke(if (accent != null) 1.5.dp else 1.dp, accent ?: colors.outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (LocalOnCard.current) raisedColor else colors.surfaceContainerHigh,
            contentColor = accent ?: if (danger) colors.error else colors.onSurface,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = Space.XS),
        modifier = modifier.heightIn(min = 40.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp))
            Spacer(Modifier.width(Space.XS))
        }
        Text(text, style = dirStyle(MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp)), textAlign = TextAlign.Center)
    }
}

/** Check this: something the result may miss or may show. Always in view where it applies; [action] is what to do about it. */
@Composable
internal fun WarnBox(
    text: String,
    modifier: Modifier = Modifier,
    textModifier: Modifier = Modifier,
    /** [action] beside the text, at its end (a short text), not under it. */
    beside: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(PanelCorners)
            .background(colors.tertiaryContainer)
            .padding(horizontal = Space.M, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(Space.XS),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, null, Modifier.size(20.dp), tint = colors.onTertiaryContainer)
            Spacer(Modifier.width(Space.S))
            Text(text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = colors.onTertiaryContainer, modifier = textModifier.weight(1f))
            if (beside && action != null) {
                Spacer(Modifier.width(Space.S))
                action()
            }
        }
        if (!beside) action?.invoke()
    }
}
