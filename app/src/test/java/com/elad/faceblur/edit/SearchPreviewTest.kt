package com.elad.faceblur.edit

import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.effects.Background
import com.elad.faceblur.effects.BgFill
import com.elad.faceblur.effects.BgKey
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import java.time.Duration
import java.util.TreeMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The editor while faces are first searched: the video plays and is edited as it was, nothing of the search is drawn, nothing can
 * be saved, and the blurs come in all at once when it ends.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SearchPreviewTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 1_000, 8_000_000, false, 30f, null)
    private val times = LongArray(30) { it * 33_333L }
    private var found = CompletableDeferred<Unit>()
    private var fail = false
    private var played = 0
    private var paused = 0
    /** The frame times the search finds (others than the session's: the player is made again). */
    private var foundTimes = times

    private fun analysis(tracks: Int) = AnalysisResult(
        foundTimes, IntArray(0), FloatArray(60), emptyMap(),
        List(tracks) { TreeMap<Int, Box>().apply { for (f in times.indices) put(f, Box(0.3f, 0.7f, 0.1f, 0.1f)) } },
        1080, 1920, 0, 30f, null,
    )

    /** A search that runs until [found]. */
    private fun searching(lowMemory: Boolean = false): EditorController {
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis(0), 0, subtitlesOnly = true)
        val c = EditorController(session, scope, context)
        c.lowMemoryOverride = lowMemory
        c.packReadyOverride = true
        c.analyzeOverride = { found.await(); if (fail) error("no") else analysis(1) }
        c.preview = PreviewSource()
        c.starter = { played++; c.playing = true }
        c.pauser = { paused++; c.playing = false }
        c.findFaces()
        idle()
        assertTrue(c.firstSearch)
        return c
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

    /** What the preview's effect draws on the frame at [f]. */
    private fun drawn(c: EditorController, f: Int): List<Float> {
        val source = c.preview!!
        source.clock.handed(times[f], times[f])
        return source.guardedFacesAt(times[f])!!.map { it.cx }
    }

    private fun exportBlocked(c: EditorController) = blurStatusOf(c.blurFacts()) is BlurStatus.Detecting

    @After fun end() {
        scope.cancel()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun itPlaysAndShowsNothingOfTheSearchAndNothingCanBeSaved() {
        val c = searching()
        assertFalse(c.playLocked)
        for (f in times.indices) assertEquals("frame $f", emptyList<Float>(), drawn(c, f))
        assertTrue("saved while unprotected", exportBlocked(c))
    }

    @Test
    fun theBlursComeInAtOnceAndWhatWasPlayingGoesOn() {
        val c = searching()
        c.model.add(3, 0.8f, 0.2f, 0.1f, 0.1f)
        c.rebuildPreview()
        assertEquals("a hand blur is drawn meanwhile", 1, drawn(c, 3).size)
        c.playing = true
        val epoch = c.playerEpoch
        found.complete(Unit)
        idle()
        assertFalse(c.firstSearch)
        assertFalse(exportBlocked(c))
        assertEquals("the edit is kept", 2, c.model.tracks.size)
        for (f in times.indices) assertTrue("frame $f bare", drawn(c, f).any { Math.abs(it - 0.3f) < 0.01f })
        assertEquals("the same player", epoch, c.playerEpoch)
        // Covered until a frame with the blurs is drawn, and only then on.
        assertTrue(c.awaitingBlurredFrame)
        assertFalse(c.playing)
        assertEquals(0, played)
        c.blurredFrameShown(c.coverSerial - 1)
        assertTrue(c.awaitingBlurredFrame)
        c.blurredFrameShown(c.coverSerial)
        assertFalse(c.awaitingBlurredFrame)
        assertTrue(c.playing)
        assertEquals(1, played)
    }

    @Test
    fun theBackgroundStillReachesThePlayerThatStays() {
        val c = searching()
        // What the player's background effect was made with.
        val held = c.bgState
        val epoch = c.playerEpoch
        found.complete(Unit)
        idle()
        assertEquals("the same player", epoch, c.playerEpoch)
        assertSame("the effect still reads the editor's background", held, c.bgState)
        val background = Background(fill = BgFill.COLOR, key = BgKey.GREEN)
        c.changeBackground(background)
        assertEquals(background, held.background)
    }

    /** What was playing when the faces came in, and was then stopped by the person before a frame with them was drawn. */
    private fun staysStopped(stop: (EditorController) -> Unit) {
        found = CompletableDeferred()
        played = 0
        val c = searching()
        c.playing = true
        found.complete(Unit)
        idle()
        assertTrue(c.awaitingBlurredFrame)
        stop(c)
        c.blurredFrameShown(c.coverSerial)
        assertFalse(c.awaitingBlurredFrame)
        assertEquals("it started again by itself", 0, played)
    }

    @Test fun aPauseUnderTheCoverStays() = staysStopped { it.pauser() }

    @Test fun theOwnPlayButtonUnderTheCoverTakesOver() = staysStopped { it.playToggler() }

    @Test fun leavingTheAppUnderTheCoverStaysPaused() = staysStopped { it.leftScreen() }

    /** What was playing goes on through the new player that other frame times ask for, unless it was stopped before that. */
    private fun newPlayer(stop: ((EditorController) -> Unit)?) {
        found = CompletableDeferred()
        foundTimes = times
        val c = searching()
        foundTimes = LongArray(times.size) { times[it] + 1 }
        c.playing = true
        val epoch = c.playerEpoch
        found.complete(Unit)
        idle()
        assertEquals("a new player", epoch + 1, c.playerEpoch)
        assertTrue(c.autoPlay)
        if (stop != null) {
            stop(c)
            assertFalse("the new player would start by itself", c.autoPlay)
        }
    }

    @Test fun aNewPlayerGoesOnWithWhatWasPlaying() = newPlayer(null)

    @Test fun aPauseBeforeTheNewPlayerStays() = newPlayer { it.pauser() }

    @Test fun theOwnPlayButtonBeforeTheNewPlayerTakesOver() = newPlayer { it.playToggler() }

    @Test fun leavingTheAppBeforeTheNewPlayerStaysPaused() = newPlayer { it.leftScreen() }

    @Test
    fun aPausedVideoStaysPaused() {
        val c = searching()
        found.complete(Unit)
        idle()
        c.blurredFrameShown(c.coverSerial)
        assertEquals(0, played)
    }

    @Test
    fun cancelAndFailureLeaveTheVideoUnfinished() {
        val c = searching()
        c.cancelFindFaces()
        idle()
        assertFalse(c.firstSearch)
        assertFalse(exportBlocked(c))
        assertTrue(blurStatusOf(c.blurFacts()) is BlurStatus.Blocked)
        fail = true
        c.findFaces()
        idle()
        found.complete(Unit)
        idle()
        assertTrue(c.session.detectFailed)
        assertTrue(blurStatusOf(c.blurFacts()) is BlurStatus.Blocked)
    }

    @Test
    fun aPlayerErrorIsRetriedOnceThenItWaitsAndNoEffectIsGivenUp() {
        val c = searching()
        val epoch = c.playerEpoch
        assertTrue(c.onSearchPlayerError())
        assertFalse(c.playLocked)
        assertFalse(c.searchPlayerFailed)
        assertEquals(epoch + 1, c.playerEpoch)
        assertTrue(c.onSearchPlayerError())
        assertEquals(epoch + 1, c.playerEpoch)
        assertTrue(c.playLocked)
        assertTrue(c.searchPlayerFailed)
        assertEquals(0, c.effectsLevel)
        assertTrue(c.previewAvailable)
        assertTrue(exportBlocked(c))
        // The search's end makes it anew.
        c.cancelFindFaces()
        assertFalse(c.playLocked)
        assertEquals(epoch + 2, c.playerEpoch)
        assertFalse(c.onSearchPlayerError())
    }

    @Test
    fun playAskedForWhileLockedSaysWhy() {
        val c = searching(lowMemory = true)
        assertTrue(c.playLocked)
        c.sayPlayLocked()
        assertEquals("עדיין מחפש פנים · הנגינה תחזור בסיום", c.notice)
        found.complete(Unit)
        idle()
        assertFalse(c.playLocked)
    }

    @Test
    fun theOldPlayersLastFrameDoesNotEndTheHandOver() {
        val c = searching()
        c.onSearchPlayerError()
        c.onSearchPlayerError()
        val old = c.playerEpoch
        c.cancelFindFaces()
        c.handoverDone(old)
        assertTrue(c.retryAfterHandover())
        assertFalse(c.retryAfterHandover())
        c.findFaces()
        idle()
        c.onSearchPlayerError()
        c.onSearchPlayerError()
        c.cancelFindFaces()
        c.handoverDone(c.playerEpoch)
        assertFalse(c.retryAfterHandover())
    }

    @Test
    fun aFrameOfUnknownTimeIsCoveredOnlyWhileThereAreBlurs() {
        val c = searching()
        assertEquals("nothing to miss yet", 0, c.preview!!.guardedFacesAt(5_000L)!!.size)
        found.complete(Unit)
        idle()
        assertNull(c.preview!!.guardedFacesAt(5_000L))
    }
}
