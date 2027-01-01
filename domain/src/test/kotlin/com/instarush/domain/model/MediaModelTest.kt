package com.instarush.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MediaModelTest {

    @Test
    fun `visible region rejects impossible rectangles`() {
        try {
            VisibleRegion(left = 0.8f, top = 0f, right = 0.2f, bottom = 1f)
            fail("debió rechazar left >= right")
        } catch (_: IllegalArgumentException) {
            // esperado
        }
        try {
            VisibleRegion(left = -0.1f, top = 0f, right = 0.5f, bottom = 1f)
            fail("debió rechazar fuera de 0..1")
        } catch (_: IllegalArgumentException) {
            // esperado
        }
    }

    @Test
    fun `visible region clamped clips and nulls empty rects`() {
        val clipped = VisibleRegion.clamped(left = -0.5f, top = 0.25f, right = 1.5f, bottom = 0.75f)
        assertEquals(VisibleRegion(0f, 0.25f, 1f, 0.75f), clipped)
        assertNull(VisibleRegion.clamped(left = 0.9f, top = 0f, right = 0.1f, bottom = 1f))
        assertNull(VisibleRegion.clamped(left = 0.5f, top = 0.5f, right = 0.5f, bottom = 0.9f))
    }

    @Test
    fun `visible region clamped returns null on NaN and clips Infinity`() {
        assertNull(VisibleRegion.clamped(Float.NaN, 0f, 1f, 1f))
        assertNull(VisibleRegion.clamped(0f, Float.NaN, 1f, 1f))
        assertNull(VisibleRegion.clamped(0f, 0f, Float.NaN, 1f))
        assertNull(VisibleRegion.clamped(0f, 0f, 1f, Float.NaN))
        assertEquals(
            VisibleRegion(0f, 0f, 1f, 1f),
            VisibleRegion.clamped(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
        )
    }

    @Test
    fun `media candidate invariants are enforced`() {
        val url = "https://scontent.cdninstagram.com/a.jpg"
        // audioUrl solo en vídeo, distinta de url; url no vacía; dimensiones >= 0.
        assertThrowsIllegal { MediaCandidate(MediaKind.Image, url, audioUrl = "https://scontent.cdninstagram.com/a.m4a") }
        assertThrowsIllegal { MediaCandidate(MediaKind.Video, url, audioUrl = url) }
        assertThrowsIllegal { MediaCandidate(MediaKind.Image, url = "") }
        assertThrowsIllegal { MediaCandidate(MediaKind.Image, url, width = -1) }
    }

    @Test
    fun `download progress invariants are enforced`() {
        assertThrowsIllegal { DownloadProgress.Running(bytesCopied = -1L) }
        assertThrowsIllegal { DownloadProgress.Running(bytesCopied = 0L, totalBytes = -5L) }
        assertThrowsIllegal { DownloadProgress.Completed(savedUri = "") }
    }

    private fun assertThrowsIllegal(block: () -> Unit) {
        try {
            block()
            fail("debió lanzar IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // esperado
        }
    }

    @Test
    fun `candidate maps to single or tracks request`() {
        val image = MediaCandidate(kind = MediaKind.Image, url = "https://scontent.cdninstagram.com/a.jpg")
        assertTrue(image.toDownloadRequest() is DownloadRequest.Single)
        assertEquals(MediaKind.Image, image.toDownloadRequest().kind)

        val story = MediaCandidate(
            kind = MediaKind.Video,
            url = "https://scontent.cdninstagram.com/v.mp4",
            audioUrl = "https://scontent.cdninstagram.com/a.m4a",
        )
        val request = story.toDownloadRequest()
        assertTrue(request is DownloadRequest.Tracks)
        request as DownloadRequest.Tracks
        assertEquals("https://scontent.cdninstagram.com/v.mp4", request.videoUrl)
        assertEquals("https://scontent.cdninstagram.com/a.m4a", request.audioUrl)
    }

    @Test
    fun `only videos can request a frame and separate audio is omitted`() {
        val image = MediaCandidate(MediaKind.Image, "https://cdninstagram.com/photo.jpg")
        val video = MediaCandidate(MediaKind.Video, "https://cdninstagram.com/video.mp4")
        val story = video.copy(audioUrl = "https://cdninstagram.com/audio.m4a")

        assertEquals(null, image.toFrameRequest())
        assertEquals(DownloadRequest.VideoFrame(video.url, fromSeparateTracks = false), video.toFrameRequest())
        assertEquals(DownloadRequest.VideoFrame(video.url, fromSeparateTracks = true), story.toFrameRequest())
    }

    @Test
    fun `browser snapshot progress range`() {
        assertEquals(0.5f, BrowserSnapshot(progress = 50).loadProgress)
        assertThrowsIllegal { BrowserSnapshot(progress = 140) }
        assertThrowsIllegal { BrowserSnapshot(progress = -5) }
    }
}
