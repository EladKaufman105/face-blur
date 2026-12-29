package com.elad.faceblur.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.elad.faceblur.edit.TaskKind
import kotlin.math.min

// The icon of a background task: a small looping drawing that says what the task is doing, in the color of its feature. The shapes
// (on a 24 x 24 box) and the keyframes are the web app's (web/src/ui/TaskIcon.tsx and the "ti-" keyframes in styles.css). With the
// system's animations off it stands still, whole. The clock is read only while drawing, so a frame never recomposes the strip.

/** CSS's "ease-in-out", applied between each two keyframes. */
private val EASE = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/** Where an animation of [duration] ms that started [delay] ms late stands at [time], 0..1 (its steady state). */
internal fun phase(time: Long, duration: Int, delay: Int = 0): Float = Math.floorMod(time - delay, duration.toLong()).toFloat() / duration

/** The value at [p] of the keyframes [stops] (position 0..1 to value). */
internal fun keyframe(p: Float, vararg stops: Pair<Float, Float>): Float {
    for (i in 1 until stops.size) {
        val (a, from) = stops[i - 1]
        val (b, to) = stops[i]
        if (p <= b) return if (b <= a) to else from + (to - from) * EASE.transform(((p - a) / (b - a)).coerceIn(0f, 1f))
    }
    return stops.last().second
}

/** "there and back": [from] at both ends, [to] in the middle. */
private fun swing(p: Float, from: Float, to: Float) = keyframe(p, 0f to from, 0.5f to to, 1f to from)

private fun svg(d: String): Path = PathParser().parsePathString(d).toPath()

/** The drawings' paths, parsed once per icon. */
private class Paths(kind: TaskKind) {
    val all: List<Path> = when (kind) {
        TaskKind.ENGINE -> listOf("M9.5 3v3M14.5 3v3", "M21 9.5h-3M21 14.5h-3", "M9.5 21v-3M14.5 21v-3", "M3 9.5h3M3 14.5h3")
        TaskKind.FACES -> listOf(FACE, "M3.5 12h17")
        TaskKind.FOLLOW -> listOf(FACE, "M3.5 8V5.5a2 2 0 0 1 2-2H8M16 3.5h2.5a2 2 0 0 1 2 2V8M20.5 16v2.5a2 2 0 0 1-2 2H16M8 20.5H5.5a2 2 0 0 1-2-2V16")
        TaskKind.SPEECH -> emptyList()
        TaskKind.TRANSLATE -> listOf(
            "M4 4.5h10a1.5 1.5 0 0 1 1.5 1.5v5a1.5 1.5 0 0 1-1.5 1.5H8l-3 2.5V12.5A1.5 1.5 0 0 1 4 11V6A1.5 1.5 0 0 1 4 4.5z",
            "M20 11.5H11A1.5 1.5 0 0 0 9.5 13v5A1.5 1.5 0 0 0 11 19.5h5.5l3 2.5V19.5a1.5 1.5 0 0 0 .5-.1V13A1.5 1.5 0 0 0 20 11.5z",
        )
        TaskKind.SPEAKERS -> listOf("M2.5 19c0-3 2.4-5 5.5-5s5.5 2 5.5 5", "M14.5 15c.8-.3 1.6-.5 2.5-.5 2.5 0 4.5 1.7 4.5 4.5")
        TaskKind.BACKGROUND -> listOf("M6.5 19c0-3.2 2.4-5 5.5-5s5.5 1.8 5.5 5z")
        TaskKind.MOTION -> listOf("M8 11V9.5A1.5 1.5 0 0 1 9.5 8H11M13 8h1.5A1.5 1.5 0 0 1 16 9.5V11M16 13v1.5a1.5 1.5 0 0 1-1.5 1.5H13M11 16H9.5A1.5 1.5 0 0 1 8 14.5V13")
        TaskKind.SOUND -> listOf("M4 6v12", "M7.5 6v12", "M11 6v12", "M14.5 6v12", "M18 6v12")
        TaskKind.DOWNLOAD -> listOf("M12 4v10M7.5 10.5 12 15l4.5-4.5M5 19.5h14", "M12 4v10M7.5 10.5 12 15l4.5-4.5", "M5 19.5h14")
        TaskKind.TEMPLATE -> listOf("M4 20 15 9", "M17.5 3v4M15.5 5h4", "M20 11v2.5M18.8 12.2h2.4", "M9 4.5v2.5M7.8 5.7h2.4")
    }.map(::svg)

    private companion object {
        /** The face outline with its eyes and mouth (the ellipse is drawn apart). */
        const val FACE = "M9.5 10.5h.01M14.5 10.5h.01M9.8 15c.6.6 1.4.9 2.2.9s1.6-.3 2.2-.9"
    }
}

/** One animated icon. [still]: the system's animations are off. */
@Composable
internal fun TaskIcon(kind: TaskKind, color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp, still: Boolean = reducedMotion()) {
    val time = remember { mutableLongStateOf(0L) }
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        var start = -1L
        while (true) withInfiniteAnimationFrameMillis { if (start < 0) start = it; time.longValue = it - start }
    }
    val paths = remember(kind) { Paths(kind) }
    Canvas(modifier.size(size)) {
        // (Read here, in the draw phase.)
        val now = if (still) null else time.longValue
        scale(this.size.width / 24f, pivot = Offset.Zero) { taskDrawing(kind, color, paths.all, now) }
    }
}

private val LINE = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.line(path: Path, color: Color, alpha: Float = 1f) = drawPath(path, color, alpha, LINE)

private fun DrawScope.frame(x: Float, y: Float, w: Float, h: Float, r: Float, color: Color, alpha: Float = 1f) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r), alpha = alpha, style = LINE)

