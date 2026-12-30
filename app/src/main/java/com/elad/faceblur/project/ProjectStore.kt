package com.elad.faceblur.project

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.Det
import com.elad.faceblur.analysis.FrameStore
import com.elad.faceblur.audio.AudioEdit
import com.elad.faceblur.audio.VoiceFx
import com.elad.faceblur.effects.Background
import com.elad.faceblur.edit.Cue
import com.elad.faceblur.edit.EditModel
import com.elad.faceblur.edit.EditState
import com.elad.faceblur.edit.EditTrack
import com.elad.faceblur.subs.SpokenWord
import com.elad.faceblur.edit.SfxClip
import com.elad.faceblur.edit.Subtitles
import com.elad.faceblur.edit.TimedWord
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.TreeMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** A saved project, as listed on the home screen. */
class ProjectMeta(
    val id: String,
    val name: String,
    val uri: Uri,
    val created: Long,
    val updated: Long,
    val durationMs: Long,
    val subtitlesOnly: Boolean,
    val blurs: Int,
    val cues: Int,
    /** Space it takes on the phone. */
    val bytes: Long,
    /** Words bleeped (see [Subtitles.bleepedWordCount]). */
    val bleeped: Int = 0,
    /** The voice is changed (or muted). */
    val voice: Boolean = false,
    /** Sound effects placed. */
    val sounds: Int = 0,
    /** The background is replaced (behind the people or a green / blue screen). */
    val background: Boolean = false,
    /** Stretches cut out of the video. */
    val removed: Int = 0,
    /**
     * Saved before project.json kept [bleeped], [sounds] and [removed]: they were read from the
     * edits (see [ProjectStore.keepCounts]).
     */
    val countsFromEdits: Boolean = false,
    /** The batch it was made in (projects of one batch are shown as one folder); null: not from a batch. */
    val batchId: String? = null,
    /** When that batch started (the folder's default name). */
    val batchAt: Long = 0L,
    /** The folder's own name if it was renamed; null: named by its date and time. */
    val batchName: String? = null,
    /** [THUMB_STAMP] when the stored picture was drawn with the blurs over it; anything else: it was not. */
    val thumbStamp: Int = 0,
    /** Face blur was asked for and never finished: the faces are NOT blurred. */
    val unfinished: Boolean = false,
)

/**
 * The picture to store with a project: the video's frame and the blurs over it. [cover] null: the
 * detection is not done, so no picture can be drawn yet.
 */
class ProjectPicture(val frame: Bitmap?, val cover: ThumbCover?)

/** A project read back: its settings (JSON), the analysis, and the edits. */
class LoadedProject(val meta: ProjectMeta, val json: JSONObject, val analysis: AnalysisResult, val edits: EditState?)

/**
 * Projects in the app's own storage, one folder each:
 * project.json (video, settings, look), analysis.bin (what the analysis found), edits.bin
 * (blurs, subtitles, bleeps), frames.bin (the analysis frames, for tracking by hand) and thumb.jpg.
 * Nothing of the video itself is copied; it's read from where it is.
 */
object ProjectStore {
    private const val ANALYSIS_VERSION = 1
    private const val EDITS_VERSION = 5

    /** Starts the trailer of the edits file (the recognizer's times of mended words): a trailer of another layout does not begin with it. */
    private const val TRAILER_MAGIC = 0x57545234

    /** The second trailer section, after the first: the DTW bleep stretch of each word (see [TimedWord.dtwStartMs]). */
    private const val PEOPLE_MAGIC = 0x50504c31
    private const val APART_MAGIC = 0x41505431
    private const val DTW_MAGIC = 0x44545731
    /** The frame times the blurs are numbered by (see [EditState.times]). */
    private const val TIMES_MAGIC = 0x544d5331
    /** Starts the recording's words and each subtitle's own word places (the section after the DTW stretches). */
    private const val WORDS_MAGIC = 0x57445331
    /** The guessed boxes (see HoleCover), the last section of both files: an older app stops reading before it; a file without it has none. */
    private const val COVER_MAGIC = 0x43565231
    private const val APPROVED_MAGIC = 0x4f4b5431
    private const val AUTO_MAGIC = 0x41555431

    fun root(context: Context) = File(context.filesDir, "projects")

    fun dir(context: Context, id: String) = File(root(context), id)

    fun thumb(context: Context, id: String) = File(dir(context, id), "thumb.jpg")

    fun newId(): String = System.currentTimeMillis().toString(36) + "-" + UUID.randomUUID().toString().take(6)

    /** Saved projects, last edited first. */
    fun list(context: Context): List<ProjectMeta> {
        val all = (root(context).listFiles { f -> f.isDirectory } ?: emptyArray())
            .mapNotNull { d -> runCatching { meta(d.name, readJson(d), d) }.getOrNull() }
            .map { coarsenBare(context, it) }
            .sortedByDescending { it.updated }
        countsRead.keys.retainAll(all.mapTo(HashSet()) { it.id })
        return all
    }

