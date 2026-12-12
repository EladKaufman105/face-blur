package com.elad.faceblur.models

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The GPU face models for the video shapes the face pack has none for ([ModelRegistry.gpuModels]), downloaded
 * one by one, only when a video of that shape is analysed: [request] starts the download in the background and
 * detection goes on at once on the CPU (a face is never missed for it); once the file is whole and checked
 * ([file] is not null) the GPU takes the next frames. Nothing here blocks or fails an analysis: a download that
 * can't start (no network, the user's rule says wait or ask), or fails, leaves the CPU doing the work, and is
 * tried again by a later analysis (a failed one not before the app is started again).
 *
 * The file is checked (size, SHA-256) before it is first used, as everything the app runs on. Nothing is
 * asked of the user: it is a few MB ([ModelFile.size]), downloaded only where the network rule
 * ([NetworkPolicy]) lets a download of that size start without asking (Wi-Fi, or mobile data under the user's limit).
 *
 * @param mayDownload whether a download of that many bytes may start now (the network and the user's rule).
 * @param fetch downloads and checks one file ([Downloader.fetch]: a part file, the checksum, one rename into place).
 * @param run runs the download off the calling thread.
 */
class GpuModels(
    private val dir: File,
    models: List<GpuModel>,
    private val mayDownload: (Long) -> Boolean,
    private val fetch: (ModelFile, File, File) -> Unit = { m, part, dest -> Downloader().fetch(m, part, dest) },
    private val run: (Runnable) -> Unit = { DOWNLOADS.execute(it) },
) {
    private enum class State { READY, FETCHING, FAILED }

    private val byShape = models.associateBy { it.width to it.height }
    private val state = ConcurrentHashMap<Pair<Int, Int>, State>()

    /** There is a model for this shape (on the device or to download). */
    fun known(w: Int, h: Int): Boolean = (w to h) in byShape

    /** The model of this shape if it is on the device and checked, else null. Cheap once checked. */
    fun file(w: Int, h: Int): File? {
        val key = w to h
        val m = byShape[key]?.file ?: return null
        val f = File(dir, m.name)
        when (state[key]) {
            State.READY -> return f
            State.FETCHING, State.FAILED -> return null
            null -> Unit
        }
        if (!f.isFile) return null
        // Whole and right, as the registry says: used. Else it is a leftover (an old or broken file): deleted, downloaded again.
        if (Hashing.matches(f, m)) {
            state[key] = State.READY
            return f
        }
        log( "${m.name} is not the registry's file: deleted")
        f.delete()
        return null
    }

    /** A download is going on (for the stats: "downloading the GPU model"). */
    val fetching: Boolean get() = state.values.any { it == State.FETCHING }

    /**
     * Starts the download of the model of this shape, once, unless the file is there or the rule says not now.
     * Returns whether there is such a model in the registry.
     */
    fun request(w: Int, h: Int): Boolean {
        val key = w to h
        val m = byShape[key]?.file ?: return false
        if (state[key] != null || file(w, h) != null) return true
        if (!mayDownload(m.size)) return true
        if (state.putIfAbsent(key, State.FETCHING) != null) return true
        run(Runnable {
            try {
                fetch(m, File(dir, m.name + ".part"), File(dir, m.name))
                state[key] = State.READY
                log( "GPU model ${m.name} downloaded")
            } catch (t: Throwable) {
                state[key] = State.FAILED
                log( "GPU model ${m.name} not downloaded: $t")
            }
        })
        return true
    }

    companion object {
        private const val TAG = "ONIT"

        /** Logs, but never fails for it (the JVM tests have no Android log). */
        private fun log(msg: String) {
            try { Log.i(TAG, msg) } catch (_: Throwable) { }
        }
        private val DOWNLOADS = Executors.newSingleThreadExecutor { r -> Thread(r, "gpu-model-download").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

        @Volatile private var instance: GpuModels? = null

        /** The app's: the registry's models, in the models folder, downloaded by the user's network rule. */
        fun get(context: Context): GpuModels {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: run {
                    val app = context.applicationContext
                    val store = ModelStore.get(app)
                    val downloads = ModelDownloads.get(app)
                    GpuModels(store.dir, store.registry.gpuModels, { bytes ->
                        NetworkPolicy.decide(downloads.prefs.rule, downloads.net, bytes, mobileOk = false, asking = false) == NetDecision.START
                    }).also { instance = it }
                }
            }
        }
    }
}
