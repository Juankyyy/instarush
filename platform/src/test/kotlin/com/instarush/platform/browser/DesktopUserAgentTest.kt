package com.instarush.platform.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopUserAgentTest {

    private val webViewUa =
        "Mozilla/5.0 (Linux; Android 16; Pixel 9; wv) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Version/4.0 Chrome/140.0.0.0 Mobile Safari/537.36"

    @Test
    fun `keeps installed chrome version and drops mobile tokens`() {
        val desktop = DesktopUserAgent.from(webViewUa)
        assertEquals(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36",
            desktop,
        )
        assertFalse(desktop.contains("wv"))
        assertFalse(desktop.contains("Mobile"))
        assertFalse(desktop.contains("Android"))
    }

    @Test
    fun `already desktop ua stays desktop`() {
        val desktopUa =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.6778.39 Safari/537.36"
        assertTrue(DesktopUserAgent.from(desktopUa).contains("Chrome/131.0.6778.39"))
    }

    @Test
    fun `missing chrome version falls back to a desktop ua`() {
        val desktop = DesktopUserAgent.from("something else")
        assertTrue(desktop.startsWith("Mozilla/5.0 (Windows NT 10.0; Win64; x64)"))
        assertTrue(desktop.contains("Chrome/"))
    }
}
