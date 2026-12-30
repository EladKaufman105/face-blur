package com.elad.faceblur.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.elad.faceblur.MainViewModel
import com.elad.faceblur.batch.BatchState
import com.elad.faceblur.i18n.t
import com.elad.faceblur.project.ProjectMeta
import com.elad.faceblur.project.UNDO_MS

/** The home screen on the view model: see [HomeLayout]. */
@Composable
internal fun HomeRoute(vm: MainViewModel, onPick: () -> Unit, onBatch: () -> Unit, onSettings: () -> Unit, listState: HomeListState = rememberHomeListState()) {
    val batch = BatchState.current
    HomeLayout(
        projects = vm.projects,
        wide = isWide(),
        beta = isBetaBuild,
        list = vm.prefs.homeList,
        actions = ProjectActions(
            onOpen = vm::openProject,
            onRename = vm::renameProject,
            onDelete = vm::requestDelete,
            onRenameFolder = vm::renameBatchFolder,
            onDeleteFolder = vm::deleteBatchFolder,
            onList = vm.prefs::updateHomeList,
            onContinue = { vm.openProject(it, resume = true) },
        ),
        onPick = onPick,
        onBatch = onBatch,
        onSettings = onSettings,
        batchRunning = vm.batchRunning,
        lockedBatchId = vm.runningBatchId,
        batchProgress = batch?.progress ?: 0f,
        undoable = vm.undoable,
        undoMs = vm.undoMs,
        onUndo = vm::undoDelete,
        banner = if (batch != null) ({ BatchBanner(batch, vm::showBatch) }) else null,
        listState = listState,
    )
}

/**
 * The home screen. A phone: the projects scroll above a dock with the one main action, "Choose a
 * video", and "Several videos" under it. A tablet: the same two actions in a column at the start,
 * beside the projects.
 */
@Composable
internal fun HomeLayout(
    projects: List<ProjectMeta>,
    wide: Boolean,
    beta: Boolean,
    list: Boolean,
    actions: ProjectActions,
    onPick: () -> Unit,
    onBatch: () -> Unit,
    onSettings: () -> Unit,
    batchRunning: Boolean = false,
    lockedBatchId: String? = null,
    batchProgress: Float = 0f,
    /** The project whose delete can still be undone. */
    undoable: String? = null,
    undoMs: Long = UNDO_MS,
    onUndo: () -> Unit = {},
    banner: (@Composable () -> Unit)? = null,
    picture: @Composable (ProjectMeta) -> ImageBitmap? = { rememberProjectPicture(it) },
    listState: HomeListState = rememberHomeListState(),
) {
    val section: @Composable () -> Unit = {
        ProjectsSection(projects, actions, list, lockedBatchId, batchProgress, picture, listState)
        PrivacyNote()
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (wide) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Column(Modifier.padding(horizontal = Space.XL)) { Header(onSettings, beta) }
                if (projects.isEmpty() && banner == null) {
                    // Nothing yet: the start column alone, in the middle.
                    Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.XL), Alignment.TopCenter) {
                        StartColumn(batchRunning, onPick, onBatch, Modifier.widthIn(max = 440.dp))
                    }
                    UndoSlot(undoable, undoMs, onUndo)
                } else {
                    Row(Modifier.weight(1f).padding(horizontal = Space.XL), horizontalArrangement = Arrangement.spacedBy(Space.XXL)) {
                        Column(Modifier.width(360.dp).verticalScroll(rememberScrollState()).padding(vertical = Space.L)) {
                            StartColumn(batchRunning, onPick, onBatch, Modifier.fillMaxWidth())
                        }
                        Column(Modifier.weight(1f)) {
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = Space.L),
                                verticalArrangement = Arrangement.spacedBy(Space.L),
                            ) {
                                banner?.invoke()
                                if (projects.isNotEmpty()) section()
                            }
                            UndoSlot(undoable, undoMs, onUndo)
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val height = maxHeight
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.L),
                        verticalArrangement = Arrangement.spacedBy(Space.L),
                    ) {
                        Header(onSettings, beta)
                        banner?.invoke()
                        if (projects.isEmpty()) {
                            // One title and one line, in the middle of what's left.
                            Box(Modifier.fillMaxWidth().heightIn(min = (height - 160.dp).coerceAtLeast(0.dp)), Alignment.Center) { EmptyTitle() }
                        } else {
                            section()
                        }
                        Spacer(Modifier.height(Space.XS))
                    }
                }
                UndoSlot(undoable, undoMs, onUndo)
                Dock(batchRunning, onPick, onBatch)
            }
        }
    }
}

