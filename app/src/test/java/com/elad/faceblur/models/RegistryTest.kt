package com.elad.faceblur.models

import com.elad.faceblur.subs.TranslationRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** The registry the app ships (assets/model-registry.json) and the rules its reader enforces. */
class RegistryTest {

    private fun shipped(): ModelRegistry {
        // Gradle runs unit tests in the module's folder; elsewhere, from the repository root.
        val f = listOf("src/main/assets/model-registry.json", "app/src/main/assets/model-registry.json")
            .map { File(it) }.firstOrNull { it.isFile } ?: error("model-registry.json not found from ${File(".").absolutePath}")
        return ModelRegistry.parse(f.readText())
    }

    @Test
    fun everyPackIsThere() {
        val r = shipped()
        for (id in PackId.entries) assertNotNull("pack ${id.key}", r.find(id))
    }

    @Test
    fun urlsArePinned() {
        for (p in shipped().packs.filter { !it.unpinned }) for (f in p.files) {
            assertTrue(f.url, f.url.startsWith("https://"))
            // A commit (40 hex) in a raw URL, or an immutable models-* release: never a branch.
            val raw = Regex("^https://raw\\.githubusercontent\\.com/EladKaufman105/face-blur/([0-9a-f]{40})/.+")
            val release = Regex("^https://github\\.com/EladKaufman105/face-blur/releases/download/models-[0-9]+/.+")
            // MediaPipe's own versioned model files (a /float16/1/ path: a new version is a new path). The path alone isn't the pin:
            // the file's SHA-256 (and size) in the registry is, and every download and every use is checked against it.
            val mediapipe = Regex("^https://storage\\.googleapis\\.com/mediapipe-models/[a-z_]+/[a-z_]+/float(16|32)/[0-9]+/[A-Za-z0-9_.]+")
            // whisper.cpp's stock files on Hugging Face, at a commit (40 hex): the revision is the pin, the SHA-256 in the registry the check.
            val hf = Regex("^https://huggingface\\.co/ggerganov/whisper\\.cpp/resolve/[0-9a-f]{40}/ggml-[A-Za-z0-9_.-]+\\.bin")
            // The small speech models: ivrit.ai's zipformer and tinyasr's files, each at a commit.
            val ivrit = Regex("^https://huggingface\\.co/ivrit-ai/zipformer2-66m-streaming-he/resolve/[0-9a-f]{40}/sherpa-onnx/[A-Za-z0-9_.-]+")
            val tinyasr = Regex("^https://raw\\.githubusercontent\\.com/dkaraush/tinyasr/[0-9a-f]{40}/models/[A-Za-z0-9_.-]+")
            // Mozilla's own model storage for Firefox Translations: each training run's export has its own path. As for
            // MediaPipe, the path alone isn't the pin: the SHA-256 and size of the download and of the unpacked file are.
            val mozilla = Regex("^https://storage\\.googleapis\\.com/moz-fx-translations-data--303e-prod-translations-data/models/[a-z]{2}-[a-z]{2}/[A-Za-z0-9_.-]+/exported/[A-Za-z0-9_.-]+\\.gz")
            assertTrue("not pinned: ${f.url}", raw.matches(f.url) || release.matches(f.url) || mediapipe.matches(f.url) || hf.matches(f.url) || mozilla.matches(f.url) ||
                    ivrit.matches(f.url) || tinyasr.matches(f.url))
        }
    }

    @Test
    fun readyPacksHaveSizesAndChecksums() {
        for (p in shipped().packs) {
            if (p.pending != null || p.unpinned) continue
            for (f in p.files) {
                assertTrue(f.name, f.size > 0)
                assertTrue(f.name, ModelRegistry.isSha256(f.sha256))
            }
        }
    }

