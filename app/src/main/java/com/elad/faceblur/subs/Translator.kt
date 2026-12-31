package com.elad.faceblur.subs

import android.content.Context
import com.elad.faceblur.models.Job
import com.elad.faceblur.models.MeteredQuestion
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.ModelMissing
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.Executors

/** The native engine, as [TranslationRun] uses it (tests stand one in). */
interface TranslationEngine {
    interface Session {
        fun translate(line: String): String
        fun close()
    }

    fun open(first: String, second: String?): Session
}

/** The translation packs on the device, as [TranslationRun] uses them. */
interface TranslationPackAccess {
    /**
     * Runs [block] with the files (by name) of [ids], which are downloaded first if needed
     * ([onDownload] is called then) and can't be deleted while it runs.
     */
    suspend fun <T> use(ids: List<PackId>, onDownload: () -> Unit, block: suspend (Map<String, File>) -> T): T
}

/**
 * Translation between Hebrew, English, Arabic and Russian on the device, with Mozilla's Firefox
 * Translations models (a pack per language, downloaded once like the other models). Every step has a
 * time limit, so a stalled download or translation fails instead of hanging.
 */
object Translator {
    private const val CONFIG = "translate-config.yml"

    /** Why it failed, for what the screen says. */
    enum class Reason {
        /** The pack waits for a connection, or for Wi-Fi by the user's rule. */
        OFFLINE, WIFI,

        /** The pack wasn't asked for in the end (the question was closed). */
        NOT_DOWNLOADED,

        /** The pack's download failed. */
        DOWNLOAD,

        /** The translation itself failed or took too long. */
        ENGINE,
    }

    class Failed(message: String, val reason: Reason, cause: Throwable? = null) : Exception(message, cause)

    /** One translation at a time: each loads its models. */
    private val oneAtATime = Mutex()

    /** The native calls of every translation, in order, on one thread of their own. */
    internal val engineThread: CoroutineDispatcher by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "translate") }.asCoroutineDispatcher()
    }

    /** The engine; tests stand one in (the native library is not on the JVM). */
    @androidx.annotation.VisibleForTesting
    internal var engine: TranslationEngine = NativeEngine

    internal object NativeEngine : TranslationEngine {
        override fun open(first: String, second: String?): TranslationEngine.Session {
            val handle = TranslateNative.open(first.toByteArray(), second?.toByteArray())
            return object : TranslationEngine.Session {
                override fun translate(line: String) = TranslateNative.translate(handle, line.toByteArray()).toString(Charsets.UTF_8)
                override fun close() = TranslateNative.close(handle)
            }
        }
    }

    /**
     * Translates each of [items] (a text with its source and target language), calling [onLine]
     * with each result. A text whose languages aren't translatable, or are the same, is kept as is.
     * A text the engine gives nothing for is left out: its place in the result is empty, [onLine]
     * isn't called for it and [onSkipped] is.
     * @param onDownload called before a language pack may need downloading.
     * @param askForPacks false (a batch, which asked once when it started): a pack that needs the
     * "Download on mobile data?" question isn't asked about, the translation fails at once.
     */
    suspend fun translate(
        context: Context,
        items: List<SubtitleEngine.Item>,
        onDownload: () -> Unit = {},
        onProgress: (Float) -> Unit = {},
        askForPacks: Boolean = true,
        onSkipped: (Int) -> Unit = {},
        onLine: (Int, String) -> Unit = { _, _ -> },
    ): List<String> = oneAtATime.withLock {
        val app = context.applicationContext
        val template = app.assets.open(CONFIG).bufferedReader().use { it.readText() }
        TranslationRun(engine, DevicePacks(app, askForPacks), template, engineThread).translate(items, onDownload, onProgress, onSkipped, onLine)
    }

    /** The packs as the app's own downloader brings them: by the user's mobile-data rule, asking when it says to ask. */
    private class DevicePacks(private val app: Context, private val ask: Boolean) : TranslationPackAccess {
        private val store = ModelStore.get(app)

        override suspend fun <T> use(ids: List<PackId>, onDownload: () -> Unit, block: suspend (Map<String, File>) -> T): T {
            if (ids.any { !store.isUsable(it) }) {
                onDownload()
                download(ids)
            }
            val held = ArrayList<PackId>()
            try {
                val files = HashMap<String, File>()
                withContext(Dispatchers.IO) {
                    for (id in ids) {
                        try {
                            files += store.acquire(id)
                        } catch (e: ModelMissing) {
                            throw Failed("translation pack ${id.key} is missing or changed", Reason.DOWNLOAD, e)
                        }
                        held += id
                    }
                }
                return block(files)
            } finally {
                held.forEach(store::release)
            }
        }

        private suspend fun download(ids: List<PackId>) {
            val downloads = withContext(Dispatchers.Main) { ModelDownloads.get(app) }
            var asking: MeteredQuestion? = null
            try {
                withContext(Dispatchers.Main) { asking = downloads.requestTranslation(ids.filter { id -> !store.isUsable(id) }, ask) }
                TranslationWait.await({
                    val asked = if (ask) downloads.question?.packs.orEmpty() else emptyList()
                    // Downloads go one at a time: while another pack is ahead, its progress is ours.
                    val ahead = downloads.current?.takeIf { it !in ids }?.let { store.status(it).job }
                    ids.map { id ->
                        val s = store.status(id)
                        TranslationWait.Pack(s.usable, s.job, id in asked, ahead.takeIf { s.job is Job.Queued })
                    }
                })
            } finally {
                // Cancelled, or given up: no question is left behind for nobody.
                withContext(NonCancellable + Dispatchers.Main) { downloads.withdraw(asking) }
            }
        }
    }
}

