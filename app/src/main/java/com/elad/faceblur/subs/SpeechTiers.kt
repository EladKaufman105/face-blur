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

/** What runs a speech model (see [SpeechEngine]). */
enum class EngineKind {
    /** whisper.cpp (ggml files). */
    WHISPER,

    /** sherpa-onnx, an online zipformer2 transducer (ONNX files). */
    ZIPFORMER,

    /** tinyasr (.tzf files and Silero VAD). */
    TINYASR;

    /**
     * Its word times are not good enough to bleep by ([LooseTimes]): a bleep over such a word covers generously, and the editor
     * says so. Measured against whisper.cpp's DTW times: starts are off by a constant (corrected) and ends are not reliable.
     */
    val looseTimes: Boolean get() = this != WHISPER
}

/**
 * One speech model file: a [model] family (Hebrew or multilingual) at a [tier]. The Standard ones are [SpeechModel]'s own files
 * (templates and batches keep using those); the others are extra packs the user picks in the subtitle screen.
 * @param approxBytes the registry's exact size, for the screens before the registry is read.
 * @param sizeFactor expected work per second of sound against the Standard file of the same family, until a run of this file has measured its own
 *   (a guess, shown as "estimate": q8_0 reads about 1.5 times the bytes of q5_0. On a phone with the Arm i8mm kernels q8_0 is measured faster instead, see
 *   [TierRules.I8MM_ACCURATE_FACTOR] and [TierRules.factor]; the small model has about a third of the turbo model's weights).
 */
enum class SpeechVariant(
    val fileName: String,
    val pack: PackId,
    val model: SpeechModel,
    val tier: SpeechTier,
    val approxBytes: Long,
    val sizeFactor: Float,
    val engine: EngineKind = EngineKind.WHISPER,
    /** The one spoken language the file knows (null: the whole family's). */
    val speech: String? = null,
) {
    HE_STANDARD("ggml-ivrit-large-v3-turbo-q5_0.bin", PackId.SPEECH_HE, SpeechModel.HEBREW, SpeechTier.STANDARD, 574_041_195L, 1f),
    HE_ACCURATE("ggml-ivrit-large-v3-turbo-q8_0.bin", PackId.SPEECH_HE_Q8, SpeechModel.HEBREW, SpeechTier.ACCURATE, 874_188_075L, 1.3f),
    ANY_STANDARD("ggml-large-v3-turbo-q5_0.bin", PackId.SPEECH_ANY, SpeechModel.MULTILINGUAL, SpeechTier.STANDARD, 574_041_195L, 1f),
    ANY_ACCURATE("ggml-large-v3-turbo-q8_0.bin", PackId.SPEECH_ANY_Q8, SpeechModel.MULTILINGUAL, SpeechTier.ACCURATE, 874_188_075L, 1.3f),
    ANY_FAST("ggml-small-q5_1.bin", PackId.SPEECH_ANY_SMALL, SpeechModel.MULTILINGUAL, SpeechTier.FAST, 190_085_487L, 0.35f),

    // The small speech models of the Fast tier, one language each. [fileName] is the pack's main file; the others sit beside it.
    HE_FAST("he-zipformer-encoder.int8.onnx", PackId.SPEECH_HE_FAST, SpeechModel.HEBREW, SpeechTier.FAST, 72_316_960L, 0.1f, EngineKind.ZIPFORMER, "he"),
    AR_FAST("tinyasr-ar.tzf.gz", PackId.SPEECH_AR_FAST, SpeechModel.MULTILINGUAL, SpeechTier.FAST, 33_225_068L, 0.1f, EngineKind.TINYASR, "ar"),
    FA_FAST("tinyasr-fa.tzf.gz", PackId.SPEECH_FA_FAST, SpeechModel.MULTILINGUAL, SpeechTier.FAST, 37_752_561L, 0.1f, EngineKind.TINYASR, "fa"),
    ;

    /**
     * Whether this file is what [model] runs for the spoken language [lang] ("auto", "he", ...). A multilingual Fast run of one language
     * that has a small model of its own uses that one (also Hebrew: whisper small is poor there); auto, English and the rest keep
     * whisper small.
     */
    fun serves(model: SpeechModel, lang: String): Boolean = when {
        tier != SpeechTier.FAST -> this.model == model
        model == SpeechModel.HEBREW -> this == HE_FAST
        lang == "he" -> this == HE_FAST
        lang == "ar" -> this == AR_FAST
        lang == "fa" -> this == FA_FAST
        else -> this == ANY_FAST
    }

    companion object {
        fun of(model: SpeechModel, tier: SpeechTier, lang: String = "auto"): SpeechVariant? = entries.firstOrNull { it.tier == tier && it.serves(model, lang) }
        fun ofFile(fileName: String): SpeechVariant? = entries.firstOrNull { it.fileName == fileName }
    }
}

