package com.elad.faceblur.edit

/**
 * What of the video may show a bleeped word: the subtitles the warning is about (each with its text) and, with hiding off, the
 * bleeped stretches. The web app's `maskGate`.
 */
data class MaskGate(val warned: Set<String>, val shown: Set<Any>) {
    /** Whether this may show more than [confirmed] was asked about. */
    fun worseThan(confirmed: MaskGate) = !confirmed.warned.containsAll(warned) || !confirmed.shown.containsAll(shown)
}