/** Waiting for the packs a translation needs, from where their downloads stand. */
object TranslationWait {
    /**
     * [asked]: the mobile-data question about it is open. [ahead]: while it is queued, where the
     * download running before it stands.
     */
    data class Pack(val usable: Boolean, val job: Job?, val asked: Boolean, val ahead: Job? = null)

    /** How long a download may stand still. (The mobile-data question waits for as long as it is open.) */
    const val STALL_MS = 5 * 60_000L

    @androidx.annotation.VisibleForTesting
    internal var stallMs = STALL_MS

    /** Null: all there. True: keep waiting. Throws what ends the wait. */
    fun check(packs: List<Pack>): Boolean? {
        val missing = packs.filter { !it.usable }
        if (missing.isEmpty()) return null
        fun fail(reason: Translator.Reason): Nothing = throw Translator.Failed("translation pack not downloaded: $reason", reason)
        for (p in missing) {
            // The open question first: what an earlier try left (a failed download) is not this one's answer.
            if (p.asked) continue
            when (val j = p.job) {
                is Job.Failed -> fail(Translator.Reason.DOWNLOAD)
                is Job.Waiting -> fail(if (j.wifi) Translator.Reason.WIFI else Translator.Reason.OFFLINE)
                null -> fail(Translator.Reason.NOT_DOWNLOADED)
                else -> Unit
            }
        }
        return true
    }

    suspend fun await(state: () -> List<Pack>, stepMs: Long = 250, stallMs: Long = this.stallMs) {
        var last: List<Pack>? = null
        var still = 0L
        while (true) {
            val now = state()
            check(now) ?: return
            val asking = now.any { !it.usable && it.asked }
            still = if (now == last && !asking) still + stepMs else 0L
            last = now
            if (still >= stallMs) throw Translator.Failed("translation pack download timed out", Translator.Reason.DOWNLOAD)
            delay(stepMs)
        }
    }
}

