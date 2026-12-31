package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.t

/** What the editor's top bar shows. */
internal data class TopBarState(
    /** The project's name, shown where there is room. */
    val title: String = "",
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val exportEnabled: Boolean = true,
    /** The guides (safe zone) apply to this frame; null when they don't. */
    val guidesOn: Boolean? = null,
    /** The blur in the player (true) or outlines only; null when there is nothing to choose. */
    val blurView: Boolean? = null,
    /** There are blurs: the outlines view shows something different. */
    val hasBlurs: Boolean = false,
    val template: Boolean = false,
    /** A tablet: the tools are icons in the row, not in a menu. */
    val wide: Boolean = false,
    /** A tablet with something selected and the side panel closed. */
    val showProperties: Boolean = false,
)

/**
 * The editor's top bar, as the web's: back at the start edge, undo and redo as a pair, a ⋮ menu
 * (guides, original / blurred view, template) and Export as a filled pill at the end edge. One row
 * at 360 dp; the ⋮ button has a dot while the guides or the outlines view are on. A tablet, with
 * the room, shows the menu's tools as icons.
 */
@Composable
internal fun EditorTopBar(
    state: TopBarState,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onExport: () -> Unit,
    onGuides: () -> Unit,
    onView: () -> Unit,
    onTemplate: () -> Unit,
    onProperties: () -> Unit = {},
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val exportLabel = t("ייצוא")
    val exportStyle = MaterialTheme.typography.titleSmall
    val labelW = with(density) { measurer.measure(exportLabel, exportStyle).size.width.toDp() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tools = if (state.wide) listOfNotNull(state.guidesOn, state.blurView).size + (if (state.template) 1 else 0) else 1
        // Back, undo, redo, the tools and the export button's padding, icon and gap.
        val fixed = Space.XS * 2 + 48.dp * (3 + tools) + Space.L * 2 + 18.dp + Space.S + (if (state.showProperties) 150.dp else 0.dp)
        // A very large font: the export button keeps only its icon rather than pushing the row off the screen.
        val iconOnly = maxWidth < fixed + labelW
        val homeWord = state.wide && maxWidth >= fixed + labelW + 120.dp
        // The web hides the name on a narrow phone.
        val showTitle = maxWidth > 440.dp
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.XS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Everything is saved in the project as it's edited.
            if (homeWord) {
                TextButton(onClick = onBack, modifier = Modifier.testTag(Tags.BACK).heightIn(min = 48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(Space.XS))
                    Text(t("לדף הבית"), maxLines = 1)
                }
            } else {
                IconButton(onClick = onBack, modifier = Modifier.testTag(Tags.BACK)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("חזרה לדף הבית")) }
            }
            IconButton(onClick = onUndo, enabled = state.canUndo, modifier = Modifier.testTag(Tags.UNDO)) { Icon(EditorIcons.Undo, t("בטל פעולה")) }
            IconButton(onClick = onRedo, enabled = state.canRedo, modifier = Modifier.testTag(Tags.REDO)) { Icon(EditorIcons.Redo, t("בצע שוב")) }
            Text(
                if (showTitle) state.title else "",
                style = AppType.Heading,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = Space.S),
            )
            if (state.showProperties) {
                FilledTonalButton(onClick = onProperties, modifier = Modifier.padding(end = Space.S).testTag(Tags.PROPERTIES)) {
                    Icon(AppIcons.Tune, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(Space.S))
                    Text(t("מאפיינים"))
                }
            }
            if (state.wide) WideTools(state, onGuides, onView, onTemplate) else MoreMenu(state, onGuides, onView, onTemplate)
            Button(
                onClick = onExport,
                enabled = state.exportEnabled,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = if (iconOnly) Space.M else Space.L),
                modifier = Modifier.padding(end = Space.XS).heightIn(min = 44.dp).widthIn(min = 48.dp).testTag(Tags.EXPORT),
            ) {
                Icon(AppIcons.Download, if (iconOnly) exportLabel else null, Modifier.size(18.dp))
                if (!iconOnly) {
                    Spacer(Modifier.width(Space.S))
                    Text(exportLabel, style = exportStyle, maxLines = 1)
                }
            }
        }
    }
}

/** A toggle that is on: a calm tint behind the icon, not a ring. */
@Composable
private fun ToolButton(icon: ImageVector, label: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val tint = MaterialTheme.colorScheme.primary
    IconButton(
        onClick = onClick,
        modifier = Modifier.testTag(tag).clip(CircleShape).background(if (on) tint.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent).semantics { selected = on },
    ) {
        Icon(icon, label, tint = if (on) tint else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WideTools(state: TopBarState, onGuides: () -> Unit, onView: () -> Unit, onTemplate: () -> Unit) {
    if (state.guidesOn != null) ToolButton(AppIcons.SafeArea, t("אזור בטוח"), state.guidesOn, Tags.SAFE_ZONE, onGuides)
    if (state.blurView != null) {
        ToolButton(if (state.blurView) EditorIcons.Eye else EditorIcons.EyeOff, t("תצוגה"), false, Tags.TOP_VIEW, onView)
    }
    if (state.template) ToolButton(AppIcons.Template, t("תבנית"), false, Tags.TOP_TEMPLATE, onTemplate)
}

@Composable
private fun MoreMenu(state: TopBarState, onGuides: () -> Unit, onView: () -> Unit, onTemplate: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val dot = state.guidesOn == true || (state.blurView == false && state.hasBlurs)
    val more = t("עוד")
    val active = t("פעיל")
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.testTag(Tags.TOP_MORE).semantics {
                contentDescription = more
                if (dot) stateDescription = active
            },
        ) {
            Box {
                Icon(Icons.Filled.MoreVert, null)
                if (dot) Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
            if (state.guidesOn != null) {
                MoreItem(AppIcons.SafeArea, t("אזור בטוח"), state.guidesOn, Tags.SAFE_ZONE) { open = false; onGuides() }
            }
            if (state.blurView != null) {
                MoreItem(if (state.blurView) EditorIcons.Eye else EditorIcons.EyeOff, t("תצוגה: טשטוש או קווי מתאר"), state.blurView, Tags.TOP_VIEW) { open = false; onView() }
            }
            if (state.template) MoreItem(AppIcons.Template, t("תבנית"), false, Tags.TOP_TEMPLATE) { open = false; onTemplate() }
        }
    }
}

@Composable
private fun MoreItem(icon: ImageVector, label: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val tint = MaterialTheme.colorScheme.primary
    DropdownMenuItem(
        text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = { Icon(icon, null, tint = if (on) tint else MaterialTheme.colorScheme.onSurface) },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).background(if (on) tint.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent).testTag(tag).semantics { selected = on },
    )
}
