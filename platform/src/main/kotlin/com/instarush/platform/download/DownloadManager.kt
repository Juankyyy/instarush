package com.instarush.platform.download

import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.MediaKind
import com.instarush.domain.policy.DownloadLimits
import com.instarush.domain.policy.DownloadRequestPolicy
import com.instarush.domain.policy.MediaMimePolicy
import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.DownloadPort
import com.instarush.domain.port.DownloadPreparation
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.GalleryCopyPort
import com.instarush.domain.port.GallerySession
import com.instarush.domain.port.GalleryWriterPort
import com.instarush.domain.port.MediaDownloaderPort
import com.instarush.domain.port.TrackMuxerPort
import com.instarush.domain.port.VideoFrameExtractorPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Orquestación de la descarga con scope de aplicación (no de pantalla):
 * rotar o salir de la pantalla no la cancela; solo [cancel] explícito o el
 * timeout total. Las pistas de story se descargan en paralelo con un
 * contador conjunto de bytes y siempre se limpian los temporales.
 *
 * Sin servicio en primer plano en el primer corte (decisión Step 6): la
 * muerte del proceso cancela la descarga; el estado observable por UI y
 * por un futuro servicio es este mismo [state].
 */
class DownloadManager(
    private val downloader: MediaDownloaderPort,
    private val gallery: GalleryWriterPort,
    private val galleryCopy: GalleryCopyPort,
    private val muxer: TrackMuxerPort,
    private val frameExtractor: VideoFrameExtractorPort,
    private val tempRoot: File,
    private val logger: AppLogger,
    appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : DownloadPort {

    private val scope = appScope

    private val _state = MutableStateFlow<DownloadUiState>(DownloadUiState.Idle)
    override val state: StateFlow<DownloadUiState> = _state.asStateFlow()

    private val _progress = MutableSharedFlow<Pair<Long, Long?>>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    override val progress: Flow<Pair<Long, Long?>> = _progress.asSharedFlow()

    @Volatile
    private var job: Job? = null
    private val jobLock = Any()
    @Volatile
    private var trackedState: MutableStateFlow<DownloadUiState>? = null

    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var lastProgressEmitMs: Long = 0L

    /** Últimos bytes emitidos: la emisión de progreso es monótona incluso con pistas en paralelo. */
    private val lastEmittedBytes = AtomicLong(0L)
    private val progressLock = Any()

    override fun start(request: DownloadRequest) {
        startTracked(request)
    }

    /** The caller can observe only its own download, even if another starts right after it. */
    fun startTracked(request: DownloadRequest): StateFlow<DownloadUiState>? = synchronized(jobLock) {
        if (job != null) return@synchronized null
        cancelRequested.set(false)
        lastProgressEmitMs = 0L
        lastEmittedBytes.set(0L)
        val running = DownloadUiState.Running(bytesCopied = 0L, totalBytes = null)
        val tracked = MutableStateFlow<DownloadUiState>(running)
        var terminal: DownloadUiState? = null
        val download = scope.launch(start = CoroutineStart.LAZY) {
            terminal = runDownload(request)
        }
        job = download
        trackedState = tracked
        _state.value = running
        download.invokeOnCompletion {
            synchronized(jobLock) {
                val result = terminal ?: DownloadUiState.Failed(AppError.DownloadCancelled)
                job = null
                trackedState = null
                _state.value = result
                tracked.value = result
            }
        }
        download.start()
        tracked.asStateFlow()
    }

    override fun cancel() {
        synchronized(jobLock) {
            cancelRequested.set(true)
            job?.cancel(CancellationException("user cancelled"))
        }
    }

    private suspend fun runDownload(request: DownloadRequest): DownloadUiState {
        val startedAt = System.nanoTime()
        return try {
            DownloadRequestPolicy.validate(request)?.let { error ->
                return DownloadUiState.Failed(error)
            }
            val saved = withTimeout(DownloadLimits.TIME_LIMIT_MILLIS) {
                execute(request)
            }
            logger.event(
                "download.complete",
                durationMs = elapsedMs(startedAt),
                attributes = mapOf("kind" to request.kind.name),
            )
            saved
        } catch (error: CancellationException) {
            // Timeout total vs cancelación del usuario: se distinguen por la marca.
            val failed = if (cancelRequested.get()) {
                DownloadUiState.Failed(AppError.DownloadCancelled)
            } else {
                DownloadUiState.Failed(AppError.DownloadTimeout)
            }
            logger.event("download.failed", attributes = mapOf("error" to failed.errorName()))
            failed
        } catch (error: DomainException) {
            logger.event(
                "download.failed",
                durationMs = elapsedMs(startedAt),
                attributes = mapOf("error" to error.error.javaClass.simpleName),
            )
            DownloadUiState.Failed(error.error)
        } catch (error: IOException) {
            logger.error(AppError.Unknown("download IO"), error.message)
            DownloadUiState.Failed(AppError.Unknown("download IO"))
        } catch (error: Exception) {
            logger.error(AppError.Unknown("download failed"), error.message)
            DownloadUiState.Failed(AppError.Unknown("download failed"))
        }
    }

    private suspend fun execute(request: DownloadRequest): DownloadUiState.Completed = when (request) {
        is DownloadRequest.Single -> executeSingle(request)
        is DownloadRequest.Tracks -> executeTracks(request)
        is DownloadRequest.VideoFrame -> executeVideoFrame(request)
    }

    private suspend fun executeSingle(request: DownloadRequest.Single): DownloadUiState.Completed {
        var session: GallerySession? = null
        return try {
            val copied = downloader.downloadTo(
                url = request.url,
                validateMime = { mime ->
                    if (MediaMimePolicy.isCompatibleSingle(mime, request.kind)) {
                        null
                    } else {
                        AppError.InvalidMediaFormat
                    }
                },
                openSink = { mime, total ->
                    val opened = gallery.begin(mime, total ?: -1L)
                    session = opened
                    opened.output
                },
                onProgress = ::emitProgress,
            )
            val active = session ?: throw DomainException(AppError.GalleryWriteFailed)
            active.publish(copied)
            DownloadUiState.Completed(active.uri, copied)
        } catch (error: DomainException) {
            session?.abort()
            throw error
        } catch (error: CancellationException) {
            session?.abort()
            throw error
        } catch (error: Exception) {
            session?.abort()
            throw DomainException(AppError.Unknown("download failed"), error)
        }
    }

    private suspend fun executeTracks(request: DownloadRequest.Tracks): DownloadUiState.Completed {
        val jobDir = File(tempRoot, "story-${UUID.randomUUID()}")
        jobDir.mkdirs()
        val videoFile = File(jobDir, "video.mp4")
        val audioFile = File(jobDir, "audio.m4a")
        val mergedFile = File(jobDir, "merged.mp4")
        try {
            // Contador conjunto: la suma de ambas pistas no puede superar el límite.
            val sharedBytes = AtomicLong(0L)
            // Progreso agregado y monótono: contadores por pista; el estado
            // muestra la suma y el total solo cuando ambas pistas lo declaran.
            var videoBytes = 0L
            var audioBytes = 0L
            var videoTotal: Long? = null
            var audioTotal: Long? = null
            fun trackProgress(isVideo: Boolean, bytes: Long, total: Long?) = synchronized(progressLock) {
                if (isVideo) {
                    videoBytes = bytes
                    videoTotal = total
                } else {
                    audioBytes = bytes
                    audioTotal = total
                }
                val vt = videoTotal
                val at = audioTotal
                emitProgress(videoBytes + audioBytes, if (vt != null && at != null) vt + at else null)
            }
            val transferred = coroutineScope {
                val videoJob = async {
                    downloadTrack(
                        url = request.videoUrl,
                        expectedMime = MediaMimePolicy.VIDEO_TRACK_MIME,
                        destination = videoFile,
                        sharedBytes = sharedBytes,
                        onTrackProgress = { bytes, total -> trackProgress(true, bytes, total) },
                    )
                }
                val audioJob = async {
                    downloadTrack(
                        url = request.audioUrl,
                        expectedMime = MediaMimePolicy.AUDIO_TRACK_MIME,
                        destination = audioFile,
                        sharedBytes = sharedBytes,
                        onTrackProgress = { bytes, total -> trackProgress(false, bytes, total) },
                    )
                }
                videoJob.await() + audioJob.await()
            }
            updateRunning(DownloadUiState.Running(transferred, transferred, DownloadPreparation.Video))
            val muxStartedAt = System.nanoTime()
            muxer.mux(videoFile, audioFile, mergedFile)
            logger.event("mux", durationMs = elapsedMs(muxStartedAt))
            return publishTemporary(mergedFile, MediaMimePolicy.MUXED_MIME)
        } finally {
            // Los tres temporales se borran siempre, también si el mux falla.
            runCatching { jobDir.deleteRecursively() }
        }
    }

    private suspend fun executeVideoFrame(request: DownloadRequest.VideoFrame): DownloadUiState.Completed {
        val jobDir = File(tempRoot, "frame-${UUID.randomUUID()}")
        if (!jobDir.mkdirs()) throw DomainException(AppError.GalleryWriteFailed)
        val videoFile = File(jobDir, "video")
        val pngFile = File(jobDir, "frame.png")
        try {
            val transferred = FileOutputStream(videoFile).use { output ->
                downloader.downloadTo(
                    url = request.videoUrl,
                    validateMime = { mime ->
                        if (MediaMimePolicy.isCompatibleFrameSource(mime, request.fromSeparateTracks)) null
                        else AppError.InvalidMediaFormat
                    },
                    openSink = { _, _ -> output },
                    onProgress = ::emitProgress,
                )
            }
            updateRunning(DownloadUiState.Running(transferred, transferred, DownloadPreparation.Frame))
            frameExtractor.extract(videoFile, pngFile)
            currentCoroutineContext().ensureActive()
            return publishTemporary(pngFile, MediaMimePolicy.PNG_MIME)
        } finally {
            runCatching { jobDir.deleteRecursively() }
        }
    }

    private suspend fun publishTemporary(file: File, mimeType: String): DownloadUiState.Completed {
        val savedBytes = file.length()
        FileInputStream(file).use { input ->
            val uri = galleryCopy.publishFrom(input, mimeType, savedBytes)
            return DownloadUiState.Completed(uri, savedBytes)
        }
    }

    private suspend fun downloadTrack(
        url: String,
        expectedMime: String,
        destination: File,
        sharedBytes: AtomicLong,
        onTrackProgress: (bytesCopied: Long, totalBytes: Long?) -> Unit,
    ): Long {
        destination.parentFile?.mkdirs()
        var trackSink: CountingSink? = null
        return try {
            downloader.downloadTo(
                url = url,
                validateMime = { mime ->
                    if (MediaMimePolicy.isCompatibleTrack(mime, expectedMime)) {
                        null
                    } else {
                        AppError.InvalidMediaFormat
                    }
                },
                openSink = { _, _ ->
                    CountingSink(FileOutputStream(destination), sharedBytes)
                        .also { trackSink = it }
                },
                onProgress = onTrackProgress,
            )
        } finally {
            // El sink es nuestro (temporal): cerrarlo siempre para poder
            // muxar y borrar el fichero después.
            runCatching { trackSink?.close() }
        }
    }

    private fun emitProgress(bytesCopied: Long, totalBytes: Long?) {
        // Serializado: dos pistas en hilos IO distintos no pueden emitir en
        // orden inverso al calculado (la suma nunca retrocede).
        synchronized(progressLock) {
            if (bytesCopied < lastEmittedBytes.get()) return
            lastEmittedBytes.set(bytesCopied)
            updateRunning(DownloadUiState.Running(bytesCopied, totalBytes))
            val now = System.currentTimeMillis()
            val finished = totalBytes != null && bytesCopied >= totalBytes
            if (now - lastProgressEmitMs >= PROGRESS_THROTTLE_MS || bytesCopied == 0L || finished) {
                lastProgressEmitMs = now
                _progress.tryEmit(bytesCopied to totalBytes)
            }
        }
    }

    private fun updateRunning(running: DownloadUiState.Running) {
        _state.value = running
        trackedState?.value = running
    }

    private fun elapsedMs(startedAtNanos: Long): Long = (System.nanoTime() - startedAtNanos) / 1_000_000L

    private fun DownloadUiState.errorName(): String = when (this) {
        is DownloadUiState.Failed -> error.javaClass.simpleName
        else -> "unknown"
    }

    /** Sink con límite conjunto: aborta en cuanto la suma supera el máximo. */
    private class CountingSink(
        private val delegate: OutputStream,
        private val sharedBytes: AtomicLong,
    ) : OutputStream() {

        override fun write(b: Int) {
            addAndCheck(1L)
            delegate.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            addAndCheck(len.toLong())
            delegate.write(b, off, len)
        }

        override fun flush() = delegate.flush()

        override fun close() = delegate.close()

        private fun addAndCheck(count: Long) {
            val total = sharedBytes.addAndGet(count)
            if (total > DownloadLimits.MAX_BYTES) {
                throw DomainException(AppError.MediaTooLarge(DownloadLimits.MAX_BYTES))
            }
        }
    }

    companion object {
        private const val PROGRESS_THROTTLE_MS = 100L
    }
}
