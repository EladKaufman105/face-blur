package com.elad.faceblur.edit

import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.SearchFeed
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.track.SearchGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** When the preview may play during the first face search, and what its source hands the blur effect. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SearchPreviewTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 1_000, 8_000_000, false, 30f, null)

    private fun analysis() = AnalysisResult(
        LongArray(30) { it * 33_333L }, IntArray(0), FloatArray(60), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null,
    )

    private fun searching(lowMemory: Boolean = false): EditorController {
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis(), 0, subtitlesOnly = true)
        val c = EditorController(session, scope, context)
        c.lowMemoryOverride = lowMemory
        c.findFacesProgress = 0.1f
        return c
    }

    @After fun end() {
        scope.cancel()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun lockedUntilThePlayerHasDrawnThroughTheGuard() {
        val c = searching()
        val epoch = c.playerEpoch
        assertNotNull(c.startSearchPreview(context))
        assertNotNull(c.searchGuard)
        // A new player: the one on screen has drawn bare frames.
        assertEquals(epoch + 1, c.playerEpoch)
        assertTrue(c.playLocked)
        c.searchPlayReady = true
        assertFalse(c.playLocked)
    }

    @Test
    fun aPlayerErrorCoversAndLocksAgainAndGivesNoEffectUp() {
        val c = searching()
        c.startSearchPreview(context)
        c.searchPlayReady = true
        val epoch = c.playerEpoch
        // Once it is made again, covered.
        assertTrue(c.onSearchPlayerError())
        assertTrue(c.playLocked)
        assertFalse(c.searchPlayerFailed)
        assertEquals(epoch + 1, c.playerEpoch)
        assertTrue(c.onSearchPlayerError())
        assertEquals(epoch + 1, c.playerEpoch)
        assertTrue(c.playLocked)
        assertTrue(c.searchPlayerFailed)
        assertEquals(0, c.effectsLevel)
        assertTrue(c.previewAvailable)
    }

    @Test
    fun stoppingTheSearchMakesAnOrdinaryPlayerAgain() {
        val c = searching()
        c.startSearchPreview(context)
        val epoch = c.playerEpoch
        c.cancelFindFaces()
        assertNull(c.searchGuard)
        assertEquals(epoch + 1, c.playerEpoch)
        assertFalse(c.onSearchPlayerError())
    }

    @Test
    fun playAskedForWhileCoveredSaysWhy() {
        val c = searching()
        c.sayPlayLocked()
        assertEquals("עדיין מחפש פנים · הנגינה תחזור בסיום", c.notice)
    }

    @Test
    fun theOldPlayersLastFrameDoesNotEndTheHandOver() {
        val c = searching()
        c.startSearchPreview(context)
        val old = c.playerEpoch
        c.cancelFindFaces()
        c.handoverDone(old)
        assertTrue(c.retryAfterHandover())
        assertFalse(c.retryAfterHandover())
        c.findFacesProgress = 0.1f
        c.startSearchPreview(context)
        c.cancelFindFaces()
        c.handoverDone(c.playerEpoch)
        assertFalse(c.retryAfterHandover())
    }

    @Test
    fun noPlayingOnALowMemoryPhoneNorWithoutTheBlurEffect() {
        val low = searching(lowMemory = true)
        assertNull(low.startSearchPreview(context))
        assertNull(low.searchGuard)
        assertTrue(low.playLocked)
        val noEffect = searching()
        noEffect.previewAvailable = false
        assertNull(noEffect.startSearchPreview(context))
        assertTrue(noEffect.playLocked)
    }

    @Test
    fun theSourceCoversAFrameItCannotPlaceAndIgnoresTheViewSwitch() {
        val source = PreviewSource(0L, SearchGuard(SearchFeed(30f, 0f), 0L))
        source.enabled = false
        // A stamp the renderer never handed over, then a known time the search has not reached.
        assertNull(source.guardedFacesAt(5_000L))
        assertTrue(source.covered)
        source.clock.handed(33_333L, 33_333L)
        assertNull(source.guardedFacesAt(33_333L))
        assertEquals(2, source.guardedDraws)
    }

    @Test
    fun anOrdinarySourceDrawsWithoutTheGuard() {
        val source = PreviewSource(0L)
        assertEquals("nothing to blur yet", 0, source.guardedFacesAt(0L)!!.size)
        assertEquals(0, source.guardedDraws)
    }
}