    /** Face blur's pack is whole: both detectors and both GPU sizes (the privacy rule needs all four). */
    @Test
    fun facesPackIsComplete() {
        val faces = shipped()[PackId.FACES]
        assertNull(faces.pending)
        val names = faces.files.map { it.name }.toSet()
        assertEquals(
            setOf("retinaface_mv2.onnx", "face_detection_yunet_2023mar.onnx", "retinaface-mv2-1280x736.tflite", "retinaface-mv2-736x1280.tflite"),
            names,
        )
        assertTrue(faces.recommended)
        assertEquals(19_150_372L, faces.bytes)
    }

    @Test
    fun peopleAndSpeakers() {
        val r = shipped()
        assertEquals(3, r[PackId.PEOPLE].files.size)
        assertEquals("speaker-wespeaker-r34lm-fp16.onnx", r[PackId.SPEAKERS].files.single().name)
        // Old installs keep these names in filesDir/models: adoption finds them there.
        assertEquals("ggml-ivrit-large-v3-turbo-q5_0.bin", r[PackId.SPEECH_HE].files.single().name)
        assertEquals("ggml-large-v3-turbo-q5_0.bin", r[PackId.SPEECH_ANY].files.single().name)
    }

    /** Every shipped file is pinned: the stock speech models to a commit of their source repository, the derived one to an immutable release. */
    @Test
    fun noShippedPackIsUnpinned() {
        val r = shipped()
        assertTrue(r.packs.none { it.unpinned })
        val any = r[PackId.SPEECH_ANY].files.single()
        assertEquals("https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3-turbo-q5_0.bin", any.url)
        assertEquals(574_041_195L, any.size)
        assertEquals("394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2", any.sha256)
        assertTrue(r.packs.flatMap { it.files }.all { it.pinned })
    }

    /** The tiers: sizes and hashes come from the models workflow's logs (verify mode, and the q8_0 build), never made up. */
    @Test
    fun speechTiersAreRegistryRows() {
        val r = shipped()
        val he8 = r[PackId.SPEECH_HE_Q8].files.single()
        assertEquals("ggml-ivrit-large-v3-turbo-q8_0.bin", he8.name)
        assertEquals(874_188_075L, he8.size)
        assertEquals("https://github.com/EladKaufman105/face-blur/releases/download/models-2/ggml-ivrit-large-v3-turbo-q8_0.bin", he8.url)
        val any8 = r[PackId.SPEECH_ANY_Q8].files.single()
        assertEquals(874_188_075L, any8.size)
        assertTrue(any8.url.contains("/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/"))
        val small = r[PackId.SPEECH_ANY_SMALL].files.single()
        assertEquals("ggml-small-q5_1.bin", small.name)
        assertEquals(190_085_487L, small.size)
        // The enum's file names are the registry's.
        for (v in com.elad.faceblur.subs.SpeechVariant.entries) {
            assertEquals(v.fileName, r[v.pack].files.first().name)
            assertEquals(v.approxBytes, r[v.pack].bytes)
        }
    }

    /** The small speech models of the Fast tier: every file the engines open, pinned, with its licence and credit. */
    @Test
    fun smallSpeechPacksAreWhole() {
        val r = shipped()
        val he = r[PackId.SPEECH_HE_FAST]
        assertEquals(
            listOf("he-zipformer-encoder.int8.onnx", com.elad.faceblur.subs.ZipformerEngine.DECODER, com.elad.faceblur.subs.ZipformerEngine.JOINER, com.elad.faceblur.subs.ZipformerEngine.TOKENS),
            he.files.map { it.name },
        )
        for (f in he.files) {
            assertTrue(f.url.contains("/resolve/ee769a2a13b887f91572eec349458bfb0fe79e7a/"))
            assertEquals("CC-BY-4.0", f.licence.licence)
            assertTrue("credit", "Yakov Kolani" in f.licence.copyright && "thewh1teagle" in f.licence.copyright && "ivrit.ai" in f.licence.copyright)
        }
        for ((pack, lang) in listOf(PackId.SPEECH_AR_FAST to "ar", PackId.SPEECH_FA_FAST to "fa")) {
            val files = r[pack].files
            assertEquals(listOf("tinyasr-$lang.tzf", com.elad.faceblur.subs.TinyAsrEngine.vadName(lang)), files.map { it.name })
            assertEquals(listOf("Apache-2.0", "MIT"), files.map { it.licence.licence })
        }
        for (p in listOf(PackId.SPEECH_HE_FAST, PackId.SPEECH_AR_FAST, PackId.SPEECH_FA_FAST)) {
            assertNull(r[p].pending)
            assertFalse(r[p].unpinned)
        }
    }

