package com.elad.faceblur.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which GPU model a frame's fine pass uses: the pass's input shape must be exactly a model's, the CPU's own pixels. */
class GpuShapeTest {
    /** The shapes the shipped registry has: the face pack's two and the downloadable ones. */
    private val shapes: Set<Pair<Int, Int>> by lazy {
        val f = listOf("src/main/assets/model-registry.json", "app/src/main/assets/model-registry.json").map { java.io.File(it) }.first { it.isFile }
        val r = com.elad.faceblur.models.ModelRegistry.parse(f.readText())
        r.gpuModels.map { it.width to it.height }.toSet() + setOf(1280 to 736, 736 to 1280)
    }

    private fun route(w: Int, h: Int, cpuSide: Int = 960, has: Set<Pair<Int, Int>> = shapes) =
        RetinaFaceDetector.gpuShape(w, h, cpuSide) { a, b -> (a to b) in has }

    @Test
    fun theInputIsTheFrameScaledToTheSideAndRoundedTo32() {
        assertEquals(480 to 832, RetinaFaceDetector.inputShape(464, 832, 832)) // the reported 464x832 clip
        assertEquals(1280 to 736, RetinaFaceDetector.inputShape(1280, 720, 1280))
        assertEquals(960 to 544, RetinaFaceDetector.inputShape(1280, 720, 960))
        assertEquals(1088 to 1088, RetinaFaceDetector.inputShape(1080, 1080, 1280))
        assertEquals(864 to 480, RetinaFaceDetector.inputShape(854, 480, 854))
        // Never enlarged.
        assertEquals(320 to 192, RetinaFaceDetector.inputShape(320, 180, 960))
    }

    @Test
    fun commonVideoShapesHaveAModel() {
        assertEquals(1280 to 736, route(1280, 720))
        assertEquals(736 to 1280, route(720, 1280))
        assertEquals(480 to 832, route(464, 832)) // the clip of the stats dump
        assertEquals(1280 to 960, route(1280, 960))
        assertEquals(960 to 1280, route(960, 1280))
        assertEquals(1088 to 1088, route(1080, 1080))
        assertEquals(1280 to 1024, route(1280, 1024))
        assertEquals(1024 to 1280, route(1024, 1280)) // Instagram 4:5
        assertEquals(576 to 1280, route(591, 1280)) // a 19.5:9 screen recording
        assertEquals(960 to 544, route(960, 540))
        assertEquals(864 to 480, route(854, 480))
    }

    @Test
    fun aShapeWithNoModelOfItsOwnRunsOnTheModelOfTheCpusSize() {
        // 1280x700 -> 1280x704 has no model; the CPU's pass at 960 is 960x512: the same pixels, on the GPU.
        assertNull(route(1280, 700, has = setOf(1280 to 736)))
        assertEquals(960 to 512, route(1280, 700, has = setOf(960 to 512)))
        // Its own shape first when both have one.
        assertEquals(1280 to 704, route(1280, 700, has = setOf(960 to 512, 1280 to 704)))
        // The CPU's pass of a 16:9 frame at 960 is the 960x544 model the registry has.
        assertEquals(960 to 544, route(1280, 720, has = setOf(960 to 544)))
        // A fast device's low side (640) is a shape of its own.
        assertEquals(640 to 352, route(1280, 700, cpuSide = 640, has = setOf(640 to 352)))
    }

    @Test
    fun anUncommonShapeStaysOnTheCpu() {
        assertNull(route(1280, 400))
        assertNull(route(500, 1200))
        assertFalse(route(1280, 400, has = emptySet()) != null)
    }

    @Test
    fun everyDownloadableShapeIsOneAFrameCanHave() {
        // A model that no frame's input could be is dead weight: the long side is at most the detection frame's.
        for ((w, h) in shapes) {
            assertTrue("$w x $h", w % 32 == 0 && h % 32 == 0 && maxOf(w, h) <= 1280)
            assertEquals(w to h, RetinaFaceDetector.inputShape(w, h, 1280))
        }
    }

    @Test
    fun theStatsSayCpuUntilTheGpuHasRun() {
        // No GPU detector, or it is off.
        assertEquals("cpu", Accelerator.label(on = false, used = false, detections = 0, trusted = false))
        // Before the first detection nothing is known: checking.
        assertEquals("gpu-checking", Accelerator.label(on = true, used = false, detections = 0, trusted = false))
        // Detections have run and none used the GPU (no model for the shape): cpu, with the reason.
        assertEquals("cpu", Accelerator.label(on = true, used = false, detections = 12, trusted = false))
        assertEquals(GpuFaceNet.NO_MODEL, Accelerator.noGpuReason(downloading = false))
        assertEquals(GpuFaceNet.DOWNLOADING, Accelerator.noGpuReason(downloading = true))
        // Once it has run: checking, then trusted.
        assertEquals("gpu-checking", Accelerator.label(on = true, used = true, detections = 12, trusted = false))
        assertEquals("gpu", Accelerator.label(on = true, used = true, detections = 12, trusted = true))
        assertFalse(Accelerator.inUse(on = true, used = false, detections = 3))
    }
}
