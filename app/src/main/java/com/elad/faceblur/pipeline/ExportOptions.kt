package com.elad.faceblur.pipeline

import androidx.media3.common.Effect
import androidx.media3.common.MimeTypes
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import com.elad.faceblur.edit.ExportAspect
import com.elad.faceblur.edit.Reframer
import com.elad.faceblur.edit.SubLang
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class ExportQuality { ORIGINAL, HIGH, SAVER }

enum class ExportCodec { SAME, H264, HEVC }

/**
 * One quality's result: the video bitrate asked for, the estimated size, that size as a percentage of "as the original"'s, and
 * whether it comes out the same as "as the original" (the source is already compressed below the recommended rate).
 */
data class QualityEstimate(
    val quality: ExportQuality,
    val bitrate: Int,
    val bytes: Long,
    val percentOfOriginal: Int,
    val sameAsOriginal: Boolean,
)

/** Which sentence about the chosen quality is true for this video. */
enum class QualityCase {
    /** The usual one. */
    PLAIN,
    /** "As the original" with the source's bitrate scaled down to a smaller picture or fewer frames. */
    SCALED,
    /** "As the original" of an HEVC source written as H.264: the source's bitrate, without a promise about the look. */
    OTHER_CODEC,
    /** The source's bitrate isn't known. */
    UNKNOWN,
    /** The bitrate is the lowest the app asks for. */
    FLOOR,
}

/** The short side the encoder really gave, when the device's encoder changed the size asked for (its fallback); 0: as asked. */
fun encoderResizedTo(askedW: Int, askedH: Int, gotW: Int, gotH: Int): Int {
    if (gotW <= 0 || gotH <= 0) return 0
    // By the short side (the encoder may turn a portrait picture on its side); a few px is its alignment, not another size.
    val got = min(gotW, gotH)
    return if (kotlin.math.abs(got - min(askedW, askedH)) > 16) got else 0
}

/**
 * How the blurred video is encoded.
 *
 * @param shortSide target short side in pixels (0 = as the source), e.g. 1080 for 1080p.
 * @param fps target frame rate (0 = as the source); frames are dropped evenly.
 */