/**
 * Whether a phone can hold a tier. Pure, so a test can pin it. The Accurate file is 874 MB and the model needs about a gigabyte and
 * a half of working memory on top of it: not offered under [ACCURATE_MIN_RAM_MB] of RAM, or without room to store it.
 */
object TierRules {
    const val ACCURATE_MIN_RAM_MB = 5_120L

    /** The free space a download needs beyond its own size (the file is checked before it is kept). */
    const val STORAGE_MARGIN = 1.2

    fun canHold(v: SpeechVariant, totalRamBytes: Long, freeBytes: Long, installed: Boolean): Boolean {
        if (v.tier == SpeechTier.ACCURATE && totalRamBytes < ACCURATE_MIN_RAM_MB * 1024 * 1024) return false
        return installed || freeBytes >= (v.approxBytes * STORAGE_MARGIN).toLong()
    }

    /**
     * q8_0 against q5_0 on a phone with the i8mm kernels (OnePlus CPH2747, 60 s of Hebrew: 33.9 s against 70.9 s). Measured on one phone, on the
     * kernels' own speed-up, so it is used only there.
     */
    const val I8MM_ACCURATE_FACTOR = 0.48f

    /** The work of [v] per second of sound against its family's Standard file: [SpeechVariant.sizeFactor], or the measured factor for Accurate on i8mm. */
    fun factor(v: SpeechVariant, i8mm: Boolean): Float = if (v.tier == SpeechTier.ACCURATE && i8mm) I8MM_ACCURATE_FACTOR else v.sizeFactor

    /** The seconds a run of [audioSec] is expected to take: the learned speed if the file has run, else the family's Standard speed times [factor]. */
    fun estimateSec(audioSec: Long, learnedSpeed: Float?, standardSpeed: Float, v: SpeechVariant, i8mm: Boolean = false): Long =
        LongVideoPolicy.estimateSec(audioSec, learnedSpeed ?: (standardSpeed * factor(v, i8mm)))
}

/**
 * Which tier a subtitle run starts on (pure, so a test can pin it). The Hebrew model's Accurate file (q8_0) is the default on phones with
 * [ACCURATE_DEFAULT_MIN_RAM_BYTES] of RAM or more and the i8mm kernels: there it is about twice as fast as the Standard (q5_0) and gives the same
 * words. Elsewhere, and for the multilingual model, Standard stays the default. A tier the user picked is always kept.
 *
 * The default never blocks a run: with another tier installed and the default not, the run uses the installed one and Accurate is offered
 * ([Pick.offerFaster]); nothing is downloaded by the choice itself.
 */
object TierDefault {
    /** 5 GiB: a phone sold as 6 GB reports about 5.3 to 5.8 GiB as `totalMem`, one sold as 4 GB about 3.8. */
    const val ACCURATE_DEFAULT_MIN_RAM_BYTES = 5L * 1024 * 1024 * 1024

    /** Whether the CPU kernels the app chose ([WhisperNative.defaultCpuVariant], "android_armv8.6_1") are the i8mm ones (Armv8.6 or Armv9). */
    fun isI8mm(cpuVariant: String): Boolean = cpuVariant.contains("armv8.6") || cpuVariant.contains("armv9")

    /** The default tier of [model] on a phone with [totalRamBytes] and (or not) the i8mm kernels. */
    fun defaultTier(model: SpeechModel, totalRamBytes: Long, i8mm: Boolean): SpeechTier =
        if (model == SpeechModel.HEBREW && i8mm && totalRamBytes >= ACCURATE_DEFAULT_MIN_RAM_BYTES) SpeechTier.ACCURATE else SpeechTier.STANDARD

