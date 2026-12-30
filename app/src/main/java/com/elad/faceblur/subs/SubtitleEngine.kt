package com.elad.faceblur.subs

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.elad.faceblur.edit.CueHold
import com.elad.faceblur.edit.SilenceFinder
import com.elad.faceblur.edit.Subtitles
import com.elad.faceblur.edit.TimedWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * A transcribed sentence: time range (ms), both texts, the spoken language ("he", "ar", "ru", "en"
 * or "") and when each of its spoken words is said. Hebrew, Arabic and Russian speech is in [he],
 * English speech in [en] (see [SubLanguages]).
 */
class SubLine(
    val startMs: Long,
    val endMs: Long,
    val he: String,
    val en: String,
    val src: String = "",
    val words: List<TimedWord>? = null,
)

/** @param translated false if the translation step failed (lines have one language only). */
class SubResult(val lines: List<SubLine>, val speechLang: String, val translated: Boolean)

/**
 * Speech -> subtitles, all on the device: decode the audio, transcribe with a [SpeechEngine] (Whisper, or a small model), then
 * translate between Hebrew, English, Arabic and Russian ([Translator]).
 */
object SubtitleEngine {
    /** AUDIO: decoding; SPEECH: recognition; PACK: downloading the translation pack; TRANSLATE. */
    enum class Stage { AUDIO, SPEECH, PACK, TRANSLATE }

    /**
     * Progress from the time taken against the time expected ([x] = 1: as long as expected). On
     * track until near the end; past that it keeps creeping on instead of stopping (a slower
     * device, or a bigger model than last time), and the real end takes it to 100%.
     */
    internal fun clockProgress(x: Float): Float =
        if (x < 0.9f) max(0f, x) else 0.9f + 0.09f * (1f - kotlin.math.exp(-(x - 0.9f) / 0.4f))

    class NoAudioException : Exception("no audio")

    /** The model file did not load. The message says so; nothing switches to another model by itself. */
    class ModelLoadException : IllegalStateException("model failed to load")

