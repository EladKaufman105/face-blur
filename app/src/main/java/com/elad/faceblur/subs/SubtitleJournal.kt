package com.elad.faceblur.subs

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * What a long subtitle run has finished, on disk, so a kill costs at most one chunk (docs/specs/long-video.md, section 4).
 * `root/<key>/` holds `job.json` (what the run was: the video, the model, the language, the plan) and one `chunk-<start>-<end>.json`
 * per finished chunk (the words it owns). Every file is written to a temp file and renamed, so a kill never leaves half a file, and a
 * temp file is never read. Pure file logic (no Android classes except org.json), so it runs in the JVM unit tests.
 */
class SubtitleJournal(val root: File) {
    /** What a run was, as `job.json` says. */
    class JobFile(
        val key: String,
        val uri: String,
        val model: String,
        val modelSize: Long,
        val lang: String,
        val totalMs: Long,
        /** [ChunkPlan.constants] when the plan was made: another one means the plan would not be the same. */
        val constants: String,
        val plan: List<ChunkPlan.Chunk>,
        /** The language the first chunk with speech decided (with automatic), "" before. */
        val locked: String = "",
        val createdAt: Long = System.currentTimeMillis(),
    )

    /** Why a journal can't be resumed. */
    enum class Verdict { OK, VIDEO_CHANGED, VIDEO_GONE, MODEL_CHANGED, PLAN_CHANGED, LANG_CHANGED, OLD }

    /** What is true now, to compare a journal with. */
    class Now(
        val key: String?, val uriOpens: Boolean, val modelName: String?, val modelSize: Long, val constants: String,
        val nowMs: Long = System.currentTimeMillis(),
        /** The language of the run being asked for (null: not asking, as when the sheet only looks for a journal to offer). */
        val lang: String? = null,
    )

    fun dir(key: String) = File(root, key)

    /** Starts the journal of a run: [job] is written and any earlier chunks of this video are removed. */
    fun create(job: JobFile) {
        delete(job.key)
        dir(job.key).mkdirs()
        writeAtomic(File(dir(job.key), JOB), jobJson(job).toString())
    }

    /** The job file of [key], or null if there is none or it can't be read (a damaged journal is deleted). */
    fun read(key: String): JobFile? {
        val f = File(dir(key), JOB)
        if (!f.exists()) return null
        return try {
            val j = JSONObject(f.readText())
            if (j.getInt("v") != VERSION) throw IOException("version")
            val plan = j.getJSONArray("plan")
            JobFile(
                key = j.getString("key"), uri = j.getString("uri"), model = j.getString("model"), modelSize = j.getLong("modelSize"),
                lang = j.getString("lang"), totalMs = j.getLong("totalMs"), constants = j.getString("constants"),
                plan = (0 until plan.length()).map { i -> plan.getJSONArray(i).let { ChunkPlan.Chunk(it.getLong(0), it.getLong(1), it.getLong(2), it.getLong(3)) } },
                locked = j.optString("locked", ""), createdAt = j.getLong("createdAt"),
            ).also { if (it.key != key) throw IOException("key") }
        } catch (e: Exception) {
            delete(key)
            null
        }
    }

    /** Rewrites the plan (a chunk was split after a memory failure) and the locked language. */
    fun update(job: JobFile) {
        if (!File(dir(job.key), JOB).exists()) return
        writeAtomic(File(dir(job.key), JOB), jobJson(job).toString())
    }

    /** Saves the owned [words] of [chunk]. */
    fun writeChunk(key: String, chunk: ChunkPlan.Chunk, words: List<RawWord>) {
        val a = JSONArray()
        for (w in words) {
            val e = JSONArray().put(w.startMs).put(w.endMs).put(w.text)
            w.dtw?.let { e.put(it.first).put(it.last).put(it.comma) }
            a.put(e)
        }
        val j = JSONObject().put("v", VERSION).put("own", JSONArray().put(chunk.ownStartMs).put(chunk.ownEndMs)).put("words", a)
        dir(key).mkdirs()
        writeAtomic(File(dir(key), chunkName(chunk)), j.toString())
    }

    /** The finished chunks' words, by (own start, own end). A chunk file that can't be read is deleted (that chunk runs again). */
    fun readChunks(key: String): Map<Pair<Long, Long>, List<RawWord>> {
        val out = LinkedHashMap<Pair<Long, Long>, List<RawWord>>()
        val files = dir(key).listFiles { f -> f.name.startsWith("chunk-") && f.name.endsWith(".json") } ?: return out
        for (f in files.sortedBy { it.name }) {
            try {
                val j = JSONObject(f.readText())
                if (j.getInt("v") != VERSION) throw IOException("version")
                val own = j.getJSONArray("own")
                val ws = j.getJSONArray("words")
                out[own.getLong(0) to own.getLong(1)] = (0 until ws.length()).map { i ->
                    val e = ws.getJSONArray(i)
                    RawWord(e.getLong(0), e.getLong(1), e.getString(2), if (e.length() >= 6) DtwSpan.Word(e.getLong(3), e.getLong(4), e.getLong(5)) else null)
                }
            } catch (e: Exception) {
                f.delete()
            }
        }
        return out
    }

