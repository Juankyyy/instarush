package com.instarush.domain.policy

import com.instarush.domain.error.AppError
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDownloadPolicyTest {

    private val cdnImage = "https://scontent.cdninstagram.com/v/t51.2885-15/photo.jpg"
    private val cdnVideo = "https://scontent-b.cdninstagram.com/v/t50.2886-16/video.mp4"
    private val cdnAudio = "https://scontent-b.fbcdn.net/v/t50.2886-16/audio.m4a"

    @Test
    fun `media url policy accepts only https cdn hosts`() {
        assertTrue(MediaUrlPolicy.isMediaUrl(cdnImage))
        assertTrue(MediaUrlPolicy.isMediaUrl("https://cdninstagram.com/x"))
        assertTrue(MediaUrlPolicy.isMediaUrl("https://fbcdn.net/x"))
        assertTrue(MediaUrlPolicy.isMediaUrl("https://scontent.fbcdn.net/x"))
        assertFalse(MediaUrlPolicy.isMediaUrl("https://evilcdninstagram.com/x"))
        assertFalse(MediaUrlPolicy.isMediaUrl("https://cdninstagram.com.evil.com/x"))
        assertFalse(MediaUrlPolicy.isMediaUrl("https://notfbcdn.net.evil/x"))
        assertFalse(MediaUrlPolicy.isMediaUrl("https://scontent.cdninstagram.com@evil.com/x"))
        assertFalse(MediaUrlPolicy.isMediaUrl("http://scontent.cdninstagram.com/x"))
        assertFalse(MediaUrlPolicy.isMediaUrl("https://scontent.cdninstagram.com:8080/x"))
        assertFalse(MediaUrlPolicy.isMediaUrl("https://www.instagram.com/x"))
        assertFalse(MediaUrlPolicy.isMediaUrl(null))
        assertFalse(MediaUrlPolicy.isMediaUrl(""))
    }

    @Test
    fun `progressive media url rejects manifests and segments`() {
        assertTrue(MediaUrlPolicy.isProgressiveMediaUrl(cdnVideo))
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/manifest.mpd"))
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/playlist.m3u8"))
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/seg.m4s"))
        assertTrue(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/file.mp4?tok=1"))
    }

    @Test
    fun `redirect resolution revalidates cdn host on every hop`() {
        // Absoluta válida a otro CDN.
        assertEquals(
            cdnAudio,
            MediaUrlPolicy.resolveRedirect(cdnVideo, cdnAudio),
        )
        // Relativa resuelta sobre el mismo host CDN.
        assertEquals(
            "https://scontent-b.cdninstagram.com/v/other.mp4",
            MediaUrlPolicy.resolveRedirect(cdnVideo, "/v/other.mp4"),
        )
        // Salida de la allowlist: rechazada.
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, "https://evil.com/steal.mp4"))
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, "https://cdninstagram.com.evil.com/x.mp4"))
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, "http://scontent.cdninstagram.com/x.mp4"))
        assertNull(MediaUrlPolicy.resolveRedirect("https://evil.com/x", cdnVideo))
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, null))
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, ""))
    }

    @Test
    fun `redirect statuses are manual`() {
        assertTrue(MediaUrlPolicy.isRedirectStatus(301))
        assertTrue(MediaUrlPolicy.isRedirectStatus(302))
        assertTrue(MediaUrlPolicy.isRedirectStatus(303))
        assertTrue(MediaUrlPolicy.isRedirectStatus(307))
        assertTrue(MediaUrlPolicy.isRedirectStatus(308))
        assertFalse(MediaUrlPolicy.isRedirectStatus(200))
        assertFalse(MediaUrlPolicy.isRedirectStatus(404))
    }

    @Test
    fun `single download request must be a cdn url`() {
        assertNull(DownloadRequestPolicy.validate(DownloadRequest.Single(cdnImage, MediaKind.Image)))
        assertNull(DownloadRequestPolicy.validate(DownloadRequest.Single(cdnVideo, MediaKind.Video)))
        assertNotNull(DownloadRequestPolicy.validate(DownloadRequest.Single("https://evil.com/x.jpg", MediaKind.Image)))
    }

    @Test
    fun `frame requests use the same url and mime policy as their video source`() {
        assertNull(DownloadRequestPolicy.validate(DownloadRequest.VideoFrame(cdnVideo, fromSeparateTracks = false)))
        assertEquals(
            AppError.MediaUnavailable,
            DownloadRequestPolicy.validate(DownloadRequest.VideoFrame("https://example.com/v.mp4", false)),
        )
        assertTrue(MediaMimePolicy.isCompatibleFrameSource("video/webm", fromSeparateTracks = false))
        assertTrue(MediaMimePolicy.isCompatibleFrameSource("application/octet-stream", fromSeparateTracks = true))
        assertFalse(MediaMimePolicy.isCompatibleFrameSource("application/octet-stream", fromSeparateTracks = false))
        assertFalse(MediaMimePolicy.isCompatibleFrameSource("image/png", fromSeparateTracks = true))
    }

    @Test
    fun `tracks require distinct cdn urls for video and audio`() {
        assertNull(DownloadRequestPolicy.validate(DownloadRequest.Tracks(cdnVideo, cdnAudio)))
        // Misma URL para ambas pistas: rechazada.
        assertEquals(
            AppError.InvalidMediaFormat,
            DownloadRequestPolicy.validate(DownloadRequest.Tracks(cdnVideo, cdnVideo)),
        )
        // Audio no-CDN o vídeo no-CDN: rechazados.
        assertNotNull(DownloadRequestPolicy.validate(DownloadRequest.Tracks(cdnVideo, "https://evil.com/a.m4a")))
        assertNotNull(DownloadRequestPolicy.validate(DownloadRequest.Tracks("https://evil.com/v.mp4", cdnAudio)))
    }

    @Test
    fun `combined track limit cannot be bypassed per track`() {
        val max = DownloadLimits.MAX_BYTES
        // Cada pista bajo el límite individual, pero la suma lo supera.
        assertEquals(
            AppError.MediaTooLarge(max),
            DownloadRequestPolicy.validateTrackSizes(listOf(max - 10L, 11L)),
        )
        assertNull(DownloadRequestPolicy.validateTrackSizes(listOf(max - 10L, 10L)))
        assertEquals(
            AppError.IncompleteDownload,
            DownloadRequestPolicy.validateTrackSizes(listOf(0L, 0L)),
        )
        // Lo que queda tras la primera pista descuenta lo ya descargado.
        assertEquals(10L, DownloadRequestPolicy.remainingBytesAfter(max - 10L))
        assertEquals(0L, DownloadRequestPolicy.remainingBytesAfter(max + 5L))
        assertEquals(
            AppError.MediaTooLarge(max),
            DownloadRequestPolicy.validateDeclaredSize(max + 1L),
        )
        assertNull(DownloadRequestPolicy.validateDeclaredSize(max))
    }

    @Test
    fun `mime compatibility for single files`() {
        assertTrue(MediaMimePolicy.isCompatibleSingle("image/jpeg", MediaKind.Image))
        assertTrue(MediaMimePolicy.isCompatibleSingle("video/mp4; charset=binary", MediaKind.Video))
        assertFalse(MediaMimePolicy.isCompatibleSingle("image/jpeg", MediaKind.Video))
        assertFalse(MediaMimePolicy.isCompatibleSingle("text/html", MediaKind.Image))
        assertFalse(MediaMimePolicy.isCompatibleSingle("video/x-matroska", MediaKind.Video))
        assertEquals(".jpg", MediaMimePolicy.extensionFor("image/jpeg"))
        assertEquals(".mp4", MediaMimePolicy.extensionFor("video/mp4"))
        assertNull(MediaMimePolicy.extensionFor("application/pdf"))
        assertEquals("image/png", MediaMimePolicy.normalizeMime(" Image/PNG ; charset=x"))
    }

    @Test
    fun `mime compatibility for story tracks`() {
        assertTrue(MediaMimePolicy.isCompatibleTrack("video/mp4", MediaMimePolicy.VIDEO_TRACK_MIME))
        // Un AAC-only puede servirse como video/mp4: lo acepta el validador de pista.
        assertTrue(MediaMimePolicy.isCompatibleTrack("video/mp4", MediaMimePolicy.AUDIO_TRACK_MIME))
        assertTrue(MediaMimePolicy.isCompatibleTrack("audio/mp4", MediaMimePolicy.AUDIO_TRACK_MIME))
        assertTrue(MediaMimePolicy.isCompatibleTrack("application/octet-stream", MediaMimePolicy.AUDIO_TRACK_MIME))
        assertFalse(MediaMimePolicy.isCompatibleTrack("text/html", MediaMimePolicy.VIDEO_TRACK_MIME))
        assertFalse(MediaMimePolicy.isCompatibleTrack("audio/mp4", MediaMimePolicy.VIDEO_TRACK_MIME))
    }

    @Test
    fun `http status mapping`() {
        assertNull(DownloadRequestPolicy.errorForHttpStatus(200))
        assertEquals(AppError.RateLimited, DownloadRequestPolicy.errorForHttpStatus(429))
        assertEquals(AppError.MediaUnavailable, DownloadRequestPolicy.errorForHttpStatus(404))
        assertEquals(AppError.MediaUnavailable, DownloadRequestPolicy.errorForHttpStatus(403))
        assertEquals(AppError.Unknown("HTTP 500"), DownloadRequestPolicy.errorForHttpStatus(500))
    }

    @Test
    fun `validateTrackSizes never overflows`() {
        val max = DownloadLimits.MAX_BYTES
        assertEquals(AppError.MediaTooLarge(max), DownloadRequestPolicy.validateTrackSizes(listOf(5L, Long.MAX_VALUE)))
        assertEquals(AppError.MediaTooLarge(max), DownloadRequestPolicy.validateTrackSizes(listOf(Long.MAX_VALUE)))
        assertEquals(AppError.IncompleteDownload, DownloadRequestPolicy.validateTrackSizes(listOf(-1L)))
        assertEquals(AppError.IncompleteDownload, DownloadRequestPolicy.validateTrackSizes(emptyList()))
        // Tamaños declarados enormes repetidos tampoco envuelven.
        assertEquals(
            AppError.MediaTooLarge(max),
            DownloadRequestPolicy.validateTrackSizes(listOf(max, max, Long.MAX_VALUE)),
        )
    }

    @Test
    fun `manifest urls are rejected at the download door`() {
        val manifest = "https://scontent.cdninstagram.com/x/manifest.mpd"
        val playlist = "https://scontent.cdninstagram.com/x/playlist.m3u8"
        assertEquals(
            AppError.MediaUnavailable,
            DownloadRequestPolicy.validate(DownloadRequest.Single(manifest, MediaKind.Video)),
        )
        assertEquals(
            AppError.MediaUnavailable,
            DownloadRequestPolicy.validate(DownloadRequest.Tracks(playlist, cdnAudio)),
        )
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, playlist))
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, manifest))
        // Extensión oculta tras percent-encoding no cuela como progresiva.
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/playlist.m3u8%3Ftok=1"))
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/file%2empd"))
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/seg.m4s%2F"))
        // Combinación: extensión codificada Y separador codificado.
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/file%2empd%3Ftok=1"))
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/file%2empd%5C"))
        assertFalse(MediaUrlPolicy.isProgressiveMediaUrl("https://scontent.cdninstagram.com/x/pl%2Em3u8%3Ftok=1"))
    }

    @Test
    fun `redirect rejects protocol-relative and userinfo locations`() {
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, "//evil.com/x.mp4"))
        assertNull(MediaUrlPolicy.resolveRedirect(cdnVideo, "https://user@scontent.cdninstagram.com/x.mp4"))
        assertTrue(
            MediaUrlPolicy.resolveRedirect(cdnVideo, "//scontent-b.fbcdn.net/v/x.mp4") != null,
        )
    }

    @Test
    fun `mime normalization inside public api`() {
        assertEquals(".jpg", MediaMimePolicy.extensionFor("IMAGE/JPEG"))
        assertEquals(".jpg", MediaMimePolicy.extensionFor("image/jpeg; charset=x"))
        assertTrue(MediaMimePolicy.isCompatibleTrack("audio/mp4", "Audio/MP4"))
        assertTrue(MediaMimePolicy.isCompatibleTrack("Audio/MP4; x=1", "audio/mp4"))
    }
}
