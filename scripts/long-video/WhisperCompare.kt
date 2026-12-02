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
    val whole = kotlinx.coroutines.runBlocking {
        println("whole:")
        ChunkRunner.run(sound, listOf(ChunkPlan.Chunk(0, Long.MAX_VALUE, 0, sound.durationMs)), lang, transcribe = ::tr)
    }
    val plan = ChunkPlan.plan(sound.durationMs.coerceAtLeast(ChunkPlan.SINGLE_PASS_SEC * 1000L + 1), sound.envelope(), chunkSec)
        .let { if (sound.durationMs <= ChunkPlan.SINGLE_PASS_SEC * 1000L) ChunkPlan.fromCuts(planCuts(sound, chunkSec), sound.durationMs) else it }
    println("plan: ${plan.size} chunks: " + plan.joinToString { "${it.ownStartMs / 1000.0}" })
    val chunked = kotlinx.coroutines.runBlocking {
        println("chunked:")
        ChunkRunner.run(sound, plan, lang, transcribe = ::tr)
    }
    WhisperNative.free(h)
    report(whole.words, chunked.words, plan)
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

private fun report(whole: List<RawWord>, chunked: List<RawWord>, plan: List<ChunkPlan.Chunk>) {
    // Align the word texts (edit distance on normalized words).
    val n = whole.size; val m = chunked.size
    val d = Array(n + 1) { IntArray(m + 1) }
    for (i in 0..n) d[i][0] = i
    for (j in 0..m) d[0][j] = j
    for (i in 1..n) for (j in 1..m) d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (norm(whole[i - 1].text) == norm(chunked[j - 1].text)) 0 else 1)
    var i = n; var j = m
    val pairs = ArrayList<Pair<RawWord, RawWord>>()
    var onlyWhole = ArrayList<RawWord>(); var onlyChunked = ArrayList<RawWord>(); var differ = ArrayList<Pair<RawWord, RawWord>>()
    while (i > 0 || j > 0) {
        when {
            i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + (if (norm(whole[i - 1].text) == norm(chunked[j - 1].text)) 0 else 1) -> {
                if (norm(whole[i - 1].text) == norm(chunked[j - 1].text)) pairs += whole[i - 1] to chunked[j - 1] else differ += whole[i - 1] to chunked[j - 1]
                i--; j--
            }
            i > 0 && d[i][j] == d[i - 1][j] + 1 -> { onlyWhole += whole[i - 1]; i-- }
            else -> { onlyChunked += chunked[j - 1]; j-- }
        }
    }
    val equal = pairs.size
    val textShare = 100.0 * equal / maxOf(1, maxOf(n, m))
    val diffs = pairs.map { abs(it.first.startMs - it.second.startMs) }.sorted()
    val ends = pairs.map { abs(it.first.endMs - it.second.endMs) }.sorted()
    fun q(l: List<Long>, p: Double) = if (l.isEmpty()) 0 else l[((l.size - 1) * p).toInt()]
    println("words: whole $n, chunked $m; equal text $equal (${"%.2f".format(textShare)} %)")
    println("start time difference of equal words: median ${q(diffs, 0.5)} ms, p95 ${q(diffs, 0.95)} ms, max ${diffs.lastOrNull() ?: 0} ms; end: median ${q(ends, 0.5)}, p95 ${q(ends, 0.95)}, max ${ends.lastOrNull() ?: 0}")
    val cuts = plan.drop(1).map { it.ownStartMs }
    fun nearCut(t: Long) = cuts.any { abs(it - t) <= 4000 }
    println("only in whole: ${onlyWhole.map { "${it.text}@${it.startMs}" }}")
    println("only in chunked: ${onlyChunked.map { "${it.text}@${it.startMs}" }}")
    println("different text: ${differ.map { "${it.first.text}/${it.second.text}@${it.first.startMs}" }}")
    println("differences within 4 s of a cut: ${(onlyWhole + onlyChunked).count { nearCut(it.startMs) } + differ.count { nearCut(it.first.startMs) }} of ${onlyWhole.size + onlyChunked.size + differ.size}")
    val lost = onlyWhole.filter { nearCut(it.startMs) }
    println(if (lost.isEmpty()) "no word of the whole run is missing at a cut" else "MISSING at a cut: ${lost.map { it.text }}")
    println("RESULT text=${"%.2f".format(textShare)}% startP95=${q(diffs, 0.95)}ms startMax=${diffs.lastOrNull() ?: 0}ms")
}
