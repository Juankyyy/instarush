package com.instarush.platform.logging

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidLoggerTest {

    @Test
    fun `sanitize strips query and fragment`() {
        assertEquals(
            "https://scontent.cdninstagram.com/v/photo.jpg",
            AndroidLogger.sanitize("https://scontent.cdninstagram.com/v/photo.jpg?oh=abc&oe=def#frag"),
        )
        assertEquals("sin url", AndroidLogger.sanitize("sin url"))
        assertEquals("error", AndroidLogger.sanitize("error#detalle"))
        assertEquals("", AndroidLogger.sanitize("?empieza-en-query"))
    }
}
