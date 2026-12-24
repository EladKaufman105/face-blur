package com.elad.faceblur.analysis

import java.util.TreeMap

/**
 * The finished detection's tracks, from everything the pass saw: the one pipeline of [FaceAnalyzer.result], pure. The default tracks as they are; a sensitivity above 0 adds step by
 * step the faces the lower thresholds make ([DetectTuning.widen]); extended detection at sensitivity 0 adds its tiles' faces.
 */
object FinalTracks {
    fun make(
        n: Int,
        dets: Map<Int, List<Det>>,
        extraDets: Map<Int, List<Det>>,
        motion: FloatArray,
        cuts: List<Int>,
        fps: Float,
        aspect: Float,
        sensitive: Boolean,
        selfie: Boolean,
        sensitivity: Float,
        cancelled: () -> Boolean = { false },
        /** Those of [cuts] after which the frames' shapes are the same (see [CutDetector.soft]): coverage may run over them. */
        softCuts: Collection<Int> = emptyList(),
    ): HoleCover.Covered {
        val soft = softCuts.filter { it in cuts }
        val base = pipeline(n, dets, extraDets, motion, cuts, fps, aspect, sensitive, selfie, sensitivity, cancelled)
        val loose = if (soft.isEmpty()) null else pipeline(n, dets, extraDets, motion, cuts.filter { it !in soft }, fps, aspect, sensitive, selfie, sensitivity, cancelled)
        // Extra coverage of holes, once, last: it only adds to what the pipeline made.
        return HoleCover.cover(base, loose, dets, n, motion, cuts, soft, fps, aspect)
    }

    private fun pipeline(
        n: Int,
        dets: Map<Int, List<Det>>,
        extraDets: Map<Int, List<Det>>,
        motion: FloatArray,
        cuts: List<Int>,
        fps: Float,
        aspect: Float,
        sensitive: Boolean,
        selfie: Boolean,
        sensitivity: Float,
        cancelled: () -> Boolean,
    ): List<TreeMap<Int, Box>> {
        val tracks = OfflineTracker(fps, aspect, sensitive).run(n, dets, motion, cuts)
        // The tracks the default detections and the extras at [level] make together (the extras over that level's cut).
        fun withExtras(level: Float): List<TreeMap<Int, Box>> {
            val thr = DetectTuning.thresholds(level)
            val all = HashMap<Int, List<Det>>(dets)
            // Selfie mode's extras come from BlazeFace's fixed pool: each step takes those over its own threshold.
            val minScore = if (selfie) DetectTuning.selfieThreshold(level) else thr.cut
            for ((i, extra) in extraDets) {
                val more = extra.filter { it.score >= minScore }
                if (more.isNotEmpty()) all[i] = (all[i] ?: emptyList()) + more
            }
            return OfflineTracker(fps, aspect, sensitive, thr).run(n, all, motion, cuts)
        }
        return when {
            sensitivity > 0f && extraDets.isNotEmpty() -> DetectTuning.widen(tracks, sensitivity, cancelled = cancelled) { level -> withExtras(level) }
            // Extended detection at sensitivity 0: the tiles' faces (the only extras there) are added at the default thresholds, to the default tracks as they are.
            sensitive && extraDets.isNotEmpty() -> DetectTuning.combine(tracks, withExtras(0f))
            else -> tracks
        }
    }
}
