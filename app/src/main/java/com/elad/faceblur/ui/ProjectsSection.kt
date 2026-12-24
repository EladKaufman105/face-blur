package com.elad.faceblur.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.i18n.tn
import com.elad.faceblur.project.ProjectEntry
import com.elad.faceblur.project.ProjectMeta
import com.elad.faceblur.project.ProjectStore
import com.elad.faceblur.project.groupByBatch
import com.elad.faceblur.project.thumbUse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

/** How many entries show at first (one more when the newest project leads as the large card). */
private const val FOLDED = 4

/** How many more entries each tap on "Show more" brings (a batch's folder is one entry). */
private const val MORE = 10

/** What the person opened in the list: the entries brought by "Show more", and the open folders. */
internal class HomeListState(extra: Int = 0, open: Set<String> = emptySet()) {
    var extra by mutableIntStateOf(extra)
    var openFolders by mutableStateOf(open)

    companion object {
        val Saver: Saver<HomeListState, Any> = listSaver(
            save = { listOf<Any>(it.extra, ArrayList(it.openFolders)) },
            restore = { saved ->
                @Suppress("UNCHECKED_CAST")
                HomeListState(saved[0] as Int, (saved[1] as List<String>).toSet())
            },
        )
    }
}

/** Kept through a recreation; [MainScreen] also holds it while the editor is open. */
@Composable
internal fun rememberHomeListState(): HomeListState = rememberSaveable(saver = HomeListState.Saver) { HomeListState() }

/** What the list of projects can ask for. */
internal class ProjectActions(
    val onOpen: (String) -> Unit = {},
    val onRename: (String, String) -> Unit = { _, _ -> },
    /** False: refused (a batch is running), the project stays. */
    val onDelete: (String) -> Boolean = { true },
    val onRenameFolder: (String, String) -> Unit = { _, _ -> },
    val onDeleteFolder: (String) -> Unit = {},
    val onList: (Boolean) -> Unit = {},
    /** The unfinished detection's "Open and continue": opens the project and starts the detection again. */
    val onContinue: (String) -> Unit = onOpen,
)

/** A project's picture for the list: only what [thumbUse] allows (null: the neutral placeholder). */
@Composable
internal fun rememberProjectPicture(p: ProjectMeta): ImageBitmap? {
    val context = LocalContext.current
    // A new rule or a new save starts from nothing: an older bitmap is never left on screen.
    return key(p.id, p.updated, thumbUse(p.blurs, p.thumbStamp, p.unfinished)) {
        val picture by produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.IO) { ProjectStore.listPicture(context, p)?.asImageBitmap() }
        }
        picture
    }
}