    /** Grouping the faces of one person: SFace (OpenCV Zoo, Apache-2.0), one optional file, pinned by commit and SHA-256. */
    @Test
    fun identityPackIsOneOptionalPinnedFile() {
        val p = shipped()[PackId.IDENTITY]
        assertNull(p.pending)
        assertFalse(p.unpinned)
        assertFalse(p.recommended)
        val f = p.files.single()
        assertEquals("face_recognition_sface_2021dec.onnx", f.name)
        assertEquals(38_696_353L, f.size)
        assertEquals("0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79", f.sha256)
        assertTrue(f.pinned)
        assertEquals("Apache-2.0", f.licence.licence)
    }

    /** Selfie mode's pack: one small optional file (MediaPipe's BlazeFace full range), pinned by version and SHA-256. */
    @Test
    fun selfiePackIsOneOptionalPinnedFile() {
        val p = shipped()[PackId.SELFIE]
        assertNull(p.pending)
        assertFalse(p.unpinned)
        assertFalse("downloaded when asked for, not at the first launch", p.recommended)
        val f = p.files.single()
        assertEquals("blaze_face_full_range.tflite", f.name)
        assertEquals(1_083_786L, f.size)
        assertTrue(f.pinned)
        assertEquals("3698b18f063835bc609069ef052228fbe86d9c9a6dc8dcb7c7c2d69aed2b181b", f.sha256)
        assertEquals("https://storage.googleapis.com/mediapipe-models/face_detector/blaze_face_full_range/float16/1/blaze_face_full_range.tflite", f.url)
        assertEquals(PackId.SELFIE, shipped().packOf("blaze_face_full_range.tflite")?.id)
    }

    /** A language's translation pack holds both directions: what the app's routes ask for, each file compressed and pinned twice. */
    @Test
    fun translationPacksHoldBothDirections() {
        val r = shipped()
        for ((lang, id) in listOf("he" to PackId.TRANSLATE_HE, "ar" to PackId.TRANSLATE_AR, "fa" to PackId.TRANSLATE_FA)) {
            val p = r[id]
            val legs = listOf(TranslationRoute.Leg(lang, "en"), TranslationRoute.Leg("en", lang))
            assertTrue(legs.all { it.pack == id })
            assertEquals(legs.flatMap { listOf(it.model, it.vocab, it.shortlist) }.toSet(), p.files.map { it.name }.toSet())
            for (f in p.files) {
                assertTrue(f.name, f.packed && f.pinned)
                assertTrue(f.name, ModelRegistry.isSha256(f.gzSha256))
                assertTrue(f.name, f.gzSize in 1 until f.size)
                assertEquals("MPL-2.0", f.licence.licence)
            }
            // The user downloads the compressed size; the device keeps the unpacked one.
            assertEquals(p.files.sumOf { it.gzSize }, p.bytes)
            assertEquals(p.files.sumOf { it.size }, p.diskBytes)
            assertFalse(p.requiresAcceptance)
        }
        assertTrue(r[PackId.TRANSLATE_HE].recommended)
        assertFalse(r[PackId.TRANSLATE_AR].recommended || r[PackId.TRANSLATE_FA].recommended)
    }

