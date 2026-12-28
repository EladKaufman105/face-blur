package com.elad.faceblur.ui

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.audio.VoiceFx
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.EditorPanel
import com.elad.faceblur.edit.ExportAspect
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportOptions

/**
 * The editor's tools by what they're for, in the web's order (`GROUPS`, web/src/ui/Editor.tsx): the
 * faces, the edit, the picture, subtitles and sound. Each opens one panel, with one row of tabs.
 */
internal enum class ToolGroup { FACES, EDIT, PICTURE, SUBTITLES, SOUND }

/** A group by its saved name; the names of the old six groups still open (Privacy is Faces, the brand is in Picture). */
internal fun savedGroup(name: String?): ToolGroup = when (name) {
    "PRIVACY" -> ToolGroup.FACES
    "BRAND" -> ToolGroup.PICTURE
    else -> ToolGroup.entries.firstOrNull { it.name == name } ?: ToolGroup.FACES
}

internal val ToolGroup.feature: Feature
    get() = when (this) {
        ToolGroup.FACES -> Feature.FACES
        ToolGroup.EDIT -> Feature.EDIT
        ToolGroup.PICTURE -> Feature.BACKGROUND
        ToolGroup.SUBTITLES -> Feature.SUBTITLES
        ToolGroup.SOUND -> Feature.SOUND
    }

/** The group's color for text and icons. */
internal val ToolGroup.tint: Color
    @Composable get() = feature.tint

internal val ToolGroup.label: String
    get() = when (this) {
        ToolGroup.FACES -> t("פנים")
        ToolGroup.EDIT -> t("עריכה")
        ToolGroup.PICTURE -> t("תמונה")
        ToolGroup.SUBTITLES -> t("כתוביות")
        ToolGroup.SOUND -> t("סאונד")
    }

internal val ToolGroup.icon: ImageVector
    get() = when (this) {
        ToolGroup.FACES -> AppIcons.FacesLine
        ToolGroup.EDIT -> AppIcons.EditLine
        ToolGroup.PICTURE -> AppIcons.PictureLine
        ToolGroup.SUBTITLES -> AppIcons.SubsLine
        ToolGroup.SOUND -> AppIcons.SoundLine
    }

internal fun groupOf(p: EditorPanel): ToolGroup = when (p) {
    EditorPanel.BLUR -> ToolGroup.FACES
    EditorPanel.CUT, EditorPanel.STABILIZE -> ToolGroup.EDIT
    EditorPanel.BACKGROUND, EditorPanel.FRAME, EditorPanel.WATERMARK -> ToolGroup.PICTURE
    EditorPanel.SUBTITLES, EditorPanel.LIST, EditorPanel.STYLE -> ToolGroup.SUBTITLES
    EditorPanel.VOICE -> ToolGroup.SOUND
}

/** The three tabs of the sound panel; [index] is [EditorController.soundTab]. */
internal enum class SoundTab(val index: Int, val key: String) { CLEAN(2, "cleanup"), VOICE(1, "voice"), SFX(0, "sfx") }

/** One tab of a group's row: a panel, and in the sound panel which of its parts. */
internal data class GroupTab(val panel: EditorPanel, val label: String, val sound: SoundTab? = null) {
    val tag: String get() = if (sound != null) "tab." + sound.key else Tags.tab(panel)
}

/** The group's row of tabs, as the web's `subsOf` (web/src/ui/panels.tsx): none for faces, else 2 to 4. */
internal fun tabsOf(g: ToolGroup, hasCues: Boolean): List<GroupTab> = when (g) {
    ToolGroup.FACES -> emptyList()
    ToolGroup.EDIT -> listOf(GroupTab(EditorPanel.CUT, t("חיתוך")), GroupTab(EditorPanel.STABILIZE, t("ייצוב")))
    ToolGroup.PICTURE -> listOf(
        GroupTab(EditorPanel.BACKGROUND, t("רקע\u200E")),
        GroupTab(EditorPanel.FRAME, t("פורמט")),
        GroupTab(EditorPanel.WATERMARK, t("סימן מים")),
    )
    ToolGroup.SUBTITLES -> listOfNotNull(
        GroupTab(EditorPanel.SUBTITLES, t("יצירה")),
        GroupTab(EditorPanel.LIST, t("טקסט")).takeIf { hasCues },
        GroupTab(EditorPanel.STYLE, t("עיצוב")),
    )
    ToolGroup.SOUND -> listOf(
        GroupTab(EditorPanel.VOICE, t("ניקוי"), SoundTab.CLEAN),
        GroupTab(EditorPanel.VOICE, t("קול"), SoundTab.VOICE),
        GroupTab(EditorPanel.VOICE, t("אפקטים"), SoundTab.SFX),
    )
}

