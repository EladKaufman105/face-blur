package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.Det
import com.elad.faceblur.analysis.Geometry
import com.elad.faceblur.analysis.DetectTuning
import com.elad.faceblur.analysis.OfflineTracker
import com.elad.faceblur.gen.CueConst
import com.elad.faceblur.subs.Align
import com.elad.faceblur.subs.SpokenWord
import com.elad.faceblur.subs.SubLanguages
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One blur in the editor.
 *
 * @param path base positions per frame (normalized upright frame). Outside its frames the base
 *   position is held and moves with the camera (within the shot).
 * @param start / end first and last frame the blur is shown (inclusive).
 * @param scale size multiplier set by the user.
 * @param keys user position corrections: frame -> (dx, dy) normalized, linearly interpolated
 *   between keyframes and held before the first / after the last.
 */
class EditTrack(
    val id: Int,
    val manual: Boolean,
    val path: TreeMap<Int, Box>,
    var start: Int,
    var end: Int,
    var scale: Float = 1f,
    val keys: TreeMap<Int, FloatArray> = TreeMap(),
    /** Turned off by the user: the face stays in the list but is not blurred (not shown, not exported). */
    var off: Boolean = false,
    /** The user changed this automatic blur (moved, resized, followed again, start or end, split): "Run detection again" never takes it away. */
    var edited: Boolean = false,
    /**
     * The person this blur is: blurs with the same value are one face seen in several stretches (see [com.elad.faceblur.analysis.FaceReid]);
     * -1: its own person. Only a label: it never changes the frames a blur covers.
     */
    var person: Int = NO_PERSON,
    /**
     * Guessed coverage of stretches in which the face was not seen (see [com.elad.faceblur.analysis.HoleCover]): runs of more boxes,
     * blurred and turned off with this blur, moved and resized with it. They are no evidence of where the face was, so they are not
     * part of [path] or of [start]..[end]: grouping, joining and thumbnails ignore them.
     */
    var guess: List<TreeMap<Int, Box>> = emptyList(),
    /** A short piece the extra coverage added: the grouping into people puts it with a person after the others are grouped. */
    var piece: Boolean = false,
) {
    fun copy() = EditTrack(
        id, manual, TreeMap(path), start, end, scale,
        TreeMap<Int, FloatArray>().also { m -> keys.forEach { (k, v) -> m[k] = v.copyOf() } },
        off, edited, person, guess.map { TreeMap(it) }, piece,
    )

    /** Keeps only the guessed boxes whose frame passes [keep]. */
    fun keepGuess(keep: (Int) -> Boolean) {
        if (guess.isEmpty()) return
        guess = guess.map { run -> TreeMap<Int, Box>().also { m -> run.forEach { (k, b) -> if (keep(k)) m[k] = b } } }.filter { it.isNotEmpty() }
    }

    /** The key the blurs of one person share: [person], or (a blur by hand, an old project) one of its own that no assigned person can equal. */
    val personKey: Int get() = if (person >= 0) person else -(id + 1)

    companion object {
        const val NO_PERSON = -1
    }
}

/** One person in the editor: its blurs (stretches), in time order, and the frames from the first to the last. */
class EditPerson(val key: Int, val tracks: List<EditTrack>) {
    val first: Int get() = tracks.first().start
    val last: Int get() = tracks.maxOf { it.end }
    /** Every stretch is blurred. */
    val allOn: Boolean get() = tracks.all { !it.off }
    val allOff: Boolean get() = tracks.all { it.off }
}

/**
 * When a word is said (media time, ms). [rawStartMs]/[rawEndMs]: what the recognizer gave when the times were mended (see
 * [com.elad.faceblur.subs.WordTimes]); a bleep covers both ([Subtitles.bleepSpanMs]).
 */
class TimedWord(
    val startMs: Long,
    val endMs: Long,
    val rawStartMs: Long = startMs,
    val rawEndMs: Long = endMs,
    /** The time a collapsed word gets from the word after it alone (no backward share): a bleep covers it too. */
    val fwdStartMs: Long = startMs,
    val fwdEndMs: Long = endMs,
    /**
     * The stretch of the word's sound from the token-level DTW times (see [com.elad.faceblur.subs.DtwSpan]), before the bleep's pad;
     * -1 when the recognizer gave none (old projects, models without a DTW preset). When it is there a bleep covers this and not
     * the times above ([Subtitles.bleepSpanMsOf]).
     */
    val dtwStartMs: Long = -1,
    val dtwEndMs: Long = -1,
    /** The DTW stretch agreed with the recognizer's own word span (else it is the union of both): then "bleeped" is judged by nearly all of it being under bleeps, see [Subtitles.judgeCovers]. */
    val dtwTrusted: Boolean = false,
) {
    /**
     * The times came from a model whose word times are not to be trusted ([com.elad.faceblur.subs.LooseTimes]). Kept in
     * [dtwStartMs] as [LOOSE] (no DTW stretch is negative), so it is saved, undone and copied with the word as the DTW times are.
     */
    val loose: Boolean get() = dtwStartMs == LOOSE

    /**
     * The same word as one with untrusted times, whose bleep covers at least [from]..[to] as well as what it covered. Held in the
     * forward times, which only a bleep reads: cutting goes by the word's own.
     */
    fun asLoose(from: Long, to: Long) = TimedWord(startMs, endMs, rawStartMs, rawEndMs, min(fwdStartMs, from), max(fwdEndMs, to), LOOSE, -1, false)

    /** The same word with the DTW stretch [s]..[e] (ms; -1 none). */
    fun withDtw(s: Long, e: Long, trusted: Boolean = false) = TimedWord(startMs, endMs, rawStartMs, rawEndMs, fwdStartMs, fwdEndMs, s, e, trusted)
}

/** See [TimedWord.loose]. */
private const val LOOSE = -2L

/** A new subtitle sentence from speech recognition. */
class NewCue(val startMs: Long, val endMs: Long, val he: String, val en: String, val src: String, val words: List<TimedWord>?)

/**
 * One subtitle: time range in milliseconds of media time, Hebrew and English text (either may
 * be empty).
 *
 * @param group subtitles split from one sentence share a group; they're merged back when the
 *   words per subtitle change.
 * @param src the spoken language of the text, "he", "ar", "ru" or "en" ("" if unknown; "fa" from an older
 *   version). The spoken text of all but English is in [he], English in [en]; the other one is the translation, in any of the four languages.
 * @param words when each word of the spoken text is said, if known.
 * @param speaker who says it: 0 unknown (shown like speaker 1), 1.. [Speakers.MAX].
 */
class Cue(
    val id: Int,
    var startMs: Long,
    var endMs: Long,
    var he: String,
    var en: String,
    var group: Int = id,
    var src: String = "",
    var words: List<TimedWord>? = null,
    var speaker: Int = 0,
    /**
     * The sentence's spoken text, with its bleeped words masked, that the translation was made from
     * (null: made by hand, or by an older version). In a video with a bleep, a translation shows only while
     * this is the text that shows (see [EditModel.translationShown]).
     */
    var trm: String? = null,
    /**
     * The recording's words this subtitle holds: their places in [EditModel.words], in the order of the text (as the web app's
     * `Cue.wi`). Split shares them out, merge joins them, moving an edge or editing the text keeps them. Which words are bleeped, and
     * so masked in the text, goes by these ([Align]), never by time. Null: not set yet (a project saved before; see [EditModel.restore]).
     */
    var wi: List<Int>? = null,
) {
    /** The end the user gave this subtitle by moving its edge (-1: none). Holds while [endMs] is still it: a regrouping keeps it. */
    var handEnd: Long = -1

    /**
     * On a last piece a regrouping kept longer than its sentence: the end it gave the piece, and the sentence's own end, which joining the
     * pieces again restores while the piece's end is still that. Neither this nor [handEnd] is saved with the project.
     */
    var keptFrom: Pair<Long, Long>? = null

    /**
     * The person's "I checked, show it" for this subtitle's translation: everything it was given for (see [EditModel.approvalStamp]);
     * null: not approved. It holds only while all of that is as it was, and [EditModel] drops it at the first change.
     */
    var ok: String? = null

    /**
     * A translation that showed before the bleeps changed and is now held back: [EditModel.PEND_TRANSLATE], to be made again from the masked
     * text (see [EditModel.autoWork]). 0: nothing is waiting.
     */
    var pend: Int = 0

    /** What this subtitle's translation was for each masked text it showed with, to bring back when a bleep comes off. */
    var kept: List<Kept> = emptyList()

    class Kept(val src: String, val tr: String, val trm: String?, val ok: String?)

    /** On a copy made for the export or the .srt files ([EditModel.exportCues]): its times are the shown ones, and this goes with them. */
    class Shown(val sayEndMs: Long, val wordsUs: LongArray?)

    var shownAs: Shown? = null

    fun copy() = Cue(id, startMs, endMs, he, en, group, src, words, speaker, trm, wi).also { it.handEnd = handEnd; it.keptFrom = keptFrom; it.ok = ok; it.pend = pend; it.kept = kept }

    /** The text in the spoken language (Hebrew if unknown). */
    val srcText get() = when (src) {
        "en" -> en
        "he", "ar", "ru", "fa" -> he
        else -> he.ifBlank { en }
    }

    /** The translation ("" if none). */
    val otherText: String get() {
        val o = when (src) {
            "en" -> he
            "he", "ar", "ru", "fa" -> en
            else -> if (he.isBlank()) "" else en
        }
        return if (o.trim() == srcText.trim()) "" else o
    }

    /** Whether the spoken text and its words run left to right (the editor's field and word chips). */
    val spokenLtr get() = when (src) {
        "en", "ru" -> true
        "he", "ar", "fa" -> false
        else -> if (he.isBlank()) en.isNotBlank() else !SubLanguages.isRtlText(he) && SubLanguages.scriptLang(he) == SubLanguages.RUSSIAN
    }

    /** Sets the spoken-language text and / or the translation. */
    fun setTexts(spoken: String, translation: String) {
        val english = src == "en" || (src == "" && he.isBlank() && en.isNotBlank())
        // A translation typed by hand is not made from the masked text.
        if (translation != (if (english) he else en)) {
            trm = null
            // The person writes it now: nothing is waiting to replace it.
            pend = 0
        }
        if (english) {
            en = spoken
            he = translation
        } else {
            he = spoken
            en = translation
        }
    }

    /** Sets the translation alone (one brought back). */
    fun setOther(translation: String) {
        if (src == "en" || (src == "" && he.isBlank() && en.isNotBlank())) he = translation else en = translation
    }

    /** When each of the spoken text's words shows (µs; [CueHold.revealStarts]), if their times are known and still match the text. */
    fun wordStartsUs(): LongArray? {
        val w = words ?: return null
        if (w.size != Subtitles.words(srcText).size) return null
        shownAs?.let { return it.wordsUs?.takeIf { us -> us.size == w.size } }
        return CueHold.revealStarts(LongArray(w.size) { w[it].startMs * 1000 }, w.maxOfOrNull { it.endMs * 1000 } ?: 0L, startMs * 1000, endMs * 1000)
    }

    /** [blocks] with each one's word start times (only the spoken text has them). */
    fun blockTimes(lang: SubLang, translation: Boolean): List<LongArray?> {
        val src = srcText
        val other = if (translation) otherText else ""
        val pairs = when (lang) {
            SubLang.ORIGINAL -> listOf(src to true)
            SubLang.TRANSLATED -> listOf(if (other.isBlank()) src to true else other to false)
            SubLang.BOTH -> listOf(src to true, other to false)
            SubLang.NONE -> emptyList()
        }.filter { it.first.isNotBlank() }
        val starts = wordStartsUs()
        return pairs.map { (_, spoken) -> if (spoken) starts else null }
    }

    /**
     * Paragraphs to show for [lang] (the spoken language above the translation for both).
     * Spoken words at [hide] (indices) are masked, e.g. ones bleeped out of the sound. [translation]
     * false: the translation is not shown (it was not made from the masked text, see
     * [EditModel.translationShown]); the spoken text shows instead.
     */
    fun blocks(lang: SubLang, hide: Set<Int>, translation: Boolean): List<String> {
        val spoken = if (hide.isEmpty()) srcText else Subtitles.mask(srcText, hide)
        val other = if (translation) otherText else ""
        return when (lang) {
            SubLang.ORIGINAL -> listOf(spoken)
            SubLang.TRANSLATED -> listOf(other.ifBlank { spoken })
            SubLang.BOTH -> listOf(spoken, other)
            SubLang.NONE -> emptyList()
        }.filter { it.isNotBlank() }
    }
}

/** Speakers of subtitles. */
object Speakers {
    const val MAX = 6
}

/**
 * A sound effect placed on the video.
 * @param sound its id in the sound library ("builtin:whoosh", "user:file.wav").
 * @param durMs how long it plays.
 */
class SfxClip(val id: Int, val sound: String, var startMs: Long, val durMs: Long, var gain: Float = 1f) {
    fun copy() = SfxClip(id, sound, startMs, durMs, gain)
    val endMs get() = startMs + durMs
}

/** Everything the user edited, copied out to be saved (see [EditModel.exportState]). */
class EditState(
    val tracks: List<EditTrack>,
    val cues: List<Cue>,
    /** Bleeped stretches of the sound: start, end (ms). */
    val bleeps: List<LongArray>,
    val nextId: Int,
    val nextCueId: Int,
    val sfx: List<SfxClip> = emptyList(),
    /** Stretches cut out of the video: start, end (ms). */
    val removed: List<LongArray> = emptyList(),
    /** The recording's words (see [EditModel.words]); null: a project saved before they were kept (they are made from its subtitles). */
    val words: List<SpokenWord>? = null,
    /** Pairs of blurs (ids) the person separated by hand: a later grouping never joins them again. */
    val apart: List<IntArray> = emptyList(),
    /**
     * The frame times the blurs' frame numbers are of, kept only while the analysis on disk may be another one (faces not searched
     * yet, or a detection's result not written whole): read back against other times, the blurs move to their moments.
     */
    val times: LongArray? = null,
) {
    fun withTimes(t: LongArray) = EditState(tracks, cues, bleeps, nextId, nextCueId, sfx, removed, words, apart, t)
}

/** Which subtitle text to show / burn in: as spoken, its translation, both, or none. */
enum class SubLang { NONE, ORIGINAL, TRANSLATED, BOTH }

/**
 * How sentences are cut into subtitles: at most [words] spoken words, or at most [chars]
 * characters, each; neither: whole sentences.
 */
data class SplitRule(val words: Int = 0, val chars: Int = 0) {
    val isSentence get() = words <= 0 && chars <= 0
}

/** A blur's shape in one frame: center and half-axes (rx in frame widths, ry in frame heights). */
class EditShape(val id: Int, val cx: Float, val cy: Float, val rx: Float, val ry: Float, val manual: Boolean)

/**
 * The editable list of blurs over the analysis frames, with undo. Pure Kotlin: the UI wraps it
 * and observes [version].
 */