    /**
     * A picture an earlier version stored as it was, of a project with blurs (or a detection that did
     * not finish): made coarse in the file itself, once, when the list first reads it.
     */
    private fun coarsenBare(context: Context, p: ProjectMeta): ProjectMeta {
        if (!(p.blurs > 0 || p.unfinished) || p.thumbStamp == THUMB_STAMP || p.thumbStamp == THUMB_COARSE) return p
        val d = dir(context, p.id)
        return runCatching {
            synchronized(jsonLock) {
                val json = readJson(d)
                // Saved meanwhile: that save has dealt with the picture.
                val stamp = json.optInt("thumbStamp")
                if (stamp != THUMB_STAMP && stamp != THUMB_COARSE) {
                    val file = thumb(context, p.id)
                    val made = loadThumb(context, p.id)?.let { old -> runCatching { writeJpeg(file, coarsePicture(old)) }.isSuccess } == true
                    if (!made) file.delete()
                    json.put("thumbStamp", THUMB_COARSE)
                    atomic(File(d, "project.json")) { it.writeText(json.toString()) }
                }
                meta(p.id, json, d)
            }
        }.getOrDefault(p)
    }

    /**
     * Read-modify-write of project.json (saves, renames, relinks, [keepCounts]) one at a time, so
     * none of them loses another's change.
     */
    private val jsonLock = Any()

    private fun readJson(d: File) = JSONObject(File(d, "project.json").readText())

    /** [edits], when they're read anyway, spare reading them again for a project saved before its counts were kept. */
    private fun meta(id: String, o: JSONObject, d: File, edits: EditState? = null): ProjectMeta {
        val old = if (o.has("sounds")) null else edits?.let { countsOf(it) } ?: oldCounts(id, d)
        return ProjectMeta(
            id = id,
            name = o.optString("name"),
            uri = Uri.parse(o.getString("uri")),
            created = o.optLong("created"),
            updated = o.optLong("updated"),
            durationMs = o.optLong("durationMs"),
            subtitlesOnly = o.optBoolean("subtitlesOnly"),
            blurs = o.optInt("blurs"),
            cues = o.optInt("cues"),
            bytes = d.listFiles()?.sumOf { it.length() } ?: 0L,
            bleeped = if (o.has("bleeped")) o.optInt("bleeped") else old?.bleeped ?: 0,
            voice = AudioEdit.fromJson(o.optJSONObject("audio")).voice != VoiceFx.NONE,
            sounds = if (o.has("sounds")) o.optInt("sounds") else old?.sounds ?: 0,
            background = Background.fromJson(o.optJSONObject("background")).active,
            removed = if (o.has("removed")) o.optInt("removed") else old?.removed ?: 0,
            countsFromEdits = old != null,
            batchId = o.optString("batchId").takeIf { it.isNotBlank() },
            batchAt = o.optLong("batchAt"),
            batchName = o.optString("batchName").takeIf { it.isNotBlank() },
            thumbStamp = o.optInt("thumbStamp"),
            unfinished = o.optBoolean("faceBlurPending"),
        )
    }

    /** What the list shows of a project's edits besides blurs and subtitles (kept in project.json). */
    private class Counts(val bleeped: Int, val sounds: Int, val removed: Int) {
        fun putIn(o: JSONObject) {
            o.put("bleeped", bleeped)
            o.put("sounds", sounds)
            o.put("removed", removed)
        }
    }

    private fun countsOf(e: EditState) = Counts(Subtitles.bleepedWordCount(e.cues, e.bleeps), e.sfx.size, e.removed.size)

    /** [Counts] read from a project's edits.bin, by its id, with the time the file was written. */
    private val countsRead = ConcurrentHashMap<String, Pair<Long, Counts>>()

    /**
     * The counts of a project saved before project.json kept them, from its edits.bin (read once,
     * until the file changes). Null without edits.
     */
    private fun oldCounts(id: String, d: File): Counts? {
        val f = File(d, "edits.bin")
        if (!f.exists()) return null
        val stamp = f.lastModified()
        countsRead[id]?.let { (at, c) -> if (at == stamp) return c }
        val e = runCatching { readEdits(f) }.getOrNull() ?: return null
        return countsOf(e).also { countsRead[id] = stamp to it }
    }

    /**
     * Keeps in project.json the counts of a project saved before it had them (read from its
     * edits), so listing it no longer reads them. Only adds what's missing; nothing else changes.
     * Not for the open project (its own saves keep them).
     */
    fun keepCounts(context: Context, id: String) {
        val d = dir(context, id)
        synchronized(jsonLock) {
            if (!d.exists()) return
            val json = readJson(d)
            if (json.has("sounds")) return
            val c = oldCounts(id, d) ?: return
            c.putIn(json)
            atomic(File(d, "project.json")) { it.writeText(json.toString()) }
        }
    }

