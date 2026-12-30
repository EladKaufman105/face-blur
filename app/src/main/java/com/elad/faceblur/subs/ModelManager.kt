package com.elad.faceblur.subs

import android.content.Context
import com.elad.faceblur.models.Job
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.NetDecision
import com.elad.faceblur.models.PackId
import java.io.File

/**
 * The speech and speaker models, as the subtitle screens see them: a thin layer over the model
 * store and its downloads ([ModelStore], [ModelDownloads]), plus the learned transcription speed.
 */
class ModelManager(context: Context) {
    private val store = ModelStore.get(context)
    private val downloads = ModelDownloads.get(context)
    private val sp = context.applicationContext.getSharedPreferences("models", Context.MODE_PRIVATE)

    /** Expected seconds of work per second of audio for the model at [path] (learned). */
    fun speed(path: String): Float {
        val default = if (android.os.Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("arm") == true) 0.6f else 1.5f
        return sp.getFloat("speed_" + File(path).name, default)
    }

    fun learnSpeed(path: String, measured: Float) {
        val key = "speed_" + File(path).name
        val old = sp.getFloat(key, -1f)
        sp.edit().putFloat(key, if (old <= 0f) measured else old * 0.4f + measured * 0.6f).apply()
    }

    fun file(m: SpeechModel) = store.file(m.fileName)

    fun file(v: SpeechVariant) = store.file(v.fileName)

    fun delete(v: SpeechVariant) {
        store.delete(v.pack)
    }

    fun isReady(v: SpeechVariant): Boolean = store.statuses[v.pack]?.usable == true

    /** The registry has a downloadable row for it (the Fast tier of Hebrew has none). */
    fun isAvailable(v: SpeechVariant): Boolean = store.registry.find(v.pack)?.let { it.pending == null } == true

    /** The registry's exact size of the file (the screens' "874 MB"). */
    fun bytes(v: SpeechVariant): Long = store.registry.find(v.pack)?.bytes ?: v.approxBytes

    /** The learned speed of [v]'s file, or null if it has not run on this phone. */
    fun learnedSpeed(v: SpeechVariant): Float? = sp.getFloat("speed_" + v.fileName, -1f).takeIf { it > 0f }

    /** Seconds of work per second of sound to expect for [v]: its own learned speed, else the family's Standard speed times a size factor ([TierRules.estimateSec]). */
    fun expectedSpeed(v: SpeechVariant): Float {
        learnedSpeed(v)?.let { return it }
        val std = SpeechVariant.of(v.model, SpeechTier.STANDARD) ?: v
        return speed(store.file(std.fileName).path) * TierRules.factor(v, i8mm)
    }

    /** The tiers of [model] to show on this phone: the ones with a registry row that the phone can hold (RAM, storage). */
    fun offered(model: SpeechModel, totalRamBytes: Long, freeBytes: Long, lang: String = "auto"): List<SpeechVariant> =
        SpeechVariant.entries.filter { it.serves(model, lang) && isAvailable(it) && TierRules.canHold(it, totalRamBytes, freeBytes, isReady(it) || inProgress(it)) }
            .sortedBy { it.tier.ordinal }

    /**
     * The installed file a template or batch run uses for [model]: the default rule of [TierDefault] (the user's saved tier picks are for the panel only),
     * then any other installed tier, else Standard. Never downloads anything.
     */
    fun runVariant(model: SpeechModel): SpeechVariant =
        TierDefault.forBatch(model, ramBytes, i8mm) { isReady(it) }

    private val appContext = context.applicationContext

    /** The phone's RAM and whether the app's CPU kernels are the i8mm ones (the default tier depends on both). */
    val ramBytes: Long by lazy { totalRamBytes(appContext) }
    val i8mm: Boolean by lazy { runCatching { TierDefault.isI8mm(WhisperNative.defaultCpuVariant()) }.getOrDefault(false) }

    /** [v]'s download has a job (queued, running, waiting, failed) or a `.part` file: its space is already being spent, so it still counts as holdable. */
    fun inProgress(v: SpeechVariant): Boolean =
        store.statuses[v.pack]?.job != null || java.io.File(store.file(v.fileName).path + ".part").exists()

    init {
        // The kernels' name needs the native library: loaded here, off the main thread, so the screens never wait for it.
        kotlin.concurrent.thread(name = "onit-warm-kernels", isDaemon = true) { ramBytes; i8mm }
    }

    /** The variant a download for [model] should fetch (the default tier when the phone can hold it): what "use the Hebrew model" downloads. */
    fun downloadVariant(model: SpeechModel, userTier: SpeechTier? = downloads.prefs.speechTier(model)): SpeechVariant {
        // A download of one of its packs is live (queued, running, waiting): that one, whatever the free space says now (the .part file eats it).
        // A bare .part file left after a cancel, or a failed download of the other tier, does not count: it must not override the user's tier ([TierRules.canHold] still sees the .part as holdable).
        TierDefault.followLive(model) { store.statuses[it.pack]?.live == true }?.let { return it }
        val free = runCatching { android.os.StatFs(appContext.filesDir.path).availableBytes }.getOrDefault(0L)
        // The offers download a whisper model: a remembered Fast pick is not one of them for Hebrew.
        val tier = userTier?.takeIf { model != SpeechModel.HEBREW || it != SpeechTier.FAST }
        return TierDefault.toDownload(model, tier, ramBytes, i8mm) { isAvailable(it) && TierRules.canHold(it, ramBytes, free, isReady(it) || inProgress(it)) }
    }

    /** Installed and checked, in any tier (reads the screens' state: a composable that asks recomposes on a change). */
    fun isReady(m: SpeechModel): Boolean = TierDefault.anyReady(m) { isReady(it) }

    /** Can be downloaded (not a model whose mirror isn't published yet). */
    fun isAvailable(m: SpeechModel): Boolean = store.registry[m.pack].pending == null

    /** The voice model that tells speakers apart (WeSpeaker, ~13 MB). */
    val speakerFile: File get() = store.file(SPEAKER_FILE)

    val speakerReady: Boolean get() = store.statuses[PackId.SPEAKERS]?.usable == true

    /** Asks for the speaker model (it downloads in the background, by the user's network rule). */
    fun requestSpeakerModel(): NetDecision = downloads.request(listOf(PackId.SPEAKERS))

    companion object {
        /** The phone's RAM (ActivityManager.MemoryInfo.totalMem); 0 if it can't be read (then Standard stays the default). */
        fun totalRamBytes(ctx: Context): Long = runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
        }.getOrDefault(0L)

        /** WeSpeaker ResNet34-LM (CC BY 4.0, attribution in the licences screen and THIRD-PARTY-NOTICES.md), made fit for OpenCV; see the repo's speaker-model branch. */
        const val SPEAKER_FILE = "speaker-wespeaker-r34lm-fp16.onnx"
    }
}