data class ExportOptions(
    val shortSide: Int = 0,
    val fps: Int = 0,
    val quality: ExportQuality = ExportQuality.ORIGINAL,
    val codec: ExportCodec = ExportCodec.SAME,
    /** Which subtitles to burn into the video (if there are any). */
    val subs: SubLang = SubLang.ORIGINAL,
    /** Also save the subtitles as .srt files. */
    val saveSrt: Boolean = true,
    /** Frame shape: as shot, or a vertical / square crop that follows the faces. */
    val aspect: ExportAspect = ExportAspect.ORIGINAL,
    /** A logo or text in a corner. */
    val watermark: Watermark = Watermark(),
) {
    /**
     * The options for an export from the editor. There is no "also save .srt" switch there ("Save subtitles (SRT)" is an action
     * of the subtitles panel and the done screen), so the user's own default does not save files by itself; a template's (or a
     * project's own) options are its choice and keep [saveSrt].
     */
    fun forEditorExport(ownedBySession: Boolean): ExportOptions = if (ownedBySession) this else copy(saveSrt = false)

    /** The crop for [aspect] as fractions of the frame (1, 1 for as shot). */
    fun crop(info: VideoInfo): Pair<Float, Float> = Reframer.cropFraction(info.displayWidth, info.displayHeight, aspect.ratio)

    /** Output size (display orientation), even dimensions. */
    fun outputSize(info: VideoInfo): Pair<Int, Int> {
        val (cw, ch) = crop(info)
        val w = even(info.displayWidth * cw)
        val h = even(info.displayHeight * ch)
        val short = min(w, h)
        if (shortSide <= 0 || shortSide >= short || short <= 0) return w to h
        val s = shortSide.toFloat() / short
        return even(w * s) to even(h * s)
    }

    fun outputFps(info: VideoInfo): Float =
        if (fps <= 0 || fps >= info.fps - 0.5f) info.fps else fps.toFloat()

    private fun hevcOut(info: VideoInfo) = when (codec) {
        ExportCodec.HEVC -> true
        ExportCodec.H264 -> false
        ExportCodec.SAME -> info.isHevc
    }

    /**
     * Whether what comes out differs from the source in more than its compression: a smaller picture, fewer frames, another frame
     * shape, cuts (the result, [durationMs], is shorter) or another codec. Its size is then not compared with "the original".
     */
    fun changesTheSource(info: VideoInfo, durationMs: Long = info.durationMs): Boolean =
        min(outputSize(info).first, outputSize(info).second) < min(info.displayWidth, info.displayHeight) - 1 ||
            outputFps(info) < info.fps - 0.5f || aspect != ExportAspect.ORIGINAL || durationMs < info.durationMs ||
            hevcOut(info) != info.isHevc

    /** Whether "as the original" is the source's own file in all but name, so the others may be compared with "the original". */
    fun comparesWithSource(info: VideoInfo, durationMs: Long = info.durationMs): Boolean {
        val source = sourceVideoBitrate(info)
        return !changesTheSource(info, durationMs) && source > 0 &&
            kotlin.math.abs(copy(quality = ExportQuality.ORIGINAL).videoBitrate(info) - source) <= source * (1 - SAME_RATE)
    }

    fun qualityCase(info: VideoInfo): QualityCase {
        val source = sourceVideoBitrate(info)
        return when {
            rawBitrate(info) < MIN_BITRATE -> QualityCase.FLOOR
            source <= 0 && quality != ExportQuality.SAVER -> QualityCase.UNKNOWN
            quality != ExportQuality.ORIGINAL -> QualityCase.PLAIN
            videoBitrate(info) < source * SAME_RATE -> QualityCase.SCALED
            info.isHevc && !hevcOut(info) -> QualityCase.OTHER_CODEC
            else -> QualityCase.PLAIN
        }
    }

    /** Video bitrate to ask the encoder for (bits per second). */
    fun videoBitrate(info: VideoInfo): Int = rawBitrate(info).roundToInt().coerceIn(MIN_BITRATE, MAX_BITRATE)

    private fun rawBitrate(info: VideoInfo): Double {
        val (w, h) = outputSize(info)
        val f = outputFps(info)
        val hevc = hevcOut(info)
        // ~YouTube's recommended H.264 rates: 1080p30 ≈ 8 Mbps, 1080p60 ≈ 12 Mbps.
        val recommended = w.toDouble() * h * 30 * 0.13 * (f / 30.0).pow(0.6) * (if (hevc) 0.65 else 1.0)
        val source = sourceVideoBitrate(info)
        val scaledSource = source * (w.toDouble() * h / max(1, info.displayWidth * info.displayHeight)) *
            (f / max(1f, info.fps)).toDouble().pow(0.6)
        val b = when (quality) {
            ExportQuality.ORIGINAL -> if (source > 0) scaledSource else recommended * 1.4
            ExportQuality.HIGH -> if (source > 0) min(recommended, scaledSource) else recommended
            ExportQuality.SAVER -> (if (source > 0) min(recommended, scaledSource) else recommended) * 0.5
        }
        return b
    }

    /** Estimated output file size in bytes; [durationMs]: how long the result is (the source less the cuts). */
    fun estimatedBytes(info: VideoInfo, durationMs: Long = info.durationMs): Long =
        ((videoBitrate(info) + if (info.hasAudio) AUDIO_BITRATE else 0).toLong() * durationMs.coerceAtLeast(0L) / 8000L)

    /** What each quality really gives with everything else as chosen, in the order of the choices. */
    fun qualityEstimates(info: VideoInfo, durationMs: Long = info.durationMs): List<QualityEstimate> {
        val original = copy(quality = ExportQuality.ORIGINAL)
        val originalRate = original.videoBitrate(info)
        val originalBytes = original.estimatedBytes(info, durationMs)
        return ExportQuality.entries.map { q ->
            val o = copy(quality = q)
            val rate = o.videoBitrate(info)
            val bytes = o.estimatedBytes(info, durationMs)
            QualityEstimate(
                quality = q,
                bitrate = rate,
                bytes = bytes,
                percentOfOriginal = if (originalBytes > 0) (bytes * 100.0 / originalBytes).roundToInt() else 100,
                // Within a few percent of "as the original": no smaller file is promised.
                sameAsOriginal = q != ExportQuality.ORIGINAL && rate >= originalRate * SAME_RATE,
            )
        }
    }

    /** Output MIME type, or null to keep the source's. */
    fun mimeType(): String? = when (codec) {
        ExportCodec.SAME -> null
        ExportCodec.H264 -> MimeTypes.VIDEO_H264
        ExportCodec.HEVC -> MimeTypes.VIDEO_H265
    }

    /** Effects to apply after the blur: the crop that follows the faces ([reframe]), resize and frame rate. */
    fun effects(info: VideoInfo, reframe: Effect? = null): List<Effect> {
        val out = ArrayList<Effect>()
        val (w, h) = outputSize(info)
        val cropped = aspect != ExportAspect.ORIGINAL && reframe != null
        if (cropped) out += reframe!!
        if (aspect != ExportAspect.ORIGINAL && !cropped) {
            // No faces to follow: the middle.
            out += Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        } else if (cropped || w != info.displayWidth || h != info.displayHeight) {
            out += Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)
        }
        val f = outputFps(info)
        if (f < info.fps - 0.5f) out += FrameDropEffect.createDefaultFrameDropEffect(f)
        return out
    }

    /** HDR can only be kept in HEVC. */
    fun canKeepHdr(info: VideoInfo) = codec != ExportCodec.H264 && (codec == ExportCodec.HEVC || info.isHevc)

    /** For saving with a template or a project. */
    fun toJson(): JSONObject = JSONObject()
        .put("shortSide", shortSide).put("fps", fps).put("quality", quality.name).put("codec", codec.name)
        .put("subs", subs.name).put("saveSrt", saveSrt).put("aspect", aspect.name).put("watermark", watermark.toJson())

    companion object {
        private const val AUDIO_BITRATE = 128_000
        private const val SAME_RATE = 0.97
        private const val MIN_BITRATE = 500_000
        private const val MAX_BITRATE = 150_000_000

        fun fromJson(o: JSONObject?): ExportOptions {
            if (o == null) return ExportOptions()
            return ExportOptions(
                shortSide = o.optInt("shortSide", 0),
                fps = o.optInt("fps", 0),
                quality = runCatching { ExportQuality.valueOf(o.optString("quality")) }.getOrDefault(ExportQuality.ORIGINAL),
                codec = runCatching { ExportCodec.valueOf(o.optString("codec")) }.getOrDefault(ExportCodec.SAME),
                subs = runCatching { SubLang.valueOf(o.optString("subs")) }.getOrDefault(SubLang.ORIGINAL),
                saveSrt = o.optBoolean("saveSrt", true),
                aspect = runCatching { ExportAspect.valueOf(o.optString("aspect")) }.getOrDefault(ExportAspect.ORIGINAL),
                watermark = Watermark.fromJson(o.optString("watermark")),
            )
        }

        private fun even(v: Float) = max(2, (v / 2f).roundToInt() * 2)

        private fun sourceVideoBitrate(info: VideoInfo): Double =
            if (info.bitrate > AUDIO_BITRATE * 2) (info.bitrate - AUDIO_BITRATE).toDouble() else 0.0

        /** Short sides offered for this source in the frame's shape, largest first (all below what "as the source" gives). */
        fun resolutionChoices(info: VideoInfo, aspect: ExportAspect = ExportAspect.ORIGINAL): List<Int> {
            val (w, h) = ExportOptions(aspect = aspect).outputSize(info)
            val short = min(w, h)
            return listOf(2160, 1440, 1080, 720, 480).filter { it < short - 8 }
        }

        /** Frame rates offered for this source (all below the source's). */
        fun fpsChoices(info: VideoInfo): List<Int> =
            listOf(60, 50, 30, 25, 24).filter { it < info.fps - 0.5f }
    }
}
