package com.elad.faceblur.subs

import kotlin.math.max

/** What one Whisper call on a window gave: its words (ms relative to the window) and the language it spoke or detected. */
class WindowResult(val words: List<RawWord>, val language: String)

/** Whisper has no memory left for a window (the JNI's copy failed or the heap ran out). */
class WindowOutOfMemory(cause: Throwable? = null) : Exception("out of memory in a transcription window", cause)

/** Even the shortest chunk did not fit in memory. */
class NotEnoughMemoryException(cause: Throwable? = null) : Exception("not enough memory to transcribe", cause)

/**
 * The loop over the chunks of a long sound (docs/specs/long-video.md, section 2). Pure (the Whisper call is [transcribe]), so the
 * whole loop is tested on the JVM with a fake recognizer.
 *
 * For each chunk of the plan, in order: read its window from the [PcmFile], transcribe it, keep the words it owns, hand them to
 * [onChunkDone] (the journal saves them there), go on. Chunks whose words are already in [saved] (a resumed job) are not run.
 * A memory failure splits that chunk in two (down to [ChunkPlan.MIN_CHUNK_SEC]) and runs the parts; when it can't be split,
 * [NotEnoughMemoryException].
 */
object ChunkRunner {
    class Result(val words: List<RawWord>, val language: String, val chunks: List<ChunkPlan.Chunk>)

    /**
     * @param lang "auto" or a language code: with auto, the first chunk that gives at least [MIN_WORDS_TO_LOCK] words decides the
     *   language and the rest are forced to it (as the detection was the first window only before); anything else is forced as it is.
     * @param saved the words of chunks done before, by their own start and end (ms).
     * @param transcribe the window's samples, the language to use and a progress callback (0..1 of this window) -> its words.
     * @param onChunkDone called with each chunk that was just run and its owned words.
     * @param onPlan called when a failure changed the plan (the chunks that remain are replaced by the new list).
     * @param onProgress 0..1 of the whole sound.
     * @param onChunkStart called before each chunk that will be run: how many chunks are done, and how many there are now.
     * @param lockedLanguage the language a run before this one decided (a resumed run), "" if none.
     */
    suspend fun run(
        sound: PcmFile,
        plan: List<ChunkPlan.Chunk>,
        lang: String,
        saved: Map<Pair<Long, Long>, List<RawWord>> = emptyMap(),
        transcribe: suspend (samples: FloatArray, lang: String, onWindowProgress: (Float) -> Unit) -> WindowResult,
        onChunkDone: (ChunkPlan.Chunk, List<RawWord>) -> Unit = { _, _ -> },
        onPlan: (List<ChunkPlan.Chunk>) -> Unit = {},
        isActive: () -> Boolean = { true },
        onProgress: (Float) -> Unit = {},
        onLanguage: (String) -> Unit = {},
        onChunkStart: (done: Int, total: Int) -> Unit = { _, _ -> },
        lockedLanguage: String = "",
    ): Result {
        val totalMs = sound.durationMs
        val env = sound.envelope()
        val queue = ArrayDeque(plan)
        val done = ArrayList<ChunkPlan.Chunk>()
        val words = LinkedHashMap<Long, List<RawWord>>()
        // A resumed run keeps the language the first run decided.
        var language = lockedLanguage.ifEmpty { lang }
        var locked = lang != "auto" || lockedLanguage.isNotEmpty()
        var detected = if (lang == "auto") lockedLanguage else lang
        var doneMs = 0L
        val rate = sound.rate
        fun report(frac: Float) = onProgress((frac).coerceIn(0f, 1f))
        while (queue.isNotEmpty()) {
            if (!isActive()) throw kotlinx.coroutines.CancellationException("subtitles stopped")
            val c = queue.removeFirst()
            val ownEnd = if (c.ownEndMs == Long.MAX_VALUE) totalMs else c.ownEndMs
            val ownMs = max(1L, ownEnd - c.ownStartMs)
            val prior = saved[c.ownStartMs to c.ownEndMs]
            if (prior != null) {
                words[c.ownStartMs] = prior
                done += c
                doneMs += ownMs
                report(doneMs.toFloat() / max(1L, totalMs))
                continue
            }
            onChunkStart(done.size, done.size + queue.size + 1)
            val a = c.readStartMs * rate / 1000
            val b = c.readEndMs * rate / 1000
            val use = if (locked) language else lang
            val result = try {
                val samples = sound.read(a, Math.toIntExact(b - a))
                transcribe(samples, use) { p -> report((doneMs + p.coerceIn(0f, 1f) * ownMs) / max(1L, totalMs)) }
            } catch (e: WindowOutOfMemory) {
                splitInto(queue, c, env, totalMs, e); onPlan(done + queue); continue
            } catch (e: OutOfMemoryError) {
                splitInto(queue, c, env, totalMs, e); onPlan(done + queue); continue
            }
            val mine = WordMerge.owned(result.words, c.readStartMs, c.ownStartMs, c.ownEndMs)
            if (!locked) {
                // The first chunk with enough speech decides the language; before that, each one detects again.
                if (result.language.isNotEmpty()) detected = result.language
                if (WordMerge.ownCount(mine, c.ownStartMs, c.ownEndMs) >= MIN_WORDS_TO_LOCK && detected.isNotEmpty()) {
                    locked = true
                    language = detected
                    onLanguage(detected)
                }
            }
            words[c.ownStartMs] = mine
            done += c
            doneMs += ownMs
            onChunkDone(c, mine)
            report(doneMs.toFloat() / max(1L, totalMs))
        }
        val merged = WordMerge.merge(done.mapNotNull { c -> words[c.ownStartMs]?.let { WordMerge.Part(c.ownStartMs, c.ownEndMs, it) } })
        return Result(merged, detected.ifEmpty { if (lang == "auto") "" else lang }, done)
    }

    const val MIN_WORDS_TO_LOCK = 3

    /** Puts [c] back as two shorter chunks at the front of [queue], or fails with [NotEnoughMemoryException] when it can't be shorter. */
    private fun splitInto(queue: ArrayDeque<ChunkPlan.Chunk>, c: ChunkPlan.Chunk, env: FloatArray, totalMs: Long, cause: Throwable) {
        val parts = ChunkPlan.split(c, env, totalMs) ?: throw NotEnoughMemoryException(cause)
        parts.asReversed().forEach { queue.addFirst(it) }
    }
}
