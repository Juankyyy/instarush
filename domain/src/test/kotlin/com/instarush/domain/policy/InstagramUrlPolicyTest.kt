package com.instarush.domain.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstagramUrlPolicyTest {

    @Test
    fun `extracts canonical post url from shared text`() {
        assertEquals(
            "https://www.instagram.com/p/ABC123_-x/",
            InstagramUrlPolicy.extractCanonical("Mira esto https://www.instagram.com/p/ABC123_-x/?utm_source=ig_web_copy_link"),
        )
    }

    @Test
    fun `extracts url without scheme and normalizes to www`() {
        assertEquals(
            "https://www.instagram.com/reel/Cdef456",
            InstagramUrlPolicy.extractCanonical("instagram.com/reel/Cdef456"),
        )
        assertEquals(
            "https://www.instagram.com/reels/Cdef456/",
            InstagramUrlPolicy.extractCanonical("www.instagram.com/reels/Cdef456/"),
        )
    }

    @Test
    fun `extracts profile url and rejects reserved paths`() {
        assertEquals(
            "https://www.instagram.com/some.user_1",
            InstagramUrlPolicy.extractCanonical("https://instagram.com/some.user_1"),
        )
        assertNull(InstagramUrlPolicy.extractCanonical("https://www.instagram.com/explore/"))
        assertNull(InstagramUrlPolicy.extractCanonical("https://www.instagram.com/accounts/login/"))
        assertNull(InstagramUrlPolicy.extractCanonical("https://www.instagram.com/"))
    }

    @Test
    fun `strips trailing punctuation from extracted link`() {
        assertEquals(
            "https://www.instagram.com/p/XYZ789/",
            InstagramUrlPolicy.extractCanonical("(ver https://www.instagram.com/p/XYZ789/)."),
        )
    }

    @Test
    fun `finds first valid link among several candidates`() {
        val text = "instagram.com.evil.com/p/FAKE y luego https://www.instagram.com/tv/REAL123/"
        assertEquals(
            "https://www.instagram.com/tv/REAL123/",
            InstagramUrlPolicy.extractCanonical(text),
        )
    }

    @Test
    fun `preserves story_media_id only for story and share-s paths`() {
        assertEquals(
            "https://www.instagram.com/stories/some.user/123456789/?story_media_id=123456789_42",
            InstagramUrlPolicy.extractCanonical(
                "https://instagram.com/stories/some.user/123456789/?story_media_id=123456789_42&other=1",
            ),
        )
        // En un post el parámetro no se conserva.
        assertEquals(
            "https://www.instagram.com/p/ABC123/",
            InstagramUrlPolicy.extractCanonical("https://www.instagram.com/p/ABC123/?story_media_id=999"),
        )
        assertEquals(
            "https://www.instagram.com/s/AbC-123_x/?story_media_id=555",
            InstagramUrlPolicy.extractCanonical("https://www.instagram.com/s/AbC-123_x/?story_media_id=555"),
        )
    }

    @Test
    fun `preserves a single valid carousel position only for publication links`() {
        assertEquals(
            "https://www.instagram.com/some.user/p/abc/?img_index=5",
            InstagramUrlPolicy.extractCanonical("https://instagram.com/some.user/p/abc/?igsh=tracking&img_index=5"),
        )
        assertEquals(
            "https://www.instagram.com/share/p/abc/?img_index=2",
            InstagramUrlPolicy.extractCanonical("https://instagram.com/share/p/abc/?img_index=2"),
        )
        listOf("img_index=5&img_index=1", "img_index=0", "img_index=05").forEach { query ->
            assertEquals(
                "https://www.instagram.com/p/abc/",
                InstagramUrlPolicy.extractCanonical("https://instagram.com/p/abc/?$query"),
            )
        }
        assertEquals(
            "https://www.instagram.com/reel/abc/",
            InstagramUrlPolicy.extractCanonical("https://instagram.com/reel/abc/?img_index=5"),
        )
    }

    @Test
    fun `rejects http userinfo non-443 port and lookalike hosts`() {
        assertNull(InstagramUrlPolicy.extractCanonical("http://www.instagram.com/p/ABC123/"))
        assertNull(InstagramUrlPolicy.extractCanonical("https://user:pass@www.instagram.com/p/ABC123/"))
        assertNull(InstagramUrlPolicy.extractCanonical("https://www.instagram.com:8443/p/ABC123/"))
        assertNull(InstagramUrlPolicy.extractCanonical("https://www.instagram.com@evil.com/p/ABC123/"))
        assertNull(InstagramUrlPolicy.extractCanonical("https://notinstagram.com/p/ABC123/"))
        assertNull(InstagramUrlPolicy.extractCanonical("https://www.instagram.com.evil.com/p/ABC123/"))
    }

    @Test
    fun `accepts explicit port 443 and canonicalizes without it`() {
        assertEquals(
            "https://www.instagram.com/p/ABC123/",
            InstagramUrlPolicy.extractCanonical("https://www.instagram.com:443/p/ABC123/"),
        )
    }

    @Test
    fun `returns null for blank or link-free text`() {
        assertNull(InstagramUrlPolicy.extractCanonical(null))
        assertNull(InstagramUrlPolicy.extractCanonical(""))
        assertNull(InstagramUrlPolicy.extractCanonical("sin enlaces aquí"))
    }

    @Test
    fun `canNavigate allows instagram and accountscenter only`() {
        assertTrue(InstagramUrlPolicy.canNavigate("https://www.instagram.com/"))
        assertTrue(InstagramUrlPolicy.canNavigate("https://instagram.com/explore/"))
        assertTrue(InstagramUrlPolicy.canNavigate("https://accountscenter.instagram.com/accounts/"))
        assertFalse(InstagramUrlPolicy.canNavigate("https://www.instagram.com.evil.com/"))
        assertFalse(InstagramUrlPolicy.canNavigate("https://example.com/"))
        assertFalse(InstagramUrlPolicy.canNavigate("http://www.instagram.com/"))
        assertFalse(InstagramUrlPolicy.canNavigate("about:blank"))
        assertFalse(InstagramUrlPolicy.canNavigate(null))
    }

    @Test
    fun `classifies parsed urls`() {
        assertEquals(InstagramLinkKind.Home, InstagramUrlPolicy.parse("https://www.instagram.com/")?.kind)
        assertEquals(InstagramLinkKind.Post, InstagramUrlPolicy.parse("https://www.instagram.com/p/ABC/")?.kind)
        assertEquals(InstagramLinkKind.Reel, InstagramUrlPolicy.parse("https://www.instagram.com/reel/ABC/")?.kind)
        assertEquals(InstagramLinkKind.Reel, InstagramUrlPolicy.parse("https://www.instagram.com/reels/ABC/")?.kind)
        assertEquals(InstagramLinkKind.Reel, InstagramUrlPolicy.parse("https://www.instagram.com/tv/ABC/")?.kind)
        assertEquals(
            InstagramLinkKind.Post,
            InstagramUrlPolicy.parse("https://www.instagram.com/some.user/p/ABC/")?.kind,
        )
        assertEquals(
            InstagramLinkKind.Story,
            InstagramUrlPolicy.parse("https://www.instagram.com/stories/some.user/123/")?.kind,
        )
        assertEquals(
            InstagramLinkKind.Highlight,
            InstagramUrlPolicy.parse("https://www.instagram.com/stories/highlights/456/")?.kind,
        )
        assertEquals(
            InstagramLinkKind.Profile,
            InstagramUrlPolicy.parse("https://www.instagram.com/some.user/")?.kind,
        )
        assertEquals(
            InstagramLinkKind.Login,
            InstagramUrlPolicy.parse("https://www.instagram.com/accounts/login/")?.kind,
        )
        assertEquals(
            InstagramLinkKind.Challenge,
            InstagramUrlPolicy.parse("https://www.instagram.com/challenge/123/")?.kind,
        )
        assertEquals(
            InstagramLinkKind.Share,
            InstagramUrlPolicy.parse("https://www.instagram.com/share/p/ABC/")?.kind,
        )
        assertNull(InstagramUrlPolicy.parse("https://example.com/p/ABC/"))
        assertNull(InstagramUrlPolicy.parse("not a url"))
    }

    @Test
    fun `parse extracts story media id from path and query`() {
        assertEquals(
            "123456789",
            InstagramUrlPolicy.parse("https://www.instagram.com/stories/some.user/123456789/")?.storyMediaId,
        )
        assertEquals(
            "987_1",
            InstagramUrlPolicy.parse("https://www.instagram.com/stories/some.user/?story_media_id=987_1")?.storyMediaId,
        )
        assertNull(InstagramUrlPolicy.parse("https://www.instagram.com/p/ABC/")?.storyMediaId)
    }

    @Test
    fun `content login and challenge predicates`() {
        assertTrue(InstagramUrlPolicy.isContent("https://www.instagram.com/p/ABC/"))
        assertTrue(InstagramUrlPolicy.isContent("https://www.instagram.com/stories/highlights/456/"))
        assertFalse(InstagramUrlPolicy.isContent("https://www.instagram.com/stories/highlights/"))
        assertFalse(InstagramUrlPolicy.isContent("https://www.instagram.com/some.user/"))
        assertTrue(InstagramUrlPolicy.isLogin("https://www.instagram.com/accounts/login/?next=/"))
        assertTrue(InstagramUrlPolicy.isChallenge("https://www.instagram.com/checkpoint/"))
        assertFalse(InstagramUrlPolicy.isLogin("https://example.com/accounts/login/"))
    }

    @Test
    fun `highlight collection url is not a plain story content`() {
        // La colección /stories/highlights/ sin ID no es contenido detectable.
        assertFalse(InstagramUrlPolicy.isContent("https://www.instagram.com/stories/highlights/"))
    }

    @Test
    fun `short highlight links keep the viewer URL and separate the collection from the item`() {
        val base = "https://www.instagram.com/s/aGlnaGxpZ2h0OjQ1Ng"
        for (padding in listOf("", "==", "%3D%3d")) {
            val url = "$base$padding/?story_media_id=101_42"
            assertEquals(url, InstagramUrlPolicy.extractCanonical("$url&igsh=ignored"))
            assertEquals(InstagramLinkKind.Highlight, InstagramUrlPolicy.parse(url)?.kind)
            assertEquals("101_42", InstagramUrlPolicy.parse(url)?.storyMediaId)
            assertTrue(InstagramUrlPolicy.isContent(url))
        }
        assertNull(InstagramUrlPolicy.parse("$base/")?.storyMediaId)
        assertNull(InstagramUrlPolicy.parse("https://www.instagram.com/stories/highlights/456/")?.storyMediaId)
        val opaque = "https://www.instagram.com/s/AbC123/?story_media_id=101"
        assertEquals(InstagramLinkKind.Share, InstagramUrlPolicy.parse(opaque)?.kind)
        assertFalse(InstagramUrlPolicy.isContent(opaque))
    }

    @Test
    fun `challenge and checkpoint need a segment boundary`() {
        // Perfiles con nombre que empieza por challenge/checkpoint: son perfiles.
        assertEquals(
            InstagramLinkKind.Profile,
            InstagramUrlPolicy.parse("https://www.instagram.com/challenger99/")?.kind,
        )
        assertEquals(
            InstagramLinkKind.Profile,
            InstagramUrlPolicy.parse("https://www.instagram.com/checkpoint.arellano/")?.kind,
        )
        assertFalse(InstagramUrlPolicy.isChallenge("https://www.instagram.com/challenger99/"))
        assertFalse(InstagramUrlPolicy.isChallenge("https://www.instagram.com/checkpoint99/"))
        // Pantallas reales de challenge/checkpoint/losgin sí se detectan.
        assertTrue(InstagramUrlPolicy.isChallenge("https://www.instagram.com/challenge/"))
        assertTrue(InstagramUrlPolicy.isChallenge("https://www.instagram.com/challenge/123/"))
        assertTrue(InstagramUrlPolicy.isChallenge("https://www.instagram.com/checkpoint/"))
        assertTrue(InstagramUrlPolicy.isLogin("https://www.instagram.com/accounts/login/"))
        assertFalse(InstagramUrlPolicy.isLogin("https://www.instagram.com/accounts/loginhelp/"))
    }

    @Test
    fun `accountscenter canonical is rebuilt normalized`() {
        val parsed = InstagramUrlPolicy.parse("https://accountscenter.instagram.com:443/a/b?next=x#frag")
        assertEquals(InstagramLinkKind.AccountsCenter, parsed?.kind)
        assertEquals("https://accountscenter.instagram.com/a/b", parsed?.canonical)
    }

    @Test
    fun `share by s segment and uppercase hosts`() {
        assertEquals(
            InstagramLinkKind.Share,
            InstagramUrlPolicy.parse("https://www.instagram.com/s/AbC123/")?.kind,
        )
        assertEquals(
            InstagramLinkKind.Post,
            InstagramUrlPolicy.parse("https://WWW.INSTAGRAM.COM/p/ABC/")?.kind,
        )
        assertTrue(InstagramUrlPolicy.canNavigate("https://WWW.INSTAGRAM.COM/"))
        // Host con punto final: no es el host exacto, se rechaza.
        assertNull(InstagramUrlPolicy.parse("https://www.instagram.com./p/ABC/"))
        assertFalse(InstagramUrlPolicy.canNavigate("https://www.instagram.com./"))
    }
}