/** One translation: the packs, then each pair of languages with its models loaded once and freed after. */
class TranslationRun(
    private val engine: TranslationEngine,
    private val packs: TranslationPackAccess,
    private val template: String,
    private val thread: CoroutineDispatcher,
    private val loadTimeoutMs: Long = 60_000L,
    private val lineTimeoutMs: Long = 30_000L,
) {
    suspend fun translate(
        items: List<SubtitleEngine.Item>,
        onDownload: () -> Unit,
        onProgress: (Float) -> Unit,
        onSkipped: (Int) -> Unit = {},
        onLine: (Int, String) -> Unit,
    ): List<String> {
        val out = Array(items.size) { "" }
        var done = 0
        fun put(i: Int, text: String) {
            out[i] = text
            onLine(i, text)
            onProgress(++done / items.size.toFloat())
        }
        val groups = LinkedHashMap<List<TranslationRoute.Leg>, MutableList<Int>>()
        items.forEachIndexed { i, item ->
            val legs = TranslationRoute.legs(item.from, item.to)
            when {
                item.text.isBlank() -> put(i, "")
                // Nothing to translate: same or unknown language, or no letters at all.
                legs.isEmpty() || item.text.none { it.isLetter() } -> put(i, item.text)
                else -> groups.getOrPut(legs) { ArrayList() } += i
            }
        }
        if (groups.isEmpty()) return out.toList()
        val ids = groups.keys.flatten().map { it.pack }.distinct()
        packs.use(ids, onDownload) { files ->
            val path = { name: String -> (files[name] ?: throw Translator.Failed("no file $name", Translator.Reason.ENGINE)).absolutePath }
            for ((legs, lines) in groups) {
                val configs = legs.map { TranslationRoute.config(template, it, path) }
                var session: TranslationEngine.Session? = null
                try {
                    onEngine(loadTimeoutMs) { session = engine.open(configs[0], configs.getOrNull(1)) }
                    for (i in lines) {
                        currentCoroutineContext().ensureActive()
                        // One line per call: a cancel takes effect between lines.
                        val text = try {
                            val source = items[i].text
                            onEngine(lineTimeoutMs) { TranslationText.translate(MaskGuard.protect(source)) { line -> session!!.translate(line) } }
                                ?.let { MaskGuard.restore(source, it) }
                        } catch (e: Translator.Failed) {
                            // The engine gave nothing for this line, or refused it: it stays untranslated and the
                            // others go on. A timeout or a lack of memory ends the run.
                            if (e.cause !is RuntimeException || e.cause is kotlinx.coroutines.CancellationException) throw e
                            null
                        }
                        if (text != null) {
                            put(i, text)
                        } else {
                            onSkipped(i)
                            onProgress(++done / items.size.toFloat())
                        }
                    }
                } finally {
                    // Queued after whatever the engine is doing (a load that timed out or was cancelled
                    // included), so the models are always freed, before the pack is released.
                    withContext(NonCancellable) {
                        val closing = CoroutineScope(thread).launch {
                            // Nothing catches what a launched coroutine throws: it would crash the app.
                            runCatching { session?.close() }.onFailure { e -> runCatching { android.util.Log.w("ONIT", "translation engine not closed", e) } }
                        }
                        withTimeoutOrNull(lineTimeoutMs) { closing.join() }
                    }
                }
            }
        }
        return out.toList()
    }

    /** [block] on the engine's thread, given up on (not interrupted: it can't be) after [timeoutMs]. */
    private suspend fun <T> onEngine(timeoutMs: Long, block: () -> T): T {
        val work = CoroutineScope(SupervisorJob() + thread).async { block() }
        try {
            return withTimeout(timeoutMs) { work.await() }
        } catch (e: TimeoutCancellationException) {
            throw Translator.Failed("translation timed out", Translator.Reason.ENGINE, e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            work.cancel()
            throw e
        } catch (e: Translator.Failed) {
            throw e
        } catch (e: Throwable) {
            // RuntimeException from the engine; an UnsatisfiedLinkError or OutOfMemoryError too.
            throw Translator.Failed("translation failed", Translator.Reason.ENGINE, e)
        }
    }
}
