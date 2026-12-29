package com.moneymanager

import kotlin.test.Test
import kotlin.test.assertEquals

class DisplayScaleTest {
    @Test
    fun `the scale is the dpi over 96`() {
        val resources =
            """
            Xcursor.size: 24
            Xft.dpi: 144
            """.trimIndent()
        assertEquals(1.5f, scaleAskedFor(resources))
    }

    @Test
    fun `no dpi leaves the app as it is`() {
        assertEquals(1f, scaleAskedFor(""))
        assertEquals(1f, scaleAskedFor("Xft.dpi: lots"))
    }

    @Test
    fun `the app is never drawn smaller or absurdly large`() {
        assertEquals(1f, scaleAskedFor("Xft.dpi: 72"))
        assertEquals(4f, scaleAskedFor("Xft.dpi: 9600"))
    }
}