    @Test
    fun packOfFindsTheOwner() {
        val r = shipped()
        assertEquals(PackId.FACES, r.packOf("retinaface_mv2.onnx")?.id)
        assertEquals(PackId.PEOPLE, r.packOf("lraspp_mbv3_288x512_fp16.onnx")?.id)
        assertNull(r.packOf("nothing.onnx"))
    }

    private fun one(file: String, pack: String = "faces", extra: String = ""): String =
        """{"schema":1,"packs":[{"id":"$pack","version":1,"compat":1$extra,"files":[$file]}]}"""

    private val okFile = """{"name":"a.onnx","size":10,"sha256":"${"a".repeat(64)}","url":"https://example.com/a.onnx"}"""

    private fun rejects(json: String) {
        try {
            ModelRegistry.parse(json)
            fail("accepted: $json")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun readerRejectsUnsafeEntries() {
        assertEquals(1, ModelRegistry.parse(one(okFile)).packs.size)
        rejects(one(okFile.replace("https://", "http://")))
        rejects(one(okFile.replace("a.onnx\",\"size", "../a.onnx\",\"size")))
        rejects(one(okFile.replace("a.onnx\",\"size", "sub/a.onnx\",\"size")))
        rejects(one(okFile.replace("a.onnx\",\"size", ".hidden\",\"size")))
        rejects(one(okFile.replace("a".repeat(64), "z".repeat(64))))
        rejects(one(okFile.replace("\"size\":10", "\"size\":0")))
        rejects(one(okFile, pack = "unknown"))
        rejects(one("$okFile,$okFile"))
        rejects("""{"schema":1,"packs":[{"id":"faces","version":1,"compat":2,"files":[$okFile]}]}""")
    }

    @Test
    fun onlySpeechMayBeUnpinned() {
        val loose = """{"name":"c.bin","size":0,"sha256":"","minSize":10,"approxSize":100,"url":"https://example.com/c.bin"}"""
        assertTrue(ModelRegistry.parse(one(loose, pack = "speech-any", extra = ",\"unpinned\":true"))[PackId.SPEECH_ANY].unpinned)
        for (pack in listOf("faces", "people", "speakers", "selfie")) rejects(one(loose, pack = pack, extra = ",\"unpinned\":true"))
        // Without a smallest size it can't be checked at all.
        rejects(one(loose.replace("\"minSize\":10,", ""), pack = "speech-any", extra = ",\"unpinned\":true"))
        // Not marked unpinned: it needs its size and checksum.
        rejects(one(loose, pack = "speech-any"))
        rejects(one(loose.replace("https://", "http://"), pack = "speech-any", extra = ",\"unpinned\":true"))
    }

    @Test
    fun pendingPackNeedsNoChecksumYet() {
        val pending = """{"name":"b.bin","size":0,"sha256":"","url":"https://example.com/b.bin"}"""
        val r = ModelRegistry.parse(one(pending, pack = "speech-any", extra = ",\"pending\":\"not mirrored\""))
        assertEquals("not mirrored", r[PackId.SPEECH_ANY].pending)
        rejects(one(pending, pack = "speech-any"))
        assertFalse(ModelRegistry.isSha256("A".repeat(64)))
    }

    // ------------------------------------------------------------------ licences

    /** Where a bundled licence text lives: the shared texts (shared/assets) or the app's own assets (the fonts'). */
    private fun asset(rel: String): File? =
        listOf("../shared/assets", "shared/assets", "src/main/assets", "app/src/main/assets").map { File(it, rel) }.firstOrNull { it.isFile }

    /** Every file of every pack says what it is licensed under, and its full text is bundled (offline). */
    @Test
    fun everyFileHasItsLicenceAndAnExistingText() {
        for (p in shipped().packs) {
            assertTrue("pack ${p.id.key}: licenceVersion", p.licenceVersion >= 1)
            for (f in p.files) {
                val l = f.licence
                assertTrue("${f.name}: title", l.title.isNotBlank())
                assertTrue("${f.name}: licence", l.licence.isNotBlank())
                assertTrue("${f.name}: copyright", l.copyright.isNotBlank())
                assertTrue("${f.name}: source", l.source.startsWith("https://"))
                assertTrue("${f.name}: licenceFile", l.licenceFile.isNotBlank())
                val text = asset(l.licenceFile)
                assertNotNull("${f.name}: licence file ${l.licenceFile} not found", text)
                assertTrue("${f.name}: licence file is empty", text!!.length() > 500)
            }
        }
    }

    /** Today every model is MIT, Apache-2.0, BSD-3-Clause or CC BY 4.0 (attribution only): none asks for acceptance. A restricted one would set it. */
    @Test
    fun noShippedModelNeedsAcceptanceYet() {
        for (p in shipped().packs) assertFalse(p.id.key, p.requiresAcceptance)
    }

    @Test
    fun licenceFieldsAreRead() {
        val file = """{"name":"a.onnx","size":10,"sha256":"${"a".repeat(64)}","url":"https://example.com/a.onnx",""" +
            """"title":"A","licence":"Non-commercial","copyright":"(c) X","source":"https://example.com","licenceFile":"licences/X.txt","requiresAcceptance":true,"note":"n","unverified":"u"}"""
        val r = ModelRegistry.parse(one(file, extra = ",\"licenceVersion\":3"))
        val pack = r[PackId.FACES]
        assertEquals(3, pack.licenceVersion)
        assertTrue(pack.requiresAcceptance)
        val l = pack.files.single().licence
        assertEquals(LicenceInfo("A", "Non-commercial", "(c) X", "https://example.com", "licences/X.txt", true, "n", "u"), l)
        // A file without licence fields (a test's own registry) needs no acceptance.
        assertFalse(ModelRegistry.parse(one(okFile))[PackId.FACES].requiresAcceptance)
        // The text must be a plain path inside the assets.
        rejects(one(file.replace("licences/X.txt", "../X.txt")))
        rejects(one(file.replace("licences/X.txt", "/etc/passwd")))
        rejects(one(file, extra = ",\"licenceVersion\":0"))
    }

    @Test
    fun sameTermsAreOneEntry() {
        val faces = LicenceText.group(shipped()[PackId.FACES].files)
        // RetinaFace's ONNX and its two GPU files share terms; YuNet is another holder's.
        assertEquals(listOf("RetinaFace (MobileNetV2)", "YuNet (OpenCV Zoo)"), faces.map { it.title })
        assertTrue(faces[0].note.contains("Converted to TFLite"))
        assertEquals(listOf("PP-HumanSeg (OpenCV Zoo)", "LR-ASPP MobileNetV3"), LicenceText.group(shipped()[PackId.PEOPLE].files).map { it.title })
    }

    /** The "Open-source licences" list: components.json parses, ids are unique, each text is bundled. */
    @Test
    fun componentsListIsComplete() {
        val json = (asset("licences/components.json") ?: error("components.json not found")).readText()
        val list = LicenceCatalog.parseComponents(json)
        assertTrue(list.size > 20)
        val ids = list.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (name in listOf("ONNX Runtime", "OpenCV", "LiteRT", "MediaPipe", "whisper.cpp", "Media3", "Transformers.js", "Mediabunny", "Preact")) {
            assertTrue("$name listed", list.any { it.info.title.startsWith(name) })
        }
        assertEquals(10, list.count { it.kind == "font" })
        for (e in list) {
            assertTrue("${e.id}: licence", e.info.licence.isNotBlank())
            if (e.info.licenceFile.isNotBlank()) assertNotNull("${e.id}: ${e.info.licenceFile} not found", asset(e.info.licenceFile))
            else assertTrue("${e.id}: no text and no reason", e.info.unverified.isNotBlank())
        }
        // Models: the registry's, grouped (a translation pack: both directions share their terms, so one entry).
        assertEquals(setOf("faces-0", "faces-1", "people-0", "people-1", "speakers-0", "identity-0", "selfie-0", "speech-he-0", "speech-any-0", "speech-he-q8-0", "speech-any-q8-0", "speech-any-small-0", "translate-he-0", "translate-ar-0", "translate-fa-0", "speech-he-fast-0", "speech-ar-fast-0", "speech-ar-fast-1", "speech-fa-fast-0", "speech-fa-fast-1"), LicenceCatalog.models(shipped()).map { it.id }.toSet())
        assertTrue(list.none { it.id == "mlkit" })
        for (name in listOf("Bergamot", "Marian", "SentencePiece", "PCRE2", "Ruy", "cpuinfo", "fmt", "sse2neon", "Abseil")) assertTrue("$name listed", list.any { it.info.title.startsWith(name) })
    }

    // ---- the GPU models for more shapes (downloaded one by one) ----

    @Test
    fun gpuModelsArePinnedToTheirReleaseAndKeepToTheirShape() {
        val r = shipped()
        assertEquals(22, r.gpuModels.size)
        val release = Regex("^https://github\\.com/EladKaufman105/face-blur/releases/download/models-3/retinaface-mv2-[0-9]+x[0-9]+\\.tflite")
        for (g in r.gpuModels) {
            assertEquals("retinaface-mv2-${g.width}x${g.height}.tflite", g.file.name)
            assertTrue(g.file.url, release.matches(g.file.url))
            assertTrue(g.file.url.endsWith("/" + g.file.name))
            assertEquals(6_314_616L, g.file.size)
            assertTrue(ModelRegistry.isSha256(g.file.sha256))
            assertTrue(g.width % 32 == 0 && g.height % 32 == 0 && maxOf(g.width, g.height) <= 1280)
            assertEquals("MIT", g.file.licence.licence)
        }
        assertEquals(r.gpuModels.size, r.gpuModels.map { it.width to it.height }.toSet().size)
        // None is one the face pack has, and the pack (and its download size) is as it was.
        val pack = r[PackId.FACES].files.map { it.name }.toSet()
        assertTrue(r.gpuModels.none { it.file.name in pack })
        assertEquals(19_150_372L, r[PackId.FACES].bytes)
        assertEquals(1, r[PackId.FACES].version)
        // The common phone shapes.
        val shapes = r.gpuModels.map { it.width to it.height }.toSet()
        for (s in listOf(480 to 832, 960 to 544, 1088 to 1088, 1280 to 960, 1024 to 1280, 576 to 1280)) assertTrue("$s", s in shapes)
    }

    @Test
    fun gpuModelsAreReadAndRefusedWhenWrong() {
        fun reg(entry: String) = """{"schema":1,"packs":[{"id":"faces","files":[{"name":"a.onnx","url":"https://x/a","size":1,"sha256":"${"0".repeat(64)}"}]}],"gpuModels":[$entry]}"""
        val ok = """{"name":"retinaface-mv2-480x832.tflite","width":480,"height":832,"size":10,"sha256":"${"a".repeat(64)}","url":"https://x/m"}"""
        val parsed = ModelRegistry.parse(reg(ok))
        assertEquals(480 to 832, parsed.gpuModels.single().let { it.width to it.height })
        // The name must say the shape; the shape must be a multiple of 32 within a frame; no unpinned file; https only; no repeats.
        for (bad in listOf(
            ok.replace("480x832.tflite", "480x864.tflite"),
            ok.replace("\"width\":480", "\"width\":481").replace("480x832", "481x832"),
            ok.replace("\"height\":832", "\"height\":1312").replace("480x832", "480x1312"),
            ok.replace("\"sha256\":\"${"a".repeat(64)}\"", "\"sha256\":\"\""),
            ok.replace("https://x/m", "http://x/m"),
            "$ok,$ok",
        )) {
            try {
                ModelRegistry.parse(reg(bad))
                fail("accepted $bad")
            } catch (e: IllegalArgumentException) {
                // refused
            }
        }
    }
}
