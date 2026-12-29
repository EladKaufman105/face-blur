package com.elad.faceblur.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SteadyPlayerHostTest {
    @Test
    fun theSurfaceIsAsBigAsTheVideoCanEverBeOnTheScreen() {
        // A tall video on a phone: the screen's width, however the phone is held now.
        steadyPlayerSize(9f / 16f, 1260, 2800, 2160, 3840).let { assertEquals(1260, it.width); assertEquals(2240, it.height) }
        steadyPlayerSize(9f / 16f, 2800, 1260, 2160, 3840).let { assertEquals(1260, it.width); assertEquals(2240, it.height) }
        // A wide one: the screen held on its side.
        steadyPlayerSize(16f / 9f, 1260, 2800, 3840, 2160).let { assertEquals(2240, it.width); assertEquals(1260, it.height) }
        // Never bigger than the video's own picture.
        steadyPlayerSize(9f / 16f, 1260, 2800, 720, 1280).let { assertEquals(720, it.width); assertEquals(1280, it.height) }
    }
}
