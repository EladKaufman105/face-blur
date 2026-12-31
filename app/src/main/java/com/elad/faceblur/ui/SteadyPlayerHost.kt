package com.elad.faceblur.ui

import android.view.ViewGroup
import androidx.compose.ui.unit.IntSize
import androidx.media3.ui.PlayerView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The player's view at one size ([width] x [height] px), scaled into whatever room the editor gives the video.
 *
 * With the player's video effects, telling it of a new surface size is not harmless while paused: Media3 then lets out the next
 * frame waiting in its queue (not the one on screen), drawn at the new size into a buffer still of the old one, so the picture is
 * too big and shifted under outlines that are placed right. Scaling a view of one size never tells it anything: the paused frame
 * stays, and follows the box in the same layout pass as the overlay drawn on it.
 */
internal class SteadyPlayerHost(val view: PlayerView, private val width0: Int, private val height0: Int) : ViewGroup(view.context) {
    init {
        addView(view)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        view.measure(MeasureSpec.makeMeasureSpec(width0, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height0, MeasureSpec.EXACTLY))
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        view.layout(0, 0, width0, height0)
        view.pivotX = 0f
        view.pivotY = 0f
        view.scaleX = (r - l) / width0.toFloat()
        view.scaleY = (b - t) / height0.toFloat()
    }

    override fun shouldDelayChildPressedState() = false
}

/**
 * The size for [SteadyPlayerHost]: the video of [aspect] as big as it can ever be on this screen, held either way (the full-screen
 * preview), and no bigger than the video's own picture ([videoW] x [videoH]).
 */
internal fun steadyPlayerSize(aspect: Float, screenW: Int, screenH: Int, videoW: Int, videoH: Int): IntSize {
    val short = min(screenW, screenH)
    val long = max(screenW, screenH)
    val boxW = if (aspect <= 1f) short else long
    val boxH = if (aspect <= 1f) long else short
    var w = min(boxW.toFloat(), boxH * aspect)
    if (videoW > 0 && videoH > 0) w = min(w, max(videoW.toFloat(), videoH * aspect))
    return IntSize(w.roundToInt().coerceAtLeast(1), (w / aspect).roundToInt().coerceAtLeast(1))
}
