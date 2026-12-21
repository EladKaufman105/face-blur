package com.elad.faceblur.template

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which templates start a face detection when applied to the open video: one without face blur never does, and never takes blur away. */
class TemplateBlurTest {
    private fun tpl(blur: BlurPart?) = Template("u1", "t", blur = blur)

    @Test
    fun onlyATemplateThatBlursStartsADetection() {
        assertFalse(tpl(null).blursFaces)
        assertFalse(tpl(BlurPart(none = true)).blursFaces)
        assertTrue(tpl(BlurPart()).blursFaces)
        assertTrue(tpl(BlurPart(none = false)).blursFaces)
    }

    @Test
    fun theShippedLooksBlur() {
        for (t in BuiltInTemplates.all) assertTrue(t.id, t.blursFaces)
    }
}
