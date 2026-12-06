package com.elad.faceblur.subs

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Test 3 of docs/specs/long-video.md, on a desktop: the same sound transcribed whole (one window) and in small chunks by the real
 * [ChunkRunner] and the real Whisper (whisper.cpp through [WhisperNative], built for the host). Compares the words: none lost
 * at a cut, the share of equal text, and the time differences. See scripts/long-video/whisper-compare.sh.
 *
 * Usage: WhisperCompare <model.bin> <16 kHz mono 16-bit wav> <lang> <chunkSec> [threads]
 */
fun main(a: Array<String>) {
    val (model, wav, lang) = a
    val chunkSec = a[3].toInt()
    val threads = a.getOrNull(4)?.toInt() ?: 2
    val b = File(wav).readBytes()
    val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    var pos = 12
    var off = -1
    var len = 0
    while (pos < b.size - 8) {
        val id = String(b, pos, 4); val l = bb.getInt(pos + 4)
        if (id == "data") { off = pos + 8; len = l; break }
        pos += 8 + l
    }
    require(off >= 0)
    val x = FloatArray(len / 2) { bb.getShort(off + 2 * it) / 32768f }
    val dir = File(System.getProperty("java.io.tmpdir"), "wc-" + System.nanoTime()).also { it.mkdirs() }
    val w = PcmFile.create(dir, "s"); w.write(x, x.size); val sound = w.finish()
    println("sound ${sound.durationMs / 1000.0} s, model $model, lang $lang, chunks of $chunkSec s")
    val h = WhisperNative.init(model)
    check(h != 0L) { "model failed" }
    suspend fun tr(s: FloatArray, l: String, p: (Float) -> Unit): WindowResult {
        val t0 = System.currentTimeMillis()
        val r = WhisperNative.transcribe(h, s, l, threads, 1, null) { p(it / 100f) }
        check(r == 0) { "transcribe $r" }
        val res = WhisperWords.collect(h, l)
        println("  window ${s.size / 16000.0} s: ${res.words.size} words in ${(System.currentTimeMillis() - t0) / 1000.0} s")
        return res
    }
    // WC_WHOLE=<dump of an earlier run>: its whole-sound words (W lines) are reused, so only the chunked pass runs again (the whole pass is the slow one).
    val wholeWords: List<RawWord> = System.getenv("WC_WHOLE")?.let { f ->
        println("whole: reused from $f")
        File(f).readLines().filter { it.startsWith("W\t") }.map { l -> l.split("\t").let { RawWord(it[1].toLong(), it[2].toLong(), it[3], null) } }
    } ?: kotlinx.coroutines.runBlocking {
        println("whole:")
        ChunkRunner.run(sound, listOf(ChunkPlan.Chunk(0, Long.MAX_VALUE, 0, sound.durationMs)), lang, transcribe = ::tr).words
    }
    val plan = ChunkPlan.plan(sound.durationMs.coerceAtLeast(ChunkPlan.SINGLE_PASS_SEC * 1000L + 1), sound.envelope(), chunkSec)
        .let { if (sound.durationMs <= ChunkPlan.SINGLE_PASS_SEC * 1000L) ChunkPlan.fromCuts(planCuts(sound, chunkSec), sound.durationMs) else it }
    println("plan: ${plan.size} chunks: " + plan.joinToString { "${it.ownStartMs / 1000.0}" })
    val chunked = kotlinx.coroutines.runBlocking {
        println("chunked:")
        ChunkRunner.run(sound, plan, lang, transcribe = ::tr)
    }
    WhisperNative.free(h)
    report(wholeWords, chunked.words, plan, System.getenv("WC_DUMP")?.let { File(it) })
    dir.deleteRecursively()
}

/** Cuts every [chunkSec] seconds snapped to quiet places (for a sound under the single pass limit, to test small chunks on a short clip). */
private fun planCuts(s: PcmFile, chunkSec: Int): List<Long> {
    val env = s.envelope()
    val cuts = ArrayList<Long>()
    var k = 1
    while (k * chunkSec * 1000L < s.durationMs) { cuts += ChunkPlan.snap(k * chunkSec * 1000L, env, s.durationMs); k++ }
    while (cuts.isNotEmpty() && s.durationMs - cuts.last() < ChunkPlan.MIN_TAIL_SEC * 1000L) cuts.removeAt(cuts.size - 1)
    return cuts
}

