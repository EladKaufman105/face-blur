package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Test

class MaskGuardTest {
    @Test
    fun theMaskGoesToTheEngineAsAWordItKeeps() {
        assertEquals("שלום XXXX היקר", MaskGuard.protect("שלום **** היקר"))
        assertEquals("Hello dear ****", MaskGuard.restore("שלום **** היקר", "Hello dear XXXX"))
        for (back in listOf("xxxx", "XXX", "ХХХХ", "*****", "××××")) assertEquals("to **** now", MaskGuard.restore("**** x", "to $back now"))
        // Nothing masked in the source: the translation is left as it is.
        assertEquals("size XXXL", MaskGuard.restore("מידה גדולה", "size XXXL"))
    }
}