    /** [variant] runs; [offerFaster] is the variant to offer to download (the default is Accurate, only Standard is installed), else null. */
    class Pick(val variant: SpeechVariant, val offerFaster: SpeechVariant? = null)

    private fun standard(model: SpeechModel) = SpeechVariant.of(model, SpeechTier.STANDARD)!!

    /** A model counts as on the phone when any of its tiers is installed and checked. */
    fun anyReady(model: SpeechModel, isReady: (SpeechVariant) -> Boolean): Boolean =
        SpeechVariant.entries.any { it.model == model && it.engine == EngineKind.WHISPER && isReady(it) }

    /**
     * What the subtitle panel starts on. [userTier]: the tier the user picked for [model] (null: never picked). [offered]: the variants
     * the phone can hold ([ModelManager.offered]). [isReady]: installed and checked. [lang]: the spoken language picked.
     */
    fun pick(model: SpeechModel, userTier: SpeechTier?, totalRamBytes: Long, i8mm: Boolean, offered: List<SpeechVariant>, lang: String = "auto", isReady: (SpeechVariant) -> Boolean): Pick {
        if (userTier != null) return Pick(SpeechVariant.of(model, userTier, lang)?.takeIf { it in offered } ?: standard(model))
        val wanted = SpeechVariant.of(model, defaultTier(model, totalRamBytes, i8mm))?.takeIf { it in offered } ?: return Pick(standard(model))
        if (isReady(wanted)) return Pick(wanted)
        // The default is not on the phone but another offered tier is (the same rule as [forBatch]): run on it now; the faster one is offered if it is the default.
        val installed = listOfNotNull(SpeechVariant.of(model, SpeechTier.STANDARD), SpeechVariant.of(model, SpeechTier.ACCURATE)).firstOrNull { it in offered && isReady(it) }
        if (installed != null) return Pick(installed, offerFaster = wanted.takeIf { it.tier == SpeechTier.ACCURATE })
        // Nothing installed: the default is the one to download.
        return Pick(wanted)
    }

    /**
     * The file a template or a batch run uses: the same default rule (never the user's saved pick), but only a file that is installed (a batch never downloads). With the
     * wanted tier missing, any other installed tier of the model, Standard first; with none installed, Standard (the caller asks for its download).
     */
    fun forBatch(model: SpeechModel, totalRamBytes: Long, i8mm: Boolean, isReady: (SpeechVariant) -> Boolean): SpeechVariant {
        // No user pick here: a remembered tier is for the panel only, a template or a batch runs the default rule.
        val tier = defaultTier(model, totalRamBytes, i8mm)
        // An Accurate file is never run on a phone too small for it ([TierRules.canHold]), installed or not.
        fun ok(v: SpeechVariant) = isReady(v) && TierRules.canHold(v, totalRamBytes, 0L, true)
        SpeechVariant.of(model, tier)?.takeIf { ok(it) }?.let { return it }
        return listOfNotNull(SpeechVariant.of(model, SpeechTier.STANDARD), SpeechVariant.of(model, SpeechTier.ACCURATE))
            .firstOrNull { ok(it) } ?: standard(model)
    }

    /** The variant of [model] whose download is live ([hasJob]: queued, running, waiting; a failed one is not live), if any: the card follows it. A leftover `.part` file is not a job. */
    fun followLive(model: SpeechModel, hasJob: (SpeechVariant) -> Boolean): SpeechVariant? =
        SpeechVariant.entries.firstOrNull { it.model == model && it.engine == EngineKind.WHISPER && hasJob(it) }

    /** The variant a download should fetch for [model]: the default tier if the phone can hold it ([canHold]), else Standard. */
    fun toDownload(model: SpeechModel, userTier: SpeechTier?, totalRamBytes: Long, i8mm: Boolean, canHold: (SpeechVariant) -> Boolean): SpeechVariant =
        SpeechVariant.of(model, userTier ?: defaultTier(model, totalRamBytes, i8mm))?.takeIf { canHold(it) } ?: standard(model)
}
