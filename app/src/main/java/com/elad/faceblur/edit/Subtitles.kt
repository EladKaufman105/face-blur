package com.elad.faceblur.edit

import com.elad.faceblur.subs.Align
import com.elad.faceblur.subs.SpokenWord
import com.elad.faceblur.subs.SubLanguages
import java.util.TreeMap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Splitting and joining subtitles (pure; used by [EditModel]). */
object Subtitles {
    fun words(s: String): List<String> = s.split(WS_RUN).filter { it.isNotEmpty() }

    private val WS_RUN = Regex("[${com.elad.faceblur.subs.Align.WS}]+")

    /** Whether most of [a, b) is in [bleeps] (start ms -> end ms). */
    fun bleepCovers(bleeps: TreeMap<Long, Long>, a: Long, b: Long, percent: Int = 50): Boolean {
        if (b <= a) return false
        var covered = 0L
        for ((s, e) in bleeps.subMap(bleeps.floorKey(a) ?: a, true, b, false)) covered += max(0L, min(e, b) - max(s, a))
        return covered * 100 >= percent * (b - a)
    }

    /**
     * Words bleeped, for the projects' list: the spoken words of [cues] mostly under [bleeps]
     * (start, end ms), as the editor counts them, plus one for each stretch that's under none of
     * them (its subtitle edited or deleted since).
     */
    fun bleepedWordCount(cues: List<Cue>, bleeps: List<LongArray>): Int {
        if (bleeps.isEmpty()) return 0
        val map = TreeMap<Long, Long>()
        for (b in bleeps) if (b.size == 2 && b[1] > b[0]) map[b[0]] = maxOf(b[1], map[b[0]] ?: b[1])
        if (map.isEmpty()) return 0
        val heard = HashSet<Long>()
        var n = 0
        for (c in cues) {
            for (i in words(c.srcText).indices) {
                if (!judgeCovers(map, c, i)) continue
                // A stretch over the word's DTW span is this word's too (not a stretch of no word).
                val dw = c.words?.getOrNull(i)?.takeIf { it.dtwTrusted && it.dtwStartMs >= 0 }
                val (a, b) = if (dw != null) bleepSpanMsOf(dw) else wordSpanMs(c, i)
                n++
                for ((s, e) in map.subMap(map.floorKey(a) ?: a, true, b, false)) if (e > a) heard += s
            }
        }
        return n + map.keys.count { it !in heard }
    }

