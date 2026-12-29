package com.elad.faceblur.subs

import android.os.SystemClock
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * One loaded speech model, as the chunk loop ([ChunkRunner]) uses it: [load] once, [transcribe] each window, [free] at the end.
 * A cancelled coroutine stops a running window ([cancel]).
 */
interface SpeechEngine {
    val kind: EngineKind

    /** Loads the model. Throws [SubtitleEngine.ModelLoadException]. Call once, before the first window. */
    fun load()

    /**
     * The words of a window of 16 kHz mono samples (ms relative to the window, noise left out) and its language. Blocks the thread.
     * For engines with [EngineKind.looseTimes] only the words' starts mean anything.
     */
    suspend fun transcribe(samples: FloatArray, lang: String, onWindowProgress: (Float) -> Unit): WindowResult

    /** Stops the running window as soon as it can (from any thread). */
    fun cancel()

    fun free()

    companion object {
        /** The engine that runs the model file [model] (a file the registry doesn't name is a whisper one, as before). */
        fun kindOf(model: File): EngineKind = SpeechVariant.ofFile(model.name)?.engine ?: EngineKind.WHISPER

        /**
         * @param speed expected seconds of work per second of sound (whisper reports progress only per 30 s window).
         * @param scratch where tinyasr's files are unpacked while they load.
         */
        fun of(model: File, threads: Int, speed: Float, scratch: File): SpeechEngine = when (kindOf(model)) {
            EngineKind.WHISPER -> WhisperEngine(model.path, threads, speed)
            EngineKind.ZIPFORMER -> ZipformerEngine(model, threads)
            EngineKind.TINYASR -> TinyAsrEngine(model, threads, scratch)
        }
    }
}

/** whisper.cpp. */
class WhisperEngine(private val modelPath: String, private val threads: Int, private val speed: Float) : SpeechEngine {
    override val kind = EngineKind.WHISPER

    @Volatile private var h = 0L

    override fun load() {
        h = WhisperNative.init(modelPath)
        if (h == 0L) throw SubtitleEngine.ModelLoadException()
    }

    override fun cancel() {
        if (h != 0L) WhisperNative.cancel(h)
    }

    override fun free() {
        if (h != 0L) WhisperNative.free(h)
        h = 0L
    }

    /**
     * The native call blocks this thread; sibling coroutines relay cancellation to it and move the progress along
     * with the clock (recognition reports progress only per 30 s window).
     */
    override suspend fun transcribe(samples: FloatArray, lang: String, onWindowProgress: (Float) -> Unit): WindowResult {
        val winSec = samples.size / AudioDecoder.RATE.toFloat()
        val t0 = SystemClock.elapsedRealtime()
        val expectedMs = max(2000f, winSec * speed * 1000f)
        val reported = java.util.concurrent.atomic.AtomicInteger(0)
        val done = AtomicBoolean(false)
        val code = coroutineScope {
            val watcher = launch {
                try {
                    awaitCancellation()
                } finally {
                    if (!done.get()) cancel()
                }
            }
            val ticker = launch {
                while (isActive) {
                    val byClock = SubtitleEngine.clockProgress((SystemClock.elapsedRealtime() - t0) / expectedMs)
                    onWindowProgress(max(reported.get() / 100f, byClock))
                    delay(250)
                }
            }
            // max length 1 = one segment per word, each with its own time.
            val r = WhisperNative.transcribe(h, samples, lang, threads, 1, null) { p -> reported.set(p) }
            done.set(true)
            ticker.cancel()
            watcher.cancel()
            if (!isActive) throw kotlinx.coroutines.CancellationException()
            r
        }
        if (code == 1) throw kotlinx.coroutines.CancellationException()
        if (code == -3) throw WindowOutOfMemory()
        if (code != 0) error("transcription failed ($code)")
        return WhisperWords.collect(h, lang)
    }
}

/**
 * What the small engines share: the window goes in one second at a time, so progress moves and a stop is quick. [cancel] and a
 * cancelled coroutine both stop at the next second.
 */
abstract class SteppedEngine : SpeechEngine {
    private val cancelled = AtomicBoolean(false)

    override fun cancel() = cancelled.set(true)

    protected suspend fun steps(samples: FloatArray, onWindowProgress: (Float) -> Unit, step: (FloatArray) -> Unit) {
        val job = currentCoroutineContext().job
        var at = 0
        while (at < samples.size) {
            if (cancelled.get() || !job.isActive) throw kotlinx.coroutines.CancellationException()
            val to = min(samples.size, at + AudioDecoder.RATE)
            step(samples.copyOfRange(at, to))
            at = to
            onWindowProgress(at.toFloat() / samples.size)
        }
        if (cancelled.get() || !job.isActive) throw kotlinx.coroutines.CancellationException()
    }
}
