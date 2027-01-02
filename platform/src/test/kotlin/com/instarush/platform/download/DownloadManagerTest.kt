package com.instarush.platform.download

import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.MediaKind
import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.DownloadPreparation
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.GalleryCopyPort
import com.instarush.domain.port.GallerySession
import com.instarush.domain.port.GalleryWriterPort
import com.instarush.domain.port.MediaDownloaderPort
import com.instarush.domain.port.TrackMuxerPort
import com.instarush.domain.port.VideoFrameExtractorPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class DownloadManagerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private object NoopLogger : AppLogger {
        override fun event(name: String, durationMs: Long?, attributes: Map<String, String>) = Unit
        override fun error(error: AppError, detail: String?) = Unit
    }

    /** Descargador falso: escribe bytes por URL (o falla/espera según configure). */
    private class FakeDownloader(
        val bodies: Map<String, ByteArray> = emptyMap(),
        var failure: AppError? = null,
        var delayMs: Long = 0L,
        var calls: Int = 0,
        /** Si es true, escribe y reporta por trozos pequeños entrelazables. */
        var chunked: Boolean = false,
    ) : MediaDownloaderPort {

        override suspend fun downloadTo(
            url: String,
            validateMime: (String) -> AppError?,
            openSink: suspend (String, Long?) -> OutputStream,
            onProgress: (Long, Long?) -> Unit,
        ): Long {
            calls++
            failure?.let { throw DomainException(it) }
            if (delayMs > 0) delay(delayMs)
            val body = bodies[url] ?: error("sin cuerpo para $url")
            val mime = when {
                url.endsWith(".mp4") -> "video/mp4"
                url.endsWith(".m4a") -> "audio/mp4"
                else -> "image/jpeg"
            }
            validateMime(mime)?.let { throw DomainException(it) }
            val sink = openSink(mime, body.size.toLong())
            if (chunked) {
                var offset = 0
                while (offset < body.size) {
                    val slice = minOf(2, body.size - offset)
                    sink.write(body, offset, slice)
                    offset += slice
                    onProgress(offset.toLong(), body.size.toLong())
                    delay(5)
                }
            } else {
                sink.write(body)
                onProgress(body.size.toLong(), body.size.toLong())
            }
            sink.flush()
            return body.size.toLong()
        }
    }

    private class FakeGallery : GalleryWriterPort, GalleryCopyPort {
        val published = mutableMapOf<String, ByteArray>()
        var publishedMime: String? = null
        var abortedSessions = 0
        var beginFailure: AppError? = null
        private var counter = 0

        override suspend fun begin(mimeType: String, expectedBytes: Long): GallerySession {
            beginFailure?.let { throw DomainException(it) }
            val buffer = ByteArrayOutputStream()
            val uri = "fake://media/${counter++}"
            return object : GallerySession {
                override val uri: String = uri
                override val output: OutputStream = buffer
                private var done = false

                override suspend fun publish(copiedBytes: Long) {
                    if (done) return
                    done = true
                    published[uri] = buffer.toByteArray()
                    publishedMime = mimeType
                }

                override suspend fun abort() {
                    if (done) return
                    done = true
                    abortedSessions++
                }

                override fun close() = Unit
            }
        }

        override suspend fun discard(uri: String) {
            published.remove(uri)
        }

        override suspend fun publishFrom(input: InputStream, mimeType: String, expectedBytes: Long): String {
            val session = begin(mimeType, expectedBytes)
            val bytes = input.readBytes()
            session.output.write(bytes)
            session.publish(bytes.size.toLong())
            return session.uri
        }
    }

    private class FakeMuxer(var failure: AppError? = null) : TrackMuxerPort {
        override suspend fun mux(videoFile: File, audioFile: File, outputFile: File) {
            failure?.let { throw DomainException(it) }
            outputFile.writeBytes(videoFile.readBytes() + audioFile.readBytes())
        }
    }

    private fun manager(
        downloader: FakeDownloader,
        gallery: FakeGallery = FakeGallery(),
        muxer: FakeMuxer = FakeMuxer(),
        frameExtractor: VideoFrameExtractorPort = VideoFrameExtractorPort { _, _ ->
            error("Unexpected frame extraction")
        },
    ): Triple<DownloadManager, FakeGallery, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val manager = DownloadManager(
            downloader = downloader,
            gallery = gallery,
            galleryCopy = gallery,
            muxer = muxer,
            frameExtractor = frameExtractor,
            tempRoot = temp.newFolder(),
            logger = NoopLogger,
            appScope = scope,
        )
        return Triple(manager, gallery, scope)
    }

    private suspend fun awaitTerminal(manager: DownloadManager): DownloadUiState =
        withTimeout(10_000) {
            manager.state.first { it is DownloadUiState.Completed || it is DownloadUiState.Failed }
        }

    private val imageUrl = "https://scontent.cdninstagram.com/photo.jpg"
    private val videoUrl = "https://scontent-b.cdninstagram.com/video.mp4"
    private val audioUrl = "https://scontent-b.fbcdn.net/audio.m4a"

    @Test
    fun `single image completes and publishes to gallery`() = runBlocking {
        val downloader = FakeDownloader(bodies = mapOf(imageUrl to "jpeg-bytes".toByteArray()))
        val (manager, gallery, scope) = manager(downloader)
        try {
            manager.start(DownloadRequest.Single(imageUrl, MediaKind.Image))
            val state = awaitTerminal(manager)
            assertTrue(state is DownloadUiState.Completed)
            assertEquals(1, gallery.published.size)
            assertEquals("jpeg-bytes", gallery.published.values.single().decodeToString())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a tracked download retains its own result after another download starts`() = runBlocking {
        val downloader = FakeDownloader(bodies = mapOf(imageUrl to "jpeg-bytes".toByteArray()))
        val (manager, _, scope) = manager(downloader)
        try {
            val valid = DownloadRequest.Single(imageUrl, MediaKind.Image)
            val first = checkNotNull(manager.startTracked(valid))
            val original = withTimeout(10_000) { first.first { it is DownloadUiState.Completed } }

            val invalid = DownloadRequest.Tracks(videoUrl, videoUrl)
            val second = checkNotNull(manager.startTracked(invalid))
            val failed = withTimeout(10_000) { second.first { it is DownloadUiState.Failed } }
            assertEquals(DownloadUiState.Failed(AppError.InvalidMediaFormat), failed)
            assertEquals(original, first.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `tracks download in parallel, mux and clean temps`() = runBlocking {
        val downloader = FakeDownloader(
            bodies = mapOf(videoUrl to "VIDEO".toByteArray(), audioUrl to "AUDIO".toByteArray()),
            delayMs = 400L,
        )
        val (manager, gallery, scope) = manager(downloader)
        try {
            val startedAt = System.currentTimeMillis()
            manager.start(DownloadRequest.Tracks(videoUrl, audioUrl))
            val state = awaitTerminal(manager)
            val elapsed = System.currentTimeMillis() - startedAt
            assertTrue(state is DownloadUiState.Completed)
            // El mux falso concatena vídeo+audio tal cual.
            assertEquals("VIDEOAUDIO", gallery.published.values.single().decodeToString())
            assertTrue("debió descargar en paralelo (tardó ${elapsed}ms)", elapsed < 750L)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `saving a frame from separate tracks downloads only video and publishes a PNG`() = runBlocking {
        val downloader = FakeDownloader(bodies = mapOf(videoUrl to "VIDEO".toByteArray()))
        val (manager, gallery, scope) = manager(
            downloader,
            muxer = FakeMuxer(failure = AppError.TrackMuxUnsupported),
            frameExtractor = VideoFrameExtractorPort { video, png ->
                assertEquals("VIDEO", video.readText())
                png.writeText("frame")
            },
        )
        try {
            manager.start(DownloadRequest.VideoFrame(videoUrl, fromSeparateTracks = true))
            val saved = awaitTerminal(manager) as DownloadUiState.Completed
            assertEquals(1, downloader.calls)
            assertEquals("image/png", gallery.publishedMime)
            assertEquals("frame", gallery.published[saved.savedUri]?.decodeToString())
            assertEquals(5L, saved.savedBytes)
            assertTrue(managerTempLeftovers().isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cancelling frame extraction removes its temporary files without publishing`() = runBlocking {
        val downloader = FakeDownloader(bodies = mapOf(videoUrl to "VIDEO".toByteArray()))
        val (manager, gallery, scope) = manager(
            downloader,
            frameExtractor = VideoFrameExtractorPort { _, png ->
                png.writeText("partial")
                awaitCancellation()
            },
        )
        try {
            manager.start(DownloadRequest.VideoFrame(videoUrl, fromSeparateTracks = false))
            withTimeout(10_000) {
                manager.state.first { it is DownloadUiState.Running && it.preparation == DownloadPreparation.Frame }
            }
            manager.cancel()
            assertEquals(DownloadUiState.Failed(AppError.DownloadCancelled), awaitTerminal(manager))
            assertTrue(gallery.published.isEmpty())
            assertTrue(managerTempLeftovers().isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a failed extraction discards both temporary files and reports a frame error`() = runBlocking {
        val downloader = FakeDownloader(bodies = mapOf(videoUrl to "VIDEO".toByteArray()))
        val (manager, gallery, scope) = manager(
            downloader,
            frameExtractor = VideoFrameExtractorPort { _, png ->
                png.writeText("partial")
                throw DomainException(AppError.FrameExtractionFailed)
            },
        )
        try {
            manager.start(DownloadRequest.VideoFrame(videoUrl, fromSeparateTracks = false))
            assertEquals(DownloadUiState.Failed(AppError.FrameExtractionFailed), awaitTerminal(manager))
            assertTrue(gallery.published.isEmpty())
            assertTrue(managerTempLeftovers().isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `tracks with same url are rejected before downloading`() = runBlocking {
        val downloader = FakeDownloader(bodies = mapOf(videoUrl to "V".toByteArray()))
        val (manager, _, scope) = manager(downloader)
        try {
            manager.start(DownloadRequest.Tracks(videoUrl, videoUrl))
            val state = awaitTerminal(manager)
            assertEquals(DownloadUiState.Failed(AppError.InvalidMediaFormat), state)
            assertEquals(0, downloader.calls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `downloader domain error maps to failed state and aborts session`() = runBlocking {
        val downloader = FakeDownloader(failure = AppError.RateLimited)
        val (manager, gallery, scope) = manager(downloader)
        try {
            manager.start(DownloadRequest.Single(imageUrl, MediaKind.Image))
            val state = awaitTerminal(manager)
            assertEquals(DownloadUiState.Failed(AppError.RateLimited), state)
            assertTrue(gallery.published.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `mux failure cleans temp files`() = runBlocking {
        val downloader = FakeDownloader(
            bodies = mapOf(videoUrl to "VIDEO".toByteArray(), audioUrl to "AUDIO".toByteArray()),
        )
        val (manager, gallery, scope) = manager(downloader, muxer = FakeMuxer(failure = AppError.TrackMuxUnsupported))
        try {
            manager.start(DownloadRequest.Tracks(videoUrl, audioUrl))
            val state = awaitTerminal(manager)
            assertEquals(DownloadUiState.Failed(AppError.TrackMuxUnsupported), state)
            assertTrue(gallery.published.isEmpty())
            // tempRoot quedó vacío: ni story-* ni ficheros de pista.
            val leftovers = managerTempLeftovers()
            assertTrue("temporales residuales: $leftovers", leftovers.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `tracks progress is aggregated and monotonic`() = runBlocking {
        val downloader = FakeDownloader(
            bodies = mapOf(videoUrl to "VIDEO".toByteArray(), audioUrl to "AUDIO".toByteArray()),
            delayMs = 50L,
            chunked = true,
        )
        val (manager, _, scope) = manager(downloader)
        try {
            val emissions = mutableListOf<Pair<Long, Long?>>()
            val collector = async {
                manager.progress.collect { emissions.add(it) }
            }
            delay(20)
            manager.start(DownloadRequest.Tracks(videoUrl, audioUrl))
            val state = awaitTerminal(manager)
            assertTrue(state is DownloadUiState.Completed)
            delay(50)
            collector.cancel()
            assertTrue("sin emisiones de progreso", emissions.isNotEmpty())
            val bytesSequence = emissions.map { it.first }
            assertEquals(
                "el progreso debe ser la suma y no retroceder: $emissions",
                bytesSequence.sorted(),
                bytesSequence,
            )
            assertEquals(10L, bytesSequence.last())
            // Al final ambas pistas declararon total: suma conocida.
            assertEquals(10L, emissions.last().second)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `gallery begin failure propagates as GalleryWriteFailed in single and tracks`() = runBlocking {
        // Single: begin() lanza dentro de openSink.
        val singleDownloader = FakeDownloader(bodies = mapOf(imageUrl to "jpeg".toByteArray()))
        val singleGallery = FakeGallery().apply { beginFailure = AppError.GalleryWriteFailed }
        val (singleManager, _, singleScope) = manager(singleDownloader, gallery = singleGallery)
        try {
            singleManager.start(DownloadRequest.Single(imageUrl, MediaKind.Image))
            assertEquals(
                DownloadUiState.Failed(AppError.GalleryWriteFailed),
                awaitTerminal(singleManager),
            )
        } finally {
            singleScope.cancel()
        }

        // Tracks: publishFrom -> begin() lanza tras descargar y muxar.
        val tracksDownloader = FakeDownloader(
            bodies = mapOf(videoUrl to "VIDEO".toByteArray(), audioUrl to "AUDIO".toByteArray()),
        )
        val tracksGallery = FakeGallery().apply { beginFailure = AppError.GalleryWriteFailed }
        val (tracksManager, _, tracksScope) = manager(tracksDownloader, gallery = tracksGallery)
        try {
            tracksManager.start(DownloadRequest.Tracks(videoUrl, audioUrl))
            assertEquals(
                DownloadUiState.Failed(AppError.GalleryWriteFailed),
                awaitTerminal(tracksManager),
            )
            assertTrue(tracksGallery.published.isEmpty())
        } finally {
            tracksScope.cancel()
        }
    }

    @Test
    fun `cancel maps to DownloadCancelled`() = runBlocking {
        val downloader = FakeDownloader(bodies = mapOf(imageUrl to "x".toByteArray()), delayMs = 10_000L)
        val (manager, _, scope) = manager(downloader)
        try {
            manager.start(DownloadRequest.Single(imageUrl, MediaKind.Image))
            delay(150)
            manager.cancel()
            val state = awaitTerminal(manager)
            assertEquals(DownloadUiState.Failed(AppError.DownloadCancelled), state)
        } finally {
            scope.cancel()
        }
    }

    private fun managerTempLeftovers(): List<File> =
        temp.root.listFiles().orEmpty().flatMap { it.listFiles().orEmpty().toList() }
}