    /**
     * Starts a project for a new editing session: keeps read access to the video, writes the
     * analysis, moves the analysis frames in and saves a picture. [json] is the first save.
     */
    fun create(context: Context, id: String, analysis: AnalysisResult, picture: ProjectPicture, json: JSONObject, edits: EditState) {
        val d = dir(context, id).apply { mkdirs() }
        keepAccess(context, Uri.parse(json.getString("uri")))
        val framesOk = analysis.frames?.moveTo(File(d, "frames.bin")) == true
        atomic(File(d, "analysis.bin")) { writeAnalysis(it, analysis, framesOk) }
        save(context, id, json, edits, picture)
    }

    /**
     * Saves the edits, and [fields] into project.json (other fields kept). Each file is replaced
     * whole, so a crash never leaves half a file. thumb.jpg is made again from [picture] (see
     * [thumbWrite]): the old one goes before the new edits are written, so no kill in between
     * leaves a picture that misses one of their blurs.
     */
    fun save(context: Context, id: String, fields: JSONObject, edits: EditState, picture: ProjectPicture? = null) {
        val d = dir(context, id)
        synchronized(jsonLock) {
            if (!d.exists()) return // deleted meanwhile
            val json = runCatching { readJson(d) }.getOrElse { JSONObject() }
            for (k in fields.keys()) json.put(k, fields.get(k))
            val write = thumbWrite(edits.tracks.size, json.optBoolean("faceBlurPending"), picture?.frame != null, picture?.cover?.complete)
            if (write != ThumbWrite.KEEP) thumb(context, id).delete()
            atomic(File(d, "edits.bin")) { writeEdits(it, edits) }
            json.put("thumbStamp", writeThumb(context, id, write, picture))
            json.put("updated", System.currentTimeMillis())
            // What the list shows, so listing reads project.json only.
            json.put("blurs", edits.tracks.size)
            json.put("cues", edits.cues.size)
            countsOf(edits).putIn(json)
            atomic(File(d, "project.json")) { it.writeText(json.toString()) }
        }
    }

