package com.elad.faceblur.pipeline

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.MediaExtractorCompat

/**
 * The video time of a file's first shown frame as the player counts it: read with Media3's own extractors (the player's), not the
 * platform's, which on some phones start a video that begins after its sound at 0. The preview needs it to place a frame in the
 * editor's frame list without taking the first frame it happens to draw for the video's first.
 */
object MediaStart {
    /** Enough samples to hold the first shown one, however the file reorders them. */
    private const val SHOWN = 64
    private const val MOST = 5_000

    /** Microseconds; null when the file can't be read so (the preview then stays covered rather than guess). */
    @OptIn(UnstableApi::class)
    fun read(context: Context, uri: Uri): Long? {
        val ex = MediaExtractorCompat(context)
        return try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return null
            ex.selectTrack(track)
            var first: Long? = null
            var shown = 0
            var read = 0
            while (ex.sampleTrackIndex >= 0 && shown < SHOWN && read++ < MOST) {
                val t = ex.sampleTime
                // (Before 0: cut off by the file's edit list, decoded and never shown.)
                if (t >= 0) {
                    first = minOf(first ?: t, t)
                    shown++
                }
                if (!ex.advance()) break
            }
            first
        } catch (_: Exception) {
            null
        } finally {
            ex.release()
        }
    }
}
