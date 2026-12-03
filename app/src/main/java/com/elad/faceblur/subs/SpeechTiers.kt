package com.elad.faceblur.subs

import com.elad.faceblur.models.PackId

/**
 * A speech-recognition model the app can download (once) and then run fully on the device. Its
 * file, URL, size and checksum are in the model registry, under [pack].
 * @param approxBytes for the screens.
 */
enum class SpeechModel(val fileName: String, val pack: PackId, val approxBytes: Long, val language: String) {
    /** ivrit.ai's Hebrew fine-tune of Whisper large-v3-turbo (Apache-2.0), quantized to q5_0. */
    HEBREW("ggml-ivrit-large-v3-turbo-q5_0.bin", PackId.SPEECH_HE, 574_000_000L, "he"),

    /** OpenAI's Whisper large-v3-turbo (MIT), any language, q5_0. */
    MULTILINGUAL("ggml-large-v3-turbo-q5_0.bin", PackId.SPEECH_ANY, 574_000_000L, "auto"),
}

/** How the user trades speed for accuracy (docs/specs/long-video.md, section 8). */
enum class SpeechTier { STANDARD, ACCURATE, FAST }

/**
 * One speech model file: a [model] family (Hebrew or multilingual) at a [tier]. The Standard ones are [SpeechModel]'s own files
 * (templates and batches keep using those); the others are extra packs the user picks in the subtitle screen.
 * @param approxBytes the registry's exact size, for the screens before the registry is read.
 * @param sizeFactor expected work per second of sound against the Standard file of the same family, until a run of this file has measured its own
 *   (a guess, shown as "estimate". q8_0 is measured at 0.48 of q5_0's time (OnePlus CPH2747, 60 s of Hebrew: 33.9 s against 70.9 s), because the Arm i8mm kernels
 *   run q8_0 faster although it reads more bytes; the multilingual q8_0 has the same layout and takes the same factor. The small model has about a third of the turbo model's weights).
 */
enum class SpeechVariant(
    val fileName: String,
    val pack: PackId,
    val model: SpeechModel,
    val tier: SpeechTier,
    val approxBytes: Long,
    val sizeFactor: Float,
) {
    HE_STANDARD("ggml-ivrit-large-v3-turbo-q5_0.bin", PackId.SPEECH_HE, SpeechModel.HEBREW, SpeechTier.STANDARD, 574_041_195L, 1f),
    HE_ACCURATE("ggml-ivrit-large-v3-turbo-q8_0.bin", PackId.SPEECH_HE_Q8, SpeechModel.HEBREW, SpeechTier.ACCURATE, 874_188_075L, 0.48f),
    ANY_STANDARD("ggml-large-v3-turbo-q5_0.bin", PackId.SPEECH_ANY, SpeechModel.MULTILINGUAL, SpeechTier.STANDARD, 574_041_195L, 1f),
    ANY_ACCURATE("ggml-large-v3-turbo-q8_0.bin", PackId.SPEECH_ANY_Q8, SpeechModel.MULTILINGUAL, SpeechTier.ACCURATE, 874_188_075L, 0.48f),
    ANY_FAST("ggml-small-q5_1.bin", PackId.SPEECH_ANY_SMALL, SpeechModel.MULTILINGUAL, SpeechTier.FAST, 190_085_487L, 0.35f),
    ;

    companion object {
        fun of(model: SpeechModel, tier: SpeechTier): SpeechVariant? = entries.firstOrNull { it.model == model && it.tier == tier }
        fun ofFile(fileName: String): SpeechVariant? = entries.firstOrNull { it.fileName == fileName }
    }
}

/**
 * Whether a phone can hold a tier. Pure, so a test can pin it. The Accurate file is 874 MB and the model needs about a gigabyte and
 * a half of working memory on top of it: not offered under [ACCURATE_MIN_RAM_MB] of RAM, or without room to store it.
 */
object TierRules {
    const val ACCURATE_MIN_RAM_MB = 5_500L

