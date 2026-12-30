package com.elad.faceblur.subs

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * ivrit.ai's zipformer2-66m-streaming-he (CC BY 4.0, Yakov Kolani) through sherpa-onnx (Apache-2.0): Hebrew only.
 * [encoder] is the pack's main file; the decoder, joiner and tokens sit beside it.
 */
class ZipformerEngine(private val encoder: File, private val threads: Int) : SteppedEngine() {
    override val kind = EngineKind.ZIPFORMER

    private var recognizer: OnlineRecognizer? = null

    override fun load() {
        val dir = encoder.parentFile
        val files = listOf(encoder, File(dir, DECODER), File(dir, JOINER), File(dir, TOKENS))
        // sherpa-onnx ends the process on a file it can't read: checked first.
        if (files.any { !it.isFile || it.length() == 0L }) throw SubtitleEngine.ModelLoadException()
        recognizer = try {
            OnlineRecognizer(
                config = OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = AudioDecoder.RATE, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(encoder = files[0].path, decoder = files[1].path, joiner = files[2].path),
                        tokens = files[3].path,
                        numThreads = threads,
                        modelType = "zipformer2",
                    ),
                    enableEndpoint = false,
                    decodingMethod = "modified_beam_search",
                    maxActivePaths = 4,
                ),
            )
        } catch (e: IllegalArgumentException) {
            throw SubtitleEngine.ModelLoadException()
        }
    }

    override suspend fun transcribe(samples: FloatArray, lang: String, onWindowProgress: (Float) -> Unit): WindowResult {
        val r = recognizer ?: throw SubtitleEngine.ModelLoadException()
        val s = r.createStream()
        try {
            fun drain() {
                while (r.isReady(s)) r.decode(s)
            }
            steps(samples, onWindowProgress) { s.acceptWaveform(it, AudioDecoder.RATE); drain() }
            // Silence after the sound, so the last words come out.
            s.acceptWaveform(FloatArray(AudioDecoder.RATE * 3 / 2), AudioDecoder.RATE)
            s.inputFinished()
            drain()
            val x = r.getResult(s)
            return WindowResult(LooseTimes.groupTokens(x.tokens, x.timestamps), "he")
        } finally {
            s.release()
        }
    }

    override fun free() {
        recognizer?.release()
        recognizer = null
    }

    companion object {
        const val DECODER = "he-zipformer-decoder.int8.onnx"
        const val JOINER = "he-zipformer-joiner.int8.onnx"
        const val TOKENS = "he-zipformer-tokens.txt"
    }
}
