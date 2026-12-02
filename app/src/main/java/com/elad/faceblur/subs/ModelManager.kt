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

    /** The speech model being downloaded (queued, downloading or checking), if any. */
    val downloading: SpeechModel?
        get() = SpeechModel.entries.firstOrNull { store.statuses[it.pack]?.busy == true }

    /** Its progress 0..1. */
    val progress: Float
        get() = downloading?.let { (store.statuses[it.pack]?.job as? Job.Downloading)?.fraction } ?: 0f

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
        return speed(store.file(std.fileName).path) * v.sizeFactor
    }

    /** The tiers of [model] to show on this phone: the ones with a registry row that the phone can hold (RAM, storage). */
    fun offered(model: SpeechModel, totalRamBytes: Long, freeBytes: Long): List<SpeechVariant> =
        SpeechVariant.entries.filter { it.model == model && isAvailable(it) && TierRules.canHold(it, totalRamBytes, freeBytes, isReady(it)) }

    /** Installed and checked (reads the screens' state: a composable that asks recomposes on a change). */
    fun isReady(m: SpeechModel): Boolean = store.statuses[m.pack]?.usable == true

    /** Can be downloaded (not a model whose mirror isn't published yet). */
    fun isAvailable(m: SpeechModel): Boolean = store.registry[m.pack].pending == null

    fun delete(m: SpeechModel) {
        store.delete(m.pack)
    }

    /** The voice model that tells speakers apart (WeSpeaker, ~13 MB). */
    val speakerFile: File get() = store.file(SPEAKER_FILE)

    val speakerReady: Boolean get() = store.statuses[PackId.SPEAKERS]?.usable == true

    /** Asks for the speaker model (it downloads in the background, by the user's network rule). */
    fun requestSpeakerModel(): NetDecision = downloads.request(listOf(PackId.SPEAKERS))

    companion object {
        /** WeSpeaker ResNet34-LM (CC BY 4.0, attribution in the licences screen and THIRD-PARTY-NOTICES.md), made fit for OpenCV; see the repo's speaker-model branch. */
        const val SPEAKER_FILE = "speaker-wespeaker-r34lm-fp16.onnx"
    }
}
