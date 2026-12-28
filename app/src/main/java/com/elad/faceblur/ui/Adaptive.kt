package com.elad.faceblur.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import android.content.res.Configuration
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import com.elad.faceblur.edit.EditorPanel
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.t

/** A tablet (or an unfolded phone): at least 600 dp on its short side. Phones stay upright. */
fun isTablet(c: Configuration) = c.smallestScreenWidthDp >= 600

/**
 * Wide enough for panes side by side: a tablet on its side, or a big one either way.
 * Phones always keep the one-column layout (they're held upright; the app doesn't turn on them).
 */
@Composable
fun isWide(): Boolean {
    val c = LocalConfiguration.current
    if (!isTablet(c)) return false
    return c.screenWidthDp >= 840 || (c.screenWidthDp >= 600 && c.screenWidthDp > c.screenHeightDp)
}

/**
 * Inside the tablet's side panel: a panel there is one of the editor's tabs (always one open,
 * no "done") and its body takes the panel's full height.
 */
val LocalSidePanel = staticCompositionLocalOf { false }

/** Hides the tablet's side panel (the video gets the room); a tool brings it back. */
val LocalPanelHide = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Every panel's body on a phone is this tall (under its title row), so switching between tools
 * doesn't move the video up and down.
 */
val PanelBodyHeight: Dp = 300.dp

/**
 * [PanelBodyHeight], less on a short phone: the panel shares the screen with the video and the
 * groups' bar (which stays in view), and the video keeps about [PanelVideoRoom].
 */
@Composable
fun phonePanelBodyHeight(): Dp = panelBodyHeightFor(LocalConfiguration.current.screenHeightDp)

internal fun panelBodyHeightFor(screenHeightDp: Int): Dp = (screenHeightDp.dp - PanelSurround - PanelVideoRoom).coerceIn(160.dp, PanelBodyHeight)

/** The top bar, transport, scrubber, panel header and groups' bar around a phone's panel, and the status bar. */
private val PanelSurround: Dp = 284.dp
private val PanelVideoRoom: Dp = 150.dp

/**
 * A panel's scrolling body: [phonePanelBodyHeight] on a phone (where it takes the timeline's place
 * under the video), less [less] taken by a row of its own above it; the rest of the height in the
 * tablet's side panel. ([phone] and [upTo] were each panel's own height, before they were one.)
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun panelBody(phone: Dp = PanelBodyHeight, upTo: Boolean = false, less: Dp = 0.dp): Modifier = when {
    LocalSidePanel.current -> Modifier.fillMaxHeight()
    else -> Modifier.height(phonePanelBodyHeight() - less)
}

/**
 * The tools of the open panel's group, one tab each (subtitles: create, text, style). A panel's
 * title row shows them in place of its title, so moving between a group's tools is one tap.
 */
internal class PanelTabs(
    val tabs: List<GroupTab>,
    val current: GroupTab?,
    val color: Color,
    val onSelect: (GroupTab) -> Unit,
)

internal val LocalPanelTabs = staticCompositionLocalOf<PanelTabs?> { null }

/**
 * A panel's title row: its group's tabs (or the title in its group's color when the group has one
 * tool), [actions], and "done" (on a phone) or "close" (beside the video).
 */
@Composable
fun PanelHeader(title: String, color: Color, onDone: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    // With the keyboard up in the tool sheet the field has the room (the header comes back with the keyboard's going).
    if (LocalSheetKeyboard.current) return
    val side = LocalSidePanel.current
    val tabs = LocalPanelTabs.current
    val hasTabs = tabs != null && tabs.tabs.size > 1
    // In the phone's tool sheet "Done" brings the sheet to peek (as on the old phone layout it closed the panel).
    val inSheet = LocalSheetPanel.current
    Row(
        // The body's side margins (the close icon beside the video has its own room inside), and a gap over the body that stays as it
        // scrolls. In the tool sheet the row is under the groups' line: the same gap over it.
        Modifier.fillMaxWidth()
            .padding(start = Space.L, top = if (inSheet) Space.S else 0.dp, end = if (side && !inSheet) Space.S else Space.L, bottom = Space.S)
            .heightIn(min = MinTouch),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tabs != null && hasTabs) {
            GroupTabs(tabs.tabs, tabs.current, tabs.color, Modifier.weight(1f), tabs.onSelect)
        } else {
            // The web's `.panel-title`: the name in the group's color, no stripe.
            Text(title, style = MaterialTheme.typography.titleMedium, color = color, modifier = Modifier.weight(1f).semantics { heading() })
        }
        actions()
        val hide = LocalPanelHide.current
        if (side && hide != null && !inSheet) {
            IconButton(onClick = hide, modifier = Modifier.testTag(Tags.PANEL_CLOSE)) { Icon(Icons.Filled.Close, t("סגור את הפאנל")) }
        }
        if (!side || inSheet) {
            // The web's quiet button (`.panel-done`).
            FilledTonalButton(
                onClick = if (inSheet && hide != null) hide else onDone,
                shape = PanelCorners,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface),
                contentPadding = PaddingValues(horizontal = Space.M),
                // As tall as the group's tabs beside it.
                modifier = Modifier.padding(start = Space.S).height(MinTouch).testTag(Tags.PANEL_DONE),
            ) {
                Text(t("סיום"), maxLines = 1)
            }
        }
    }
}
