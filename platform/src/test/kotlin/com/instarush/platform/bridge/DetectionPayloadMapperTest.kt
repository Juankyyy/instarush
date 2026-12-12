package com.instarush.platform.bridge

import com.instarush.domain.model.DetectionResult
import com.instarush.domain.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionPayloadMapperTest {

    private val page = "https://www.instagram.com/p/ABC123/"

    private fun payload(vararg extra: Pair<String, Any?>): Map<String, Any?> =
        mapOf("page" to page, *extra)

    @Test
    fun `ready image maps to candidate`() {
        val result = DetectionPayloadMapper.fromPayload(
            payload(
                "status" to "ready",
                "kind" to "image",
                "url" to "https://scontent.cdninstagram.com/photo.jpg",
                "width" to 1080.0,
                "height" to 1350.0,
                "region" to mapOf("left" to 0.1, "top" to 0.2, "right" to 0.9, "bottom" to 0.8),
            ),
            expectedPage = page,
        )
        assertTrue(result is DetectionResult.Ready)
        val candidate = (result as DetectionResult.Ready).candidate
        assertEquals(MediaKind.Image, candidate.kind)
        assertEquals(1080, candidate.width)
        assertEquals(1350, candidate.height)
        assertEquals(0.1f, candidate.region?.left)
    }

    @Test
    fun `ready story tracks map and invalid urls become NoMedia`() {
        val ready = DetectionPayloadMapper.fromPayload(
            payload(
                "status" to "ready",
                "kind" to "video",
                "url" to "https://scontent-b.cdninstagram.com/v.mp4",
                "audioUrl" to "https://scontent-b.fbcdn.net/a.m4a",
            ),
            expectedPage = page,
        )
        assertTrue(ready is DetectionResult.Ready)
        assertTrue(((ready as DetectionResult.Ready).candidate.audioUrl) != null)

        // audioUrl fuera de la allowlist CDN: se rechaza entero.
        val badAudio = DetectionPayloadMapper.fromPayload(
            payload(
                "status" to "ready",
                "kind" to "video",
                "url" to "https://scontent-b.cdninstagram.com/v.mp4",
                "audioUrl" to "https://evil.com/a.m4a",
            ),
            expectedPage = page,
        )
        assertEquals(DetectionResult.NoMedia, badAudio)

        // Manifiesto como archivo: la segunda puerta (progresivo) lo rechaza.
        val manifest = DetectionPayloadMapper.fromPayload(
            payload(
                "status" to "ready",
                "kind" to "video",
                "url" to "https://scontent-b.cdninstagram.com/manifest.mpd",
            ),
            expectedPage = page,
        )
        assertEquals(DetectionResult.NoMedia, manifest)

        // url == audioUrl: rechazado por la política de descarga.
        val same = DetectionPayloadMapper.fromPayload(
            payload(
                "status" to "ready",
                "kind" to "video",
                "url" to "https://scontent-b.cdninstagram.com/v.mp4",
                "audioUrl" to "https://scontent-b.cdninstagram.com/v.mp4",
            ),
            expectedPage = page,
        )
        assertEquals(DetectionResult.NoMedia, same)
    }

    @Test
    fun `status mapping`() {
        assertEquals(
            DetectionResult.LoginRequired,
            DetectionPayloadMapper.fromPayload(payload("status" to "login"), page),
        )
        assertEquals(
            DetectionResult.StreamOnly,
            DetectionPayloadMapper.fromPayload(payload("status" to "stream"), page),
        )
        assertEquals(
            DetectionResult.UnsupportedStream,
            DetectionPayloadMapper.fromPayload(payload("status" to "unsupported_stream"), page),
        )
        assertEquals(
            DetectionResult.NoMedia,
            DetectionPayloadMapper.fromPayload(payload("status" to "empty"), page),
        )
        assertEquals(
            DetectionResult.NoMedia,
            DetectionPayloadMapper.fromPayload(payload("status" to "desconocido"), page),
        )
    }

    @Test
    fun `page mismatch is PageChanged and invalid region degrades to null`() {
        val changed = DetectionPayloadMapper.fromPayload(
            payload("status" to "login"),
            expectedPage = "https://www.instagram.com/reel/OTRA/",
        )
        assertEquals(DetectionResult.PageChanged, changed)

        val result = DetectionPayloadMapper.fromPayload(
            payload(
                "status" to "ready",
                "kind" to "image",
                "url" to "https://scontent.cdninstagram.com/photo.jpg",
                // Región imposible (left >= right) y con NaN: no debe lanzar.
                "region" to mapOf("left" to Double.NaN, "top" to 0.0, "right" to 0.0, "bottom" to 1.0),
            ),
            expectedPage = page,
        )
        assertTrue(result is DetectionResult.Ready)
        assertEquals(null, (result as DetectionResult.Ready).candidate.region)
    }
}
