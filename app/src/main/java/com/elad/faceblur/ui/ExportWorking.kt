package com.elad.faceblur.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportStats
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * The export's progress screen, stateless: the picture being exported and the progress card under it (beside it on a tablet).
 */

/** The live picture is never shorter than this (or than its own height at full width, if that is less): the screen scrolls instead. */
internal val MIN_LIVE_HEIGHT = 200.dp

internal const val LIVE_FRAME_TAG = "progress.liveFrame"

/**
 * The frame and the progress card. On a phone they sit together in the middle; the frame gets what the card leaves, and when that
 * is less than [MIN_LIVE_HEIGHT] (the stats opened, a short screen, a large font) it keeps that and the screen scrolls.
 */
@Composable
internal fun WorkingLayout(wide: Boolean, frame: @Composable (Modifier) -> Unit, progress: @Composable () -> Unit) {
    if (wide) {
        // Side by side: the video as tall as the screen allows, the progress beside it.
        Row(
            Modifier.fillMaxSize().padding(horizontal = Space.XL, vertical = Space.L),
            horizontalArrangement = Arrangement.spacedBy(Space.XL),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { frame(Modifier.fillMaxWidth()) }
            // Scrolls when the stats panel makes it taller than the screen.
            Box(Modifier.width(400.dp).verticalScroll(rememberScrollState())) { progress() }
        }
    } else {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val screen = constraints.maxHeight
            Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.XL, vertical = Space.L)) {
                Layout(
                    content = {
                        Box { frame(Modifier.fillMaxWidth()) }
                        Box { progress() }
                    },
                ) { (picture, card), c ->
                    val room = screen - 2 * Space.L.roundToPx()
                    val gap = Space.L.roundToPx()
                    val below = card.measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth))
                    val left = max(room - below.height - gap, MIN_LIVE_HEIGHT.roundToPx())
                    val top = picture.measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth, maxHeight = left))
                    val content = top.height + gap + below.height
                    val height = max(room, content)
                    layout(c.maxWidth, height) {
                        val y = (height - content) / 2
                        top.placeRelative(0, y)
                        below.placeRelative(0, y + top.height + gap)
                    }
                }
            }
        }
    }
}

/** The export's card: what is being made, the time, the percentage (a tap opens the stats), the bar and Cancel. */
@Composable
internal fun ExportProgressCard(
    mp3: Boolean,
    progress: Float,
    elapsedMs: Long,
    leftMs: Long?,
    showStats: Boolean,
    stats: ExportStats?,
    onPercent: () -> Unit,
    onCancel: () -> Unit,
) {
    SectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(Space.M)) {
            val percent = (progress * 100).roundToInt()
            WorkHeader(
                icon = if (mp3) AppIcons.Music else AppIcons.Download,
                tint = MaterialTheme.colorScheme.primary,
                title = if (mp3) t("ממיר את הסאונד ל-MP3") else t("מייצא"),
                elapsedMs = elapsedMs,
                leftMs = leftMs,
                percent = percent,
                onPercent = onPercent,
            )
            ExportStatsPanel(visible = showStats, stats = stats, percent = percent, elapsedMs = elapsedMs, leftMs = leftMs)
            WorkBar(progress)
            KeepOpenRow(onCancel)
        }
    }
}

/** A frame fitted into the space, with a small label while it is the export's own. */
@Composable
internal fun LiveFrame(frame: Bitmap?, isLive: Boolean, label: String?, modifier: Modifier = Modifier) {
    if (frame == null) return
    val image = remember(frame) { frame.asImageBitmap() }
    val a = frame.width.toFloat() / frame.height.coerceAtLeast(1)
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val w: Dp = if (maxHeight != Dp.Infinity && maxWidth / maxHeight > a) maxHeight * a else maxWidth
        val h = w / a
        Box(
            Modifier
                .size(w, h)
                .testTag(LIVE_FRAME_TAG)
                .clip(MaterialTheme.shapes.large)
                .background(Color.Black),
        ) {
            Image(
                image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                alpha = if (isLive) 1f else 0.55f,
            )
            if (label != null && isLive) {
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(Space.M)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = Space.M, vertical = Space.XS),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(Brand.Coral))
                    Spacer(Modifier.width(Space.S))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
        }
    }
}
