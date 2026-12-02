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
 *   (a guess, shown as "estimate": q8_0 reads about 1.5 times the bytes of q5_0; the small model has about a third of the turbo model's weights).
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
    HE_ACCURATE("ggml-ivrit-large-v3-turbo-q8_0.bin", PackId.SPEECH_HE_Q8, SpeechModel.HEBREW, SpeechTier.ACCURATE, 874_188_075L, 1.3f),
    ANY_STANDARD("ggml-large-v3-turbo-q5_0.bin", PackId.SPEECH_ANY, SpeechModel.MULTILINGUAL, SpeechTier.STANDARD, 574_041_195L, 1f),
    ANY_ACCURATE("ggml-large-v3-turbo-q8_0.bin", PackId.SPEECH_ANY_Q8, SpeechModel.MULTILINGUAL, SpeechTier.ACCURATE, 874_188_075L, 1.3f),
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