/** The panels a group can open (what a tap on it chooses from). */
internal fun panelsOf(g: ToolGroup, hasCues: Boolean): List<EditorPanel> =
    if (g == ToolGroup.FACES) listOf(EditorPanel.BLUR) else tabsOf(g, hasCues).map { it.panel }.distinct()

/** The group changes the video now: a dot on its button. */
internal fun groupOn(g: ToolGroup, ctrl: EditorController, export: ExportOptions, watermarkOn: Boolean): Boolean = when (g) {
    ToolGroup.FACES -> false
    ToolGroup.EDIT -> ctrl.cutCount > 0 || ctrl.stabilize
    ToolGroup.PICTURE -> ctrl.background.active || export.aspect != ExportAspect.ORIGINAL || watermarkOn
    ToolGroup.SUBTITLES -> ctrl.model.cues.isNotEmpty()
    ToolGroup.SOUND -> ctrl.audio.voice != VoiceFx.NONE || ctrl.audio.denoise > 0 || ctrl.audio.enhance || ctrl.audio.loud ||
        ctrl.model.bleeps.isNotEmpty() || ctrl.model.sfx.isNotEmpty()
}

/** The groups whose job runs now: their dot blinks (subtitles and speakers, as the web's), and stops when the job ends. */
internal fun busyGroups(ctrl: EditorController): Set<ToolGroup> = if (ctrl.subsBusy) setOf(ToolGroup.SUBTITLES) else emptySet()

/** How many there are, for the groups that say so after their name (cuts, sound effects). */
internal fun groupCounts(ctrl: EditorController): Map<ToolGroup, Int> =
    mapOf(ToolGroup.EDIT to ctrl.cutCount, ToolGroup.SOUND to ctrl.model.sfx.size)

/** The tablet's column of groups. */
internal val RailWidth: Dp = 88.dp

/**
 * The five groups: a row along the bottom on a phone, a column beside the video on a tablet.
 * [current]: the group whose panel is showing.
 */
@Composable
internal fun GroupBar(
    ctrl: EditorController,
    export: ExportOptions,
    watermarkOn: Boolean,
    busy: Boolean,
    vertical: Boolean,
    current: ToolGroup?,
    onGroup: (ToolGroup) -> Unit,
) {
    GroupBar(
        current = current,
        on = ToolGroup.entries.filter { groupOn(it, ctrl, export, watermarkOn) }.toSet(),
        counts = groupCounts(ctrl),
        enabled = !busy,
        vertical = vertical,
        busy = busyGroups(ctrl),
        onGroup = onGroup,
    )
}

@Composable
internal fun GroupBar(
    current: ToolGroup?,
    on: Set<ToolGroup>,
    counts: Map<ToolGroup, Int>,
    enabled: Boolean,
    vertical: Boolean,
    busy: Set<ToolGroup> = emptySet(),
    onGroup: (ToolGroup) -> Unit,
) {
    val button: @Composable (ToolGroup, Modifier) -> Unit = { g, m ->
        GroupButton(g, on = g in on, current = g == current, enabled = enabled, modifier = m, count = counts[g] ?: 0, busy = g in busy) { onGroup(g) }
    }
    if (vertical) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.width(RailWidth).fillMaxHeight()) {
            Column(
                Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).selectableGroup().padding(horizontal = Space.XS, vertical = Space.S),
                verticalArrangement = Arrangement.spacedBy(Space.XS, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                for (g in ToolGroup.entries) button(g, Modifier.fillMaxWidth())
            }
        }
    } else {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = Space.XS, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                for (g in ToolGroup.entries) button(g, Modifier.weight(1f))
            }
        }
    }
}

/**
 * A group: its icon in its color over its name. The open one has its color on the icon's pill, the
 * name and a 2 dp line under it; a dot when it's changing the video.
 */