private fun DrawScope.face(features: Path, color: Color) {
    drawOval(color, Offset(5.5f, 4f), Size(13f, 16f), style = LINE)
    line(features, color)
}

/** The drawing of [kind] at [now] ms (null: standing still). */
private fun DrawScope.taskDrawing(kind: TaskKind, color: Color, p: List<Path>, now: Long?) {
    when (kind) {
        // A chip: its core pulses and its pins light one after the other.
        TaskKind.ENGINE -> {
            frame(6f, 6f, 12f, 12f, 2.5f, color)
            val core = now?.let { phase(it, 1200) }
            val s = core?.let { swing(it, 0.55f, 1.1f) } ?: 1f
            scale(s, pivot = Offset(12f, 12f)) {
                drawRoundRect(color, Offset(9.5f, 9.5f), Size(5f, 5f), CornerRadius(1f), alpha = core?.let { swing(it, 0.6f, 1f) } ?: 1f)
            }
            p.forEachIndexed { i, pin -> line(pin, color, now?.let { keyframe(phase(it, 1600, i * 400), 0f to 0.3f, 0.25f to 1f, 1f to 0.3f) } ?: 1f) }
        }
        // A face outline with a scanning line going over it.
        TaskKind.FACES -> {
            face(p[0], color)
            val at = now?.let { phase(it, 1700) }
            translate(top = at?.let { swing(it, -5.5f, 5.5f) } ?: 0f) {
                line(p[1], color, at?.let { keyframe(it, 0f to 0f, 0.15f to 1f, 0.85f to 1f, 1f to 0f) } ?: 1f)
            }
        }
        // A face with a frame that keeps up with it.
        TaskKind.FOLLOW -> {
            translate(left = now?.let { swing(phase(it, 1800), -1.5f, 1.5f) } ?: 0f) { face(p[0], color) }
            translate(left = now?.let { swing(phase(it, 1800, 250), -1.5f, 1.5f) } ?: 0f) { line(p[1], color) }
        }
        // Lines of text that appear one after the other.
        TaskKind.SPEECH -> {
            frame(3f, 4f, 18f, 16f, 3f, color)
            listOf(9f to 10f, 12.5f to 7f, 16f to 9f).forEachIndexed { i, (y, length) ->
                val at = now?.let { phase(it, 2400, i * 350) }
                // A dash of 20 drawn in from the line's start.
                val shown = at?.let { min(length, 20f - keyframe(it, 0f to 20f, 0.35f to 0f, 1f to 0f)) } ?: length
                val alpha = at?.let { keyframe(it, 0f to 1f, 0.8f to 1f, 1f to 0f) } ?: 1f
                if (shown > 0f) drawLine(color, Offset(7f, y), Offset(7f + shown, y), 1.75f, StrokeCap.Round, alpha = alpha)
            }
        }
        // Two speech bubbles, or two people, taking turns.
        TaskKind.TRANSLATE, TaskKind.SPEAKERS -> {
            val turn = { delay: Int -> now?.let { keyframe(phase(it, 1600, delay), 0f to 0.35f, 0.4f to 1f, 0.6f to 1f, 1f to 0.35f) } ?: 1f }
            if (kind == TaskKind.TRANSLATE) {
                line(p[0], color, turn(0))
                line(p[1], color, turn(800))
            } else {
                drawCircle(color, 3f, Offset(8f, 8.5f), alpha = turn(0), style = LINE)
                line(p[0], color, turn(0))
                drawCircle(color, 2.5f, Offset(17f, 9.5f), alpha = turn(800), style = LINE)
                line(p[1], color, turn(800))
            }
        }
        // A figure that stays while the background closes in around it.
        TaskKind.BACKGROUND -> {
            val at = now?.let { phase(it, 2200) }
            scale(at?.let { swing(it, 1f, 0.55f) } ?: 1f, pivot = Offset(12f, 12f)) {
                frame(3f, 3f, 18f, 18f, 3f, color, at?.let { swing(it, 0.5f, 1f) } ?: 1f)
            }
            drawCircle(color, 2.8f, Offset(12f, 9.5f))
            drawPath(p[0], color)
        }
        // A viewfinder drifting across the frame.
        TaskKind.MOTION -> {
            frame(3f, 3f, 18f, 18f, 3f, color, 0.45f)
            val at = now?.let { phase(it, 2000) }
            translate(at?.let { swing(it, -3f, 3f) } ?: 0f, at?.let { swing(it, -2f, 2f) } ?: 0f) { line(p[0], color) }
        }
        // A waveform that moves.
        TaskKind.SOUND -> p.forEachIndexed { i, bar ->
            val h = now?.let { swing(phase(it, 1000, -200 * i), 0.3f, 1f) } ?: 1f
            scale(1f, h, pivot = Offset(12f, 12f)) { line(bar, color) }
        }
        // An arrow that fills from its top down, the way it points.
        TaskKind.DOWNLOAD -> {
            line(p[0], color, 0.4f)
            val full = now?.let { keyframe(phase(it, 1800), 0f to 0f, 0.7f to 1f, 1f to 1f) } ?: 1f
            clipRect(0f, 0f, 24f, 3f + full * 13f) { line(p[1], color) }
            line(p[2], color)
        }
        // A wand with sparks.
        TaskKind.TEMPLATE -> {
            line(p[0], color)
            listOf(Offset(17.5f, 5f), Offset(20f, 12.25f), Offset(9f, 5.75f)).forEachIndexed { i, center ->
                val at = now?.let { phase(it, 1500, i * 500) }
                scale(at?.let { swing(it, 0.2f, 1f) } ?: 1f, pivot = center) { line(p[i + 1], color, at?.let { swing(it, 0f, 1f) } ?: 1f) }
            }
        }
    }
}
