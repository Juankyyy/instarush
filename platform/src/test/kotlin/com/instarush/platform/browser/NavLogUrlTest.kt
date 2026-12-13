package com.instarush.platform.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class NavLogUrlTest {

    @Test
    fun `keeps scheme host and first path segment only`() {
        assertEquals(
            "https://www.instagram.com/direct",
            NavLogUrl.sanitize("https://www.instagram.com/direct/t/123456/?igsh=abc#frag"),
        )
        assertEquals(
            "https://www.instagram.com/stories",
            NavLogUrl.sanitize("https://www.instagram.com/stories/some.user/123/"),
        )
        assertEquals(
            "https://www.instagram.com/accounts",
            NavLogUrl.sanitize("https://www.instagram.com/accounts/login/?next=%2F"),
        )
        assertEquals(
            "https://www.facebook.com/dialog",
            NavLogUrl.sanitize("https://www.facebook.com/dialog/oauth?client_id=1&token=x"),
        )
    }

    @Test
    fun `root url has no category segment`() {
        assertEquals(
            "https://www.instagram.com",
            NavLogUrl.sanitize("https://www.instagram.com/"),
        )
    }

    @Test
    fun `drops userinfo`() {
        assertEquals(
            "https://www.instagram.com/p",
            NavLogUrl.sanitize("https://user:secret@www.instagram.com/p/ABC/?oh=1"),
        )
    }

    @Test
    fun `blank and hostless urls degrade safely`() {
        assertEquals("", NavLogUrl.sanitize(null))
        assertEquals("", NavLogUrl.sanitize("  "))
        assertEquals("about", NavLogUrl.sanitize("about:blank"))
        assertEquals("invalid", NavLogUrl.sanitize("ht tp://bad url"))
    }
}
