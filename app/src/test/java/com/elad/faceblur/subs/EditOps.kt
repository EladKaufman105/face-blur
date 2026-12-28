package com.elad.faceblur.subs

import com.elad.faceblur.edit.EditModel
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.TimedWord

/**
 * Edit sequences in the editor's model, run again with another version of the subtitle rules (the web's tests/editops.cjs): what one version
 * hid or asked about, the other must too, after the same edits. Only the model's editing calls and [EditModel.analysis], so that the
 * sequences can be made with the rules as they were.
 */
object EditOps {
    /** The recording's words (text, start and end in ms), the bleeped ones, how many words a recognizer line has and the lines deleted at the start. */
    class Start(val words: List<Triple<String, Long, Long>>, val bleeped: List<Int>, val perLine: Int, val gone: List<Int>)

    /** An edit: its name, the line (its place in time order), the time to add at or the word, and the text or time. */
    class Op(val name: String, val i: Long, val text: String = "", val ms: Long = 0)

    /** A line after an edit: its text, what it shows and whether it asks. */
    data class Line(val text: String, val shown: String, val warn: Boolean)

    fun duration(start: Start) = start.words.last().third + 3000

    fun model(start: Start): EditModel {
        val dur = duration(start)
        val m = EditModel(LongArray((dur / 33).toInt() + 2) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())
        m.setSentences(start.words.chunked(start.perLine).map { part ->
            NewCue(part.first().second, part.last().third + 100, part.joinToString(" ") { it.first }, "", "he", part.map { TimedWord(it.second, it.third) })
        })
        val lines = m.cues.sortedBy { it.startMs }
        for (i in start.gone) lines.getOrNull(i)?.let { m.deleteCue(it.id) }
        for (k in start.bleeped) m.toggleBleepWord(k)
        return m
    }

    /**
     * "Start here" / "End here" as it was before an edge stopped at the neighbouring subtitle: the lines a project saved then can hold,
     * overlapping ones among them.
     */
    fun freeEdge(m: EditModel, id: Int, start: Boolean, ms: Long) {
        val c = m.cue(id) ?: return
        if (start) c.startMs = ms.coerceIn(0, maxOf(0L, c.endMs - 100)) else { c.endMs = ms.coerceAtLeast(c.startMs + 100); c.handEnd = c.endMs }
        m.cues.sortBy { it.startMs }
        // (Nothing changes by this: it only tells the model that the lines did.)
        m.setCueTexts(id, c.he, c.en)
    }

    /** [free]: the edges go where they are asked to ([freeEdge]), as when the stored sequences were made. */
    fun apply(m: EditModel, start: Start, op: Op, free: Boolean = false) {
        val lines = m.cues.sortedBy { it.startMs }
        val c = lines.getOrNull(op.i.toInt())
        when (op.name) {
            "add" -> {
                val next = lines.firstOrNull { it.startMs > op.i }
                if (lines.none { op.i >= it.startMs && op.i < it.endMs } && (next == null || next.startMs - op.i >= 300)) m.addCue(op.i, duration(start))
            }
            "undo" -> m.undo()
            "bleep" -> m.toggleBleepWord(op.i.toInt())
            "cut" -> start.words[op.i.toInt()].let { m.cut(it.second, it.third) }
            "type" -> c?.let { m.editCueTexts(it.id, op.text, "") }
            "start", "end" -> c?.let { m.beginGesture(); if (free) freeEdge(m, it.id, op.name == "start", op.ms) else m.setCueEdge(it.id, op.name == "start", op.ms) }
            "split" -> c?.let { m.splitCueAtTime(it.id, op.ms) }
            "join" -> c?.let { m.mergeWithNext(it.id) }
            "del" -> c?.let { m.deleteCue(it.id) }
        }
    }

    fun results(m: EditModel): List<Line> = m.cues.sortedBy { it.startMs }.map {
        val r = m.analysis(it)
        Line(it.srcText, Align.maskText(it.srcText, r.masked), r.warn)
    }

    class Replayed(val states: Int, val diverged: Boolean, val lost: List<String>)

    /**
     * [ops] again, against what each gave before ([got]): the words hidden or asked about then that show now with no warning. A sequence
     * ends early where the lines no longer match (a split one version refused and the other did not). The edges go as they did then
     * ([freeEdge]), so that the lines are the ones those results are about.
     */
    fun replay(start: Start, ops: List<Op>, got: List<List<Line>>): Replayed {
        val m = model(start)
        var states = 0
        val lost = ArrayList<String>()
        val space = Regex("\\s+")
        fun flat(lines: List<Line>) = lines.flatMap { l ->
            val shown = l.shown.split(space).filter { it.isNotEmpty() }
            l.text.split(space).filter { it.isNotEmpty() }.mapIndexed { p, t -> Triple(t, shown.getOrNull(p)?.contains("****") == true, l.warn) }
        }
        for (s in ops.indices) {
            apply(m, start, ops[s], free = true)
            val now = results(m)
            states += now.size
            val a = flat(got[s])
            val b = flat(now)
            if (a.map { it.first } != b.map { it.first }) return Replayed(states, true, lost)
            for (p in a.indices) if ((a[p].second || a[p].third) && !b[p].second && !b[p].third) lost += "after ${s + 1} edits \"${a[p].first}\": ${got[s]} is now $now"
            // (The same words in other lines: a split went one way only, and the edits after it would reach other lines.)
            if (got[s].map { it.text } != now.map { it.text }) return Replayed(states, true, lost)
        }
        return Replayed(states, false, lost)
    }
}