private fun norm(t: String) = t.filter { it.isLetterOrDigit() }.lowercase()

/**
 * Pairs each word of the whole run with the word of the chunked run that has the same text and the nearest start within [WINDOW_MS]
 * (a one-to-one match, by time). The test clip repeats one sentence, so matching by text order alone can pair words of different
 * repeats; time keeps the pairs honest. Writes both word lists to [dump] (if given) so the report can be made again without Whisper.
 */
private const val WINDOW_MS = 1500L

private fun report(whole: List<RawWord>, chunked: List<RawWord>, plan: List<ChunkPlan.Chunk>, dump: File? = null) {
    dump?.let { d ->
        d.writeText(whole.joinToString("\n", prefix = "", postfix = "\n") { "W\t${it.startMs}\t${it.endMs}\t${it.text}" } +
            chunked.joinToString("\n", postfix = "\n") { "C\t${it.startMs}\t${it.endMs}\t${it.text}" })
    }
    val n = whole.size; val m = chunked.size
    val taken = BooleanArray(m)
    val pairs = ArrayList<Pair<RawWord, RawWord>>()
    val onlyWhole = ArrayList<RawWord>()
    for (w in whole) {
        var best = -1; var bd = Long.MAX_VALUE
        for (j in 0 until m) {
            if (taken[j] || norm(chunked[j].text) != norm(w.text)) continue
            val dd = abs(chunked[j].startMs - w.startMs)
            if (dd <= WINDOW_MS && dd < bd) { bd = dd; best = j }
        }
        if (best >= 0) { taken[best] = true; pairs += w to chunked[best] } else onlyWhole += w
    }
    val onlyChunked = chunked.indices.filter { !taken[it] }.map { chunked[it] }
    val equal = pairs.size
    val textShare = 100.0 * equal / maxOf(1, maxOf(n, m))
    val diffs = pairs.map { abs(it.first.startMs - it.second.startMs) }.sorted()
    val ends = pairs.map { abs(it.first.endMs - it.second.endMs) }.sorted()
    fun q(l: List<Long>, p: Double) = if (l.isEmpty()) 0 else l[((l.size - 1) * p).toInt()]
    println("words: whole $n, chunked $m; same word within ${WINDOW_MS} ms: $equal (${"%.2f".format(textShare)} %)")
    println("start time difference of matched words: median ${q(diffs, 0.5)} ms, p95 ${q(diffs, 0.95)} ms, max ${diffs.lastOrNull() ?: 0} ms; end: median ${q(ends, 0.5)}, p95 ${q(ends, 0.95)}, max ${ends.lastOrNull() ?: 0}")
    println("within 100 ms: ${diffs.count { it <= 100 }} of $equal start times")
    val cuts = plan.drop(1).map { it.ownStartMs }
    fun nearCut(t: Long) = cuts.any { abs(it - t) <= 4000 }
    println("only in whole: ${onlyWhole.map { "${it.text}@${it.startMs}" }}")
    println("only in chunked: ${onlyChunked.map { "${it.text}@${it.startMs}" }}")
    println("not matched within 4 s of a cut: ${(onlyWhole + onlyChunked).count { nearCut(it.startMs) }} of ${onlyWhole.size + onlyChunked.size}; elsewhere: ${(onlyWhole + onlyChunked).count { !nearCut(it.startMs) }}")
    val lostNear = onlyWhole.filter { nearCut(it.startMs) }
    println("words of the whole run with no match near a cut: ${lostNear.map { it.text + "@" + it.startMs }}")
    println("RESULT same=${"%.2f".format(textShare)}% startP95=${q(diffs, 0.95)}ms startMax=${diffs.lastOrNull() ?: 0}ms within100=${diffs.count { it <= 100 }}/$equal")
}