class EditModel(
    times: LongArray,
    cuts: IntArray,
    motion: FloatArray,
    aspect: Float,
    dets: Map<Int, List<Det>>,
    fps: Float,
    autoTracks: List<TreeMap<Int, Box>>,
    autoGuesses: List<List<TreeMap<Int, Box>>> = emptyList(),
    autoPieceFrom: Int = Int.MAX_VALUE,
) {
    // What the analysis found of the video. It changes only when a first face detection comes into a session opened without one
    // ([takeDetection]): the model stays the same object, so whoever holds it (a subtitle run, a drag) goes on working on the video's edits.
    var times: LongArray = times
        private set
    var cuts: IntArray = cuts
        private set
    /** frame height / width */
    var aspect: Float = aspect
        private set
    var dets: Map<Int, List<Det>> = dets
        private set
    var fps: Float = fps
        private set
    val frameCount get() = times.size
    private var offX = FloatArray(0)
    private var offY = FloatArray(0)
    private var shot = IntArray(0)
    private var shotStarts = IntArray(0)

    /**
     * Faces were looked for in this state of the edits. False in a video opened without a detection, and again after the first detection
     * is undone: such a state is never shown or saved as one whose faces are blurred.
     */
    var searched = true
        private set

    /** The video was opened without a face detection (said once, before any edit). */
    fun markUnsearched() {
        searched = false
    }

    val tracks = ArrayList<EditTrack>()
    /** Subtitles, sorted by start. */
    val cues = ArrayList<Cue>()
    /** The words the speech recognizer heard (their text and times): a subtitle holds some of them ([Cue.wi]). */
    val words = ArrayList<SpokenWord>()
    private var nextId = 1
    private var nextCueId = 1
    /** Stretches of sound to bleep: start ms -> end ms. */
    val bleeps = TreeMap<Long, Long>()
    /** Sound effects, by start. */
    val sfx = ArrayList<SfxClip>()
    private var nextSfxId = 1
    /** Stretches cut out of the video: start ms -> end ms (see [CutMap]). */
    val removed = TreeMap<Long, Long>()
    private class Snap(val tracks: List<EditTrack>, val cues: List<Cue>, val bleeps: Map<Long, Long>, val sfx: List<SfxClip>, val removed: Map<Long, Long>, var detection: RerunMerge.Detection?, val words: List<SpokenWord>, val apart: Set<Long> = emptySet(), val searched: Boolean = true)
    private val undo = ArrayDeque<Snap>()
    /** Undone changes, to redo (cleared by any new change). */
    private val redo = ArrayDeque<Snap>()

    /** Bumped on every change. */
    var version = 0
        private set

    init {
        val (x, y) = OfflineTracker.cameraOffsets(frameCount, motion, cuts.toList(), aspect)
        offX = x
        offY = y
        val starts = (listOf(0) + cuts.filter { it in 1 until frameCount }.sorted().distinct())
        shotStarts = starts.toIntArray()
        shot = IntArray(frameCount)
        var s = 0
        for (i in 0 until frameCount) {
            while (s + 1 < shotStarts.size && shotStarts[s + 1] <= i) s++
            shot[i] = s
        }
        for ((k, t) in autoTracks.withIndex()) {
            if (t.isEmpty()) continue
            tracks += EditTrack(nextId++, false, TreeMap(t), t.firstKey(), t.lastKey(), guess = autoGuesses.getOrNull(k).orEmpty(), piece = k >= autoPieceFrom)
        }
    }

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun track(id: Int): EditTrack? = tracks.firstOrNull { it.id == id }

    /** Frames of the shot containing [frame]. */
    fun shotRange(frame: Int): IntRange {
        val s = shot[frame.coerceIn(0, frameCount - 1)]
        val a = shotStarts[s]
        val b = if (s + 1 < shotStarts.size) shotStarts[s + 1] - 1 else frameCount - 1
        return a..b
    }

    // ------------------------------------------------------------------ geometry

    private fun hold(k: Int, b: Box, i: Int): Box =
        if (shot[k] != shot[i]) b
        else Box(b.cx + offX[i] - offX[k], b.cy + (offY[i] - offY[k]) / aspect, b.w, b.h)

    private fun base(t: EditTrack, i: Int): Box? {
        val p = t.path
        p[i]?.let { return it }
        val lo = p.floorEntry(i)
        val hi = p.ceilingEntry(i)
        return when {
            lo == null && hi == null -> null
            lo == null -> hold(hi!!.key, hi.value, i)
            hi == null -> hold(lo.key, lo.value, i)
            shot[lo.key] == shot[i] && shot[hi.key] == shot[i] -> {
                // Interpolate in stabilized coordinates, so the gap moves with the camera.
                val f = (i - lo.key).toFloat() / (hi.key - lo.key)
                val a = lo.value
                val c = hi.value
                val ax = a.cx - offX[lo.key]; val ay = a.cy - offY[lo.key] / aspect
                val cx = c.cx - offX[hi.key]; val cy = c.cy - offY[hi.key] / aspect
                Box(
                    ax + (cx - ax) * f + offX[i], ay + (cy - ay) * f + offY[i] / aspect,
                    a.w + (c.w - a.w) * f, a.h + (c.h - a.h) * f,
                )
            }
            i - lo.key <= hi.key - i -> hold(lo.key, lo.value, i)
            else -> hold(hi.key, hi.value, i)
        }
    }

    private fun correction(t: EditTrack, i: Int): FloatArray? {
        val k = t.keys
        if (k.isEmpty()) return null
        val lo = k.floorEntry(i)
        val hi = k.ceilingEntry(i)
        return when {
            lo == null -> hi!!.value
            hi == null || lo.key == hi.key -> lo.value
            else -> {
                val f = (i - lo.key).toFloat() / (hi.key - lo.key)
                floatArrayOf(lo.value[0] + (hi.value[0] - lo.value[0]) * f, lo.value[1] + (hi.value[1] - lo.value[1]) * f)
            }
        }
    }

    /** Position without the user's size factor (any frame, even outside start..end). */
    fun rawBox(t: EditTrack, i: Int): Box? {
        val b = base(t, i) ?: return null
        val c = correction(t, i) ?: return b
        return Box(b.cx + c[0], b.cy + c[1], b.w, b.h)
    }

    /** Final box of [t] at frame [i], or null if the blur isn't shown then. */
    fun boxAt(t: EditTrack, i: Int): Box? {
        if (t.off || i < t.start || i > t.end) return null
        val b = rawBox(t, i) ?: return null
        return Box(b.cx, b.cy, b.w * t.scale, b.h * t.scale)
    }

    /** The guessed boxes of [t] at frame [i], as shown (moved and sized with the blur); none while it is turned off. */
    fun guessAt(t: EditTrack, i: Int): List<Box> {
        if (t.off || t.guess.isEmpty() || trimmedOff(t, i)) return emptyList()
        return t.guess.mapNotNull { run -> run[i]?.let { sized(t, i, it) } }
    }

    /**
     * Whether frame [i] is past a start or an end the person cut short (a trim, a split): no guessed box is drawn there. Read from
     * the range as it is, so a trim dragged back brings them back.
     */
    private fun trimmedOff(t: EditTrack, i: Int): Boolean =
        t.path.isNotEmpty() && ((t.end < t.path.lastKey() && i > t.end) || (t.start > t.path.firstKey() && i < t.start))

    private fun sized(t: EditTrack, i: Int, b: Box): Box {
        val c = correction(t, i) ?: floatArrayOf(0f, 0f)
        return Box(b.cx + c[0], b.cy + c[1], b.w * t.scale, b.h * t.scale)
    }

    /** Every box the blur [t] covers at frame [i]: its own and its guessed ones. */
    private fun boxesAt(t: EditTrack, i: Int): List<Box> = listOfNotNull(boxAt(t, i)) + guessAt(t, i)

    /** Shapes as rendered (same geometry as the render pass), for the editor overlay. */
    fun shapesAt(i: Int, padding: Float): List<EditShape> = tracks.flatMap { t -> boxesAt(t, i).map { shape(t, it, padding) } }

    private fun shape(t: EditTrack, b: Box, padding: Float) =
        EditShape(t.id, b.cx, b.cy - 0.06f * b.h, b.w / 2f * padding, b.h / 2f * padding * 1.18f, t.manual)

    /**
     * Blur under the point (normalized), smallest first; [minR] is the minimum hit radius in
     * frame widths so tiny blurs stay tappable.
     */
    fun hitTest(i: Int, x: Float, y: Float, padding: Float, minR: Float): Int? =
        shapesAt(i, padding)
            .filter { s ->
                val rx = max(s.rx, minR)
                val ry = max(s.ry, minR / aspect)
                hypot((x - s.cx) / rx, (y - s.cy) / ry) <= 1f
            }
            .minByOrNull { it.rx * it.ry }?.id

    /** A raw detection under the point near frame [i] (any score), to size a new blur. */
    fun detectionAt(i: Int, x: Float, y: Float): Box? {
        for (d in 0..3) for (j in intArrayOf(i - d, i + d)) {
            val hit = dets[j]?.filter { it.score >= 0.2f }
                ?.filter { abs(x - it.box.cx) <= it.box.w * 0.6f && abs(y - it.box.cy) <= it.box.h * 0.6f }
                ?.maxByOrNull { it.score }
            if (hit != null) return Box(hit.box.cx, hit.box.cy, hit.box.w, hit.box.h)
        }
        return null
    }

    /**
     * Crop centers per frame for a vertical / square export that follows the faces
     * ([cropW] x [cropH] as fractions of the frame).
     */
    fun reframePath(padding: Float, cropW: Float, cropH: Float): Pair<FloatArray, FloatArray> {
        val faces = ArrayList<List<FloatArray>>(frameCount)
        val ids = ArrayList<List<Int>>(frameCount)
        for (i in 0 until frameCount) {
            // (The crop follows the faces where they were seen, not the guesses.)
            val sh = tracks.mapNotNull { t -> boxAt(t, i)?.let { shape(t, it, padding) } }
            faces += sh.map { floatArrayOf(it.cx, it.cy, it.rx * it.ry) }
            ids += sh.map { it.id }
        }
        return Reframer.path(faces, ids, shotStarts, fps, cropW, cropH)
    }

    /** Final boxes of every blur, frame by frame, for the render pass. */
    fun renderTracks(): List<TreeMap<Int, Box>> = tracks.flatMap { t -> (listOf(shownBoxes(t)) + shownGuess(t)).filter { it.isNotEmpty() } }

    /** The guessed boxes [t] draws, run by run, before the blur's size is applied (the suspected holes apply it themselves). */
    fun drawnGuess(t: EditTrack): List<TreeMap<Int, Box>> = shownGuess(t).filter { it.isNotEmpty() }.map { run ->
        TreeMap<Int, Box>().also { m -> for ((i, b) in run) m[i] = Box(b.cx, b.cy, b.w / t.scale, b.h / t.scale) }
    }

    /** The guessed boxes [t] draws, run by run. */
    private fun shownGuess(t: EditTrack): List<TreeMap<Int, Box>> = if (t.off) emptyList() else t.guess.map { run ->
        TreeMap<Int, Box>().also { m -> for ((i, b) in run) if (i >= 0 && i < frameCount && !trimmedOff(t, i)) m[i] = sized(t, i, b) }
    }

    /** The boxes of the blur [t] itself, frame by frame (what the export draws; empty while it is turned off). */
    fun shownBoxes(t: EditTrack): TreeMap<Int, Box> {
        val m = TreeMap<Int, Box>()
        for (i in max(0, t.start)..min(frameCount - 1, t.end)) boxAt(t, i)?.let { m[i] = it }
        return m
    }

    /**
     * "Run detection again": the faces [found] (on this model's frames) come in as one undo step, by [RerunMerge]'s rules. A blur
     * turned off still counts as there, so a face found again is not added beside it. Returns how many blurs came in and went out.
     */
    fun rerun(found: List<TreeMap<Int, Box>>, mode: RerunMode, after: RerunMerge.Detection? = null, foundGuess: List<List<TreeMap<Int, Box>>> = emptyList(), foundPieceFrom: Int = Int.MAX_VALUE): RerunMerge.Result {
        val there = tracks.map { t ->
            // (A blur turned off has no shown boxes: its frames are what its path covers.)
            val shown = if (t.off) TreeMap<Int, Box>().also { m -> for (i in max(0, t.start)..min(frameCount - 1, t.end)) rawBox(t, i)?.let { m[i] = Box(it.cx, it.cy, it.w * t.scale, it.h * t.scale) } } else shownBoxes(t)
            RerunMerge.Existing(t.id, RerunMerge.isEdited(t), shown, t.off)
        }
        val plan = RerunMerge.plan(there, found, mode)
        if (plan.add.isEmpty() && plan.removeIds.isEmpty()) {
            // No undo step, but the detection still follows, and no undo or redo may bring back a weaker one.
            if (after != null) raiseDetection(after, mode)
            return RerunMerge.Result(0, 0)
        }
        snapshot()
        // What is taken out, as it was: its person, and whether a grouping looked at it.
        val gone = there.filter { it.id in plan.removeIds }
        // Every box a blur that was on covered, among those taken out.
        val wasOn = tracks.filter { it.id in plan.removeIds && !it.off }.flatMap { t -> listOf(shownBoxes(t)) + shownGuess(t) }
        val goneTracks = tracks.filter { it.id in plan.removeIds }.associateBy { it.id }
        val grouped = tracks.groupBy { it.personKey }.filterValues { it.size > 1 }.keys
        val heirs = HashMap<Int, MutableList<Int>>()
        tracks.removeAll { it.id in plan.removeIds }
        plan.add.forEachIndexed { i, p ->
            val off = i in plan.addOff
            val id = nextId++
            val k = found.indexOfFirst { it === p }.takeIf { it >= 0 } ?: found.indexOfFirst { f -> p.all { (i, b) -> f[i] === b } }
            val track = EditTrack(id, false, TreeMap(p), p.firstKey(), p.lastKey(), off = off, guess = foundGuess.getOrNull(k).orEmpty().map { TreeMap(it) }, piece = k >= foundPieceFrom)
            val same = gone.filter { it.shown.isNotEmpty() && DetectTuning.sameFace(it.shown, p) }
            for (o in same) heirs.getOrPut(o.id) { ArrayList() }.add(id)
            // The person goes over when all it replaces were that one person's; else nothing says whose it is, and a run by
            // itself must not say either where one of them was looked at (an undone grouping would come back).
            val persons = same.map { goneTracks.getValue(it.id).personKey.takeIf { k -> k in grouped } }.distinct()
            val person = persons.singleOrNull()
            if (person != null && same.all { it.off == off }) {
                track.person = person
            } else if (gone.any { o -> o.id in compared && p.any { (f, b) -> o.shown[f]?.let { meet(it, b) } == true } }) {
                compared += id
            }
            tracks += track
        }
        val brought = keepOn(wasOn)
        // Pairs kept apart by hand stay apart.
        for (pr in apart.toList()) {
            val x = (pr shr 32).toInt()
            val y = pr.toInt()
            for (a in heirs[x] ?: listOf(x)) for (b in heirs[y] ?: listOf(y)) if (a != b) apart += pair(a, b)
        }
        if (after != null) detection = after
        changed()
        return RerunMerge.Result(plan.add.size + brought, plan.removeIds.size)
    }

    /**
     * A frame a blur that was on covered never comes back turned off: where only a turned-off blur is there now, the old box
     * stays, on, as a blur of its own. Returns how many came back.
     */
    private fun keepOn(wasOn: List<TreeMap<Int, Box>>): Int {
        fun own(t: EditTrack, i: Int): Box? = if (i < t.start || i > t.end) null else rawBox(t, i)?.let { Box(it.cx, it.cy, it.w * t.scale, it.h * t.scale) }
        fun covers(t: EditTrack, i: Int, b: Box) = (listOfNotNull(own(t, i)) + (if (trimmedOff(t, i)) emptyList() else t.guess.mapNotNull { r -> r[i]?.let { sized(t, i, it) } }))
            .any { Geometry.iou(it, b) > DetectTuning.SAME_FACE_IOU }
        var count = 0
        for (old in wasOn) {
            var run = TreeMap<Int, Box>()
            var prev = Int.MIN_VALUE
            fun close() {
                if (run.isEmpty()) return
                tracks += EditTrack(nextId++, false, run, run.firstKey(), run.lastKey())
                count++
                run = TreeMap()
            }
            for ((i, b) in old) {
                val back = tracks.none { !it.off && covers(it, i, b) } && tracks.any { it.off && covers(it, i, b) }
                if (!back || i != prev + 1) close()
                if (back) {
                    run[i] = b
                    prev = i
                }
            }
            close()
        }
        return count
    }

    private fun meet(a: Box, b: Box) = abs(a.cx - b.cx) * 2 < a.w + b.w && abs(a.cy - b.cy) * 2 < a.h + b.h

    /**
     * The detection becomes [after] with no undo step (an Add that changed no blurs). For Add it goes into every undo and redo step too
     * (never weaker than [after]), so no undo or redo brings back weaker flags and a notice.
     */
    fun raiseDetection(after: RerunMerge.Detection, mode: RerunMode) {
        detection = after
        if (mode != RerunMode.ADD) return
        for (s in undo + redo) {
            val d = s.detection ?: continue
            s.detection = RerunMerge.Detection(RerunMerge.detectAfter(d.mode, after.mode, RerunMode.ADD), max(d.sensitivity, after.sensitivity))
        }
    }

    /** How many undo steps there are (a message with "Undo" stays only while this is what it was). */
    val undoDepth get() = undo.size

    /**
     * The first face detection of a video opened without one comes in: [fresh] is the model of what it found. Everything edited so far
     * stays, as it is now (subtitles, bleeps, sounds, cuts and the blurs placed by hand, which keep their numbers), next to the faces
     * found. With the same frames as before it is one undo step: undoing it goes back to "faces not searched". With other frames (the
     * video decodes differently) the hand-made blurs are moved to their moments and the history starts again.
     */
    fun takeDetection(fresh: EditModel, ran: RerunMerge.Detection? = null) {
        val same = sameFrames(times, fresh.times, fps)
        val before = current()
        // (A blur the person changed, followed again for one, stays too: a detection only ever adds to the person's work.)
        val own = tracks.filter { it.manual || it.edited }
        val manual = if (same) own else own.map { remapTrack(it, times, fresh.times, it.id) }
        var next = nextId
        val found = fresh.tracks.map { t -> EditTrack(next++, false, TreeMap(t.path), t.start, t.end, guess = t.guess, piece = t.piece) }
        times = fresh.times
        cuts = fresh.cuts
        aspect = fresh.aspect
        dets = fresh.dets
        fps = fresh.fps
        offX = fresh.offX
        offY = fresh.offY
        shot = fresh.shot
        shotStarts = fresh.shotStarts
        tracks.clear()
        tracks += found
        tracks += manual
        nextId = next
        if (same) {
            undo.addLast(before)
            while (undo.size > MAX_UNDO) undo.removeFirst()
        } else {
            undo.clear()
        }
        redo.clear()
        searched = true
        // What ran is part of this state from now on: every later step, undo and redo carries it, so a fast or selfie
        // detection's faces never come back without their notice.
        if (ran != null) detection = ran
        changed()
    }

    // ------------------------------------------------------------------ edits

    /**
     * How the faces were found (mode and sensitivity), kept with the undo steps: a re-run changes it, and undoing the re-run puts
     * the old one back with the blurs (the editor copies it to the project's settings). Null until a re-run sets it.
     */
    var detection: RerunMerge.Detection? = null

    /**
     * The detection the settings must say after an undo or a redo: none where faces were not searched (the person's choice for
     * the next detection stands).
     */
    val detectionToShow: RerunMerge.Detection? get() = if (searched) detection else null

    private fun current() = Snap(tracks.map { it.copy() }, cues.map { it.copy() }, TreeMap(bleeps), sfx.map { it.copy() }, TreeMap(removed), detection, words.toList(), apart.toSet(), searched)

    private fun snapshot() = push(current())

    /** While true ([saveThen]), the steps inside make no undo steps of their own. */
    private var grouped = false

    /** One undo step back to [was] (taken before the change). */
    private fun push(was: Snap) {
        if (grouped) return
        undo.addLast(was)
        while (undo.size > MAX_UNDO) undo.removeFirst()
        redo.clear()
    }

    /** A copy of everything edited, for saving. */
    fun exportState() = EditState(
        tracks.map { it.copy() }, cues.map { it.copy() },
        bleeps.map { (a, b) -> longArrayOf(a, b) }, nextId, nextCueId, sfx.map { it.copy() },
        removed.map { (a, b) -> longArrayOf(a, b) }, words.toList(),
        apart.map { intArrayOf((it shr 32).toInt(), it.toInt()) },
    )

    /** Puts back a saved state (no undo history). */
    fun restore(st: EditState) {
        tracks.clear()
        tracks += st.tracks
        cues.clear()
        cues += st.cues.sortedBy { it.startMs }
        // A project saved before collapsed word times were mended (or one with words nobody mended): its words are, and a bleep
        // that covered such a word grows to the mended word. Nothing changes in a project that is mended already.
        val bl = com.elad.faceblur.subs.WordTimes.repairSaved(cues, st.bleeps)
        bleeps.clear()
        for (b in bl) if (b.size == 2 && b[1] > b[0]) bleeps[b[0]] = b[1]
        words.clear()
        wordsReplaced = true
        st.words?.let { words += it }
        // A project saved before the words were kept: each subtitle gets its words once, from its own (mended) word times (as the web's migrateCues).
        for (c in cues) if (c.wi == null || st.words == null) ownWords(c)
        nextId = max(st.nextId, (tracks.maxOfOrNull { it.id } ?: 0) + 1)
        nextCueId = max(st.nextCueId, (cues.maxOfOrNull { max(it.id, it.group) } ?: 0) + 1)
        sfx.clear()
        sfx += st.sfx.sortedBy { it.startMs }
        nextSfxId = (sfx.maxOfOrNull { it.id } ?: 0) + 1
        removed.clear()
        for (r in st.removed) if (r.size == 2 && r[1] > r[0]) removed[r[0]] = r[1]
        apart.clear()
        for (p in st.apart) if (p.size == 2) apart += pair(p[0], p[1])
        undo.clear()
        redo.clear()
        changed()
    }

    /**
     * Called after every edit, so a drag that trims a blur over its person's other stretch splits the person at once (the drag's own
     * frames are the model's too: nothing is left for a later save to find). Only labels change, never what a blur covers.
     */
    private fun changed() {
        splitClashingPeople()
        version++
        dirty()
        // An approval holds only for exactly what it was given for: the first change of any of it takes it away, for good.
        if (cues.any { it.ok != null }) {
            val keys = bleepedKeys()
            for (c in cues) if (c.ok != null && !holds(c, keys)) {
                c.ok = null
            }
        }
    }

    /** Puts [c]'s spoken words in the recording's list (timed by [Subtitles.timedWords]) and makes them its own ([Cue.wi]). */
    private fun ownWords(c: Cue) {
        val toks = Subtitles.words(c.srcText)
        val timed = Subtitles.timedWords(c)
        c.wi = toks.indices.map { i -> words += SpokenWord(toks[i], timed[i]); words.lastIndex }
    }

    /** The words some subtitle holds. */
    private fun ownedWords(): Set<Int> = cues.flatMapTo(HashSet()) { it.wi.orEmpty() }

    /**
     * The bleeped words (by their times; see [Subtitles.judgeCoversWord]), those in no subtitle and what the recording says of the bleeped
     * words ([Align.Said], without the words cut out of the video), for [analysis]; kept until the next change. [stamp] stays while
     * they stay the same, so what was worked out for a subtitle (see [analysis]) stays good through the many changes that touch none of it.
     * [off]: the bleeped words only subtitles off screen hold ([Align.offScreen]). [over]: what overlapping subtitles add ([Align.overDrawn]).
     */
    private class Ctx(val bleeped: Set<Int>, val orphans: List<Int>, val off: List<Int>, val over: List<Align.Over>, val said: Align.Said, val stamp: Int)
    private var ctxVersion = -1
    private var ctxStamp = 0
    /** The word list was replaced since [ctx] last looked: what was worked out for a subtitle is no longer good, even when the bleeped words and the texts look the same. */
    private var wordsReplaced = false
    private var ctxValue = Ctx(emptySet(), emptyList(), emptyList(), emptyList(), Align.Said.EMPTY, 0)
    /** What was worked out of the subtitles is no longer good. */
    private fun dirty() {
        ctxVersion = -1
        keysDirty = true
    }

    private fun ctx(): Ctx {
        if (ctxVersion != version) {
            val b = if (bleeps.isEmpty()) emptySet() else words.indices.filterTo(HashSet()) { Subtitles.judgeCoversWord(bleeps, words[it].t) }
            val owned = HashSet<Int>()
            for (c in cues) c.wi?.let { owned += it }
            val orphans = Align.orphansOf(owned, b)
            // (In the list's order: where lines overlap, the preview and the burn-in draw the first one that has the time.)
            val parts = cues.map { Align.Part(it.srcText, it.wi.orEmpty(), it.startMs, it.endMs) }
            val off = Align.offScreen(parts, b, words)
            val over = Align.overDrawn(parts, b, words)
            val said = if (b.isEmpty()) Align.Said.EMPTY else Align.saidOf(words, b) { k -> removed.isNotEmpty() && cutCovers(words[k].t.rawStartMs, max(words[k].t.rawEndMs, words[k].t.rawStartMs + 80)) }
            val old = ctxValue
            ctxValue = if (!wordsReplaced && old.bleeped == b && old.orphans == orphans && old.off == off && old.over == over && old.said == said) Ctx(old.bleeped, old.orphans, old.off, old.over, old.said, old.stamp) else Ctx(b, orphans, off, over, said, ++ctxStamp)
            wordsReplaced = false
            ctxVersion = version
        }
        return ctxValue
    }

    /** What [analysis] worked out for a subtitle, good while its text, words and times and the [Ctx] stay as they were. */
    private class Memo(val stamp: Int, val text: String, val wi: List<Int>?, val startMs: Long, val endMs: Long, val result: Align.Analysis)
    private val memo = HashMap<Int, Memo>()

    fun undo(): Boolean {
        val u = undo.removeLastOrNull() ?: return false
        redo.addLast(current())
        put(u)
        return true
    }

    /** Puts back the last change undone. */
    fun redo(): Boolean {
        val r = redo.removeLastOrNull() ?: return false
        undo.addLast(current())
        put(r)
        return true
    }

    private fun put(u: Snap) {
        tracks.clear()
        tracks += u.tracks
        cues.clear()
        cues += u.cues
        words.clear()
        wordsReplaced = true
        words += u.words
        bleeps.clear()
        bleeps.putAll(u.bleeps)
        sfx.clear()
        sfx += u.sfx
        removed.clear()
        removed.putAll(u.removed)
        if (u.detection != null) detection = u.detection
        searched = u.searched
        apart.clear()
        apart += u.apart
        changed()
    }

    // ------------------------------------------------------------------ sound effects

    fun sfxClip(id: Int): SfxClip? = sfx.firstOrNull { it.id == id }

    /** A sound effect at [ms]; returns its id. */
    fun addSfx(sound: String, ms: Long, durMs: Long): Int {
        snapshot()
        val c = SfxClip(nextSfxId++, sound, max(0L, ms), max(1L, durMs))
        sfx += c
        sfx.sortBy { it.startMs }
        changed()
        return c.id
    }

    /** Moves a sound effect (one undo step). */
    fun placeSfx(id: Int, ms: Long) {
        val c = sfxClip(id) ?: return
        snapshot()
        c.startMs = max(0L, ms)
        sfx.sortBy { it.startMs }
        changed()
    }

    /** Moves a sound effect while dragging; no undo snapshot (see [beginGesture]). */
    fun dragSfx(id: Int, ms: Long) {
        val c = sfxClip(id) ?: return
        c.startMs = max(0L, ms)
        sfx.sortBy { it.startMs }
        changed()
    }

    fun setSfxGain(id: Int, gain: Float) {
        val c = sfxClip(id) ?: return
        snapshot()
        c.gain = gain.coerceIn(0f, 2f)
        changed()
    }

    fun deleteSfx(id: Int) {
        val c = sfxClip(id) ?: return
        snapshot()
        sfx.remove(c)
        changed()
    }

    // ------------------------------------------------------------------ speakers, bleeps

    /** Sets who says a subtitle; [wholeSentence]: every subtitle split from the same sentence. */
    fun setSpeaker(id: Int, speaker: Int, wholeSentence: Boolean = false) {
        val c = cue(id) ?: return
        val s = speaker.coerceIn(0, Speakers.MAX)
        val targets = if (wholeSentence) cues.filter { it.group == c.group } else listOf(c)
        if (targets.all { it.speaker == s }) return
        snapshot()
        for (t in targets) t.speaker = s
        changed()
    }

    /** Speakers for many subtitles at once (automatic detection): id -> speaker. One undo step. */
    fun setSpeakers(map: Map<Int, Int>) {
        if (map.isEmpty()) return
        snapshot()
        for (c in cues) map[c.id]?.let { c.speaker = it.coerceIn(0, Speakers.MAX) }
        changed()
    }

    /**
     * What a subtitle's text says of the bleeped words ([Align.analyse], the web's `analyse`): the words of the recording that are
     * bleeped (judged by their times, [Subtitles.judgeCoversWord]) are masked in the subtitle that holds them, by the alignment of
     * its text to its words ([Cue.wi]); the bleeped words no subtitle holds count by their text where they start inside it.
     */
    fun analysis(c: Cue): Align.Analysis {
        if (bleeps.isEmpty()) return Align.Analysis(emptyList(), emptySet(), false, emptySet())
        val x = ctx()
        val m = memo[c.id]
        if (m != null && m.stamp == x.stamp && m.startMs == c.startMs && m.endMs == c.endMs && m.text == c.srcText && m.wi == c.wi) return m.result
        val r = Align.analyse(c.srcText, c.wi.orEmpty(), c.startMs, c.endMs, words, x.bleeped, x.orphans, x.said, x.off, x.over)
        if (memo.size > 20_000) memo.clear()
        memo[c.id] = Memo(x.stamp, c.srcText, c.wi?.toList(), c.startMs, c.endMs, r)
        return r
    }

    /** Spoken words (tokens) of [c] that its subtitle hides: the ones that go with a bleeped word, and those that say what one said (indices). */
    fun bleepedWords(c: Cue): Set<Int> = analysis(c).masked

    /** Spoken words (tokens) of [c] that go with a word bleeped in the sound (what the chips show; indices). */
    fun soundBleepedWords(c: Cue): Set<Int> = analysis(c).sound

    /** The recording's words that are bleeped in the sound (indices into [words]). */
    fun bleepedSet(): Set<Int> = ctx().bleeped

    /**
     * Subtitles that may show a bleeped word (the web's mask warning): one of its bleeped words is in no token of its text or only in
     * a respelling of it, or the count rule holds ([Align.analyse]'s `warn`). Exporting asks first (the editor's alert and the export
     * sheet's footer).
     */
    fun maskWarned(): List<Cue> {
        if (bleeps.isEmpty()) return emptyList()
        return cues.filter { analysis(it).warn }
    }

    /** The word of the recording that token [i] of [c]'s text goes with (its place in [words]), or null: a token the user added. */
    fun wordOfToken(c: Cue, i: Int): Int? {
        val toks = Align.tokensOf(c.srcText)
        if (i !in toks.indices) return null
        val wi = c.wi.orEmpty()
        val q = Align.alignCue(toks.map { it.t }, wi, words).tok[i]
        return if (q >= 0) wi[q] else null
    }

    /**
     * Bleeps the word that spoken word (token) [i] of subtitle [id] goes with out of the sound, or puts it back. Returns whether it's
     * bleeped now. A token that goes with no word (the user added it) has no sound to bleep: nothing happens.
     */
    fun toggleBleep(id: Int, i: Int): Boolean {
        val c = cue(id) ?: return false
        val k = wordOfToken(c, i) ?: return false
        return toggleBleepWord(k)
    }

    /**
     * Bleeps the recording's word [k] out of the sound, or puts it back (one undo step). Returns whether it's bleeped now:
     * a word that a neighbour's bleep covers stays bleeped.
     */
    fun toggleBleepWord(k: Int): Boolean {
        val w = words.getOrNull(k)?.t ?: return false
        // Whether it is bleeped goes by the word's own (mended) time; what a bleep covers is more (see [Subtitles.bleepSpanMsOf]).
        val (a, b) = Subtitles.bleepSpanMsOf(w)
        if (b <= a) return false
        val was = current()
        val before = shownNow()
        if (!Subtitles.judgeCoversWord(bleeps, w)) addBleepOf(a, b) else removeBleepOf(k)
        // A word only a neighbour's bleep covers: the tap changes nothing, so it makes no undo step and keeps the redo.
        if (bleeps == was.bleeps) return Subtitles.judgeCoversWord(bleeps, w)
        push(was)
        afterBleeps(before)
        changed()
        // What it is now: a word whose neighbour's bleep covers it is still bleeped after its own tap.
        return Subtitles.judgeCoversWord(bleeps, w)
    }

    /** Takes the bleeps of the words [ks] off in one undo step (the bleeped words that no subtitle holds: "remove these bleeps"). */
    fun unbleepWords(ks: List<Int>) {
        val on = ks.filter { k -> words.getOrNull(k)?.let { Subtitles.judgeCoversWord(bleeps, it.t) } == true }
        if (on.isEmpty()) return
        val was = current()
        val before = shownNow()
        for (k in on) if (Subtitles.judgeCoversWord(bleeps, words[k].t)) removeBleepOf(k)
        if (bleeps == was.bleeps) return
        push(was)
        afterBleeps(before)
        changed()
    }

    /** The bleeped words that no subtitle holds (their places in [words]): they stay bleeped in the sound. */
    fun orphanWords(): List<Int> = if (bleeps.isEmpty()) emptyList() else ctx().orphans.sorted()

    private fun addBleepOf(a: Long, b: Long) {
        // Merge with stretches it touches (or nearly: one beep over neighbouring words).
        var s = a
        var e = b
        val hit = bleeps.entries.filter { (x, y) -> x <= e + BLEEP_JOIN_MS && y >= s - BLEEP_JOIN_MS }
        for ((x, y) in hit) {
            s = min(s, x)
            e = max(e, y)
            bleeps.remove(x)
        }
        bleeps[s] = e
    }

    private fun removeBleepOf(k: Int) {
        val w = words[k].t
        val (a, b) = Subtitles.bleepSpanMsOf(w)
        // What comes out is the word's bleep span and the time the old bleep was made from (a bleep kept across a re-run with DTW times starts before the DTW span).
        val wa = w.startMs
        val wb = max(w.endMs, w.startMs + 80)
        val ua = min(a, wa)
        val ub = max(b, wb)
        // The other words that are bleeped now: their whole bleep span is under the bleeps already (a word covered only by this
        // word's bleep is not kept). "Bleeped" is as the editor counts it (Subtitles.judgeCoversWord).
        val old = bleeps.entries.map { it.key to it.value }
        fun under(x: Long, y: Long) = old.fold(0L) { n, (s0, e0) -> n + max(0L, min(e0, y) - max(s0, x)) } >= y - x
        // Words in no subtitle with the very same stretch are the same sound: they don't keep each other (none could ever be restored).
        val orphans = ctx().orphans
        val twins = if (k in orphans) orphans.filter { Subtitles.bleepSpanMsOf(words[it].t) == (a to b) }.toSet() else emptySet()
        val keep = words.indices.filter { it != k && it !in twins }.map { words[it].t }
            // A word with a trusted DTW span is kept when the editor counts it as bleeped (90% of its span under the bleeps); the others as on develop: their whole span.
            .filter { t -> if (t.dtwTrusted && t.dtwStartMs >= 0 && t.dtwEndMs > t.dtwStartMs) Subtitles.judgeCoversWord(bleeps, t) else Subtitles.bleepSpanMsOf(t).let { (x, y) -> under(x, y) } }
            .map { Subtitles.bleepSpanMsOf(it) }
        // Take all this word's bleep out of every stretch, then give every kept word back its own, only where it was bleeped before
        // (so un-bleeping never adds sound): a word is never un-bleeped by another's toggle. A word bleeped only because a
        // neighbour's bleep covers it stays so, and the tap does not change it.
        val hit = bleeps.entries.filter { (x, y) -> x < ub && y > ua }.map { it.key to it.value }
        for ((x, y) in hit) {
            bleeps.remove(x)
            if (x < ua) bleeps[x] = ua
            if (y > ub) bleeps[ub] = y
        }
        for ((x, y) in keep) for ((s0, e0) in old) addBleepPiece(max(x, s0), min(y, e0))
    }

    /** Adds the stretch [a, b) to the bleeps, joined with those it overlaps or touches. */
    private fun addBleepPiece(a: Long, b: Long) {
        if (b <= a) return
        var s = a
        var e = b
        for ((x, y) in bleeps.entries.filter { (x, y) -> x <= e && y >= s }.map { it.key to it.value }) { s = min(s, x); e = max(e, y); bleeps.remove(x) }
        bleeps[s] = e
    }

    /**
     * The spoken text of [c]'s whole sentence (its group) as it shows: with [maskWords], the
     * bleeped words are masked (****). A translation is made from this text.
     */
    fun maskedSentence(c: Cue, maskWords: Boolean): String =
        cues.filter { it.group == c.group }.sortedBy { it.startMs }.mapNotNull { cc ->
            val hide = if (maskWords) bleepedWords(cc) else emptySet()
            (if (hide.isEmpty()) cc.srcText else Subtitles.mask(cc.srcText, hide)).trim().takeIf { it.isNotEmpty() }
        }.joinToString(" ")

    /**
     * Whether a spoken word of [c]'s sentence is cut out of the video. Its translation can't be cut
     * to match (the translation is not aligned to the words), so the translation is not exported.
     */
    fun cutInSentence(c: Cue): Boolean {
        if (removed.isEmpty()) return false
        val cm = cutMap()
        return cues.any { it.group == c.group && cutOf(it, cm)?.gone?.isNotEmpty() == true }
    }

    /** Which tokens of [c]'s text are cut out of the video, and which of its words went with them (null: none; see [Align.cutTokens]). */
    private fun cutOf(c: Cue, cm: CutMap): Align.Gone? =
        Align.cutTokens(Align.tokensOf(c.srcText).map { it.t }, c.wi.orEmpty(), c.startMs, c.endMs, words, cm)

    /**
     * Whether [c]'s translation may show. With no bleep in the video, or with the words shown as said
     * ([maskWords] false), any translation does. Else only one made from exactly the masked text of its
     * sentence that shows now, or one the person checked and approved as it is ([approved]): any other could carry
     * a bleeped word (an old translation, one typed by hand, or the text edited, split off or deleted since), also
     * when no word of the sentence is masked any more. So it is hidden, not deleted. The web app's `trVisible`.
     */
    fun translationShown(c: Cue, maskWords: Boolean): Boolean =
        !maskWords || (bleeps.isEmpty() && !staleStars(c)) || c.trm == maskedSentence(c, maskWords) || approved(c)

    /**
     * Stars of a bleep that is gone: a translation made from a masked text (or waiting to be made again) that still has them, for a
     * sentence that has none. It does not show.
     */
    private fun staleStars(c: Cue): Boolean = "*" in c.otherText && (c.trm?.contains(MASK) == true || c.pend == PEND_TRANSLATE) &&
        MASK !in maskedSentence(c, true)

    /**
     * The bleeped words of the whole video as an approval records them: every word a bleep covers (a neighbour's included), and what
     * any subtitle hides as one (so a bleeped word whose text was edited counts as a word of its own). Null: a bleeped word's text
     * isn't known (a bleep over no word too), and nothing can be approved. The web app's `bleepedKeys`.
     */
    private fun bleepedKeys(): Set<String>? {
        // Asked for every approved line on every draw: worked out once per change.
        if (keysVersion != version || keysDirty) {
            keysValue = workOutBleepedKeys()
            keysVersion = version
            keysDirty = false
        }
        return keysValue
    }

    private var keysValue: Set<String>? = null
    private var keysVersion = -1
    private var keysDirty = true

    private fun workOutBleepedKeys(): Set<String>? {
        if (bleeps.isEmpty()) return emptySet()
        val bleeped = bleepedSet()
        if (bleeped.any { words[it].text.isBlank() }) return null
        val spans = bleeped.map { Subtitles.bleepSpanMsOf(words[it].t) }
        if (bleeps.entries.any { (a, b) -> spans.none { (x, y) -> x < b && y > a } }) return null
        val keys = sortedSetOf<String>()
        for (k in bleeped) keys += Align.keyOf(words[k].text)
        for (c in cues) {
            val hidden = bleepedWords(c)
            if (hidden.isEmpty()) continue
            val tokens = Subtitles.words(c.srcText)
            for (i in hidden) tokens.getOrNull(i)?.let { keys += Align.keyOf(it) }
        }
        return keys
    }

    /** What an approval holds only for exactly: [c]'s sentence's masked text, its own text, the sentence's translations, and what is bleeped in the sentence. */
    private fun approvalOwn(c: Cue): List<String> {
        val group = cues.filter { it.group == c.group }.sortedBy { it.startMs }
        val from = group.minOfOrNull { it.startMs } ?: c.startMs
        val to = group.maxOfOrNull { it.endMs } ?: c.endMs
        val bleeped = bleepedSet()
        val words = group.flatMap { it.wi.orEmpty() }.filter { it in bleeped }.distinct().sorted()
        val over = bleeps.entries.filter { (a, b) -> a < to && b > from }.map { "${it.key}-${it.value}" }
        return listOf(maskedSentence(c, true), c.srcText, c.otherText, group.joinToString("\n") { it.otherText }, words.joinToString(","), over.joinToString(","))
    }

    /**
     * What an approval of [c]'s translation is given for: what is its own ([approvalOwn]) and the bleeped words of the whole video
     * ([bleepedKeys]). Empty when there is nothing it can be given for.
     */
    fun approvalStamp(c: Cue): String {
        val keys = bleepedKeys() ?: return ""
        return (approvalOwn(c) + keys.joinToString("\u0002")).joinToString("\u0001")
    }

    /**
     * Whether [c]'s approval still holds: what is its own is as it was, and every word bleeped now anywhere in the video ([keys]) was
     * bleeped when it was given (so a bleep removed, or one more of the same word, keeps it, and any other new word voids it).
     */
    private fun holds(c: Cue, keys: Set<String>? = bleepedKeys()): Boolean {
        val was = c.ok?.split("\u0001") ?: return false
        if (keys == null || was.size != 7 || was.subList(0, 6) != approvalOwn(c)) return false
        return was[6].split("\u0002").toSet().containsAll(keys)
    }

    /** Whether [c]'s translation says a bleeped word of the video as text: such a one can't be approved. */
    fun translationSaysBleeped(c: Cue): Boolean = c.otherText.isNotBlank() && Align.says(c.otherText, words, bleepedSet())

    /** Whether the person approved [c]'s translation and nothing it was approved for has changed since. */
    private fun approved(c: Cue): Boolean {
        val own = cue(c.id) ?: return false
        return own.ok != null && holds(own) && !translationSaysBleeped(own)
    }

    /** "I checked, show it": approves [id]'s hidden translation as it is now (one undo step). False: there is nothing to approve. */
    fun approveTranslation(id: Int, maskWords: Boolean): Boolean {
        val c = cue(id) ?: return false
        if (c.otherText.isBlank() || translationShown(c, maskWords) || translationSaysBleeped(c)) return false
        val stamp = approvalStamp(c)
        if (stamp.isEmpty()) return false
        snapshot()
        c.ok = stamp
        for (o in cues) if (o.group == c.group) o.pend = 0
        changed()
        return true
    }

    // ------------------------------------------------------------------ translations when the bleeps change

    /** What each sentence's translation was before the bleeps change: whether it showed, its masked text, what waited. */
    private class Before(val shown: Boolean, val source: String, val pend: Int)

    private fun shownNow(): Map<Int, Before> = sentences().filter { cs -> cs.any { it.otherText.isNotBlank() } }.associate { cs ->
        val pend = cs.maxOf { it.pend }
        cs.first().group to Before(pend == 0 && cs.all { it.otherText.isBlank() || translationShown(it, true) }, maskedSentence(cs.first(), true), pend)
    }

    /**
     * The bleeps changed (inside the change's undo step): a translation that showed comes back at once where one was made for the
     * masked text the sentence has now; else, where the sentence's own masked text changed, it waits to be translated again. Any
     * other that may not show waits for the person's approval, hidden. The web app's `afterBleeps`.
     */
    private fun afterBleeps(before: Map<Int, Before>) {
        dirty()
        val persian = persianDocument()
        for (cs in sentences()) {
            val was = before[cs.first().group] ?: continue
            if (was.shown) for (c in cs) c.kept = (c.kept.filter { it.src != was.source } + Cue.Kept(was.source, c.otherText, c.trm, c.ok)).takeLast(KEPT_MAX)
            val source = maskedSentence(cs.first(), true)
            val stale = MASK !in source && cs.any { "**" in it.otherText && (it.trm?.contains(MASK) == true || MASK in was.source) }
            val outdated = stale || cs.any { it.trm?.contains(MASK) == true && it.trm != source }
            fun allShown() = cs.all { it.otherText.isBlank() || translationShown(it, true) }
            if (!outdated && allShown()) {
                cs.forEach { it.pend = 0 }
                continue
            }
            // What a person wrote stays theirs: nothing kept from before takes its place. After an un-bleep it is asked about;
            // else it is made again from the masked text, which is said.
            val byHand = cs.any { it.otherText.isNotBlank() && it.trm == null }
            val mine = byHand && was.pend == 0 && cs.none { "**" in it.otherText } && onlyUnmasked(was.source, source)
            // Only when the sentence's text is another one now: with the same text what is there stays (a correction typed since).
            // Nor does one that was made from an older text and would be hidden: it is made again instead.
            val back = cs.map { c ->
                c.kept.lastOrNull { it.src == source }?.takeIf { (!byHand || it.tr == c.otherText) && (bleeps.isEmpty() || it.trm == null || it.trm == source) }
            }
            if ((source != was.source || stale) && back.all { it != null }) {
                for ((c, k) in cs.zip(back)) {
                    c.setOther(k!!.tr)
                    c.trm = k.trm
                    // An approval does not come back with it: it is asked again.
                    c.ok = null
                    c.pend = 0
                }
                dirty()
                continue
            }
            // Hidden before the change too: it stays as it was.
            if (!was.shown && was.pend == 0 && !stale) continue
            // Made again only when the sentence's own text is another one now (or it waited already), or when it showed and is the
            // translator's from an older text (the words were corrected since): what a person wrote on another line stays, hidden
            // until they approve it.
            val older = was.shown && cs.all { it.trm != null } && cs.any { it.trm != source }
            val again = !mine && (source != was.source || stale || older || was.pend != 0)
            val pend = if (again && autoTranslatable(cs, persian)) PEND_TRANSLATE else 0
            cs.forEach { it.pend = pend }
        }
    }

    /**
     * Whether a sentence may be sent to the translator by itself: never Persian, not even a line that only looks Persian (the
     * button takes it for Arabic unless the whole document is Persian), except where the speech was heard as Arabic.
     */
    private fun autoTranslatable(cs: List<Cue>, persian: Boolean): Boolean {
        val first = cs.first()
        val spoken = cs.joinToString(" ") { it.srcText }.trim()
        return spoken.isNotEmpty() && SubLanguages.translatesFrom(first.src, spoken, persian) &&
            (first.src == SubLanguages.ARABIC || SubLanguages.scriptLang(spoken) != SubLanguages.OLD_PERSIAN)
    }

    /** Whether [now] is [was] with some of its masked words said again, and nothing else masked or changed. */
    private fun onlyUnmasked(was: String, now: String): Boolean {
        fun masks(s: String) = s.split(MASK).size
        if (masks(now) >= masks(was)) return false
        val m = Regex(was.split(MASK).joinToString("(.*?)") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL).matchEntire(now)
        return m != null && m.groupValues.drop(1).none { MASK in it }
    }

    /**
     * After the subtitles were cut or joined anew: a sentence that was waiting for its translation goes on waiting, so that
     * nothing stays hidden with nothing queued. [waiting]: what [waitingNow] said before.
     */
    private fun requeue(waiting: List<Pair<Set<Int>, Before>>) {
        if (waiting.isEmpty()) return
        dirty()
        val persian = persianDocument()
        for (cs in sentences()) {
            val words = cs.flatMap { it.wi.orEmpty() }.toSet()
            val was = waiting.filter { (held, _) -> held.any { it in words } }.map { it.second }
            if (was.isEmpty() || cs.none { it.otherText.isNotBlank() }) continue
            if (cs.all { it.otherText.isBlank() || translationShown(it, true) }) continue
            val pend = if (autoTranslatable(cs, persian)) PEND_TRANSLATE else 0
            cs.forEach { it.pend = pend }
        }
    }

    /** The waiting sentences, each by the recording's words it holds. */
    private fun waitingNow(): List<Pair<Set<Int>, Before>> = sentences().filter { cs -> cs.any { it.pend != 0 } }.map { cs ->
        cs.flatMap { it.wi.orEmpty() }.toSet() to Before(false, maskedSentence(cs.first(), true), cs.maxOf { it.pend })
    }

    /** A sentence of the automatic work: [source] masked, the translation it had ([other]), whether a person wrote that. */
    class AutoItem(val job: TranslationJob, val byHand: Boolean)

    /** What waits since the bleeps changed: the sentences to translate again, from their masked text only. */
    fun autoWork(maskWords: Boolean): List<AutoItem> {
        if (!maskWords) return emptyList()
        val persian = persianDocument()
        // (Asked again of the text as it is now: Persian typed during the wait is not sent.)
        return sentences().filter { cs -> cs.any { it.pend == PEND_TRANSLATE } && autoTranslatable(cs, persian) }.mapNotNull { cs ->
            val job = jobOf(cs, persian, true) ?: return@mapNotNull null
            AutoItem(job, byHand = job.other.isNotBlank() && cs.any { it.otherText.isNotBlank() && it.trm == null })
        }
    }

    /** The translation of [item] arrived (empty: there is none): it goes in if the sentence still waits for exactly it. No undo step. */
    fun arrived(item: AutoItem, translated: String): Boolean {
        val cs = sentence(item.job.group)
        if (cs.none { it.pend == PEND_TRANSLATE } || !fits(item.job, true)) return false
        cs.forEach { it.pend = 0 }
        if (translated.isBlank()) {
            changed()
            return false
        }
        cs.forEach { it.ok = null }
        fillGroup(item.job.group, translated, intoEnglish = item.job.pair.first.isNotBlank(), source = item.job.source)
        return true
    }

    /** Gives up on what waits (no engine could do it, or it failed): the translations stay hidden, as without this. */
    fun stopWaiting(groups: Collection<Int>) {
        var any = false
        for (c in cues) if (c.group in groups && c.pend != 0) {
            c.pend = 0
            any = true
        }
        if (any) changed()
    }

    /**
     * A sentence to translate: (spoken-side text, English-side text) of which one is empty, its spoken
     * language, and the masked text it is made from. [overwrites]: it replaces a translation that is there.
     */
    class TranslationJob(
        val group: Int,
        val pair: Pair<String, String>,
        val src: String,
        val source: String?,
        val overwrites: Boolean = false,
        /** The translation the sentence had when the job was made (empty, or a hidden one). */
        val other: String = "",
    )

    fun persianDocument() = SubLanguages.persianDocument(cues.map { it.src }, cues.map { it.he.ifBlank { it.en } })

    /** Whether [c] is Persian from an older version, which is never translated (the panel says so). */
    fun isPersian(c: Cue, document: Boolean = persianDocument()) = !SubLanguages.translatesFrom(c.src, c.he.ifBlank { c.en }, document)

    /**
     * What needs translating: the sentences with a spoken text and no translation, and those whose
     * translation is hidden because of a bleep, in any of their subtitles (see [translationShown]).
     * The text to translate is the masked one, so a bleeped word never reaches the translator. A
     * sentence with only a translation and no spoken text is left alone.
     */
    fun translationJobs(maskWords: Boolean): List<TranslationJob> {
        val persian = persianDocument()
        return sentences().mapNotNull { cs ->
            val job = jobOf(cs, persian, maskWords) ?: return@mapNotNull null
            job.takeIf { it.other.isBlank() || cs.any { c -> !translationShown(c, maskWords) } }
        }
    }

    private fun sentences(): Collection<List<Cue>> {
        val groups = LinkedHashMap<Int, MutableList<Cue>>()
        for (c in cues.sortedBy { it.startMs }) groups.getOrPut(c.group) { ArrayList() } += c
        return groups.values
    }

    private fun sentence(group: Int) = cues.filter { it.group == group }.sortedBy { it.startMs }

    private fun englishSpoken(first: Cue) = first.src == "en" || (first.src == "" && first.he.isBlank())

    /** The job of the sentence [cs] whatever translation it has; null: no spoken text, or one that isn't translated. */
    private fun jobOf(cs: List<Cue>, persian: Boolean, maskWords: Boolean): TranslationJob? {
        val first = cs.first()
        val he = cs.joinToString(" ") { it.he.trim() }.trim()
        val en = cs.joinToString(" ") { it.en.trim() }.trim()
        val english = englishSpoken(first)
        val spokenText = if (english) en else he
        val otherText = if (english) he else en
        if (spokenText.isBlank() || !SubLanguages.translatesFrom(first.src, spokenText, persian)) return null
        val masked = maskedSentence(first, maskWords)
        return TranslationJob(first.group, if (english) "" to masked else masked to "", first.src, masked, overwrites = otherText.isNotBlank(), other = otherText)
    }

    /** The job of the sentence subtitle [id] is in, whatever translation it has (null: it can't be translated). */
    fun sentenceJob(id: Int, maskWords: Boolean): TranslationJob? {
        val c = cue(id) ?: return null
        return jobOf(sentence(c.group), persianDocument(), maskWords)
    }

    /**
     * Whether "Translate" has something to do for [id]'s sentence: it has no translation, or one that was not made from exactly the
     * masked text shown now ([Cue.trm]).
     */
    fun needsTranslation(id: Int, maskWords: Boolean): Boolean {
        val job = sentenceJob(id, maskWords) ?: return false
        return job.other.isBlank() || sentence(job.group).any { it.trm != job.source }
    }

    private fun writtenIn(text: String) = SubLanguages.scriptLang(text).let { if (it == SubLanguages.OLD_PERSIAN) SubLanguages.ARABIC else it }

    /** The language [job]'s sentence is spoken in. */
    fun sourceLanguage(job: TranslationJob): String = if (SubLanguages.translatable(job.src)) job.src
        else writtenIn(sentence(job.group).firstOrNull()?.srcText.orEmpty()).ifEmpty { if (job.pair.first.isBlank()) "en" else "he" }

    /**
     * The language a single sentence is translated into: the one the other translations are in (those of sentences in the same
     * spoken language first), never the sentence's own; with none to go by, [pick] (or, for [auto], the old automatic).
     * Null: nothing is chosen, so nothing is translated.
     */
    fun translationTarget(job: TranslationJob, pick: String?, auto: Boolean = false): String? {
        val own = sentence(job.group)
        val from = sourceLanguage(job)
        fun language(c: Cue) = writtenIn(c.otherText).takeIf { c.otherText.isNotBlank() && SubLanguages.translatable(it) && it != from }
        val others = cues.filter { it.group != job.group }
        val votes = others.filter { it.src == job.src }.mapNotNull(::language)
            .ifEmpty { others.mapNotNull(::language) }
            .ifEmpty { own.mapNotNull(::language) }
        val preferred = if (auto) SubLanguages.target(from, null) else pick?.takeIf { SubLanguages.translatable(it) && it != from }
        return votes.groupingBy { it }.eachCount().entries.maxWithOrNull(compareBy<Map.Entry<String, Int>>({ it.value }, { it.key == preferred }))?.key ?: preferred
    }

    /** Whether the sentence is still what [job] was made from, with the translation it had then. */
    private fun fits(job: TranslationJob, maskWords: Boolean): Boolean {
        val cs = sentence(job.group)
        if (cs.isEmpty()) return false
        val english = job.pair.first.isBlank()
        val other = cs.joinToString(" ") { (if (english) it.he else it.en).trim() }.trim()
        return other == job.other && maskedSentence(cs.first(), maskWords) == job.source
    }

    /**
     * A translation arriving for [job]: it goes in only if the sentence is still what it was made
     * from and no translation was typed meanwhile (a pack's download can take minutes). True if it did.
     */
    fun fillIfUnchanged(job: TranslationJob, translated: String, maskWords: Boolean): Boolean {
        if (!fits(job, maskWords)) return false
        forgetKept(job.group)
        fillGroup(job.group, translated, intoEnglish = job.pair.first.isNotBlank(), source = job.source)
        return true
    }

    /** [fillIfUnchanged] as one undo step of its own (one sentence translated by its button). */
    fun fillAsStep(job: TranslationJob, translated: String, maskWords: Boolean): Boolean {
        if (!fits(job, maskWords)) return false
        snapshot()
        return fillIfUnchanged(job, translated, maskWords)
    }

    // ------------------------------------------------------------------ the line editor's draft

    /** A sentence's translation not saved yet: each subtitle's part, the masked text it was made from and its side. */
    class Fill(val source: String?, val parts: Map<Int, String>, val intoEnglish: Boolean)

    /** What a line editor with a Save button holds of subtitle [id]; [speaker] null: not changed. */
    data class LineDraft(val id: Int, val spoken: String, val translation: String, val fill: Fill? = null, val approved: String? = null, val speaker: Int? = null)

    /** The translation [translated] of [job]'s sentence, ready for a draft. */
    fun fillOf(job: TranslationJob, translated: String) =
        Fill(job.source, parts(job.group, translated), intoEnglish = job.pair.first.isNotBlank())

    private fun parts(group: Int, translated: String): Map<Int, String> {
        val cs = sentence(group)
        val parts = Subtitles.spread(Subtitles.words(translated), cs.map { Subtitles.words(it.srcText).size })
        return cs.indices.associate { cs[it].id to parts[it] }
    }

    private fun changes(d: LineDraft): Boolean {
        val c = cue(d.id) ?: return false
        return d.spoken != c.srcText || d.translation != c.otherText || d.fill != null || (d.approved != null && d.approved != c.ok) ||
            (d.speaker != null && d.speaker != c.speaker)
    }

    private fun applyDraft(d: LineDraft) {
        val c = cue(d.id) ?: return
        d.fill?.let {
            forgetKept(c.group)
            putParts(c.group, it.parts, it.intoEnglish, it.source)
        }
        // (Only what changed: a text typed over takes the translation's source away.)
        if (d.spoken != c.srcText || d.translation != c.otherText) writing(c) { c.setTexts(d.spoken, d.translation) }
        d.speaker?.let { s -> for (o in cues) if (o.group == c.group) o.speaker = s.coerceIn(0, Speakers.MAX) }
        dirty()
        if (d.approved != null && d.approved == approvalStamp(c)) c.ok = d.approved
    }

    /** [block] with subtitle [d].id as saving [d] would leave it; the model is as before afterwards. */
    fun <T> withDraft(d: LineDraft, block: (Cue) -> T): T? {
        val c = cue(d.id) ?: return null
        val saved = sentence(c.group).map { it to it.copy() }
        try {
            applyDraft(d)
            dirty()
            return block(c)
        } finally {
            for ((cc, was) in saved) {
                cc.he = was.he
                cc.en = was.en
                cc.src = was.src
                cc.trm = was.trm
                cc.ok = was.ok
                cc.pend = was.pend
                cc.kept = was.kept
                cc.speaker = was.speaker
            }
            dirty()
        }
    }

    /** Saves [d] (one undo step; nothing changed: none). */
    fun saveDraft(d: LineDraft): Boolean {
        if (!changes(d)) return false
        snapshot()
        applyDraft(d)
        changed()
        return true
    }

    /** Saves [d], then does [action] (a split, a merge), all in one undo step. False: [action] refused, and nothing changed. */
    fun saveThen(d: LineDraft, action: () -> Boolean): Boolean {
        val was = current()
        grouped = true
        val done = try {
            if (changes(d)) {
                applyDraft(d)
                changed()
            }
            action()
        } finally {
            grouped = false
        }
        if (done) push(was) else put(was)
        return done
    }

    /** Starts one undo step for a batch of translations arriving (they replace hidden ones, which are then restorable). */
    fun beginTranslationBatch() = snapshot()

    /**
     * Copies of the subtitles to export, at their shown times ([timing]); with [mask], bleeped words are hidden (****) and a
     * translation that may carry one, or that has a cut word in its sentence, is left out (so neither the video nor the .srt files show it).
     */
    fun exportCues(mask: Boolean): List<Cue> {
        val cm = cutMap()
        return cues.sortedBy { it.startMs }.mapNotNull { c ->
            val raw = c.srcText
            // The masking is decided on the whole subtitle (what the preview shows), the cut words are taken out of that text, and it is never masked again.
            val hide = if (mask) bleepedWords(c) else emptySet()
            val gone = cutOf(c, cm)
            val trShown = translationShown(c, mask) && !cutInSentence(c)
            var spoken = if (hide.isEmpty()) raw else Subtitles.mask(raw, hide)
            if (gone != null && gone.gone.isNotEmpty()) spoken = Align.dropTokens(spoken, gone.gone) ?: return@mapNotNull null
            c.copy().also { m ->
                if (!trShown) {
                    if (c.src == "en" || (c.src == "" && c.he.isBlank())) m.he = "" else m.en = ""
                }
                if (spoken != raw) {
                    if (c.src == "en" || (c.src == "" && c.he.isBlank())) m.en = spoken else m.he = spoken
                }
                if (gone != null && gone.goneWi.isNotEmpty()) m.wi = c.wi?.filter { it !in gone.goneWi }
            }.let { shownCopy(c, it) }
        }
    }

    /**
     * The subtitles of the .srt files, as the export saves them: [exportCues] in the cut video's
     * time (a subtitle cut out entirely is left out).
     */
    fun srtCues(mask: Boolean): List<Cue> = cutMap().mapCues(exportCues(mask))

    /**
     * The files an export saves by itself: never a bleeped word, whatever the video's own mask setting (the done screen's action asks
     * first). A subtitle that may still show one ([maskWarned], worked out whether or not the video hides bleeped words) is left out.
     */
    fun automaticSrtCues(): List<Cue> {
        val warned = maskWarned().map { it.id }.toSet()
        return cutMap().mapCues(exportCues(true).filter { it.id !in warned })
    }

    /** How many subtitles the automatic .srt files leave out because they may show a bleeped word (see [automaticSrtCues]). */
    fun automaticSrtLeftOut(): Int {
        val warned = maskWarned().map { it.id }.toSet()
        // (A subtitle cut out of the video entirely is in no file either way: not counted.)
        return if (warned.isEmpty()) 0 else cutMap().mapCues(exportCues(true).filter { it.id in warned }).size
    }

    /** The automatic files differ from the video's subtitles: a bleeped word the video shows is hidden in them, or a warned subtitle is left out. */
    fun automaticSrtDiffers(maskWords: Boolean): Boolean =
        srtCues(maskWords).map { it.he to it.en } != automaticSrtCues().map { it.he to it.en }

    /** Removes every bleep (one undo step). */
    fun clearBleeps() {
        if (bleeps.isEmpty()) return
        val before = shownNow()
        snapshot()
        bleeps.clear()
        afterBleeps(before)
        changed()
    }

    // ------------------------------------------------------------------ cuts

    /** The cut stretches, for playback and export. */
    fun cutMap() = CutMap(removed.map { (a, b) -> longArrayOf(a, b) })

    /** Whether most of [a, b) is cut out. */
    private fun cutCovers(a: Long, b: Long): Boolean {
        if (b <= a) return false
        var covered = 0L
        for ((s, e) in removed.subMap(removed.floorKey(a) ?: a, true, b, false)) covered += max(0L, min(e, b) - max(s, a))
        return covered * 2 >= b - a
    }

    /** Adds [a, b) to the cut stretches, merged with ones it touches (or nearly does). */
    private fun addCut(a: Long, b: Long, join: Long) {
        if (b <= a) return
        var s = a
        var e = b
        val hit = removed.entries.filter { (x, y) -> x <= e + join && y >= s - join }.map { it.key to it.value }
        for ((x, y) in hit) {
            s = min(s, x)
            e = max(e, y)
            removed.remove(x)
        }
        removed[s] = e
    }

    /** Takes [a, b) out of the cut stretches (it plays again). */
    private fun uncut(a: Long, b: Long) {
        val hit = removed.entries.filter { (x, y) -> x < b && y > a }.map { it.key to it.value }
        for ((x, y) in hit) {
            removed.remove(x)
            if (x < a) removed[x] = a
            if (y > b) removed[b] = y
        }
    }

    /** Cuts spoken word [i] of subtitle [id] out of the video, or puts it back. Returns whether it's cut now. */
    fun toggleCutWord(id: Int, i: Int): Boolean {
        val c = cue(id) ?: return false
        val (a, b) = Subtitles.rawSpanMs(c, i)
        if (b <= a) return false
        snapshot()
        val on = !cutCovers(a, b)
        if (on) addCut(a, b, CUT_JOIN_MS) else uncut(a, b)
        changed()
        return on
    }

    /** The recording's word [k] as cutting takes it out: the times the recognizer gave it (the web's `wordSpan`); null: no such word. */
    fun recordedSpanMs(k: Int): Pair<Long, Long>? = words.getOrNull(k)?.t?.let { it.rawStartMs to max(it.rawEndMs, it.rawStartMs + 80) }

    /** Whether the recording's word [k] is cut out of the video. */
    fun wordCut(k: Int): Boolean {
        val (a, b) = recordedSpanMs(k) ?: return false
        return cutCovers(a, b)
    }

    /** Cuts the recording's word [k] out of the video, or puts it back (one undo step). Returns whether it's cut now. */
    fun toggleCutRecorded(k: Int): Boolean {
        val (a, b) = recordedSpanMs(k) ?: return false
        snapshot()
        val on = !cutCovers(a, b)
        if (on) addCut(a, b, CUT_JOIN_MS) else uncut(a, b)
        changed()
        return on
    }

    /** A subtitle's stretch: from its first spoken word to the end of its last (its own times when it has no words). */
    private fun lineSpanMs(c: Cue): Pair<Long, Long> {
        val spans = c.wi.orEmpty().mapNotNull { recordedSpanMs(it) }
        val a = spans.firstOrNull()?.first ?: c.startMs
        return a to max(spans.lastOrNull()?.second ?: c.endMs, a + 1)
    }

    /** The whole line is cut out: every word of it (a line with no recognized words: its own stretch). */
    fun lineGone(c: Cue): Boolean {
        if (removed.isEmpty()) return false
        val ws = c.wi.orEmpty().filter { it in words.indices }
        if (ws.isNotEmpty()) return ws.all { wordCut(it) }
        return cutCovers(c.startMs, c.endMs)
    }

    /** Whether the line's whole stretch is cut: what "cut the whole line" turns into "bring back the whole line". */
    fun lineCut(c: Cue): Boolean {
        val (a, b) = lineSpanMs(c)
        return cutCovers(a, b)
    }

    /** "Cut the whole line", or bring it back (one undo step). Returns whether it's cut now. */
    fun toggleCutLine(id: Int): Boolean {
        val c = cue(id) ?: return false
        val (a, b) = lineSpanMs(c)
        snapshot()
        val on = !cutCovers(a, b)
        if (on) addCut(a, b, CUT_JOIN_MS) else uncut(a, b)
        changed()
        return on
    }

    /** Cuts many stretches at once (silences, filler words): one undo step. Returns how many were new. */
    fun addCuts(ranges: List<LongArray>): Int {
        val fresh = ranges.filter { it[1] > it[0] && !cutCovers(it[0], it[1]) }
        if (fresh.isEmpty()) return 0
        snapshot()
        for (r in fresh) addCut(r[0], r[1], 0L)
        changed()
        return fresh.size
    }

    /** Cuts [a, b) (by hand). */
    fun cut(a: Long, b: Long) {
        if (b - a < 40) return
        snapshot()
        addCut(a, b, 0L)
        changed()
    }

    /** The cut stretch around [ms], if any. */
    fun cutAt(ms: Long): LongArray? {
        val k = removed.floorKey(ms) ?: return null
        val e = removed[k] ?: return null
        return if (ms < e) longArrayOf(k, e) else null
    }

    /** Puts back the cut stretch around [ms]. */
    fun restoreCutAt(ms: Long): Boolean {
        val r = cutAt(ms) ?: return false
        snapshot()
        removed.remove(r[0])
        changed()
        return true
    }

    /** Puts back the cut stretch that starts at [startMs] (one undo step); false when there is none. */
    fun restoreCutStartingAt(startMs: Long): Boolean {
        if (!removed.containsKey(startMs)) return false
        snapshot()
        removed.remove(startMs)
        changed()
        return true
    }

    /** Puts back everything cut (one undo step). */
    fun clearCuts() {
        if (removed.isEmpty()) return
        snapshot()
        removed.clear()
        changed()
    }

    // ------------------------------------------------------------------ subtitles

    fun cue(id: Int): Cue? = cues.firstOrNull { it.id == id }

    /** The subtitle whose stored time has [ms] (media time), if any. What shows on screen: [shownCueAt]. */
    fun cueAt(ms: Long): Cue? = cues.firstOrNull { ms >= it.startMs && ms < it.endMs }

    // ------------------------------------------------------------------ shown times (display only, see [CueShow])

    /** Moves all the subtitles and closes their gaps on screen, in the export and in the .srt files; the stored times never change. */
    var timing = SubTiming()

    /** A subtitle's times are set by hand only while nothing is shifted, so that what is on screen is what is stored (the web's `handTimesAllowed`). */
    val handTimesLocked get() = timing.shiftMs != 0

    private val videoEndMs: Long get() = if (times.isEmpty()) 0L else (times.last() + (1e6f / fps.coerceAtLeast(1f)).toLong()) / 1000

    private fun cueShow() = CueShow(removed.map { (a, b) -> longArrayOf(a, b) }, timing, videoEndMs)

    private var shownKey: Pair<Int, SubTiming>? = null
    private var shownMap: Map<Int, ShownCue> = emptyMap()

    /** Each subtitle's shown times, by id; kept until the next change. */
    private fun shownAll(): Map<Int, ShownCue> {
        val key = version to timing
        if (key != shownKey) {
            val sorted = cues.sortedBy { it.startMs }
            val t = cueShow().times(sorted.map { it.startMs to it.endMs })
            shownMap = sorted.indices.associate { sorted[it].id to t[it] }
            shownKey = key
        }
        return shownMap
    }

    /** When [c] shows. */
    fun shown(c: Cue): ShownCue = shownAll()[c.id] ?: ShownCue(c.startMs, c.endMs, c.endMs)

    /** The subtitle on screen at [ms] (media time), if any. */
    fun shownCueAt(ms: Long): Cue? {
        val all = shownAll()
        return cues.firstOrNull { c -> all[c.id]?.let { ms >= it.startMs && ms < it.endMs } == true }
    }

    /** The stored time that shows at [ms] (the playhead): where "split at the playhead" cuts a line. */
    fun storedMs(ms: Long): Long = if (timing.shiftMs == 0) ms else cueShow().stored(ms)

    /** When each word of [c] shows (µs), from the stored [c] or a copy of it whose text lost words; null: spread by length. */
    fun shownWordStartsUs(c: Cue): LongArray? = c.wordStartsUs()?.let { cueShow().words(it, shown(c)) }

    /** [Cue.blockTimes] at the shown times. */
    fun shownBlockTimes(c: Cue, lang: SubLang, translation: Boolean): List<LongArray?> =
        shownCopy(c, c).blockTimes(lang, translation)

    /** [copy] (of [c], its text maybe masked or cut) at [c]'s shown times. */
    private fun shownCopy(c: Cue, copy: Cue): Cue {
        val s = shown(c)
        val m = copy.copy()
        m.startMs = s.startMs
        m.endMs = s.endMs
        // (The reveal times are made from the stored cue's own times, then moved.)
        val timed = copy.copy().also { it.startMs = c.startMs; it.endMs = c.endMs }
        m.shownAs = Cue.Shown(s.sayEndMs, timed.wordStartsUs()?.let { cueShow().words(it, s) })
        return m
    }

    /** Replaces all subtitles (one undo step). */
    fun setCues(list: List<Triple<Long, Long, Pair<String, String>>>) {
        snapshot()
        cues.clear()
        words.clear()
        wordsReplaced = true
        for ((a, b, t) in list.sortedBy { it.first }) cues += Cue(nextCueId++, a, b, t.first, t.second).also { ownWords(it) }
        changed()
    }

    /** Replaces all subtitles with recognized sentences, each its own group (one undo step). */
    fun setSentences(list: List<NewCue>) {
        snapshot()
        cues.clear()
        words.clear()
        wordsReplaced = true
        for (n in list.sortedBy { it.startMs }) {
            val id = nextCueId++
            cues += Cue(id, n.startMs, n.endMs, n.he, n.en, id, n.src, n.words).also { ownWords(it) }
        }
        // The bleeps stay (never less sound); each new word that was mostly under one as it was timed gets its whole bleep span, as when a project loads.
        for ((a, b) in Subtitles.bleepGrowth(cues, bleeps)) addBleepPiece(a, b)
        changed()
    }

    /**
     * Replaces all subtitles with ones read from a file (an SRT), as one undo step. Bleeps go
     * with the old subtitles (they were set on their words, which the file doesn't time), as in the
     * web app; undo brings both back.
     */
    fun importCues(list: List<NewCue>) {
        snapshot()
        cues.clear()
        words.clear()
        wordsReplaced = true
        bleeps.clear()
        for (n in list.sortedBy { it.startMs }) {
            val id = nextCueId++
            cues += Cue(id, n.startMs, n.endMs, n.he, n.en, id, n.src, n.words).also { ownWords(it) }
        }
        changed()
    }

    /**
     * Re-splits every sentence into subtitles of up to [n] words of the spoken language (0: whole
     * sentences), keeping the other language alongside. One undo step. Returns how many runs the regrouping would have changed but
     * left as they were, because the run warns or its pieces would hide less than it did or warn (see [keepsMask]); a run whose pieces equal it is not counted.
     */
    fun regroup(rule: SplitRule, undoable: Boolean = true, envelope: FloatArray? = null, thr: Float? = null): Int {
        if (cues.isEmpty()) return 0
        var kept = 0
        if (undoable) snapshot()
        val waiting = waitingNow()
        // What showed before a bleep stays with its sentence.
        val keptTr = cues.groupBy { it.group }.mapValues { (_, cs) -> cs.sortedBy { it.startMs } }
        val groups = LinkedHashMap<Int, MutableList<Cue>>()
        val sorted = cues.sortedBy { it.startMs }
        for (c in sorted) groups.getOrPut(c.group) { ArrayList() } += c
        // The video's end: a last subtitle is not kept past it.
        val soundEnd = times.lastOrNull()?.let { (it + (1_000_000f / fps).toLong()) / 1000 }
        val out = ArrayList<Cue>()
        for ((g, cs) in groups) {
            // A subtitle never mixes speakers: each speaker's run is cut on its own.
            var a = 0
            while (a < cs.size) {
                var b = a + 1
                while (b < cs.size && cs[b].speaker == cs[a].speaker) b++
                val run = cs.subList(a, b)
                // When the subtitle after this run appears: the run's last piece stays for it and no piece starts past it.
                val next = sorted.getOrNull(sorted.indexOfFirst { it === run.last() } + 1)?.startMs
                val pieces = Subtitles.split(Subtitles.merge(run), rule, g, words, envelope, thr, next, soundEnd) { nextCueId++ }
                // A run that warns, or whose pieces would hide less than it did or warn, stays as it was (the words could not tell where they
                // went). It is counted (for the notice) only when the regrouping would have changed it: pieces that equal the run leave nothing out.
                if (keepsMask(run, pieces)) out += pieces else { out += run; if (differs(run, pieces)) kept++ }
                a = b
            }
        }
        cues.clear()
        cues += out.sortedBy { it.startMs }
        carryKept(keptTr)
        requeue(waiting)
        changed()
        return kept
    }

    /**
     * [Cue.kept] after a regrouping: it is each subtitle's part of a translation, so the parts that every old subtitle of a
     * sentence has for one masked text are joined and shared out again over the new ones, by their words.
     */
    private fun carryKept(before: Map<Int, List<Cue>>) {
        for ((group, old) in before) {
            val now = cues.filter { it.group == group }.sortedBy { it.startMs }
            if (now.isEmpty()) continue
            // Cut as it was: as it was.
            if (now.size == old.size && now.indices.all { now[it].srcText == old[it].srcText }) {
                for ((c, o) in now.zip(old)) {
                    c.kept = o.kept
                    c.pend = o.pend
                }
                continue
            }
            val whole = old.first().kept.mapNotNull { k ->
                val parts = old.map { c -> c.kept.lastOrNull { it.src == k.src } }
                if (parts.any { it == null }) null else k.src to parts.map { it!! }
            }
            val sizes = now.map { Subtitles.words(it.srcText).size }
            for (c in now) c.kept = emptyList()
            for ((src, parts) in whole) {
                val shared = Subtitles.spread(Subtitles.words(parts.joinToString(" ") { it.tr }), sizes)
                // The engine's only when every part it is made of was, for the same text (as [Subtitles.merge]): a typed one stays typed.
                val trm = parts.map { it.trm }.distinct().singleOrNull()
                now.forEachIndexed { i, c -> c.kept = (c.kept + Cue.Kept(src, shared[i], trm, null)).takeLast(KEPT_MAX) }
            }
        }
    }

    /** Whether [pieces] are not the subtitles of [run] as they are (another count, text, time or words). */
    private fun differs(run: List<Cue>, pieces: List<Cue>): Boolean =
        pieces.size != run.size || run.indices.any { run[it].srcText != pieces[it].srcText || run[it].startMs != pieces[it].startMs || run[it].endMs != pieces[it].endMs || run[it].wi.orEmpty() != pieces[it].wi.orEmpty() }

    /**
     * Whether [after] (the same text cut or joined differently from [before], in order) hides every word [before] hid and neither
     * [before] nor [after] warns ([Align.keepsMask]): a run that warns is never regrouped.
     */
    private fun keepsMask(before: List<Cue>, after: List<Cue>): Boolean {
        val x = ctx()
        fun part(c: Cue) = Align.Part(c.srcText, c.wi.orEmpty(), c.startMs, c.endMs)
        return Align.keepsMask(before.map(::part), after.map(::part), words, x.bleeped, x.orphans, x.said, x.off, x.over)
    }

    /**
     * Splits a subtitle so spoken word [k] starts a new one, at that word's time. The
     * translation is split in proportion. One undo step; returns the second part's id or -1.
     */
    fun splitCueAtWord(id: Int, k: Int): Int {
        val c = cue(id) ?: return -1
        val n = Subtitles.words(c.srcText).size
        if (k <= 0 || k >= n) return -1
        var first = true
        val parts = Subtitles.splitAt(c, intArrayOf(0, k, n), c.group, words, byHand = true) { if (first) { first = false; c.id } else nextCueId++ }
        // A subtitle that shows a bleeped word, or a half that would hide less than the whole did, is not split (the web's splitCue): the halves could not tell which word went where.
        if (bleeps.isNotEmpty()) {
            val x = ctx()
            fun part(p: Cue) = Align.Part(p.srcText, p.wi.orEmpty(), p.startMs, p.endMs)
            if (!Align.splitAllowed(part(c), part(parts[0]), part(parts[1]), words, x.bleeped, x.orphans, x.said, x.off, x.over)) return -1
        }
        snapshot()
        val waiting = waitingNow()
        // Splitting by hand ends the sentence there: what follows becomes a sentence of its own
        // (it keeps its own words per subtitle, and can get another speaker).
        val second = parts.last()
        for (o in cues) if (o !== c && o.group == c.group && o.startMs >= c.endMs) o.group = second.id
        second.group = second.id
        cues.remove(c)
        cues += parts
        cues.sortBy { it.startMs }
        requeue(waiting)
        changed()
        return parts.last().id
    }

    /** Splits at the word boundary nearest to [ms]. */
    fun splitCueAtTime(id: Int, ms: Long): Int {
        val c = cue(id) ?: return -1
        return splitCueAtWord(id, Subtitles.nearestBoundary(c, ms))
    }

    /** Splits at a position in the spoken text (e.g. the cursor); -1 offset: in the middle. */
    fun splitCueAtChar(id: Int, offset: Int): Int {
        val c = cue(id) ?: return -1
        return splitCueAtWord(id, Subtitles.boundaryAtChar(c.srcText, offset))
    }

    /** Joins a subtitle with the one before it. */
    fun mergeWithPrevious(id: Int): Boolean {
        val sorted = cues.sortedBy { it.startMs }
        val i = sorted.indexOfFirst { it.id == id }
        if (i <= 0) return false
        return mergeWithNext(sorted[i - 1].id)
    }

    /**
     * A new empty subtitle at [ms], fitted into the free time there: after the subtitle under
     * [ms] if any, up to the next one (at most 2.5 s). -1 if there's no room (< 0.4 s) or times are not set by hand now ([handTimesLocked]).
     */
    fun addCueInGap(ms: Long, maxMs: Long): Int {
        if (handTimesLocked) return -1
        val inside = cues.firstOrNull { ms >= it.startMs && ms < it.endMs }
        val start = inside?.endMs ?: ms
        val next = cues.filter { it !== inside && it.startMs >= start }.minOfOrNull { it.startMs } ?: maxMs
        val end = min(next, start + 2500)
        // (Where subtitles already overlap, another one can still be there after [inside]: no room, as on the web.)
        if (end - start < 400 || cues.any { start >= it.startMs && start < it.endMs }) return -1
        snapshot()
        val c = Cue(nextCueId++, start, end, "", "")
        c.wi = handWords(start, end)
        cues += c
        cues.sortBy { it.startMs }
        changed()
        return c.id
    }

    /**
     * The words that a new line made by hand at [start]..[end] holds (the web's `handWords`): those said in its time with no subtitle yet, one
     * still being said when it appears, and, when the next subtitle is what ended the line, those up to that subtitle's first own word (a
     * subtitle appears before its first word, so it cuts the line short of what is said there). A line that ended by its own length takes
     * nothing past its end: that is left for the next line made by hand.
     */
    private fun handWords(start: Long, end: Long): List<Int> {
        fun own(c: Cue) = c.wi.orEmpty().filter { it in words.indices }
        val next = cues.filter { it.startMs > start }.minByOrNull { it.startMs }
        val prev = cues.filter { it.startMs <= start }.maxByOrNull { it.startMs }
        var lo = start
        var hi = end
        // (10 ms past its start, as a word in a line's time is judged.)
        if (next != null && end >= next.startMs - 1) own(next).minOfOrNull { words[it].t.startMs }?.let { hi = max(end, min(it + 10, end + CueConst.CUE_ORPHAN_REACH_MS)) }
        if (prev != null && start - prev.endMs <= CueConst.CUE_JOIN_GAP_MS) own(prev).maxOfOrNull { words[it].t.endMs }?.let { lo = min(start, it) }
        // A word some line's text shows is that line's. Else it is held by this line too when which of the two it is typed into can't be told:
        // its holder appears only after it is said, or it is said mostly under this line.
        val owners = HashMap<Int, MutableList<Cue>>()
        for (c in cues) for (k in own(c)) owners.getOrPut(k) { ArrayList() } += c
        return words.indices.filter { k ->
            val w = words[k].t
            if (!Align.hasLetters(words[k].text) || w.startMs >= hi) return@filter false
            val held = owners[k] ?: return@filter w.startMs >= lo - 10 || w.endMs > start + 1
            val key = Align.keyOf(words[k].text)
            if (held.any { c -> Align.tokensOf(c.srcText).any { Align.keyOf(it.t) == key } }) return@filter false
            (w.startMs < start && (w.startMs + w.endMs) / 2 > start) || (w.startMs >= lo - 10 && held.all { it.startMs > w.startMs + 10 })
        }
    }

    /** Joins a subtitle with the next one. */
    fun mergeWithNext(id: Int): Boolean {
        val sorted = cues.sortedBy { it.startMs }
        val i = sorted.indexOfFirst { it.id == id }
        if (i < 0 || i + 1 >= sorted.size) return false
        snapshot()
        val waiting = waitingNow()
        val a = sorted[i]
        val b = sorted[i + 1]
        val m = Subtitles.merge(listOf(a, b))
        a.endMs = m.endMs
        a.handEnd = m.handEnd
        a.keptFrom = m.keptFrom
        a.he = m.he
        a.en = m.en
        a.trm = m.trm
        a.ok = null
        a.pend = 0
        a.kept = emptyList()
        a.src = m.src
        a.words = m.words
        a.wi = m.wi
        cues.remove(b)
        requeue(waiting)
        changed()
        return true
    }

    /** Replaces [find] with [replace] in every subtitle (both languages); returns how many. */
    fun replaceAll(find: String, replace: String, ignoreCase: Boolean = true): Int {
        if (find.isEmpty()) return 0
        var n = 0
        for (c in cues) {
            n += Regex.escape(find).toRegex(if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()).findAll(c.he + "\n" + c.en).count()
        }
        if (n == 0) return 0
        snapshot()
        for (c in cues) {
            val he = c.he.replace(find, replace, ignoreCase)
            val en = c.en.replace(find, replace, ignoreCase)
            if (he != c.he || en != c.en) c.trm = null
            writing(c) {
                c.he = he
                c.en = en
            }
        }
        changed()
        return n
    }

    /**
     * A translation of a whole group's sentence arriving: spread its words over the group's
     * subtitles in proportion to their spoken words. No undo step. [source]: the masked spoken text
     * it was made from (see [maskedSentence]), kept in each subtitle as [Cue.trm].
     */
    fun fillGroup(group: Int, translated: String, intoEnglish: Boolean, source: String?) {
        if (cues.none { it.group == group }) return
        putParts(group, parts(group, translated), intoEnglish, source)
        changed()
    }

    private fun putParts(group: Int, parts: Map<Int, String>, intoEnglish: Boolean, source: String?) {
        for (c in sentence(group)) {
            val part = parts[c.id] ?: continue
            // A manual subtitle (no language) gets one from the side it's written on.
            // Persian is never translated, so a line that alone looks Persian here is Arabic.
            if (c.src == "") c.src = if (intoEnglish) SubLanguages.scriptLang(c.he).let { if (it == SubLanguages.OLD_PERSIAN) SubLanguages.ARABIC else it }.takeIf { it != "en" && it != "" } ?: "he" else "en"
            if (intoEnglish) c.en = part else c.he = part
            c.trm = source
            c.pend = 0
        }
    }

    fun editCue(id: Int, he: String, en: String) {
        val c = cue(id) ?: return
        snapshot()
        if (c.he != he || c.en != en) c.trm = null
        writing(c) {
            c.he = he
            c.en = en
        }
        changed()
    }

    /** Spoken-language text and translation of a subtitle (one undo step). */
    fun editCueTexts(id: Int, spoken: String, translation: String) {
        val c = cue(id) ?: return
        snapshot()
        writing(c) { c.setTexts(spoken, translation) }
        changed()
    }

    /**
     * Runs [write] on [c]; when that changes its translation, nothing of the whole sentence waits any more, so no answer on its way
     * takes the place of what was written (the sentence's other parts stay hidden until approved or translated).
     */
    private inline fun writing(c: Cue, write: () -> Unit) {
        val was = c.otherText
        write()
        if (c.otherText != was) for (o in cues) if (o.group == c.group) o.pend = 0
    }

    /** A translation asked for takes the sentence's place: what it read before earlier bleeps (maybe in another language) goes. */
    private fun forgetKept(group: Int) {
        for (c in cues) if (c.group == group) c.kept = emptyList()
    }

    /** The last typing: its subtitle, the model's [version] right after it and when. */
    private var typedId = -1
    private var typedVersion = -1
    private var typedAtMs = 0L

    /**
     * Typing in a subtitle: keystrokes are one undo step, and a new step starts with [fresh] (the field got focus), in another
     * subtitle, after anything else changed (a bleep, a cut, an undo or a redo: so undoing the typing never takes that with it,
     * and no stale redo is left) and after a pause of [TYPING_PAUSE_MS] (the web's `record(true)`).
     */
    fun typeCueTexts(id: Int, spoken: String, translation: String, fresh: Boolean, nowMs: Long = System.nanoTime() / 1_000_000) {
        val c = cue(id) ?: return
        if (fresh || id != typedId || version != typedVersion || nowMs - typedAtMs > TYPING_PAUSE_MS) snapshot()
        writing(c) { c.setTexts(spoken, translation) }
        changed()
        typedId = id
        typedVersion = version
        typedAtMs = nowMs
    }

    /** Same without an undo step (see [beginGesture]). */
    fun setCueTexts(id: Int, spoken: String, translation: String) {
        val c = cue(id) ?: return
        writing(c) { c.setTexts(spoken, translation) }
        changed()
    }

    /** Fills in text without an undo step (a translation arriving). */
    fun setCueText(id: Int, he: String, en: String) {
        val c = cue(id) ?: return
        if (c.he != he || c.en != en) c.trm = null
        writing(c) {
            c.he = he
            c.en = en
        }
        changed()
    }

    fun deleteCue(id: Int) {
        val c = cue(id) ?: return
        snapshot()
        cues.remove(c)
        changed()
    }

    /** New subtitle at [ms] lasting up to 2 s (until the next one); returns its id. */
    fun addCue(ms: Long, maxMs: Long): Int {
        if (handTimesLocked) return -1
        snapshot()
        val next = cues.filter { it.startMs > ms }.minOfOrNull { it.startMs } ?: maxMs
        val c = Cue(nextCueId++, ms, min(next, ms + 2000).coerceAtLeast(ms + 300), "", "")
        c.wi = handWords(c.startMs, c.endMs)
        cues += c
        cues.sortBy { it.startMs }
        changed()
        return c.id
    }

    /**
     * The room [c] has to move its edges in: the end of the one before it and the start of the one after (the web's `cueRoom`; the video's
     * ends are the playhead's and the drag's own limits). One that already overlaps it is no limit.
     */
    private fun cueRoom(c: Cue): Pair<Long, Long> {
        var lo = 0L
        var hi = Long.MAX_VALUE
        for (x in cues) {
            if (x.id == c.id) continue
            if (x.endMs <= c.startMs + 1) lo = max(lo, x.endMs)
            else if (x.startMs >= c.endMs - 1) hi = min(hi, x.startMs)
        }
        return lo to hi
    }

    /** Moves a subtitle edge, at most to its neighbour ([cueRoom]); no undo snapshot (see [beginGesture]). */
    fun setCueEdge(id: Int, start: Boolean, ms: Long) {
        if (handTimesLocked) return
        val c = cue(id) ?: return
        val (lo, hi) = cueRoom(c)
        if (start) c.startMs = max(lo, min(c.endMs - 100, ms)) else { c.endMs = min(hi, max(c.startMs + 100, ms)); c.handEnd = c.endMs }
        cues.sortBy { it.startMs }
        changed()
    }

    /** Call once at the start of a drag / pinch / slider move; the moves themselves don't snapshot. */
    fun beginGesture() = snapshot()

    fun delete(id: Int) {
        val t = track(id) ?: return
        snapshot()
        tracks.remove(t)
        changed()
    }

    /** Splits at [frame]: the original keeps start..frame-1, a new blur gets frame..end. */
    fun split(id: Int, frame: Int): Int? {
        val t = track(id) ?: return null
        if (frame <= t.start || frame > t.end) return null
        snapshot()
        val b = t.copy().let { EditTrack(nextId++, it.manual, it.path, frame, it.end, it.scale, it.keys, it.off, true, it.person, it.guess, it.piece) }
        // Halves made by hand (to show or hide one of them) are never joined by a run by itself, and keep what was kept apart.
        compared += t.id
        compared += b.id
        for (p in apart.toList()) {
            val x = (p shr 32).toInt()
            val y = p.toInt()
            if (x == t.id) apart += pair(b.id, y)
            if (y == t.id) apart += pair(x, b.id)
        }
        t.end = frame - 1
        t.edited = true
        tracks.add(tracks.indexOf(t) + 1, b)
        changed()
        return b.id
    }

    fun setStart(id: Int, frame: Int, undoable: Boolean = true) {
        val t = track(id) ?: return
        if (undoable) snapshot()
        t.start = frame.coerceIn(0, t.end)
        t.edited = true
        changed()
    }

    fun setEnd(id: Int, frame: Int, undoable: Boolean = true) {
        val t = track(id) ?: return
        if (undoable) snapshot()
        t.end = frame.coerceIn(t.start, frameCount - 1)
        t.edited = true
        changed()
    }

    /** How many blurs are on (not turned off). */
    val blursOn get() = tracks.count { !it.off }

    // ------------------------------------------------------------------ people (one face seen in several stretches)

    /**
     * The people, in order of their first frame: the blurs that share [EditTrack.person]. A blur with none is a person of its own. Only
     * labels: turning a person off turns each of its blurs off, so what is blurred is always what the blurs cover.
     */
    fun people(): List<EditPerson> =
        tracks.groupBy { it.personKey }
            .map { (k, ts) -> EditPerson(k, ts.sortedWith(compareBy<EditTrack> { it.start }.thenBy { it.id })) }
            .sortedWith(compareBy<EditPerson> { it.first }.thenBy { it.tracks.first().id })

    /** How many people are blurred (every stretch on): the count the faces list shows. */
    val peopleOn get() = people().count { it.allOn }

    /**
     * The export sheet's line: the faces list's [people] (the same ones, so a blur added by hand is one of its own), split into those
     * blurred in the exported video and those visible in it. It may say visible for one that is blurred, never the other way round:
     * a person is blurred only with every stretch on and every frame it was seen in (its path), outside the parts cut out, covered;
     * a blur's start or end cut short leaves it visible. A person with a stretch off is visible, cut out or not. One with every frame
     * of its blurs cut out is not in the video, and is not counted.
     */
    fun exportFaces(cut: CutMap = cutMap()): ExportFaces {
        var blurred = 0
        var visible = 0
        fun kept(i: Int) = i in times.indices && !cut.isCut(times[i])
        // Another blur of the same path there, shown or turned off on that frame: the other half of a split, which answers for it (turned
        // off, it is counted visible itself).
        fun othersSide(own: EditTrack, i: Int, b: Box) =
            tracks.any { o -> o !== own && i in o.start..o.end && o.path[i]?.let { it.cx == b.cx && it.cy == b.cy && it.w == b.w && it.h == b.h } == true }
        for (p in people()) {
            when {
                !p.allOn || p.tracks.any { t -> t.path.any { (i, b) -> kept(i) && i !in t.start..t.end && !othersSide(t, i, b) } } -> visible++
                p.tracks.any { t -> (t.start..t.end).any { kept(it) && boxAt(t, it) != null } } -> blurred++
            }
        }
        return ExportFaces(blurred, visible)
    }

    private fun sameTime(a: List<EditTrack>, b: List<EditTrack>) = a.any { x -> b.any { y -> !(x.end < y.start || y.end < x.start) } }

    /**
     * The safety net: a person never holds two blurs on screen together (a trim, a load or a regrouping could leave that), as one tap on
     * it would turn both off or on. Its blurs are dealt, in time order, into the fewest lanes that never overlap: the first lane keeps the
     * person, every other lane becomes a person of its own. Only labels change.
     */
    private fun splitClashingPeople() {
        val groups = tracks.filter { it.person >= 0 }.groupBy { it.person }.values.filter { it.size > 1 }
        var fresh = -1
        for (g in groups) {
            val sorted = g.sortedWith(compareBy<EditTrack> { it.start }.thenBy { it.id })
            val lanes = ArrayList<ArrayList<EditTrack>>()
            val ends = ArrayList<Int>()
            for (t in sorted) {
                val r = ends.indexOfFirst { it < t.start }
                if (r < 0) { lanes += arrayListOf(t); ends += t.end } else { lanes[r] += t; ends[r] = t.end }
            }
            if (lanes.size < 2) continue
            if (fresh < 0) fresh = nextPersonKey()
            for (i in 1 until lanes.size) { val key = fresh++; for (t in lanes[i]) t.person = key }
        }
    }

    /** Pairs of blurs (by id) the person separated by hand: a later grouping never joins them again. */
    private val apart = HashSet<Long>()
    /**
     * Blurs (ids) a grouping already looked at, the person stopped it on, or made by a split: no run by itself joins two of them, so
     * an undone or stopped grouping stays so and two halves stay apart. The button still can. Saved with the project; not part of
     * the undo steps.
     */
    val compared = HashSet<Int>()
    private fun pair(a: Int, b: Int): Long = (min(a, b).toLong() shl 32) or max(a, b).toLong()

    /**
     * The groups found by a grouping run on a model that may already have people: joins what the run found, never two blurs on screen
     * together and never a pair separated by hand (those stay apart); every person already made, by the first run or by hand, stays.
     * One undo step; false (and no step) when nothing joins.
     */
    fun addPeople(groups: List<List<Int>>, auto: Boolean = false): Boolean {
        val lab = HashMap<Int, Int>()
        for (t in tracks) lab[t.id] = t.personKey
        var fresh = nextPersonKey()
        var any = false
        fun members(key: Int) = tracks.filter { lab[it.id] == key }
        for (g in groups) {
            val ts = g.mapNotNull { id -> track(id) }.filter { !it.manual }
            // Only blurs that are a person of their own join (as on the web); two people already made are never joined by a run.
            // A blur that is turned off stays on its own: an off face and a blurred one are never one person by a run.
            val free = ts.filter { members(lab.getValue(it.id)).size == 1 && !it.off }
            if (free.isEmpty()) continue
            val multi = ts.map { lab.getValue(it.id) }.filter { members(it).size > 1 }.distinct()
            // Nor is a person with a stretch turned off joined by one: the free ones make a person of their own.
            var target: Int? = if (multi.size == 1 && members(multi[0]).none { it.off }) multi[0] else null
            val placed = ArrayList<EditTrack>(if (target != null) members(target) else emptyList())
            for (t in free.sortedWith(compareBy<EditTrack> { it.start }.thenBy { it.id })) {
                if (sameTime(listOf(t), placed) || placed.any { pair(t.id, it.id) in apart }) continue
                // By itself a run never joins two blurs a grouping already looked at: an undone or stopped one stays so.
                if (auto && t.id in compared && placed.any { it.id in compared }) continue
                if (target == null) {
                    if (placed.isEmpty()) { placed += t; continue }
                    target = fresh++
                    for (p in placed) lab[p.id] = target
                }
                lab[t.id] = target
                placed += t
                any = true
            }
        }
        if (!any) return false
        snapshot()
        for (t in tracks) t.person = lab.getValue(t.id).let { if (it >= 0) it else EditTrack.NO_PERSON }
        changed()
        return true
    }

    /**
     * What a blur is, in one number: its frames, size and boxes. A grouping run is applied only to blurs whose number is what it was when
     * the run began (a blur moved, split, trimmed, followed again or deleted meanwhile is not labelled from crops of what it was). Null: no such blur.
     */
    fun fingerprint(id: Int): Long? {
        val t = track(id) ?: return null
        var h = 1125899906842597L
        // Not a linear hash (31 * h + v): a collision could not be made by hand. (xor, multiply, then fold the high bits down.)
        fun mix(v: Long) { h = (h xor v) * 1099511628211L; h = h xor (h ushr 29) }
        mix(t.start.toLong()); mix(t.end.toLong()); mix(t.scale.toRawBits().toLong())
        for ((f, b) in t.path) { mix(f.toLong()); mix(b.cx.toRawBits().toLong()); mix(b.cy.toRawBits().toLong()); mix(b.w.toRawBits().toLong()); mix(b.h.toRawBits().toLong()); mix(b.angle.toRawBits().toLong()) }
        for ((f, v) in t.keys) { mix(f.toLong()); for (x in v) mix(x.toRawBits().toLong()) }
        return h
    }

    private fun nextPersonKey() = (tracks.maxOfOrNull { max(it.id, it.person) } ?: 0) + 1

    /**
     * The people found by [com.elad.faceblur.analysis.FaceReid.groupTracks]: each group (blur ids) shares the person of its first blur, the
     * other blurs keep their own. [undoable] false for the grouping done as the faces come in (it is part of how they were found);
     * true for one the person asked for. Only labels change.
     */
    fun setPeople(groups: List<List<Int>>, undoable: Boolean = false) {
        if (groups.isEmpty() && tracks.none { it.person >= 0 }) return
        if (undoable) snapshot()
        val of = HashMap<Int, Int>()
        for (t in tracks) of[t.id] = t.id
        for (g in groups) {
            // The blurs may have been moved since the groups were found: a group whose blurs now share a frame is two people.
            val ts = g.mapNotNull { id -> tracks.firstOrNull { it.id == id } }
            val clash = ts.indices.any { i -> (i + 1 until ts.size).any { j -> ts[i].start <= ts[j].end && ts[j].start <= ts[i].end } }
            if (ts.size < 2 || clash) continue
            for (t in ts) of[t.id] = ts[0].id
        }
        for (t in tracks) t.person = of.getValue(t.id)
        changed()
    }

    /**
     * Person [b] joined into person [a] by hand (one undo step): every blur of [b] takes [a]'s person. False, and nothing changes, if they
     * were on screen together (two people) or either has no blur.
     */
    fun mergePeople(a: Int, b: Int): Boolean {
        if (a == b) return false
        val pa = tracks.filter { it.personKey == a }
        val pb = tracks.filter { it.personKey == b }
        if (pa.isEmpty() || pb.isEmpty() || sameTime(pa, pb)) return false
        snapshot()
        val key = if (a >= 0) a else if (b >= 0) b else nextPersonKey()
        for (t in pa + pb) t.person = key
        changed()
        return true
    }

    /** The blurs [ids] taken out of their person into a new one together (a wrongly grouped face; one undo step). False if none has company. */
    fun separate(ids: List<Int>): Boolean {
        val want = ids.toSet()
        val hasCompany = tracks.any { t -> t.id in want && tracks.any { o -> o.id !in want && o.personKey == t.personKey } }
        if (!hasCompany) return false
        snapshot()
        for (t in tracks) if (t.id in want) for (o in tracks) if (o.id !in want && o.personKey == t.personKey) apart += pair(t.id, o.id)
        val key = nextPersonKey()
        for (t in tracks) if (t.id in want) t.person = key
        changed()
        return true
    }

    /** Every blur of person [key] on its own (the whole group was wrong; one undo step): the first keeps the key, the others get new ones. */
    fun unmerge(key: Int): Boolean {
        val mine = tracks.filter { it.personKey == key }.sortedWith(compareBy<EditTrack> { it.start }.thenBy { it.id })
        if (mine.size < 2) return false
        snapshot()
        for (x in mine) for (y in mine) if (x.id < y.id) apart += pair(x.id, y.id)
        var next = nextPersonKey()
        for (t in mine.drop(1)) t.person = next++
        changed()
        return true
    }

    /** Turns a person's blurs off if they are all on, else all on (one undo step). */
    fun togglePersonOff(key: Int) {
        val mine = tracks.filter { it.personKey == key }
        if (mine.isEmpty()) return
        snapshot()
        val off = mine.all { !it.off }
        for (t in mine) t.off = off
        changed()
    }

    /** Turns one blur off or back on (one undo step). */
    fun toggleOff(id: Int) {
        val t = track(id) ?: return
        snapshot()
        t.off = !t.off
        changed()
    }

    /** Turns every blur on ([off] false) or off (true), as one undo step; nothing changes if they already are. */
    fun setAllOff(off: Boolean) {
        if (tracks.all { it.off == off }) return
        snapshot()
        for (t in tracks) t.off = off
        changed()
    }

    /** Moves the blur at [frame] (a keyframe there); no undo snapshot (see [beginGesture]). */
    fun moveBy(id: Int, frame: Int, dx: Float, dy: Float) {
        val t = track(id) ?: return
        if (frame < t.start || frame > t.end) return
        t.edited = true
        val c = correction(t, frame) ?: floatArrayOf(0f, 0f)
        t.keys[frame] = floatArrayOf(c[0] + dx, c[1] + dy)
        changed()
    }

    /** No undo snapshot (see [beginGesture]). */
    fun setScale(id: Int, scale: Float) {
        val t = track(id) ?: return
        t.scale = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        t.edited = true
        changed()
    }

    /** New blur at [frame], shown for a second (until tracked); returns its id. */
    fun add(frame: Int, cx: Float, cy: Float, w: Float, h: Float): Int {
        snapshot()
        val shotEnd = shotRange(frame).last
        val t = EditTrack(
            nextId++, true, TreeMap(mapOf(frame to Box(cx, cy, w, h))),
            frame, min(shotEnd, frame + fps.roundToInt()),
        )
        tracks += t
        changed()
        return t.id
    }

    /**
     * Puts tracked positions into [id]'s path. Earlier corrections are baked in first. A fresh
     * blur takes the tracked range; otherwise the range only grows.
     */
    fun applyTracking(id: Int, result: TreeMap<Int, Box>, fresh: Boolean, undoable: Boolean = true) {
        val t = track(id) ?: return
        if (result.isEmpty()) return
        if (undoable) snapshot()
        bake(t)
        if (!fresh) t.edited = true
        // Following found the face there: its guessed boxes over those frames go.
        t.keepGuess { it < result.firstKey() || it > result.lastKey() }
        t.path.putAll(result)
        if (fresh) {
            t.start = result.firstKey()
            t.end = result.lastKey()
        } else {
            t.start = min(t.start, result.firstKey())
            t.end = max(t.end, result.lastKey())
        }
        changed()
    }

    private fun bake(t: EditTrack) {
        if (t.keys.isEmpty()) return
        val m = TreeMap<Int, Box>()
        for (i in t.start..t.end) rawBox(t, i)?.let { m[i] = it }
        // The corrections go into the guessed boxes too, before the keyframes go.
        t.guess = t.guess.map { run ->
            TreeMap<Int, Box>().also { g ->
                for ((i, b) in run) {
                    val c = correction(t, i) ?: floatArrayOf(0f, 0f)
                    g[i] = Box(b.cx + c[0], b.cy + c[1], b.w, b.h)
                }
            }
        }
        t.keys.clear()
        t.path.putAll(m)
    }

    /** Makes [version] at least [v] (a model that takes over from another must never repeat its numbers). */
    fun raiseVersionTo(v: Int) {
        if (version < v) version = v
    }

    companion object {
        /** The same frames: as many, each within half a frame of the other's, both counted from their first. */
        fun sameFrames(a: LongArray, b: LongArray, fps: Float): Boolean {
            if (a.size != b.size || a.isEmpty()) return false
            val half = (500_000f / max(1f, fps)).toLong()
            return a.indices.all { abs((a[it] - a[0]) - (b[it] - b[0])) <= half }
        }

        private fun nearest(times: LongArray, us: Long): Int {
            if (times.isEmpty()) return 0
            var lo = 0
            var hi = times.size - 1
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (times[mid] < us) lo = mid + 1 else hi = mid
            }
            return if (lo > 0 && us - times[lo - 1] <= times[lo] - us) lo - 1 else lo
        }

        /** [t] with its frames moved from [from]'s times to [to]'s (the same frames if they are the same times), as a new blur [id]. */
        fun remapTrack(t: EditTrack, from: LongArray, to: LongArray, id: Int): EditTrack {
            fun f(i: Int): Int = if (from.contentEquals(to)) i else nearest(to, from[i.coerceIn(0, from.size - 1)])
            val path = TreeMap<Int, Box>()
            for ((k, b) in t.path) path[f(k)] = b
            val keys = TreeMap<Int, FloatArray>()
            for ((k, v) in t.keys) keys[f(k)] = v.copyOf()
            val last = max(0, to.size - 1)
            return EditTrack(id, t.manual, path, f(t.start).coerceIn(0, last), f(t.end).coerceIn(0, last), t.scale, keys, t.off, t.edited, t.person, t.guess.map { RerunMerge.remap(it, from, to) }, t.piece)
        }

        /** Bleeped words closer than this sound as one beep. */
        const val BLEEP_JOIN_MS = 250L
        /** Cut words closer than this are cut as one stretch (no blip of sound between them). */
        const val CUT_JOIN_MS = 160L
        /** A pause in typing that starts a new undo step. */
        const val TYPING_PAUSE_MS = 800L

        const val PEND_TRANSLATE = 2

        /** What a bleeped word reads as. */
        const val MASK = "****"

        /** How many earlier translations a subtitle keeps. */
        const val KEPT_MAX = 8
        const val MIN_SCALE = 0.4f
        const val MAX_SCALE = 3f
        private const val MAX_UNDO = 100
    }
}