/**
 * The saved projects: the newest leads as a large "continue" card, the rest are square pictures in
 * a grid, or rows ([list]); a batch's projects are one folder. A project whose face detection never
 * finished is said at the top.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProjectsSection(
    projects: List<ProjectMeta>,
    actions: ProjectActions,
    list: Boolean,
    /** The batch being processed now: its folder can't be renamed or deleted until it's done. */
    lockedBatchId: String? = null,
    /** How far that batch is (0..1). */
    batchProgress: Float = 0f,
    picture: @Composable (ProjectMeta) -> ImageBitmap? = { rememberProjectPicture(it) },
    state: HomeListState = rememberHomeListState(),
) {
    var renaming by remember { mutableStateOf<ProjectMeta?>(null) }
    var deleting by remember { mutableStateOf<ProjectMeta?>(null) }
    var renamingFolder by remember { mutableStateOf<ProjectEntry.Folder<ProjectMeta>?>(null) }
    var deletingFolder by remember { mutableStateOf<ProjectEntry.Folder<ProjectMeta>?>(null) }
    // The card fading out before its delete.
    var leaving by remember { mutableStateOf<String?>(null) }
    val entries = remember(projects) { groupByBatch(projects, { it.batchId }, { it.updated }, { it.created }) }
    val lead = (entries.firstOrNull() as? ProjectEntry.Single)?.item
    val limit = if (lead != null) FOLDED + 1 else FOLDED
    val shown = entries.take(limit + state.extra)
    val hidden = entries.size - shown.size
    // What a screen reader is told after "Show more" / "Show less" (the new items come in above the button);
    // gone when a project is added or deleted, as its numbers no longer hold.
    var said by remember(projects.size) { mutableStateOf("") }
    val heading = remember { BringIntoViewRequester() }
    var toHeading by remember { mutableIntStateOf(0) }
    LaunchedEffect(toHeading) {
        if (toHeading > 0) {
            // After the shorter list is laid out.
            withFrameNanos {}
            heading.bringIntoView()
        }
    }
    // The large card's picture is taller where there is room (a tablet).
    var leadHeight by remember { mutableStateOf(140.dp) }

    val card: @Composable (ProjectMeta, CardShape, Modifier, Boolean, RowFit) -> Unit = { p, shape, modifier, inFolder, fit ->
        key(p.id) {
            val fade = remember { Animatable(1f) }
            LaunchedEffect(leaving == p.id) {
                if (leaving == p.id) {
                    fade.animateTo(0f, tween(Motion.PANEL))
                    // Refused: the card comes back.
                    if (!actions.onDelete(p.id)) fade.snapTo(1f)
                    leaving = null
                }
            }
            ProjectCard(
                p, shape, picture(p), modifier.alpha(fade.value), leadHeight,
                onOpen = { actions.onOpen(p.id) }, onRename = { renaming = p }, onDelete = { deleting = p },
                // A project of the batch being processed can't be renamed or deleted yet.
                locked = p.batchId != null && p.batchId == lockedBatchId,
                inFolder = inFolder,
                fit = fit,
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
        projects.firstOrNull { it.unfinished }?.let { p -> UnfinishedAlert(p.name) { actions.onContinue(p.id) } }
        ProjectsHeading(list, actions.onList, Modifier.bringIntoViewRequester(heading))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            leadHeight = if (maxWidth >= 600.dp) 200.dp else 140.dp
            val columns = if (list) 1 else (maxWidth / 200.dp).toInt().coerceIn(2, 5)
            // What every list row is told, so that all of them are one height.
            val rows = shown.flatMapIndexed { i, e ->
                when (e) {
                    is ProjectEntry.Single -> if (i == 0 && lead != null) emptyList() else listOf(e.item)
                    is ProjectEntry.Folder -> if (e.batchId in state.openFolders) e.items else emptyList()
                }
            }
            val measurer = rememberTextMeasurer()
            val dateStyle = AppType.Body.copy(fontSize = 13.sp, lineHeight = 18.sp).tnum()
            // Beside the picture and the two actions, in the narrowest row (a folder's): where a date
            // doesn't fit there, every row puts its date under the name and the actions, across.
            val dateRoom = with(LocalDensity.current) { (maxWidth - Space.XS * 2 - Space.S * 2 - 64.dp - Space.M - MinTouch * 2).roundToPx() }
            val stack = list && rows.any { measurer.measure(whenText(it.updated, time = false), dateStyle, softWrap = false).size.width > dateRoom }
            val warned = list && rows.any { it.unfinished }
            fun fit(inFolder: Boolean) = RowFit(stack, if (!warned) null else if (inFolder) 0.dp else Space.XS * 2)
            val grid: @Composable (List<ProjectMeta>, Boolean) -> Unit = { items, inFolder ->
                // In a folder's card the rows have no card of their own: a thin line parts them.
                val lines = inFolder && list
                Column(verticalArrangement = Arrangement.spacedBy(if (lines) 0.dp else if (list) Space.S else Space.L)) {
                    for ((i, row) in items.chunked(columns).withIndex()) {
                        if (lines && i > 0) HorizontalDivider(Modifier.padding(horizontal = Space.S), color = MaterialTheme.colorScheme.outlineVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.M)) {
                            for (p in row) card(p, if (list) CardShape.ROW else CardShape.SQUARE, Modifier.weight(1f), inFolder, fit(inFolder))
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(if (list) Space.S else Space.L)) {
                val together = ArrayList<ProjectMeta>()
                // Projects between two folders (or the lead) are laid out together.
                val blocks = ArrayList<Any>()
                for ((i, e) in shown.withIndex()) {
                    if (e is ProjectEntry.Single && !(i == 0 && lead != null)) {
                        together.add(e.item)
                    } else {
                        if (together.isNotEmpty()) { blocks.add(together.toList()); together.clear() }
                        blocks.add(e)
                    }
                }
                if (together.isNotEmpty()) blocks.add(together.toList())
                for (block in blocks) {
                    when (block) {
                        is ProjectEntry.Single<*> -> card(lead!!, CardShape.LEAD, Modifier.fillMaxWidth(), false, RowFit())
                        is ProjectEntry.Folder<*> -> {
                            @Suppress("UNCHECKED_CAST")
                            val f = block as ProjectEntry.Folder<ProjectMeta>
                            key(f.batchId) {
                                val open = f.batchId in state.openFolders
                                FolderCard(
                                    f, open, picture,
                                    onToggle = { state.openFolders = if (open) state.openFolders - f.batchId else state.openFolders + f.batchId },
                                    onRename = { renamingFolder = f }, onDelete = { deletingFolder = f },
                                    progress = if (f.batchId == lockedBatchId) batchProgress else null,
                                ) {
                                    // A list row brings its own padding: both line up with the header's pictures.
                                    Box(Modifier.padding(horizontal = if (list) Space.XS else Space.M, vertical = if (list) Space.XS else Space.M)) {
                                        grid(f.items.sortedBy { it.created }, true)
                                    }
                                }
                            }
                        }
                        else -> {
                            @Suppress("UNCHECKED_CAST")
                            grid(block as List<ProjectMeta>, false)
                        }
                    }
                }
            }
        }
        if (entries.size > limit) {
            Column {
                // Nothing to see: the live region a screen reader reads out.
                if (said.isNotEmpty()) {
                    val text = said
                    Box(Modifier.size(1.dp).testTag(Tags.HOME_MORE_SAID).semantics { contentDescription = text; liveRegion = LiveRegionMode.Polite })
                }
                OutlinedButton(
                    onClick = {
                        if (hidden > 0) {
                            state.extra += MORE
                        } else {
                            state.extra = 0
                            toHeading++
                        }
                        said = t("מוצגים %d מתוך %d").format(minOf(entries.size, limit + state.extra), entries.size)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch).testTag(Tags.HOME_MORE),
                ) {
                    Text(
                        if (hidden > 0) t("הצג עוד (%d)").format(hidden) else t("הצג פחות"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }

    renaming?.let { p ->
        ProjectSheet({ renaming = null }) {
            RenameSheetBody(t("שם הפרויקט"), p.name, onSave = { actions.onRename(p.id, it); renaming = null }, onCancel = { renaming = null })
        }
    }
    deleting?.let { p ->
        ProjectSheet({ deleting = null }) {
            DeleteSheetBody(
                t("למחוק את הפרויקט?"), p.name, t("יפונו %s. הסרטון המקורי לא יימחק.").format(projectSize(p.bytes)), t("אפשר לבטל כמה שניות אחרי המחיקה."),
                onConfirm = { leaving = p.id; deleting = null }, onCancel = { deleting = null },
            )
        }
    }
    renamingFolder?.let { f ->
        ProjectSheet({ renamingFolder = null }) {
            RenameSheetBody(t("שם התיקייה"), folderName(f), onSave = { actions.onRenameFolder(f.batchId, it); renamingFolder = null }, onCancel = { renamingFolder = null })
        }
    }
    deletingFolder?.let { f ->
        ProjectSheet({ deletingFolder = null }) {
            DeleteSheetBody(
                t("למחוק את התיקייה?"), folderName(f),
                tn(
                    f.items.size,
                    "פרויקט אחד יימחק (יפונו %s). הסרטונים ששמורים בגלריה, והסרטונים המקוריים, לא יימחקו.",
                    "%d פרויקטים יימחקו (יפונו %s). הסרטונים ששמורים בגלריה, והסרטונים המקוריים, לא יימחקו.",
                    projectSize(f.items.sumOf { it.bytes }),
                ),
                null,
                onConfirm = { actions.onDeleteFolder(f.batchId); deletingFolder = null }, onCancel = { deletingFolder = null },
            )
        }
    }
}

/** "Face detection didn't finish": at the top, in the warning color, with the way back in. */
@Composable
internal fun UnfinishedAlert(name: String, onOpen: () -> Unit) {
    val warn = MaterialTheme.colorScheme.warn
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, warn, MaterialTheme.shapes.medium)
            .padding(Space.L)
            .semantics { liveRegion = LiveRegionMode.Assertive }
            .testTag(Tags.HOME_ALERT),
        verticalArrangement = Arrangement.spacedBy(Space.M),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.M)) {
            Icon(AppIcons.ShieldAlert, null, Modifier.size(24.dp), tint = warn)
            Column(Modifier.weight(1f)) {
                Text(t("זיהוי הפנים לא הסתיים"), style = AppType.Heading, fontWeight = FontWeight.Bold)
                Text(name + " · " + t("הפנים עוד לא טושטשו"), style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedButton(onClick = onOpen, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
            Text(t("פתח והמשך"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** "My projects" and the grid / list toggle. */
@Composable
private fun ProjectsHeading(list: Boolean, onList: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            t("הפרויקטים שלי"),
            style = AppType.Heading,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        val description = t("תצוגת הפרויקטים")
        Row(
            Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(2.dp)
                .semantics { contentDescription = description },
        ) {
            ViewButton(AppIcons.GridView, t("תצוגת רשת"), !list, Tags.HOME_GRID) { onList(false) }
            ViewButton(AppIcons.ListView, t("תצוגת רשימה"), list, Tags.HOME_LIST) { onList(true) }
        }
    }
}

@Composable
private fun ViewButton(icon: ImageVector, label: String, on: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(MinTouch)
            .clip(CircleShape)
            .background(if (on) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .selectable(on, role = Role.Tab, onClick = onClick)
            .testTag(tag),
        Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(20.dp), tint = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private enum class CardShape { LEAD, SQUARE, ROW }

/** What a list row does so that all rows are one height: its date under the actions ([stackDate]), and a place for the warning ([reserve], as [EditsLine] takes it). */
private class RowFit(val stackDate: Boolean = false, val reserve: Dp? = null)

/** The picture, or the neutral placeholder. */
@Composable
private fun Picture(image: ImageBitmap?, p: ProjectMeta, modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(Radius.Control)).background(MaterialTheme.colorScheme.surfaceContainerLowest),
        Alignment.Center,
    ) {
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(if (p.subtitlesOnly) AppIcons.Subtitles else AppIcons.Face, null, tint = MaterialTheme.colorScheme.outline)
        }
    }
}

/** Rename toward the name, delete at the card's outer edge. */
@Composable
private fun CardActions(name: String, onRename: (() -> Unit), onDelete: () -> Unit) {
    val rename = t("שנה שם") + ": " + name
    val delete = t("מחק") + ": " + name
    Row {
        IconButton(onClick = onRename, modifier = Modifier.size(MinTouch)) {
            Icon(Icons.Filled.Edit, rename, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(MinTouch)) {
            Icon(Icons.Filled.Delete, delete, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * When and how long, on one line. Nothing is cut: where it doesn't fit (a large system font) the
 * length is left out whole, and a date too long even alone loses its time of day, then is written
 * as numbers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhenAndLength(p: ProjectMeta, modifier: Modifier = Modifier, time: Boolean = false) {
    val style = AppType.Body.copy(fontSize = 13.sp, lineHeight = 18.sp).tnum()
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth
        fun fits(text: String) = measurer.measure(text, style, softWrap = false).size.width <= room
        val date = whenText(p.updated, time = time).takeIf(::fits) ?: whenText(p.updated, time = false).takeIf(::fits) ?: numericDay(p.updated)
        FlowRow(maxLines = 1) {
            Text(date, style = style, color = color, maxLines = 1)
            Text(" · " + ltr(durationText(p.durationMs)), style = style, color = color, maxLines = 1)
        }
    }
}

@Composable
private fun ProjectCard(
    p: ProjectMeta,
    shape: CardShape,
    image: ImageBitmap?,
    modifier: Modifier,
    leadHeight: Dp,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    locked: Boolean,
    /** Inside a folder's card: no card of its own around a row. */
    inFolder: Boolean = false,
    fit: RowFit = RowFit(),
) {
    val pills = projectPills(p)
    val main = pills.first()
    val description = (listOf(p.name, whenText(p.updated), durationText(p.durationMs)) + pills.map { it.text }).joinToString(", ")
    val boxed = shape == CardShape.LEAD || (shape == CardShape.ROW && !inFolder)
    val corner = MaterialTheme.shapes.medium
    val base = modifier
        .clip(corner)
        .then(if (boxed) Modifier.background(MaterialTheme.colorScheme.surfaceContainer) else Modifier)
        .then(if (shape == CardShape.LEAD) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, corner) else Modifier)
        .clickable(onClick = onOpen)
        .semantics { contentDescription = description }
        .testTag(Tags.PROJECT_CARD)
    // Every card of a shape is as tall as the next, whatever was edited: the name is one line, so
    // is the date, so are the edits (their line is there also when there are none), and the
    // actions' place is kept while they're locked.
    val actions: @Composable () -> Unit = {
        if (!locked) CardActions(p.name, onRename, onDelete) else Spacer(Modifier.height(MinTouch))
    }
    when (shape) {
        CardShape.LEAD -> Column(base.padding(Space.M), verticalArrangement = Arrangement.spacedBy(Space.S)) {
            Box {
                Picture(image, p, Modifier.fillMaxWidth().height(leadHeight))
                Pill(main, Modifier.align(Alignment.BottomStart).padding(Space.S))
            }
            Column {
                Text(t("המשך מאיפה שעצרת"), style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(p.name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WhenAndLength(p, Modifier.weight(1f), time = true)
                    actions()
                }
            }
            // The one card with room for the words and the numbers.
            if (pills.size > 1) EditsLine(pills.drop(1), worded = true)
        }
        CardShape.SQUARE -> Column(base, verticalArrangement = Arrangement.spacedBy(Space.S)) {
            BoxWithConstraints {
                Picture(image, p, Modifier.fillMaxWidth().aspectRatio(1f))
                // Only the warning lies on the picture, in words: the edits are the line's icons, said once.
                if (main.kind == PillKind.UNFINISHED) PictureWarning(main, maxWidth, Modifier.align(Alignment.BottomStart))
            }
            Column {
                Text(p.name, style = AppType.Heading, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                WhenAndLength(p)
            }
            EditsLine(if (main.kind == PillKind.UNFINISHED) pills.drop(1) else pills)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions() }
        }
        CardShape.ROW -> Row(base.padding(Space.S), verticalAlignment = Alignment.CenterVertically) {
            Picture(image, p, Modifier.size(64.dp))
            Spacer(Modifier.width(Space.M))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.XS)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = AppType.Heading, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!fit.stackDate) WhenAndLength(p)
                    }
                    actions()
                }
                if (fit.stackDate) WhenAndLength(p)
                // The edits' line runs under the actions too: the whole width beside the picture.
                EditsLine(pills, row = true, reserve = fit.reserve)
            }
        }
    }
}

/**
 * The folder's name: the one it was given, or the batch's day and time ("Batch Dec 21 · 14:28"),
 * short enough for one line, the year only when it isn't this one.
 */
internal fun folderName(f: ProjectEntry.Folder<ProjectMeta>, now: Long = System.currentTimeMillis()): String {
    f.items.firstNotNullOfOrNull { it.batchName }?.let { return it }
    val at = f.items.firstOrNull { it.batchAt > 0 }?.batchAt ?: f.items.minOf { it.created }
    val c = Calendar.getInstance().apply { timeInMillis = at }
    val year = !thisYear(at, now)
    val day = if (I18n.lang == Lang.EN) {
        java.text.SimpleDateFormat(if (year) "MMM d, yyyy" else "MMM d", Locale.US).format(java.util.Date(at))
    } else {
        "${c.get(Calendar.DAY_OF_MONTH)}.${c.get(Calendar.MONTH) + 1}" + if (year) String.format(Locale.US, ".%02d", c.get(Calendar.YEAR) % 100) else ""
    }
    return t("עיבוד %s").format(day + String.format(Locale.US, " · %02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)))
}

/** How many videos and when, beside the folder's actions; with very large text, where that would take three lines, above them. */
@Composable
private fun FolderLine(meta: String, actions: (@Composable () -> Unit)?) {
    val style = AppType.Body.copy(fontSize = 13.sp, lineHeight = 18.sp).tnum()
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val room = constraints.maxWidth - if (actions == null) 0 else with(LocalDensity.current) { (MinTouch * 2).roundToPx() }
        if (measurer.measure(meta, style, constraints = Constraints(maxWidth = room.coerceAtLeast(0))).lineCount <= 2) {
            Row(Modifier.heightIn(min = MinTouch), verticalAlignment = Alignment.CenterVertically) {
                Text(meta, Modifier.weight(1f), style = style, color = color)
                actions?.invoke()
            }
        } else {
            Column {
                Text(meta, style = style, color = color)
                actions?.invoke()
            }
        }
    }
}

/**
 * A batch's folder, across the list: one card with the header (four of its pictures, its name, how
 * many videos, its actions and a chevron) and, when open, its videos inside it under a thin line.
 */
@Composable
private fun FolderCard(
    f: ProjectEntry.Folder<ProjectMeta>,
    open: Boolean,
    picture: @Composable (ProjectMeta) -> ImageBitmap?,
    onToggle: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    /** Set while the batch is running: its progress shows, and it can't be renamed or deleted. */
    progress: Float?,
    content: @Composable () -> Unit,
) {
    val name = folderName(f)
    val count = tn(f.items.size, "סרטון אחד", "%d סרטונים")
    // The day alone (the name has the time); an earlier year's as numbers, to stay short.
    val last = f.items.maxOf { it.updated }
    val date = if (thisYear(last)) whenText(last, time = false) else numericDay(last)
    // A given name is one line; the date and time are never cut (they tell two batches apart).
    val given = f.items.any { it.batchName != null }
    val description = "$name, $count, $date"
    val stateText = if (open) t("התיקייה פתוחה") else t("התיקייה סגורה")
    val still = reducedMotion()
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(if (still) 0 else Motion.STATE), label = "folder")
    val shape = MaterialTheme.shapes.medium
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .testTag(Tags.HOME_FOLDER_BOX),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics {
                    contentDescription = description
                    stateDescription = stateText
                    if (open) collapse { onToggle(); true } else expand { onToggle(); true }
                }
                .testTag(Tags.PROJECT_FOLDER)
                .padding(start = Space.M, top = Space.M, bottom = Space.M, end = Space.S),
            verticalArrangement = Arrangement.spacedBy(Space.S),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(48.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (row in 0 until 2) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            for (col in 0 until 2) {
                                val p = f.items.getOrNull(row * 2 + col)
                                Box(Modifier.size(23.dp).clip(RoundedCornerShape(Space.XS)).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
                                    if (p != null) key(p.id) { picture(p)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(Space.M))
                // Two lines: the name across, then how many and when, beside the actions.
                Column(Modifier.weight(1f)) {
                    Text(name, style = AppType.Heading, fontWeight = FontWeight.Bold, maxLines = if (given) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                    FolderLine("$count · $date", if (progress == null) ({ CardActions(name, onRename, onDelete) }) else null)
                }
                Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(24.dp).rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (progress != null) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text(t("אי אפשר לשנות שם או למחוק בזמן שהעיבוד רץ"), style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The card grows downward from its header.
        AnimatedVisibility(
            open,
            enter = if (still) EnterTransition.None else expandVertically(tween(Motion.PANEL), expandFrom = Alignment.Top) + fadeIn(tween(Motion.PANEL)),
            exit = if (still) ExitTransition.None else shrinkVertically(tween(Motion.STATE), shrinkTowards = Alignment.Top) + fadeOut(tween(Motion.CONTENT)),
        ) {
            Column(Modifier.fillMaxWidth().testTag(Tags.HOME_FOLDER_ITEMS)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                content()
            }
        }
    }
}

/** The web's bottom sheet around a rename or a delete question. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.XL)
                .padding(bottom = Space.L)
                .navigationBarsPadding(),
        ) { content() }
    }
}

@Composable
internal fun RenameSheetBody(title: String, initial: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember(initial) { mutableStateOf(initial) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
        Text(title, style = AppType.Title, modifier = Modifier.semantics { heading() })
        OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag(Tags.RENAME_FIELD))
        Button(onClick = { onSave(name) }, enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(t("שמור"), style = MaterialTheme.typography.titleSmall)
        }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
            Text(t("ביטול"), color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun DeleteSheetBody(title: String, name: String, body: String, hint: String?, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(title, style = AppType.Title, modifier = Modifier.semantics { heading() })
        Text(name, style = AppType.Heading, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(body, style = AppType.Body)
        if (hint != null) Text(hint, style = AppType.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = onConfirm,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            modifier = Modifier.fillMaxWidth().padding(top = Space.S).heightIn(min = 52.dp).testTag(Tags.DELETE_CONFIRM),
        ) { Text(t("מחק"), style = MaterialTheme.typography.titleSmall) }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouch)) {
            Text(t("ביטול"), color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        }
    }
}