    /**
     * The bleep spans to add to [bleeps] (start ms -> end ms, made for the words as they were timed before) when [cues] replace the
     * subtitles: of each word whose own (repaired) time is mostly under them, its whole bleep span ([bleepSpanMsOf]: a DTW span reaches further
     * than the time the old bleep was made from). Like [com.elad.faceblur.subs.WordTimes.repairSaved] for a project that loads. Judged against [bleeps] as they are, not as they grow.
     */
    fun bleepGrowth(cues: List<Cue>, bleeps: TreeMap<Long, Long>): List<Pair<Long, Long>> {
        if (bleeps.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Long, Long>>()
        for (c in cues) {
            val ws = c.words?.takeIf { it.size == words(c.srcText).size } ?: continue
            for (i in ws.indices) {
                val (a, b) = wordSpanMs(c, i)
                if (!(if (ws[i].loose) maybeUnder(bleeps, ws[i].startMs) else bleepCovers(bleeps, a, b))) continue
                out += bleepSpanMsOf(ws[i])
            }
        }
        return out
    }

    /**
     * Whether an old bleep may be of a word with untrusted times that starts about [start]: a tenth of a second of it is around there,
     * or half of a shorter one. (The word's end says nothing: over music it takes in the pause after it.) When in doubt yes: a neighbour may get bleeped too, but
     * a bleeped word does not come back into the text.
     */
    private fun maybeUnder(bleeps: TreeMap<Long, Long>, start: Long): Boolean {
        val a = max(0L, start - LOOSE_BEFORE_MS)
        val b = start + LOOSE_AFTER_MS
        var covered = 0L
        for ((s, e) in bleeps.subMap(bleeps.floorKey(a) ?: a, true, b, false)) {
            val part = max(0L, min(e, b) - max(s, a))
            if (part > 0 && part * 2 >= e - s) return true
            covered += part
        }
        return covered >= LOOSE_UNDER_MS
    }

    private const val LOOSE_BEFORE_MS = 150L
    private const val LOOSE_AFTER_MS = 400L
    private const val LOOSE_UNDER_MS = 100L

    /** One subtitle from several (texts joined; word times kept if every part has them). */
    fun merge(cs: List<Cue>): Cue {
        val f = cs.first()
        if (cs.size == 1) return f.copy()
        val src = cs.map { it.src }.distinct().singleOrNull() ?: ""
        val timed = cs.all { c -> c.words != null && c.words!!.size == words(c.srcText).size }
        // The last to end: a piece a regrouping kept longer than its sentence gives back the sentence's end.
        val latest = cs.maxBy { it.endMs }
        val own = latest.keptFrom?.takeIf { it.first == latest.endMs }?.second
        val end = max(own ?: latest.endMs, cs.maxOf { if (it === latest) 0L else it.endMs })
        return Cue(
            f.id,
            cs.minOf { it.startMs },
            end,
            cs.map { it.he.trim() }.filter { it.isNotEmpty() }.joinToString(" "),
            cs.map { it.en.trim() }.filter { it.isNotEmpty() }.joinToString(" "),
            f.group,
            src,
            if (timed) cs.flatMap { it.words!! } else null,
            f.speaker,
            cs.map { it.trm }.distinct().singleOrNull(),
            if (cs.all { it.wi != null }) cs.flatMap { it.wi!! }.distinct() else null,
        ).also { if (latest.handEnd == latest.endMs) it.handEnd = end }
    }

    /** Word index bounds of the pieces of [ws] under [rule]. */
    fun bounds(ws: List<String>, rule: SplitRule): IntArray {
        if (rule.words > 0) {
            if (ws.size <= rule.words) return intArrayOf(0, ws.size)
            // Balanced, so there's no lone last word.
            val k = ceil(ws.size / rule.words.toDouble()).toInt()
            val base = ws.size / k
            val extra = ws.size % k
            val b = IntArray(k + 1)
            for (j in 0 until k) b[j + 1] = b[j] + base + if (j < extra) 1 else 0
            return b
        }
        if (rule.chars > 0) {
            val out = arrayListOf(0)
            var len = 0
            ws.forEachIndexed { i, w ->
                val add = if (len == 0) w.length else len + 1 + w.length
                if (len > 0 && add > rule.chars) {
                    out += i
                    len = w.length
                } else {
                    len = add
                }
            }
            out += ws.size
            return out.toIntArray()
        }
        return intArrayOf(0, ws.size)
    }

    /**
     * Splits [c] into pieces by [rule] (in spoken words), in group [group]; [newId] gives ids.
     * The translation is spread over the pieces in proportion.
     */
    fun split(c: Cue, rule: SplitRule, group: Int, words: List<SpokenWord>? = null, envelope: FloatArray? = null, thr: Float? = null, nextStart: Long? = null, soundEnd: Long? = null, newId: () -> Int): List<Cue> =
        splitAt(c, bounds(words(c.srcText), rule), group, words, envelope, thr, nextStart = nextStart, soundEnd = soundEnd, newId = newId)

    /**
     * Splits [c] at the spoken-word [bounds] (0, ..., word count). Each piece gets the words of the recording ([c]'s [Cue.wi]) that
     * its text has ([Align.splitWi]; [recorded]: the recording's word list, which tells their texts). [nextStart]: when the sentence after [c]
     * appears (null: none); [soundEnd]: the sound's length (null unknown).
     */
    fun splitAt(c: Cue, bounds: IntArray, group: Int, recorded: List<SpokenWord>? = null, envelope: FloatArray? = null, thr0: Float? = null, byHand: Boolean = false, nextStart: Long? = null, soundEnd: Long? = null, newId: () -> Int): List<Cue> {
        // A piece with no word (two equal bounds) is not made: it goes into the next one.
        val bounds = bounds.distinct().toIntArray()
        val src = words(c.srcText)
        val k = bounds.size - 1
        val wis = c.wi?.let { Align.splitWi(Align.tokensOf(c.srcText), it, recorded.orEmpty(), if (k <= 1) intArrayOf(0, src.size) else bounds) }
        if (k <= 1) return listOf(Cue(newId(), c.startMs, c.endMs, c.he, c.en, group, c.src, c.words, c.speaker, c.trm, wis?.first()))
        val srcIsEnglish = c.src == "en" || (c.src == "" && c.he.isBlank())
        val other = words(c.otherText)
        val otherParts = spread(other, (0 until k).map { bounds[it + 1] - bounds[it] })
        val wt = c.words?.takeIf { it.size == src.size }
        val chars = src.map { it.length + 1 }
        val totalChars = chars.sum().toDouble()
        fun timeAt(i: Int): Long {
            if (wt != null) return wt[i].startMs
            val before = chars.take(i).sum()
            return c.startMs + ((c.endMs - c.startMs) * before / totalChars).toLong()
        }
        // The envelope's speech level, worked out once per regrouping by the caller ([thr0]); here only for a lone call, and never for a cue that is not cut.
        val env = envelope?.takeIf { it.isNotEmpty() && wt != null }
        val thr = if (env == null) 0f else thr0 ?: SilenceFinder.quietBelow(env)
        // Pieces of recognized words are timed as sentences are ([CueHold.pieces]; display only). With no sound ([envelope] null: the sound is
        // gone) by the words' times. A split by hand ([byHand]) starts at its word, where the user split, or 0.2 s before [c]'s end when the word is later.
        val timed = wt?.let { t ->
            val parts = (0 until k).map { j ->
                val a = bounds[j]
                val e = bounds[j + 1]
                CueHold.Words(t[a].startMs, t[a].endMs, t[e - 1].startMs, (a until e).maxOf { t[it].endMs })
            }
            if (!byHand) {
                CueHold.pieces(c.startMs, c.endMs, parts, env, thr, nextStart, soundEnd, fixedEnd = c.handEnd == c.endMs)
            } else {
                val starts = LongArray(k)
                starts[0] = c.startMs
                // The subtitle may leave before its last word is over (or even starts), so the last piece keeps 0.2 s of it, as on the web (`splitCue`).
                val room = min(200L, (c.endMs - c.startMs) / 2)
                for (j in 1 until k) starts[j] = max(starts[j - 1], min(parts[j].start, c.endMs - room))
                (0 until k).map { j ->
                    val p = parts[j]
                    starts[j] to if (j == k - 1) max(c.endMs, starts[j]) else CueHold.leaves(starts[j], CueHold.speechEnd(env, thr, p.lastStart, p.end, null), starts[j + 1])
                }
            }
        }
        val out = ArrayList<Cue>()
        for (j in 0 until k) {
            val a = bounds[j]
            val e = bounds[j + 1]
            // Pieces with no recognized words are spread by length, with a floor of 100 ms.
            var start = timed?.get(j)?.first ?: if (j == 0) c.startMs else timeAt(a)
            var end = timed?.get(j)?.second ?: if (j == k - 1) c.endMs else timeAt(e)
            if (timed == null) {
                start = max(start, out.lastOrNull()?.startMs ?: start)
                end = max(end, start + 100)
            }
            val srcText = src.subList(a, e).joinToString(" ")
            val otherText = otherParts[j]
            val he = if (srcIsEnglish) otherText else srcText
            val en = if (srcIsEnglish) srcText else otherText
            out += Cue(newId(), start, end, he, en, group, c.src, wt?.subList(a, e)?.toList(), c.speaker, c.trm, wis?.get(j))
        }
        val tail = out.last()
        if (c.handEnd == c.endMs && tail.endMs == c.endMs) tail.handEnd = c.endMs
        else if (timed != null && !byHand && tail.endMs != c.endMs) tail.keptFrom = tail.endMs to c.endMs
        return out
    }

    /** When spoken word [i] of [c] is said: its recognized times, or spread by length. */
    fun wordSpanMs(c: Cue, i: Int): Pair<Long, Long> {
        val src = words(c.srcText)
        if (i !in src.indices) return 0L to 0L
        c.words?.takeIf { it.size == src.size }?.let { return it[i].startMs to max(it[i].endMs, it[i].startMs + 80) }
        val end = if (i + 1 < src.size) wordStartMs(c, i + 1) else c.endMs
        return wordStartMs(c, i) to end
    }

    /**
     * The stretch a bleep over spoken word [i] of [c] covers: the word's (mended) time and the time the recognizer gave it,
     * whichever reaches further each way (a mended word can start later than it was given): when in doubt the bleep covers more.
     */
    fun bleepSpanMs(c: Cue, i: Int): Pair<Long, Long> {
        val src = words(c.srcText)
        if (i !in src.indices) return 0L to 0L
        c.words?.takeIf { it.size == src.size }?.let { return bleepSpanMsOf(it[i]) }
        return wordSpanMs(c, i)
    }

    /**
     * Whether word [i] of [c] is bleeped by [bleeps] (start ms -> end ms): most (half) of the word's own (mended) time is under them, as before;
     * for a word with a trusted DTW span, nearly all (BleepConst.DTW_JUDGE_PERCENT) of that span, which is what a bleep over the word covers
     * (a whisper time that is off must not make a bleeped word look unbleeped, and the overlapping span of a neighbour's bleep must not make it look bleeped).
     */
    fun judgeCovers(bleeps: TreeMap<Long, Long>, c: Cue, i: Int): Boolean {
        val src = words(c.srcText)
        val w = c.words?.takeIf { it.size == src.size && i in src.indices }?.get(i)
        if (w == null) return wordSpanMs(c, i).let { (a, b) -> bleepCovers(bleeps, a, b) }
        return judgeCoversWord(bleeps, w)
    }

    /**
     * [judgeCovers] of a word of the recording's list. A word with untrusted times ([TimedWord.loose]) is bleeped only when all of its
     * bleep span is: a neighbour's wide bleep reaches into it, and by half of its short time it would look bleeped while it is heard.
     */
    fun judgeCoversWord(bleeps: TreeMap<Long, Long>, w: TimedWord): Boolean {
        if (w.loose) return bleepSpanMsOf(w).let { (a, b) -> bleepCovers(bleeps, a, b, 100) }
        if (w.dtwStartMs < 0 || w.dtwEndMs <= w.dtwStartMs || !w.dtwTrusted) return bleepCovers(bleeps, w.startMs, max(w.endMs, w.startMs + 80))
        return bleepCovers(bleeps, w.dtwStartMs, w.dtwEndMs, com.elad.faceblur.gen.BleepConst.DTW_JUDGE_PERCENT)
    }

    /** The recognized words of [c]'s spoken text, timed: its own times where they still match the text, else spread by length. */
    fun timedWords(c: Cue): List<TimedWord> {
        val n = words(c.srcText).size
        c.words?.takeIf { it.size == n }?.let { return it }
        return List(n) { i ->
            val s = wordStartMs(c, i)
            TimedWord(s, if (i + 1 < n) wordStartMs(c, i + 1) else c.endMs)
        }
    }

    /** Whether word [i] of [c] has a DTW span that agreed with the recognizer's own word span. */
    fun hasTrustedDtw(c: Cue, i: Int): Boolean {
        val w = c.words?.takeIf { it.size == words(c.srcText).size }?.getOrNull(i)
        return w != null && w.dtwTrusted && w.dtwStartMs >= 0 && w.dtwEndMs > w.dtwStartMs
    }

    /** The stretch a silence cut must leave alone for word [i] of [c]: its bleep span when it has a trusted DTW span, else its own time as before. */
    fun protectSpanMs(c: Cue, i: Int): Pair<Long, Long> {
        return if (hasTrustedDtw(c, i)) bleepSpanMsOf(c.words!![i]) else wordSpanMs(c, i)
    }

    /** [bleepSpanMs] of a word. */
    fun bleepSpanMsOf(w: TimedWord): Pair<Long, Long> {
        // The DTW stretch is measured against the sound (and the rule keeps it off the next word): it replaces the times it was fitted to improve.
        if (w.dtwStartMs >= 0 && w.dtwEndMs > w.dtwStartMs) return w.dtwStartMs to w.dtwEndMs
        val s = min(w.startMs, min(w.rawStartMs, w.fwdStartMs))
        return s to max(max(w.endMs, w.rawEndMs), max(w.fwdEndMs, s + 80))
    }

    /** The stretch of spoken word [i] as the recognizer gave it, for cutting: a mended time could cut part of the word before. */
    fun rawSpanMs(c: Cue, i: Int): Pair<Long, Long> {
        val src = words(c.srcText)
        if (i !in src.indices) return 0L to 0L
        c.words?.takeIf { it.size == src.size }?.let { val w = it[i]; return w.rawStartMs to max(w.rawEndMs, w.rawStartMs + 80) }
        return wordSpanMs(c, i)
    }

    /** [s] with the words at [hide] masked (punctuation around them kept; see [Align.maskText]). */
    fun mask(s: String, hide: Set<Int>): String = Align.maskText(s, hide)

    /** When spoken word [i] of [c] starts: its recognized time, or spread by length. */
    fun wordStartMs(c: Cue, i: Int): Long {
        val src = words(c.srcText)
        c.words?.takeIf { it.size == src.size }?.let { return it[i].startMs }
        val chars = src.map { it.length + 1 }
        val total = chars.sum().toDouble()
        return c.startMs + ((c.endMs - c.startMs) * chars.take(i).sum() / total).toLong()
    }

    /** The word boundary (1 until word count) nearest to [ms]; -1 if there's one word. */
    fun nearestBoundary(c: Cue, ms: Long): Int {
        val n = words(c.srcText).size
        if (n < 2) return -1
        return (1 until n).minBy { kotlin.math.abs(wordStartMs(c, it) - ms) }
    }

    /** The word boundary at a text position: words that start before [offset] stay first. */
    fun boundaryAtChar(text: String, offset: Int): Int {
        val ranges = Regex("""\S+""").findAll(text).map { it.range }.toList()
        if (ranges.size < 2) return -1
        if (offset < 0) return ranges.size / 2
        return ranges.count { it.first < offset }.coerceIn(1, ranges.size - 1)
    }

    /** [ws] split into parts with sizes in proportion to [weights]. */
    fun spread(ws: List<String>, weights: List<Int>): List<String> {
        val total = weights.sum()
        if (weights.isEmpty()) return emptyList()
        if (total <= 0) return weights.mapIndexed { i, _ -> if (i == 0) ws.joinToString(" ") else "" }
        val out = ArrayList<String>()
        var cum = 0
        for (w in weights) {
            val a = (ws.size * cum / total.toDouble()).roundToInt()
            cum += w
            val b = (ws.size * cum / total.toDouble()).roundToInt()
            out += ws.subList(a, b).joinToString(" ")
        }
        return out
    }
}