@Composable
internal fun GroupButton(g: ToolGroup, on: Boolean, current: Boolean, enabled: Boolean, modifier: Modifier, count: Int = 0, busy: Boolean = false, onClick: () -> Unit) {
    val tint = g.tint
    val alpha = if (enabled) 1f else 0.38f
    val pill by animateColorAsState(if (current) tint.copy(alpha = 0.14f) else Color.Transparent, tween(Motion.STATE), label = "group")
    val line by animateColorAsState(if (current) tint else Color.Transparent, tween(Motion.STATE), label = "groupLine")
    val source = remember { MutableInteractionSource() }
    Column(
        modifier
            .testTag(Tags.group(g.name))
            .semantics {
                selected = current
                if (on) stateDescription = t("פעיל")
            }
            .clip(RoundedCornerShape(Radius.Card))
            .clickable(interactionSource = source, indication = LocalIndication.current, enabled = enabled, role = Role.Tab, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            Box(
                Modifier.size(width = 56.dp, height = 30.dp).clip(RoundedCornerShape(50)).background(pill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(g.icon, null, tint = tint.copy(alpha = alpha), modifier = Modifier.size(22.dp))
            }
            if (on || busy) {
                // While its job runs the dot blinks (still with the system's animations off).
                val blink = if (busy && !reducedMotion()) {
                    rememberInfiniteTransition(label = "busy").animateFloat(
                        0f, 1f, infiniteRepeatable(tween(1000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "busy",
                    )
                } else {
                    null
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-10).dp, y = 2.dp)
                        .size(6.dp)
                        .graphicsLayer {
                            val k = blink?.value ?: 0f
                            this.alpha = 1f - 0.65f * k
                            scaleX = 1f + 0.4f * k
                            scaleY = 1f + 0.4f * k
                        }
                        .clip(CircleShape)
                        .background(tint)
                        .testTag(if (busy) Tags.GROUP_BUSY else Tags.GROUP_DOT),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            if (count > 0) g.label + " · " + count else g.label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
            fontWeight = FontWeight.Bold,
            color = (if (current) tint else MaterialTheme.colorScheme.onSurface).copy(alpha = if (current) alpha else alpha * 0.82f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.drawBehind {
                val h = 2.dp.toPx()
                drawRect(line, Offset(0f, size.height - h), androidx.compose.ui.geometry.Size(size.width, h))
            }.padding(bottom = 2.dp),
        )
    }
}

/**
 * A group's tabs: one row of segments (2 to 4), never wrapping or scrolling; the open one is filled
 * and ringed in the group's color. The segments are equal, unless a name doesn't fit an equal one
 * and all fit side by side with no segment under 48 dp: then each is as wide as its name asks.
 */
@Composable
internal fun GroupTabs(tabs: List<GroupTab>, current: GroupTab?, color: Color, modifier: Modifier = Modifier, onSelect: (GroupTab) -> Unit) {
    val style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val needs = with(density) {
            tabs.map { measurer.measure(it.label, style.copy(fontWeight = FontWeight.Bold), softWrap = false).size.width.toDp().value + (Space.XS * 2).value + 1f }
        }
        // The row less its own padding and the gaps.
        val room = maxWidth.value - 4f - 2f * (tabs.size - 1)
        // By name only where it helps ("Background" beside two short names on a narrow phone) and cuts nothing: where the names don't all fit,
        // sharing by name would cut short ones that an equal segment shows whole.
        val byName = needs.any { it > room / tabs.size } && needs.sum() <= room && needs.all { it * room / needs.sum() >= MinTouch.value }
        Row(
            Modifier.fillMaxWidth().clip(PanelCorners).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(2.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tabs.forEachIndexed { i, tab ->
                val on = tab == current
                Box(
                    Modifier
                        .weight(if (byName) needs[i] else 1f)
                        .height(44.dp)
                        .testTag(tab.tag)
                        .clip(PanelInnerCorners)
                        .background(if (on) color.copy(alpha = 0.14f) else Color.Transparent)
                        .then(if (on) Modifier.border(BorderStroke(1.dp, color), PanelInnerCorners) else Modifier)
                        .selectable(selected = on, role = Role.Tab) { onSelect(tab) }
                        .padding(horizontal = Space.XS),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        tab.label,
                        style = style,
                        fontWeight = FontWeight.Bold,
                        color = if (on) color else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