    /**
     * @param lang language of the speech for the model ("he", "ar", "ru", "en" or "auto"). A language
     *   that is not auto is forced: no detection.
     * @param translate also fill the other language (else lines have only the spoken one).
     * @param speed expected seconds of work per second of audio: recognition reports progress
     *   only per 30 s window, so in between, progress follows the clock.
     * @param onSpeed the measured speed, to expect next time.
     * @param onSound the video's sound as a file, once it is decoded (the editor keeps it for the other tools).
     * @param journal where each finished chunk of a long run is saved (null: nothing is saved); a run of one chunk saves nothing.
     * @param resume with a [journal]: go on from a valid journal of this video (the chunks done are not run again); else start it afresh.
     * @param onChunk before each chunk that runs: chunks done and chunks in all.
     * @param onChunkSaved after a chunk is done (and saved): how many are done. For tests that stop a run in the middle.
     * @param planner the plan of the chunks for a sound (tests make small chunks on short clips).
     */
    suspend fun run(
        context: Context,
        uri: Uri,
        modelPath: String,
        lang: String,
        translate: Boolean,
        speed: Float = 0.6f,
        onSpeed: (Float) -> Unit = {},
        onSound: (PcmFile) -> Unit = {},
        journal: SubtitleJournal? = null,
        resume: Boolean = false,
        onChunk: (done: Int, total: Int) -> Unit = { _, _ -> },
        onChunkSaved: (done: Int) -> Unit = {},
        planner: (PcmFile, Int) -> List<ChunkPlan.Chunk> = { s, c -> defaultPlan(s, c) },
        onProgress: (Stage, Float) -> Unit,
    ): SubResult = withContext(Dispatchers.Default) {
        val job = currentCoroutineContext().job
        val sound = AudioDecoder.decodeToFile(context, uri, { job.isActive }) { onProgress(Stage.AUDIO, it) }
            ?: throw NoAudioException()
        onSound(sound)
        onProgress(Stage.SPEECH, 0f)
        val audioSec = sound.seconds.toFloat()
        val t0 = SystemClock.elapsedRealtime()
        // The model loads when the first chunk needs it (a resumed run with every chunk saved never loads it).
        var engine: SpeechEngine? = null
        val kind = SpeechEngine.kindOf(java.io.File(modelPath))
        val raw = ArrayList<Triple<Long, Long, String>>()
        // Each word's token-level DTW times, in step with [raw] (null: the model has no DTW, or the word no letter with a time).
        val dtw = ArrayList<DtwSpan.Word?>()
        var detected = lang
        try {
            val threads = Runtime.getRuntime().availableProcessors().let { min(6, max(2, it - 2)) }
            val lowRam = (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
            val chunkSec = ChunkPlan.chunkSec(lowRam, Runtime.getRuntime().maxMemory() shr 20)
            var plan = planner(sound, chunkSec)
            android.util.Log.i("ONIT", "subtitles: ${sound.durationMs / 1000} s of sound in ${plan.size} chunk(s) of ${chunkSec} s")
            // The journal: only for a run of several chunks (a short video behaves as it always did).
            val key = sound.file.nameWithoutExtension
            val model = java.io.File(modelPath)
            var saved: Map<Pair<Long, Long>, List<RawWord>> = emptyMap()
            var locked = ""
            var jf: SubtitleJournal.JobFile? = null
            var savedCount = 0
            if (journal != null && plan.size > 1) {
                val old = if (resume) journal.read(key) else null
                val ok = old != null && journal.verdict(old, SubtitleJournal.Now(key, true, model.name, model.length(), ChunkPlan.constants, lang = lang)) == SubtitleJournal.Verdict.OK
                if (ok && old != null) {
                    plan = old.plan; saved = journal.readChunks(key); locked = old.locked; jf = old
                } else {
                    jf = SubtitleJournal.JobFile(key, uri.toString(), model.name, model.length(), lang, sound.durationMs, ChunkPlan.constants, plan)
                    journal.create(jf)
                }
            }
            val res = ChunkRunner.run(
                sound, plan, lang, saved = saved, lockedLanguage = locked,
                transcribe = { samples, l, onWin ->
                    val e = engine ?: SpeechEngine.of(java.io.File(modelPath), threads, speed).also { it.load(); engine = it }
                    e.transcribe(samples, l, onWin)
                },
                onChunkDone = { c, w ->
                    if (journal != null && jf != null) journal.writeChunk(key, c, w)
                    savedCount++
                    // The sound is in use as long as chunks come: the sweeps (by age) leave it alone.
                    sound.file.setLastModified(System.currentTimeMillis())
                    onChunkSaved(saved.size + savedCount)
                },
                onPlan = { p -> jf?.let { j -> val n = SubtitleJournal.JobFile(j.key, j.uri, j.model, j.modelSize, j.lang, j.totalMs, j.constants, p, j.locked, j.createdAt); jf = n; journal?.update(n) } },
                onLanguage = { l -> jf?.let { j -> val n = SubtitleJournal.JobFile(j.key, j.uri, j.model, j.modelSize, j.lang, j.totalMs, j.constants, j.plan, l, j.createdAt); jf = n; journal?.update(n) } },
                onChunkStart = onChunk,
                isActive = { job.isActive },
                onProgress = { onProgress(Stage.SPEECH, it) },
            )
            if (audioSec > 3f && saved.isEmpty()) onSpeed((SystemClock.elapsedRealtime() - t0) / 1000f / audioSec)
            detected = res.language.ifEmpty { lang }
            for (w in res.words) {
                raw += Triple(w.startMs, w.endMs, w.text)
                dtw += w.dtw
            }
        } finally {
            engine?.free()
        }
        val envelope = speechEnvelope(sound)
        // A small model's word times are not to be trusted ([LooseTimes]): starts corrected, ends from the next word and the sound.
        if (kind.looseTimes) {
            val fixed = LooseTimes.withEnds(LooseTimes.correct(raw.map { RawWord(it.first, it.second, it.third) }, kind), envelope, sound.durationMs)
            raw.clear()
            dtw.clear()
            for (w in fixed) {
                raw += Triple(w.startMs, w.endMs, w.text)
                dtw += null
            }
        }
        // whisper.cpp sometimes gives a word no length: mended before the words are grouped (a bleep over it would be empty).
        val byStart = raw.indices.sortedBy { raw[it].first }
        val first = byStart.map { raw[it] }
        // The bleep span of each word by its DTW times (the rule needs the word after), in the same order as [first].
        val dtwSpans = DtwSpan.spans(byStart.map { dtw[it] })
        val mended = WordTimes.repair(first)
        // As sentences() orders them: by the mended start (the sort is stable).
        val forward = WordTimes.repair(first, false)
        val order = mended.indices.sortedBy { mended[it].first }
        val given = order.map { first[it] }
        val fwd = order.map { forward[it] }
        val dtwBy = order.map { dtwSpans[it] }
        // What a bleep over each such word covers: by the times before the mending and after it, whichever reaches further.
        val loose = if (!kind.looseTimes) null else {
            val a = LooseTimes.bleepSpans(given.map { it.first }, envelope, sound.durationMs)
            val b = LooseTimes.bleepSpans(order.map { mended[it].first }, envelope, sound.durationMs)
            a.indices.map { min(a[it].first, b[it].first) to max(a[it].second, b[it].second) }
        }
        var k = 0
        var withDtwN = 0
        var fellBack = 0
        // Each sentence's words keep the recognizer's times beside the mended ones (a bleep covers both).
        val lines = sentences(mended, envelope, sound.durationMs).map { s0 ->
            val s = Sentence(s0.startMs, s0.endMs, s0.text, s0.words.map { w -> given[k].let { g ->
                val plain = TimedWord(w.startMs, w.endMs, g.first, g.second, min(w.startMs, fwd[k].first), max(w.endMs, fwd[k].second))
                // A DTW span that disagrees with the recognizer's own word span is not trusted (see DtwSpan.checked).
                val d = dtwBy[k]?.let { DtwSpan.checked(it, w.startMs to max(w.endMs, w.startMs + 80), Subtitles.bleepSpanMsOf(plain)) }
                if (d != null) { withDtwN++; if (!d.trusted) fellBack++ }
                val span = loose?.get(k)
                if (span != null) {
                    plain.asLoose(span.first, span.second)
                } else if (d == null) plain else plain.withDtw(d.start, d.end, d.trusted)
            }.also { k++ } })
            // People switch languages mid-video (the Hebrew model writes English speech in
            // English), so each sentence keeps its own language.
            val t = s.text
            when (val l = lineLanguage(t, detected)) {
                "en" -> SubLine(s.startMs, s.endMs, "", t, l, s.words)
                "he", "ar", "ru", "fa" -> SubLine(s.startMs, s.endMs, t, "", l, s.words)
                else -> SubLine(s.startMs, s.endMs, t, t, "", s.words)
            }
        }
        if (withDtwN > 0) android.util.Log.d("FaceBlur", "DTW word spans: $withDtwN words, $fellBack fell back to the recognizer's own times")
        if (!translate || lines.isEmpty()) return@withContext SubResult(lines, detected, false)
        val out = lines.toMutableList()
        val ok = try {
            translateLines(context, lines.map { it.he to it.en }, lines.map { it.src }, null, onProgress) { i, he, en -> out[i] = SubLine(lines[i].startMs, lines[i].endMs, he, en, lines[i].src, lines[i].words) }
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("FaceBlur", "translation failed", e)
            false
        }
        SubResult(out, detected, ok)
    }

    /** The plan of the chunks for [sound]: one call up to [ChunkPlan.SINGLE_PASS_SEC], else cuts at quiet places. */
    fun defaultPlan(sound: PcmFile, chunkSec: Int): List<ChunkPlan.Chunk> =
        ChunkPlan.plan(sound.durationMs, if (sound.durationMs > ChunkPlan.SINGLE_PASS_SEC * 1000L) sound.envelope() else null, chunkSec)

    /**
     * One text to translate: [text] in [from], into [to] ("he", "en", "ar" or "ru"). [from] "" means
     * the text is kept as it is.
     */
    data class Item(val text: String, val from: String, val to: String)

    /**
     * What to translate for the (spoken-side, English-side) text [pairs] with spoken languages
     * [srcs] ("he", "ar", "ru", "en" or ""): the pairs with one side empty. The source language
     * comes from the line's [srcs] entry, else from the letters of its text; the target is
     * [SubLanguages.target] of it with [pick]. Null entries are pairs with nothing to do.
     * [persianDocument]: the decision over the whole document when [pairs] are only part of it (null: they are all of it).
     */
    fun items(pairs: List<Pair<String, String>>, srcs: List<String>, pick: String?, persianDocument: Boolean? = null): List<Item?> {
        val persian = persianDocument
            ?: SubLanguages.persianDocument(pairs.indices.map { srcs.getOrNull(it).orEmpty() }, pairs.map { it.first.ifBlank { it.second } })
        return pairs.indices.map { i ->
            val (side, other) = pairs[i]
            if (side.isBlank() == other.isBlank()) return@map null
            val text = side.ifBlank { other }
            val known = srcs.getOrNull(i).orEmpty()
            if (!SubLanguages.translatesFrom(known, text, persian)) return@map null
            // A line that alone looks Persian in a document that isn't is Arabic.
            val from = if (SubLanguages.translatable(known)) known else SubLanguages.scriptLang(text)
                .let { if (it == SubLanguages.OLD_PERSIAN) SubLanguages.ARABIC else it }.ifEmpty { if (side.isBlank()) "en" else "he" }
            Item(text, from, SubLanguages.target(from, pick))
        }
    }

    /**
     * Fills the missing text of each (spoken-side, English-side) pair, calling [onLine] as each
     * one is done: the translation goes in the slot that is empty. Throws if a translation pack
     * can't be downloaded or translating fails.
     * @return how many lines the engine gave nothing for (they are left as they were).
     */
    suspend fun translateLines(
        context: Context,
        pairs: List<Pair<String, String>>,
        srcs: List<String>,
        pick: String?,
        onProgress: (Stage, Float) -> Unit,
        askForPacks: Boolean = true,
        persianDocument: Boolean? = null,
        onLine: (Int, String, String) -> Unit,
    ): Int {
        val todo = items(pairs, srcs, pick, persianDocument).withIndex().filter { it.value != null }
        if (todo.isEmpty()) return 0
        var skipped = 0
        Translator.translate(
            context,
            todo.map { it.value!! },
            onDownload = { onProgress(Stage.PACK, 0f) },
            onProgress = { onProgress(Stage.TRANSLATE, it) },
            askForPacks = askForPacks,
            onSkipped = { skipped++ },
        ) { k, out ->
            val i = todo[k].index
            val (he, en) = pairs[i]
            if (he.isBlank()) onLine(i, out, en) else onLine(i, he, out)
        }
        return skipped
    }

    /**
     * The spoken language of a line by which script most of its letters are in: "he", "ar", "fa",
     * "ru" or "en"; "" (don't translate) for lines without letters and for English letters in speech
     * that is in another language ([detected]: the Latin letters are then names or noise).
     */
    fun lineLanguage(text: String, detected: String): String {
        val script = SubLanguages.scriptLang(text)
        val otherLanguage = detected.isNotEmpty() && detected != "auto" && detected != "he" && detected != "en"
        return when {
            script == "en" && otherLanguage -> ""
            // The model knows which of the two it heard (a loan word with پ or گ doesn't make Arabic Persian).
            (script == "ar" || script == "fa") && (detected == "ar" || detected == "fa") -> detected
            // Arabic letters in another language (Urdu, Pashto, Kurdish, Uyghur...): neither Arabic nor Persian, don't translate as one.
            (script == "ar" || script == "fa") && detected !in listOf("", "auto", "he", "en") -> ""
            // Cyrillic letters in another language (Ukrainian, Bulgarian, Serbian...): not Russian, don't translate as it.
            script == "ru" && detected !in listOf("", "auto", "he", "en", "ru") -> ""
            else -> script
        }
    }

    class Sentence(val startMs: Long, val endMs: Long, val text: String, val words: List<TimedWord>)

    /** The sound's 20 ms envelope for the cues' times; null when it can't be read (the cues then go by the words' times). */
    private fun speechEnvelope(sound: PcmFile): FloatArray? = try { sound.envelope() } catch (e: Exception) { null }

    /**
     * Words -> sentences: a new one after . ? ! or a pause, or when it would grow past
     * [MAX_CHARS]. A sentence appears a little before its speech starts and leaves a little before it ends, by the sound's [envelope]
     * ([CueHold]; without it by the words' times), at least 0.8 s on screen, no overlaps, and no blink in a very short pause. Only the
     * sentences' times change: the words keep the times they were given.
     */
    fun sentences(words: List<Triple<Long, Long, String>>, envelope: FloatArray? = null, durationMs: Long? = null): List<Sentence> {
        val sorted = words.sortedBy { it.first }
        val groups = ArrayList<List<Triple<Long, Long, String>>>()
        // The groups cut only for their length, in the middle of what is said.
        val midway = HashSet<Int>()
        var cur = ArrayList<Triple<Long, Long, String>>()
        var chars = 0
        sorted.forEachIndexed { i, w ->
            cur += w
            chars += w.third.length + 1
            val next = sorted.getOrNull(i + 1)
            val end = SubLanguages.endsSentence(w.third)
            val pause = next != null && next.first - w.second > PAUSE_MS
            val full = next != null && chars + next.third.length > MAX_CHARS
            if (next == null || end || pause || full) {
                if (full && !end && !pause) midway += groups.size
                groups += cur
                cur = ArrayList()
                chars = 0
            }
        }
        // One word left alone after such a cut takes the end of the group before it along.
        for (i in midway) {
            val next = groups.getOrNull(i + 1)?.takeIf { it.size == 1 } ?: continue
            val g = groups[i]
            val n = takeAlong(g.map { it.third }, next[0].third)
            if (n == 0) continue
            groups[i] = g.dropLast(n)
            groups[i + 1] = g.takeLast(n) + next
        }
        val thr = if (envelope != null && envelope.isNotEmpty()) SilenceFinder.quietBelow(envelope) else 0f
        // A group whose words are not one word of the text each (a word with a space in it) keeps the word times: its words could not be told
        // apart later, and its own times are then what a bleep of them is made from.
        val holdable = BooleanArray(groups.size) { i -> groups[i].all { Subtitles.words(it.third).size == 1 } }
        // Where each sentence's speech starts, then when each appears, then when each leaves (against the next one).
        var before = 0L
        val onsets = LongArray(groups.size) { i ->
            val (start, end) = groups[i].first().let { it.first to it.second }
            val on = if (holdable[i]) CueHold.speechOnset(envelope, thr, start, min(end, groups.getOrNull(i + 1)?.first()?.first ?: Long.MAX_VALUE), before) else start
            before = max(before, groups[i].maxOf { it.second })
            on
        }
        // The times of a group that keeps its word times.
        fun plainEnd(i: Int): Long {
            val a = groups[i].first().first
            val next = groups.getOrNull(i + 1)?.first()?.first
            val e = max(groups[i].maxOf { it.second }, a + 800)
            return if (next == null) e else max(min(e, next), a)
        }
        val starts = LongArray(groups.size)
        for (i in groups.indices) {
            val a = groups[i].first().first
            starts[i] = if (!holdable[i]) a else {
                val s = CueHold.appears(onsets[i], if (i > 0) starts[i - 1] else null, if (i > 0) a - groups[i - 1].first().first else 0)
                // Never over one that keeps its word times.
                if (i > 0 && !holdable[i - 1]) max(s, min(a, plainEnd(i - 1))) else s
            }
        }
        val out = ArrayList<Sentence>()
        groups.forEachIndexed { i, g ->
            val a = starts[i]
            var b = if (holdable[i]) CueHold.leaves(a, CueHold.speechEnd(envelope, thr, g.last().first, g.maxOf { it.second }, onsets.getOrNull(i + 1)), starts.getOrNull(i + 1)) else plainEnd(i)
            // The last cue never outlasts the sound.
            if (durationMs != null && i == groups.lastIndex) b = min(b, max(durationMs, a + 200))
            out += Sentence(a, b, g.joinToString(" ") { it.third }, g.map { TimedWord(it.first, it.second) })
        }
        return out
    }

    /**
     * How many of the last words of [before] go with [lone], a word cut off alone: up to a comma among the last three, else one. 0 when
     * [before] would be left with less than two. The same in the web's lib/subtitles.ts.
     */
    internal fun takeAlong(before: List<String>, lone: String): Int {
        val most = min(3, before.size - 2)
        if (most < 1) return 0
        return (1..most).firstOrNull { n ->
            before[before.size - n - 1].trimEnd().lastOrNull()?.let { it in COMMAS } == true && before.takeLast(n).sumOf { it.length + 1 } + lone.length <= MAX_CHARS
        } ?: 1
    }

    private const val COMMAS = ",،;؛:"
    private const val PAUSE_MS = 700L

    /** Max characters per subtitle (about two short lines). */
    private const val MAX_CHARS = 64
}
