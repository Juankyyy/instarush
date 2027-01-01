package com.instarush.platform.browser

import com.instarush.domain.model.InstagramCookieSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstagramCookiesTest {
    @Test
    fun `counts cookies and UTF-8 bytes without exposing values`() {
        val header = "locale=es; sessionid=sample=token; example=ñ"
        assertEquals(InstagramCookieSummary(3, 45), summarizeInstagramCookies(header))
    }

    @Test
    fun `guest cookies and empty session cookies do not indicate sign-in`() {
        assertNull(summarizeInstagramCookies(null))
        assertNull(summarizeInstagramCookies("fake_sessionid=sample; locale=es"))
        assertNull(summarizeInstagramCookies("locale=es; sessionid=\"\""))
    }
}