    /** Makes thumb.jpg as [write] says. Returns the stamp that goes with what is in the file now. */
    private fun writeThumb(context: Context, id: String, write: ThumbWrite, picture: ProjectPicture?): Int {
        if (write == ThumbWrite.KEEP) return 0
        val file = thumb(context, id)
        val bmp = picture?.frame
        val stamp = when (write) {
            ThumbWrite.COVERED -> THUMB_STAMP
            ThumbWrite.REAL -> 0
            else -> THUMB_COARSE
        }
        if (write != ThumbWrite.NONE && bmp != null) {
            val made = runCatching {
                val s = 320f / maxOf(bmp.width, bmp.height)
                val small = if (s < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1), (bmp.height * s).toInt().coerceAtLeast(1), true) else bmp
                val faces = picture?.cover?.faces.orEmpty()
                writeJpeg(
                    file,
                    when (write) {
                        ThumbWrite.REAL -> small
                        ThumbWrite.COVERED -> coveredPicture(small, faces)
                        else -> coarsePicture(coveredPicture(small, faces))
                    },
                )
            }.isSuccess
            if (made) return stamp
        }
        file.delete()
        return if (write == ThumbWrite.REAL) 0 else THUMB_COARSE
    }

    /** Through a temporary file, so the picture is replaced whole. */
    private fun writeJpeg(file: File, picture: Bitmap) =
        atomic(file) { f -> FileOutputStream(f).use { check(picture.compress(Bitmap.CompressFormat.JPEG, 85, it)) } }

    fun load(context: Context, id: String): LoadedProject {
        val d = dir(context, id)
        val json = readJson(d)
        val analysis = readAnalysis(File(d, "analysis.bin"), File(d, "frames.bin"))
        val edits = File(d, "edits.bin").takeIf { it.exists() }?.let { runCatching { readEdits(it) }.getOrNull() }
            ?.let { onFramesOf(it, analysis.times) }
        return LoadedProject(meta(id, json, d, edits), json, analysis, edits)
    }

    /**
     * The project's face detection was run after it was made (a subtitles-only project, "Find
     * faces"): the analysis is written again, whole and flushed to the disk, and only then is the
     * project no longer subtitles-only or waiting for its detection.
     */
    fun replaceAnalysis(context: Context, id: String, analysis: AnalysisResult) {
        val d = dir(context, id)
        if (!d.exists()) return
        val framesOk = analysis.frames?.moveTo(File(d, "frames.bin")) == true
        atomic(File(d, "analysis.bin"), durable = true) { writeAnalysis(it, analysis, framesOk) }
        synchronized(jsonLock) {
            val json = runCatching { readJson(d) }.getOrElse { JSONObject() }
            json.put("subtitlesOnly", false)
            json.put("faceBlurPending", false)
            atomic(File(d, "project.json"), durable = true) { it.writeText(json.toString()) }
        }
    }

    /** [fields] as written while analysis.bin is not the session's analysis: faces not searched, whatever the editor shows. */
    fun heldBack(fields: JSONObject, wanted: Boolean): JSONObject =
        JSONObject(fields.toString()).put("subtitlesOnly", true).put("faceBlurPending", wanted)

    /**
     * A first detection's result goes to the disk. The blurs first (as of a video still not searched, with their frames' times), then
     * the analysis, which alone takes the unfinished marks off ([replaceAnalysis]), then the save as it is. A kill or a failed write at
     * any point leaves a project that reads as unfinished, or one that is whole. [written] is called once the analysis is on the disk.
     */
    fun saveDetection(context: Context, id: String, fields: JSONObject, edits: EditState, picture: ProjectPicture?, analysis: AnalysisResult, written: () -> Unit) {
        save(context, id, heldBack(fields, wanted = true), edits.withTimes(analysis.times), picture)
        replaceAnalysis(context, id, analysis)
        written()
        save(context, id, fields, edits, picture)
    }

    /** Points the project at another copy of its video (the old one can't be read any more). */
    fun relink(context: Context, id: String, uri: Uri) {
        val d = dir(context, id)
        // Outside the lock, so the lock never waits on a system call.
        keepAccess(context, uri)
        val old = synchronized(jsonLock) {
            val json = readJson(d)
            val prev = Uri.parse(json.getString("uri"))
            json.put("uri", uri.toString())
            atomic(File(d, "project.json")) { it.writeText(json.toString()) }
            prev
        }
        releaseIfUnused(context, old)
    }

    fun rename(context: Context, id: String, name: String) {
        val d = dir(context, id)
        synchronized(jsonLock) {
            val json = readJson(d)
            json.put("name", name)
            atomic(File(d, "project.json")) { it.writeText(json.toString()) }
        }
    }

    /** Names the folder of batch [batchId] (every project of it keeps the name; blank: back to its date and time). */
    fun renameBatch(context: Context, batchId: String, name: String) {
        for (id in batchMembers(context, batchId)) {
            val d = dir(context, id)
            synchronized(jsonLock) {
                if (!d.exists()) return@synchronized
                val json = readJson(d)
                if (name.isBlank()) json.remove("batchName") else json.put("batchName", name.trim())
                atomic(File(d, "project.json")) { it.writeText(json.toString()) }
            }
        }
    }

    /**
     * Deletes every project of batch [batchId] (the videos saved in the gallery stay), except [keep]:
     * the ones already waiting for their own delete, which can still be undone. Returns how many.
     */
    fun deleteBatch(context: Context, batchId: String, keep: Set<String> = emptySet()): Int {
        val ids = batchMembers(context, batchId).filter { it !in keep }
        for (id in ids) delete(context, id)
        return ids.size
    }

    private fun batchMembers(context: Context, batchId: String): List<String> =
        (root(context).listFiles { f -> f.isDirectory } ?: emptyArray())
            .filter { d -> runCatching { readJson(d).optString("batchId") == batchId }.getOrDefault(false) }
            .map { it.name }

    fun exists(context: Context, id: String): Boolean = File(dir(context, id), "project.json").exists()

    fun delete(context: Context, id: String) {
        val d = dir(context, id)
        val json = runCatching { readJson(d) }.getOrNull()
        val uri = json?.let { runCatching { Uri.parse(it.getString("uri")) }.getOrNull() }
        // The video's decoded sound (its original voice) and subtitle journal go with the project, found by the key the project
        // saved (the video may be gone from the gallery); a run of it is stopped.
        uri?.let { runCatching { com.elad.faceblur.subs.SoundCleanup.forget(context, it, json.optString("soundKey").takeIf { k -> k.isNotEmpty() }, id) } }
        d.deleteRecursively()
        countsRead.remove(id)
        uri?.let { releaseIfUnused(context, it) }
    }

    private fun loadThumb(context: Context, id: String): Bitmap? =
        thumb(context, id).takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }

    /** The picture the list may show for [p] (see [thumbUse]); null: the neutral placeholder. */
    fun listPicture(context: Context, p: ProjectMeta): Bitmap? = when (thumbUse(p.blurs, p.thumbStamp, p.unfinished)) {
        ThumbUse.PICTURE -> loadThumb(context, p.id)
        ThumbUse.STAND_IN -> loadThumb(context, p.id)?.let { runCatching { coarsePicture(it) }.getOrNull() }
        ThumbUse.PLACEHOLDER -> null
    }

    // ------------------------------------------------------------------ video access

    /** Keeps reading the video after the app restarts (where the picker allows it). */
    private fun keepAccess(context: Context, uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun releaseIfUnused(context: Context, uri: Uri) {
        if (list(context).any { it.uri == uri }) return
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    // ------------------------------------------------------------------ files

    /** Blurs numbered by other frames than the analysis read with them (a detection that was not written whole) move to their moments. */
    private fun onFramesOf(e: EditState, times: LongArray): EditState {
        val from = e.times ?: return e
        if (from.isEmpty() || times.isEmpty() || from.contentEquals(times)) return e
        return EditState(e.tracks.map { EditModel.remapTrack(it, from, times, it.id) }, e.cues, e.bleeps, e.nextId, e.nextCueId, e.sfx, e.removed, e.words, e.apart)
    }

    /** For tests: called with a file's name before it is replaced; throwing is a write that failed (or a kill right before it). */
    internal var beforeWrite: ((String) -> Unit)? = null

    private fun atomic(f: File, durable: Boolean = false, write: (File) -> Unit) {
        beforeWrite?.invoke(f.name)
        val tmp = File(f.parentFile, f.name + ".tmp")
        write(tmp)
        // Flushed to the disk before the rename: what the marks say of this file must be true after a power cut too.
        if (durable) FileOutputStream(tmp, true).use { it.fd.sync() }
        if (!tmp.renameTo(f)) {
            f.delete()
            if (!tmp.renameTo(f)) error("can't save ${f.name}")
        }
    }

    private fun out(f: File) = DataOutputStream(BufferedOutputStream(GZIPOutputStream(FileOutputStream(f), 1 shl 16), 1 shl 16))

    private fun input(f: File) = DataInputStream(BufferedInputStream(GZIPInputStream(FileInputStream(f), 1 shl 16), 1 shl 16))

    private fun DataOutputStream.str(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        writeInt(b.size)
        write(b)
    }

    private fun DataInputStream.str(): String {
        val n = readInt()
        require(n in 0..(1 shl 22))
        val b = ByteArray(n)
        readFully(b)
        return String(b, Charsets.UTF_8)
    }

    private fun DataOutputStream.box(b: Box) {
        writeFloat(b.cx); writeFloat(b.cy); writeFloat(b.w); writeFloat(b.h); writeFloat(b.angle)
    }

    private fun DataInputStream.box() = Box(readFloat(), readFloat(), readFloat(), readFloat(), readFloat())

    private fun DataOutputStream.path(m: Map<Int, Box>) {
        writeInt(m.size)
        for ((k, b) in m) { writeInt(k); box(b) }
    }

    private fun DataInputStream.path(): TreeMap<Int, Box> {
        val m = TreeMap<Int, Box>()
        repeat(readInt()) { m[readInt()] = box() }
        return m
    }

    fun writeAnalysis(f: File, a: AnalysisResult, withFrames: Boolean) = out(f).use { o ->
        o.writeInt(ANALYSIS_VERSION)
        o.writeInt(a.uprightW); o.writeInt(a.uprightH); o.writeInt(a.rotation); o.writeFloat(a.fps)
        o.writeInt(a.times.size); a.times.forEach(o::writeLong)
        o.writeInt(a.cuts.size); a.cuts.forEach(o::writeInt)
        o.writeInt(a.motion.size); a.motion.forEach(o::writeFloat)
        o.writeInt(a.dets.size)
        for ((frame, ds) in a.dets) {
            o.writeInt(frame)
            o.writeInt(ds.size)
            for (d in ds) { o.box(d.box); o.writeFloat(d.score); o.writeFloat(d.verify) }
        }
        o.writeInt(a.tracks.size)
        for (t in a.tracks) o.path(t)
        val fr = a.frames
        if (withFrames && fr != null) {
            o.writeBoolean(true)
            o.writeInt(fr.width); o.writeInt(fr.height)
            val idx = fr.index()
            o.writeInt(idx.size); idx.forEach(o::writeLong)
        } else {
            o.writeBoolean(false)
        }
        o.writeInt(COVER_MAGIC)
        o.writeInt(a.softCuts.size); a.softCuts.forEach(o::writeInt)
        o.writeInt(a.guesses.size)
        for (runs in a.guesses) { o.writeInt(runs.size); for (r in runs) o.path(r) }
        o.writeInt(a.pieceFrom)
    }

    fun readAnalysis(f: File, framesFile: File): AnalysisResult = input(f).use { i ->
        require(i.readInt() == ANALYSIS_VERSION) { "unknown project version" }
        val w = i.readInt(); val h = i.readInt(); val rot = i.readInt(); val fps = i.readFloat()
        val times = LongArray(i.readInt()) { i.readLong() }
        val cuts = IntArray(i.readInt()) { i.readInt() }
        val motion = FloatArray(i.readInt()) { i.readFloat() }
        val dets = HashMap<Int, List<Det>>()
        repeat(i.readInt()) {
            val frame = i.readInt()
            dets[frame] = List(i.readInt()) { Det(i.box(), i.readFloat(), i.readFloat()) }
        }
        val tracks = List(i.readInt()) { i.path() }
        var frames: FrameStore? = null
        if (i.readBoolean()) {
            val fw = i.readInt(); val fh = i.readInt()
            val idx = LongArray(i.readInt()) { i.readLong() }
            frames = FrameStore.open(framesFile, idx, fw, fh)
        }
        var softCuts = IntArray(0)
        var guesses: List<List<TreeMap<Int, Box>>> = emptyList()
        var pieceFrom = tracks.size
        runCatching {
            if (i.readInt() != COVER_MAGIC) return@runCatching
            softCuts = IntArray(i.readInt()) { i.readInt() }
            guesses = List(i.readInt()) { List(i.readInt()) { i.path() } }
            pieceFrom = i.readInt()
        }
        AnalysisResult(times, cuts, motion, dets, tracks, w, h, rot, fps, frames, softCuts, guesses, pieceFrom)
    }

    fun writeEdits(f: File, e: EditState) = out(f).use { o ->
        o.writeInt(EDITS_VERSION)
        o.writeInt(e.nextId); o.writeInt(e.nextCueId)
        o.writeInt(e.tracks.size)
        for (t in e.tracks) {
            o.writeInt(t.id); o.writeBoolean(t.manual); o.writeInt(t.start); o.writeInt(t.end); o.writeFloat(t.scale)
            o.path(t.path)
            o.writeInt(t.keys.size)
            for ((k, v) in t.keys) {
                o.writeInt(k)
                o.writeInt(v.size)
                v.forEach(o::writeFloat)
            }
        }
        o.writeInt(e.cues.size)
        for (c in e.cues) {
            o.writeInt(c.id); o.writeLong(c.startMs); o.writeLong(c.endMs)
            o.str(c.he); o.str(c.en); o.writeInt(c.group); o.str(c.src); o.writeInt(c.speaker)
            val ws = c.words
            if (ws == null) o.writeInt(-1) else {
                o.writeInt(ws.size)
                for (w in ws) { o.writeLong(w.startMs); o.writeLong(w.endMs) }
            }
        }
        o.writeInt(e.bleeps.size)
        for (b in e.bleeps) { o.writeLong(b[0]); o.writeLong(b[1]) }
        o.writeInt(e.sfx.size)
        for (c in e.sfx) { o.writeInt(c.id); o.str(c.sound); o.writeLong(c.startMs); o.writeLong(c.durMs); o.writeFloat(c.gain) }
        o.writeInt(e.removed.size)
        for (r in e.removed) { o.writeLong(r[0]); o.writeLong(r[1]) }
        // Blurs the user turned off (by id).
        val off = e.tracks.filter { it.off }
        o.writeInt(off.size)
        for (t in off) o.writeInt(t.id)
        // The masked text each translation was made from (cue id, text); a cue without one has its translation hidden over bleeped words.
        val trs = e.cues.filter { it.trm != null }
        o.writeInt(trs.size)
        for (c in trs) { o.writeInt(c.id); o.str(c.trm!!) }
        // Automatic blurs the user changed (by id): a re-run of detection never takes these away. Trailing data, after everything
        // version 5 has: an older app stops reading before it and ignores it (and loses the list if it saves the project again); a file without it reads as no blur edited.
        val edited = e.tracks.filter { it.edited }
        o.writeInt(edited.size)
        for (t in edited) o.writeInt(t.id)
        // The recognizer's times of words that were mended, per subtitle. This is the file's trailer: a future EDITS_VERSION 6 must put
        // its fields after it and after the DTW section that follows it (readEdits reads them last, and stops quietly where a file ends before them).
        val mended = e.cues.filter { c -> c.words?.any { it.rawStartMs != it.startMs || it.rawEndMs != it.endMs || it.fwdStartMs != it.startMs || it.fwdEndMs != it.endMs } == true }
        o.writeInt(TRAILER_MAGIC)
        o.writeInt(mended.size)
        for (c in mended) { o.writeInt(c.id); o.writeInt(c.words!!.size); for (t in c.words!!) { o.writeLong(t.rawStartMs); o.writeLong(t.rawEndMs); o.writeLong(t.fwdStartMs); o.writeLong(t.fwdEndMs) } }
        // The DTW bleep stretches of words, per subtitle, in a section of their own after the mended times (an older app stops reading
        // before it; a file without it has none, and its words are bleeped by their mended times as before).
        // (-1: no stretch. A word with untrusted times keeps its mark here too, see [TimedWord.loose].)
        val dtw = e.cues.filter { c -> c.words?.any { it.dtwStartMs != -1L } == true }
        o.writeInt(DTW_MAGIC)
        o.writeInt(dtw.size)
        for (c in dtw) { o.writeInt(c.id); o.writeInt(c.words!!.size); for (t in c.words!!) { o.writeLong(t.dtwStartMs); o.writeLong(t.dtwEndMs); o.writeBoolean(t.dtwTrusted) } }
        // The recording's words (text and every time) and the places of each subtitle's own words in them, in a section of their own
        // after the DTW stretches (an older app stops reading before it; a file without it is migrated once when it is opened, see
        // [com.elad.faceblur.edit.EditModel.restore]).
        // (The frame times are the file's last section, read only after the words: an empty word list carries them.)
        val ws = e.words ?: e.times?.let { emptyList() }
        if (ws != null) {
            o.writeInt(WORDS_MAGIC)
            o.writeInt(ws.size)
            for (w in ws) {
                val t = w.t
                o.str(w.text)
                o.writeLong(t.startMs); o.writeLong(t.endMs); o.writeLong(t.rawStartMs); o.writeLong(t.rawEndMs)
                o.writeLong(t.fwdStartMs); o.writeLong(t.fwdEndMs); o.writeLong(t.dtwStartMs); o.writeLong(t.dtwEndMs); o.writeBoolean(t.dtwTrusted)
            }
            o.writeInt(e.cues.size)
            for (c in e.cues) {
                val wi = c.wi
                o.writeInt(c.id)
                if (wi == null) o.writeInt(-1) else { o.writeInt(wi.size); for (k in wi) o.writeInt(k) }
            }
            // Which blurs are one person (blur id, person), last of all and only after the words (an older app stops reading before it and
            // forgets the grouping if it saves the project again; a file without it has every blur its own person).
            val people = e.tracks.filter { it.person >= 0 }
            o.writeInt(PEOPLE_MAGIC)
            o.writeInt(people.size)
            for (t in people) { o.writeInt(t.id); o.writeInt(t.person) }
            // Pairs of blurs separated by hand (never joined again by a later grouping), after the people.
            o.writeInt(APART_MAGIC)
            o.writeInt(e.apart.size)
            for (a in e.apart) { o.writeInt(a[0]); o.writeInt(a[1]) }
            // Last: the frame times, only while the analysis on disk may be another one.
            e.times?.let { times ->
                o.writeInt(TIMES_MAGIC)
                o.writeInt(times.size)
                times.forEach(o::writeLong)
            }
        }
        // Last of the file, with or without the words section: a blur's guessed boxes must never depend on there being words.
        // (Only when there are some: a project without them is written as before.)
        val guessed = e.tracks.filter { it.guess.isNotEmpty() }
        val pieces = e.tracks.filter { it.piece }
        if (guessed.isNotEmpty() || pieces.isNotEmpty()) {
            o.writeInt(COVER_MAGIC)
            o.writeInt(guessed.size)
            for (t in guessed) { o.writeInt(t.id); o.writeInt(t.guess.size); for (r in t.guess) o.path(r) }
            o.writeInt(pieces.size)
            for (t in pieces) o.writeInt(t.id)
        }
        // Translations the person checked and approved (cue id, what the approval was given for), last of all and only when there are some.
        // A file without them, or an older app, has none approved.
        val approved = e.cues.filter { it.ok != null }
        if (approved.isNotEmpty()) {
            o.writeInt(APPROVED_MAGIC)
            o.writeInt(approved.size)
            for (c in approved) { o.writeInt(c.id); o.str(c.ok!!) }
        }
        // Translations waiting since the bleeps changed, and the earlier translations of each masked text (see [Cue.pend], [Cue.kept]).
        val auto = e.cues.filter { it.pend != 0 || it.kept.isNotEmpty() }
        if (auto.isNotEmpty()) {
            fun opt(s: String?) { o.writeBoolean(s != null); if (s != null) o.str(s) }
            o.writeInt(AUTO_MAGIC)
            o.writeInt(auto.size)
            for (c in auto) {
                o.writeInt(c.id)
                o.writeInt(c.pend)
                o.writeInt(c.kept.size)
                for (k in c.kept) { o.str(k.src); o.str(k.tr); opt(k.trm); opt(k.ok) }
            }
        }
    }

    fun readEdits(f: File): EditState = input(f).use { i ->
        val version = i.readInt()
        require(version in 1..EDITS_VERSION) { "unknown project version" }
        val nextId = i.readInt()
        val nextCueId = i.readInt()
        val tracks = List(i.readInt()) {
            val id = i.readInt(); val manual = i.readBoolean(); val start = i.readInt(); val end = i.readInt(); val scale = i.readFloat()
            val path = i.path()
            val keys = TreeMap<Int, FloatArray>()
            repeat(i.readInt()) {
                val k = i.readInt()
                keys[k] = FloatArray(i.readInt()) { i.readFloat() }
            }
            EditTrack(id, manual, path, start, end, scale, keys)
        }
        val cues = List(i.readInt()) {
            val id = i.readInt(); val a = i.readLong(); val b = i.readLong()
            val he = i.str(); val en = i.str(); val group = i.readInt(); val src = i.str(); val speaker = i.readInt()
            val n = i.readInt()
            val words = if (n < 0) null else List(n) { TimedWord(i.readLong(), i.readLong()) }
            Cue(id, a, b, he, en, group, src, words, speaker)
        }
        val bleeps = List(i.readInt()) { longArrayOf(i.readLong(), i.readLong()) }
        val sfx = if (version >= 2) List(i.readInt()) { SfxClip(i.readInt(), i.str(), i.readLong(), i.readLong(), i.readFloat()) } else emptyList()
        val removed = if (version >= 3) List(i.readInt()) { longArrayOf(i.readLong(), i.readLong()) } else emptyList()
        if (version >= 4) {
            val off = HashSet<Int>()
            repeat(i.readInt()) { off += i.readInt() }
            for (t in tracks) t.off = t.id in off
        }
        if (version >= 5) {
            val trs = HashMap<Int, String>()
            repeat(i.readInt()) { val id = i.readInt(); trs[id] = i.str() }
            for (c in cues) c.trm = trs[c.id]
        }
        if (version >= 5) {
            val edited = HashSet<Int>()
            try {
                repeat(i.readInt()) { edited += i.readInt() }
            } catch (e: java.io.EOFException) {
                // A file from before the list: no blur edited.
                edited.clear()
            }
            for (t in tracks) t.edited = t.id in edited
        }
        // The recognizer's times of words that were mended (a trailer: older versions stop before it, files without it have none).
        runCatching {
            val byId = cues.associateBy { it.id }
            // A trailer that starts with anything else is another layout (or none): skipped, not read.
            if (i.readInt() != TRAILER_MAGIC) return@runCatching
            repeat(i.readInt()) {
                val c = byId[i.readInt()]
                val raw = List(i.readInt()) { longArrayOf(i.readLong(), i.readLong(), i.readLong(), i.readLong()) }
                val w = c?.words
                if (c != null && w != null && w.size == raw.size) c.words = w.mapIndexed { k, t -> TimedWord(t.startMs, t.endMs, raw[k][0], raw[k][1], raw[k][2], raw[k][3]) }
            }
        }
        // The DTW bleep stretches (a section after the mended times: files without it have none).
        runCatching {
            val byId = cues.associateBy { it.id }
            if (i.readInt() != DTW_MAGIC) return@runCatching
            repeat(i.readInt()) {
                val c = byId[i.readInt()]
                val span = List(i.readInt()) { longArrayOf(i.readLong(), i.readLong(), if (i.readBoolean()) 1 else 0) }
                val w = c?.words
                if (c != null && w != null && w.size == span.size) c.words = w.mapIndexed { k, t -> t.withDtw(span[k][0], span[k][1], span[k][2] == 1L) }
            }
        }
        // The recording's words and each subtitle's own (a section after the DTW stretches: files without it have none, and are migrated).
        var words: List<SpokenWord>? = null
        fun readCover() {
            val of = HashMap<Int, List<TreeMap<Int, Box>>>()
            repeat(i.readInt()) { val id = i.readInt(); of[id] = List(i.readInt()) { i.path() } }
            for (t in tracks) t.guess = of[t.id].orEmpty()
            val pieces = List(i.readInt()) { i.readInt() }.toHashSet()
            for (t in tracks) t.piece = t.id in pieces
        }
        fun readApproved() {
            val of = HashMap<Int, String>()
            repeat(i.readInt()) { val id = i.readInt(); of[id] = i.str() }
            for (c in cues) c.ok = of[c.id]
        }
        fun readAuto() {
            fun opt() = if (i.readBoolean()) i.str() else null
            val byId = cues.associateBy { it.id }
            repeat(i.readInt()) {
                val c = byId[i.readInt()]
                val pend = i.readInt()
                val kept = List(i.readInt()) { Cue.Kept(i.str(), i.str(), opt(), opt()) }
                c?.pend = pend
                c?.kept = kept
            }
        }
        // The last sections, each only when there is something: the approvals, then what waits for the translator.
        fun readLast(first: Int) {
            var magic = first
            if (magic == APPROVED_MAGIC) { readApproved(); magic = i.readInt() }
            if (magic == AUTO_MAGIC) readAuto()
        }
        runCatching {
            var magic = i.readInt()
            // (No words section: the guessed boxes and the approvals follow at once.)
            if (magic == COVER_MAGIC) {
                readCover()
                magic = i.readInt()
            }
            if (magic == APPROVED_MAGIC || magic == AUTO_MAGIC) runCatching { readLast(magic) }
            if (magic != WORDS_MAGIC) return@runCatching
            val ws = List(i.readInt()) {
                val text = i.str()
                SpokenWord(text, TimedWord(i.readLong(), i.readLong(), i.readLong(), i.readLong(), i.readLong(), i.readLong(), i.readLong(), i.readLong(), i.readBoolean()))
            }
            val byId = cues.associateBy { it.id }
            repeat(i.readInt()) {
                val c = byId[i.readInt()]
                val n = i.readInt()
                val wi = if (n < 0) null else List(n) { i.readInt() }
                c?.wi = wi?.filter { it in ws.indices }
            }
            words = ws
        }
        // Which blurs are one person (the last section: files without it have every blur its own person).
        if (words != null) runCatching {
            if (i.readInt() != PEOPLE_MAGIC) return@runCatching
            val of = HashMap<Int, Int>()
            repeat(i.readInt()) { val id = i.readInt(); of[id] = i.readInt() }
            for (t in tracks) t.person = of[t.id] ?: EditTrack.NO_PERSON
        }
        var apart: List<IntArray> = emptyList()
        if (words != null) runCatching {
            if (i.readInt() != APART_MAGIC) return@runCatching
            apart = List(i.readInt()) { intArrayOf(i.readInt(), i.readInt()) }
        }
        var times: LongArray? = null
        if (words != null) runCatching {
            var magic = i.readInt()
            if (magic == TIMES_MAGIC) {
                times = LongArray(i.readInt()) { i.readLong() }
                magic = i.readInt()
            }
            if (magic == COVER_MAGIC) {
                readCover()
                magic = i.readInt()
            }
            readLast(magic)
        }
        // (A file that ends inside the section has no words: every subtitle takes its own again from its word times.)
        if (words == null) for (c in cues) c.wi = null
        EditState(tracks, cues, bleeps, nextId, nextCueId, sfx, removed, words, apart, times)
    }
}