/** The logo, the name (the beta says so) and the app's settings. */
@Composable
internal fun Header(onSettings: () -> Unit, beta: Boolean = isBetaBuild) {
    Row(Modifier.fillMaxWidth().padding(top = Space.M, bottom = Space.XS), verticalAlignment = Alignment.CenterVertically) {
        if (beta) {
            // Fixed to the logo's size: a large system font grows the tag, not the row.
            Box(Modifier.size(44.dp)) {
                LogoMark(44.dp)
                BetaBadge(Modifier.align(Alignment.BottomEnd).wrapContentSize(Alignment.BottomEnd, unbounded = true).offset(x = 6.dp, y = 4.dp))
            }
        } else {
            LogoMark(44.dp)
        }
        Spacer(Modifier.width(Space.M))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text("ONIT", style = AppType.Display, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.semantics { heading() })
            if (beta) {
                Spacer(Modifier.width(Space.S))
                Text(
                    "Beta",
                    style = AppType.Body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).padding(horizontal = Space.S),
                )
            }
        }
        IconButton(
            onClick = onSettings,
            modifier = Modifier.size(MinTouch).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).testTag(Tags.SETTINGS),
        ) { Icon(Icons.Filled.Settings, t("הגדרות")) }
    }
}

/** The promise, in words: everything stays on the device. */
internal val privacyLine: String get() = t("הסרטונים שלך מעובדים על המכשיר ולא עולים לרשת.")

@Composable
private fun EmptyTitle() {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.L), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(t("עורך וידאו פרטי"), style = AppType.Title, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Text(privacyLine, style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun PrivacyNote() {
    Row(Modifier.fillMaxWidth().padding(vertical = Space.S), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(AppIcons.Lock, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Space.XS))
        Text(privacyLine, style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun PickButton(onPick: () -> Unit) {
    Button(onClick = onPick, shape = CircleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(Tags.PICK_VIDEO)) {
        Icon(Icons.Filled.Add, null, Modifier.size(22.dp))
        Spacer(Modifier.width(Space.S))
        Text(t("בחר סרטון"), style = AppType.Heading, fontWeight = FontWeight.Bold)
    }
}

/** Several videos with one template; not offered while a batch runs. */
@Composable
private fun SeveralButton(label: String, onBatch: () -> Unit) {
    TextButton(onClick = onBatch, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.BATCH)) {
        Icon(AppIcons.Videos, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Space.S))
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Dock(batchRunning: Boolean, onPick: () -> Unit, onBatch: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).testTag(Tags.HOME_DOCK)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .padding(start = Space.L, end = Space.L, top = Space.M, bottom = Space.S),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.XS),
        ) {
            Box(Modifier.widthIn(max = 480.dp)) { PickButton(onPick) }
            if (!batchRunning) SeveralButton(t("כמה סרטונים"), onBatch)
        }
    }
}

/** A tablet's start column: the name of the thing, the promise and the two ways to start. */
@Composable
private fun StartColumn(batchRunning: Boolean, onPick: () -> Unit, onBatch: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraLarge)
            .padding(Space.XL),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        Text(t("עורך וידאו פרטי"), style = AppType.Title, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Text(privacyLine, style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        PickButton(onPick)
        if (!batchRunning) SeveralButton(t("בחירת סרטונים ותבנית"), onBatch)
    }
}

@Composable
private fun UndoSlot(undoable: String?, ms: Long, onUndo: () -> Unit) {
    if (undoable != null) key(undoable) { UndoToast(ms, onUndo) }
}

/** "Project deleted" with Undo, above the dock, with the time left as a bar. */
@Composable
private fun UndoToast(ms: Long, onUndo: () -> Unit) {
    val left = remember { Animatable(1f) }
    LaunchedEffect(Unit) { left.animateTo(0f, tween(ms.toInt(), easing = LinearEasing)) }
    // The bar empties toward the start of the line.
    val start = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else 0f
    Surface(
        Modifier.padding(horizontal = Space.S, vertical = Space.S).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag(Tags.HOME_UNDO),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column {
            Row(Modifier.padding(start = Space.L, end = Space.S), verticalAlignment = Alignment.CenterVertically) {
                Text(t("הפרויקט נמחק"), style = AppType.Body, modifier = Modifier.weight(1f))
                TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = MinTouch).testTag(Tags.HOME_UNDO_BUTTON)) {
                    Text(t("בטל פעולה"), style = MaterialTheme.typography.titleSmall)
                }
            }
            val bar = MaterialTheme.colorScheme.outline
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .graphicsLayer { scaleX = left.value; transformOrigin = TransformOrigin(start, 0.5f) }
                    .background(bar),
            )
        }
    }
}

/** A tile across the screen: an icon tile, then a title and a line, with [trailing] (an arrow by default) at the end. */
@Composable
internal fun WideTile(
    icon: ImageVector,
    title: String,
    note: String,
    feature: Feature,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    },
) {
    val source = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.large
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().pressScale(source).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        interactionSource = source,
    ) {
        Row(Modifier.padding(Space.L), verticalAlignment = Alignment.CenterVertically) {
            FeatureTile(icon, feature.tint, 48.dp)
            Spacer(Modifier.width(Space.M))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(Space.S))
            trailing()
        }
    }
}

/** A section's title (with its color's bar) and a line under it, lined up with the title's text. */
@Composable
internal fun SectionHeader(title: String, note: String?, color: Color, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SectionTitle(title, color)
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = SectionTitleInset),
                )
            }
        }
        trailing()
    }
}