    /** How far the run got: the share of the sound that the finished chunks own (0..100). */
    fun percent(job: JobFile, done: Map<Pair<Long, Long>, List<RawWord>>): Int {
        if (job.totalMs <= 0) return 0
        var ms = 0L
        for (c in job.plan) if (done.containsKey(c.ownStartMs to c.ownEndMs)) ms += (if (c.ownEndMs == Long.MAX_VALUE) job.totalMs else c.ownEndMs) - c.ownStartMs
        return (ms * 100 / job.totalMs).toInt().coerceIn(0, 100)
    }

    /**
     * Whether [job] can go on: the video is the same (its key), still opens, the model file is the same (name and size), and the
     * plan's numbers are the ones this version uses. Anything else: start over.
     */
    fun verdict(job: JobFile, now: Now): Verdict = when {
        now.nowMs - job.createdAt > MAX_AGE_MS -> Verdict.OLD
        !now.uriOpens -> Verdict.VIDEO_GONE
        now.key != job.key -> Verdict.VIDEO_CHANGED
        now.modelName != job.model || now.modelSize != job.modelSize -> Verdict.MODEL_CHANGED
        now.constants != job.constants -> Verdict.PLAN_CHANGED
        now.lang != null && now.lang != job.lang -> Verdict.LANG_CHANGED
        else -> Verdict.OK
    }

    fun delete(key: String) {
        dir(key).deleteRecursively()
    }

    /** Deletes every journal made for the video [uri] (a project of it was deleted), whether or not the video still opens. Returns their keys (they are also the names of the sound files). */
    fun deleteByUri(uri: String): List<String> {
        val gone = ArrayList<String>()
        for (k in keys()) if (runCatching { read(k)?.uri == uri }.getOrDefault(false)) { delete(k); gone += k }
        return gone
    }

    /** All the journals' keys (folders with a job file). */
    fun keys(): List<String> = root.listFiles { f -> f.isDirectory && File(f, JOB).exists() }?.map { it.name } ?: emptyList()

    /** Deletes journals older than [maxAgeMs] and leftovers (temp files, folders without a job file), then the oldest while the rest is over [maxBytes]. */
    fun sweep(now: Long = System.currentTimeMillis(), maxAgeMs: Long = MAX_AGE_MS, maxBytes: Long = MAX_BYTES, keep: Set<String> = emptySet()) {
        // [keep]: the journals of the runs that are going now are left alone (their temp files are in use). A folder or temp file made in the last
        // minutes is a run that is just starting: not a leftover.
        val dirs = root.listFiles { f -> f.isDirectory && f.name !in keep } ?: return
        val live = ArrayList<Pair<File, Long>>()
        for (d in dirs) {
            val job = File(d, JOB)
            if (!job.exists()) { if (now - d.lastModified() > FRESH_MS) d.deleteRecursively(); continue }
            if (now - readCreated(d) > maxAgeMs) { d.deleteRecursively(); continue }
            d.listFiles { f -> f.name.endsWith(".tmp") && now - f.lastModified() > FRESH_MS }?.forEach { it.delete() }
            live += d to (d.walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: 0L)
        }
        var total = live.sumOf { (d, _) -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        for ((d, _) in live.sortedBy { it.second }) {
            if (total <= maxBytes) break
            total -= d.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            d.deleteRecursively()
        }
    }

    private fun readCreated(d: File): Long = try { JSONObject(File(d, JOB).readText()).getLong("createdAt") } catch (e: Exception) { 0L }

    private fun jobJson(j: JobFile): JSONObject = JSONObject()
        .put("v", VERSION).put("key", j.key).put("uri", j.uri).put("model", j.model).put("modelSize", j.modelSize)
        .put("lang", j.lang).put("totalMs", j.totalMs).put("constants", j.constants).put("locked", j.locked).put("createdAt", j.createdAt)
        .put("plan", JSONArray().also { a -> for (c in j.plan) a.put(JSONArray().put(c.ownStartMs).put(c.ownEndMs).put(c.readStartMs).put(c.readEndMs)) })

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        /** Folders and temp files younger than this are a run that is starting, never leftovers. */
        const val FRESH_MS = 5 * 60_000L
        const val JOB = "job.json"
        const val VERSION = 2
        const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
        const val MAX_BYTES = 50L * 1024 * 1024

        fun chunkName(c: ChunkPlan.Chunk) = "chunk-${c.ownStartMs}-${if (c.ownEndMs == Long.MAX_VALUE) "end" else c.ownEndMs.toString()}.json"
    }
}