    /** The free space a download needs beyond its own size (the file is checked before it is kept). */
    const val STORAGE_MARGIN = 1.2

    fun canHold(v: SpeechVariant, totalRamBytes: Long, freeBytes: Long, installed: Boolean): Boolean {
        if (v.tier == SpeechTier.ACCURATE && totalRamBytes < ACCURATE_MIN_RAM_MB * 1024 * 1024) return false
        return installed || freeBytes >= (v.approxBytes * STORAGE_MARGIN).toLong()
    }

    /** The seconds a run of [audioSec] is expected to take: the learned speed if the file has run, else the family's Standard speed times [SpeechVariant.sizeFactor]. */
    fun estimateSec(audioSec: Long, learnedSpeed: Float?, standardSpeed: Float, v: SpeechVariant): Long =
        LongVideoPolicy.estimateSec(audioSec, learnedSpeed ?: (standardSpeed * v.sizeFactor))
}

/**
 * Which tier a subtitle run starts on (pure, so a test can pin it). The Hebrew model's Accurate file (q8_0) is the default on phones with
 * [ACCURATE_DEFAULT_MIN_RAM_BYTES] of RAM or more: on those it is about twice as fast as the Standard (q5_0) and gives the same words.
 * Under that, and for the multilingual model, Standard stays the default. A tier the user picked is always kept.
 *
 * The default never blocks a run: with Standard installed and Accurate not, the run uses Standard and Accurate is offered
 * ([Pick.offerFaster]); nothing is downloaded by the choice itself.
 */
object TierDefault {
    /** 6 GB, as ActivityManager.MemoryInfo.totalMem reports it. */
    const val ACCURATE_DEFAULT_MIN_RAM_BYTES = 6L * 1024 * 1024 * 1024

    /** The default tier of [model] on a phone with [totalRamBytes]. */
    fun defaultTier(model: SpeechModel, totalRamBytes: Long): SpeechTier =
        if (model == SpeechModel.HEBREW && totalRamBytes >= ACCURATE_DEFAULT_MIN_RAM_BYTES) SpeechTier.ACCURATE else SpeechTier.STANDARD

    /** [variant] runs; [offerFaster] is the variant to offer to download (the default is Accurate, only Standard is installed), else null. */
    class Pick(val variant: SpeechVariant, val offerFaster: SpeechVariant? = null)

    private fun standard(model: SpeechModel) = SpeechVariant.of(model, SpeechTier.STANDARD)!!

    /**
     * What the subtitle panel starts on. [userTier]: the tier the user picked for [model] (null: never picked). [offered]: the variants
     * the phone can hold ([ModelManager.offered]). [isReady]: installed and checked.
     */
    fun pick(model: SpeechModel, userTier: SpeechTier?, totalRamBytes: Long, offered: List<SpeechVariant>, isReady: (SpeechVariant) -> Boolean): Pick {
        if (userTier != null) return Pick(SpeechVariant.of(model, userTier)?.takeIf { it in offered } ?: standard(model))
        val wanted = SpeechVariant.of(model, defaultTier(model, totalRamBytes))?.takeIf { it in offered } ?: return Pick(standard(model))
        val std = standard(model)
        return when {
            wanted == std || isReady(wanted) -> Pick(wanted)
            // Accurate is the default but only Standard is on the phone: run on it now, offer the faster one.
            isReady(std) -> Pick(std, offerFaster = wanted)
            // Nothing installed: the default is the one to download.
            else -> Pick(wanted)
        }
    }

    /**
     * The file a template or a batch run uses: the same default, but only a file that is installed (a batch never downloads). Standard is
     * the fallback, installed or not (the caller checks it as before).
     */
    fun forBatch(model: SpeechModel, userTier: SpeechTier?, totalRamBytes: Long, isReady: (SpeechVariant) -> Boolean): SpeechVariant {
        val tier = userTier ?: defaultTier(model, totalRamBytes)
        return SpeechVariant.of(model, tier)?.takeIf { isReady(it) } ?: standard(model)
    }
}
