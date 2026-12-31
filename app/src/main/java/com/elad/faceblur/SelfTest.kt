package com.elad.faceblur

import android.content.Context
import android.net.Uri
import com.elad.faceblur.audio.AudioEdit
import com.elad.faceblur.audio.SfxLibrary
import com.elad.faceblur.audio.VoiceFx
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.ExportAspect
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.SubLang
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.effects.Background
import com.elad.faceblur.effects.BgFill
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.FaceBlurProcessor
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.pipeline.Watermark
import com.elad.faceblur.models.Installed
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import com.elad.faceblur.subs.AudioDecoder
import com.elad.faceblur.subs.ModelManager
import com.elad.faceblur.subs.SpeakerDetector
import com.elad.faceblur.subs.SubPresets
import com.elad.faceblur.subs.SubtitleEngine
import com.elad.faceblur.subs.Translator
import com.elad.faceblur.subs.WhisperNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A check of the shipped (minified) app on a real device or emulator: every pipeline that goes
 * through native code or libraries, run once on a video from the app's own "selftest" folder
 * (CI copies it there with adb). Writes report.txt next to it, ending in PASS or FAIL.
 */
object SelfTest {
    fun dir(context: Context) = File(context.getExternalFilesDir(null), "selftest")

    suspend fun run(context: Context, videoName: String) {
        val d = dir(context)
        val report = File(d, "report.txt")
        val log = StringBuilder()
        fun line(s: String) {
            log.appendLine(s)
            report.writeText(log.toString())
        }
        report.delete()
        try {
            val video = File(d, videoName)
            require(video.canonicalPath.startsWith(d.canonicalPath) && video.exists()) { "no video" }
            val uri = Uri.fromFile(video)
            // The models, as CI copied them (selftest/models/<registry name>), installed through the
            // app's own store: the registry's JSON and every SHA-256 check run in the shipped build.
            val store = ModelStore.get(context)
            val pushed = File(d, "models")
            fun source(name: String): File? =
                listOf(File(pushed, name), File(d, name), File(d, if (name == ModelManager.SPEAKER_FILE) "speaker.onnx" else name)).firstOrNull { it.isFile }
            for (id in listOf(PackId.FACES, PackId.PEOPLE, PackId.SPEAKERS, PackId.TRANSLATE_HE)) {
                val ok = withContext(Dispatchers.IO) { store.install(id, ::source) }
                line("model pack ${id.key}: ${if (ok) "installed" else "not installed"} (${store.status(id).installed})")
            }
            require(store.status(PackId.FACES).installed == Installed.READY) { "face pack not installed" }
            // Face blur checks the pack before it runs: the files must still pass.
            val faceFiles = withContext(Dispatchers.IO) { store.require(PackId.FACES) }
            require(faceFiles.size == store.registry[PackId.FACES].files.size) { "face pack incomplete" }
            val info = VideoInfo.probe(context, uri)
            line("video ${info.width}x${info.height} ${info.durationMs}ms")
            val settings = Settings(BlurMode.BLUR, 0.6f, 1.6f, false)
            val p = FaceBlurProcessor(context)
            val analysisStart = System.nanoTime()
            val analysis = p.analyze(info, settings) {}
            val analysisMs = (System.nanoTime() - analysisStart) / 1_000_000
            val dets = analysis.dets.values.sumOf { it.size }
            line("analysis: ${analysis.frameCount} frames, $dets faces, ${analysis.tracks.size} tracks")
            // For information (docs/shared-code.md, 4.2): noisy on an emulator, never a pass or fail.
            line("analysis_ms: $analysisMs")
            line("opencv: ${com.elad.faceblur.analysis.OpenCv.variant}")
            line("face detection on: ${FaceBlurProcessor.lastAccelerator}, cpu ${FaceBlurProcessor.lastPrecision}, ${FaceBlurProcessor.lastPace}")
            require(dets > 0) { "no faces found" }
            val session = EditSession(info, settings, analysis, 0)
            val m = session.model
            val words = (0 until 3).map { TimedWord(500L + it * 400, 850L + it * 400) }
            m.setSentences(listOf(NewCue(500, 1800, "", "one two three", "en", words)))
            m.toggleBleep(m.cues.first().id, 1)
            val ding = SfxLibrary.load(context, "builtin:ding")
            line("sound effect: ${ding?.size ?: 0} samples")
            require((ding?.size ?: 0) > 1000) { "sound effect not decoded" }
            m.addSfx("builtin:ding", 1000, 1600)
            // Background removal: both models of the people pack (installed above).
            require(store.status(PackId.PEOPLE).usable) { "people pack not installed" }
            val masks = p.segment(info, analysis, File(context.cacheDir, "selftest_masks.bin")) {}
            line("people: ${masks.filled}/${masks.frameCount} masks (${FaceBlurProcessor.lastSegModels})")
            require("lraspp" in FaceBlurProcessor.lastSegModels) { "LR-ASPP not used" }
            val export = ExportOptions(subs = SubLang.ORIGINAL, saveSrt = false, aspect = ExportAspect.VERTICAL, watermark = Watermark(text = "@selftest"))
            val style = SubPresets.all.first { it.name == "טיקטוק" }.style
            val renderStart = System.nanoTime()
            val out = p.render(info, settings, analysis, m, 0, export, style, AudioEdit(VoiceFx.ROBOT), Background(fill = BgFill.BLUR), masks) {}
            val renderMs = (System.nanoTime() - renderStart) / 1_000_000
            line("render: ${out.uri}")
            line("render_ms: $renderMs")
            masks.close()
            // Sound: a clip with speech if CI copied one in (the face video may be silent).
            val speech = File(d, "speech.mp4").takeIf { it.exists() }
            val audioUri = speech?.let { Uri.fromFile(it) } ?: uri
            val pcm = AudioDecoder.decode(context, audioUri, { true }) {}
            line("audio: ${pcm?.size ?: 0} samples")
            if (speech != null) require((pcm?.size ?: 0) > 16000) { "speech not decoded" }
            // Speech recognition and speakers, if CI copied their models in.
            val whisper = File(d, "ggml-tiny.bin")
            if (whisper.exists() && pcm != null) {
                val h = WhisperNative.init(whisper.path)
                require(h != 0L) { "whisper didn't load" }
                var last = -1
                val r: Int
                val n: Int
                val text: String
                try {
                    r = WhisperNative.transcribe(h, pcm, "en", 2, 1, null) { last = it }
                    n = WhisperNative.segments(h)
                    text = (0 until n).joinToString(" ") { String(WhisperNative.segmentText(h, it), Charsets.UTF_8) }
                } finally {
                    WhisperNative.free(h)
                }
                line("whisper: result $r, $n segments, progress $last, \"${text.take(60)}\"")
                require(r == 0) { "whisper failed" }
            }
            if (store.status(PackId.SPEAKERS).usable && pcm != null) {
                val speaker = store.require(PackId.SPEAKERS).getValue(ModelManager.SPEAKER_FILE)
                val labels = SpeakerDetector.detect(context, audioUri, speaker.path, listOf(SpeakerDetector.Span(0, 3000), SpeakerDetector.Span(3000, 6000)), null) {}
                line("speakers: ${labels.toList()}")
            }
            // Translation, both ways, with the real engine and models: the year must survive.
            require(store.status(PackId.TRANSLATE_HE).usable) { "translation pack not installed" }
            val translateStart = System.nanoTime()
            val translated = Translator.translate(
                context,
                listOf(
                    SubtitleEngine.Item("בשנת 2027 נפתח את הפרויקט", "he", "en"),
                    SubtitleEngine.Item("We will open the project in 2027.", "en", "he"),
                ),
            )
            line("translator: $translated, translate_ms: ${(System.nanoTime() - translateStart) / 1_000_000}")
            require(translated.all { "2027" in it }) { "translation lost the year" }
            session.close()
            line("PASS")
        } catch (e: Throwable) {
            line("FAIL: $e")
            line(e.stackTraceToString().take(4000))
        }
    }
}
