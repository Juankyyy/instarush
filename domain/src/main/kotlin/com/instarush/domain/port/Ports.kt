package com.instarush.domain.port

import com.instarush.domain.error.AppError
import com.instarush.domain.model.BrowserSnapshot
import com.instarush.domain.model.DetectionResult
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.InstagramCookieSummary
import com.instarush.domain.model.SharedContent
import com.instarush.domain.model.VisibleRegion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Puertos del dominio. Ninguno expone WebView, Context, Activity, Bitmap,
 * OkHttp Call ni recursos de UI; los errores cruzan como [AppError]
 * (envueltos en `DomainException` cuando la plataforma lanza).
 */
interface BrowserPort {

    /** Instantánea de navegación: URL, progreso, estado de página y retroceso. */
    val snapshot: StateFlow<BrowserSnapshot>

    /** Carga una URL canónica ya validada por la política de URLs. */
    fun load(url: String)

    fun goBack(): Boolean

    fun reload()

    /**
     * Requests the desktop (or mobile) rendering of pages: swaps the
     * user-agent and viewport mode. Takes effect on the next load/reload.
     * Must be called on the main thread (it touches WebView settings).
     */
    fun setDesktopMode(enabled: Boolean)

    /**
     * Estado opaco del WebView (Bundle en plataforma). El dominio solo lo
     * transporta entre save/restore del mismo ciclo de vida; null si no hay.
     */
    fun saveState(): Any?

    fun restoreState(state: Any?): Boolean

    fun pause()

    fun resume()

    /** Retira la WebView del padre si procede, libera clientes y cancela trabajos. */
    fun destroy()
}

/** Detector DOM bajo demanda: reconfirma en fresco contra la página actual. */
interface MediaDetectorPort {
    suspend fun detect(): DetectionResult
}

interface SharedPagePort {
    val snapshot: BrowserSnapshot
    fun load(url: String)
    fun goBack(): Boolean
    /** [allStories] requests the items of an active-story tray or highlight collection. */
    suspend fun inspect(target: String, allStories: Boolean = false, morePosts: Boolean = false): SharedContent
}

/** Borrado completo de sesión y datos de navegación. true = borrado completo. */
interface SessionEraserPort {
    suspend fun erase(): Boolean
}

fun interface InstagramSessionPort {
    /** Summary of a local signed-in session, or null if no session cookie is present. */
    fun cookieSummary(): InstagramCookieSummary?
}

/**
 * Captura de preview para imágenes (PixelCopy en plataforma).
 * Devuelve PNG en bytes o null si la captura no fue posible; el dueño de la
 * imagen decodifica y recicla en la capa que la muestra.
 */
interface PreviewCapturePort {
    suspend fun capture(region: VisibleRegion): ByteArray?
}

/**
 * Escritura en galería: sesión IS_PENDING con publicación atómica.
 * La plataforma copia desde [publish] solo tras escribir por completo.
 */
interface GalleryWriterPort {

    /** Abre una fila pendiente; [mimeType] debe estar validado por la política MIME. */
    suspend fun begin(mimeType: String, expectedBytes: Long): GallerySession

    /** Borra una fila pendiente concreta (fallo/cancelación a mitad de copia). */
    suspend fun discard(uri: String)
}

interface GallerySession : AutoCloseable {
    /** URI opaca de la fila pendiente (se publica al confirmar). */
    val uri: String

    /** Destino de la copia en curso. */
    val output: OutputStream

    /**
     * Publica la fila (IS_PENDING = 0) tras cerrar [output] y verificar
     * [copiedBytes]. Si la verificación falla, la fila se descarta dentro.
     */
    suspend fun publish(copiedBytes: Long)

    /** Descarta la fila pendiente sin publicar. Idempotente. */
    suspend fun abort()

    /** Sin publicar ni abortar explícitamente = abortar (nada parcial visible). */
    override fun close()
}

/** Mux sin recodificación de pistas ya descargadas a temporales de caché. */
interface TrackMuxerPort {
    /**
     * Une [videoFile] (AVC/HEVC) y [audioFile] (AAC) en [outputFile] (MP4),
     * conservando timestamps y rotación. Lanza DomainException ante muestras
     * cifradas/partiales, pistas ausentes o incompatibles.
     */
    suspend fun mux(videoFile: File, audioFile: File, outputFile: File)
}

fun interface VideoFrameExtractorPort {
    /** Writes a full-resolution PNG from the downloaded video, including its display orientation. */
    suspend fun extract(videoFile: File, outputFile: File)
}

/**
 * Descarga de un único archivo con la política de redirectores:
 * followRedirects=false, máximo [com.instarush.domain.policy.DownloadLimits.MAX_REDIRECTS],
 * revalidando el host CDN en cada salto. Devuelve los bytes copiados.
 */
interface MediaDownloaderPort {

    /**
     * Descarga [url] siguiendo la política de redirectores.
     * [validateMime] decide si el Content-Type normalizado es aceptable
     * (null = aceptado); [openSink] se llama con el MIME ya validado y el
     * total declarado (null si el servidor no lo declaró) para abrir el
     * destino (galería o temporal) sin descargar dos veces. Devuelve los
     * bytes copiados. Emite progreso (bytes, total) sin URLs.
     */
    suspend fun downloadTo(
        url: String,
        validateMime: (String) -> AppError?,
        openSink: suspend (mimeType: String, totalBytes: Long?) -> OutputStream,
        onProgress: (bytesCopied: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ): Long
}

/** Looks up the transfer size without downloading the file. */
fun interface MediaSizePort {
    suspend fun transferBytes(request: DownloadRequest): Long?
}

/** Estado observable de la descarga orquestada (puente dominio ↔ UI/servicio). */
sealed interface DownloadUiState {

    data object Idle : DownloadUiState

    data class Running(
        val bytesCopied: Long,
        val totalBytes: Long? = null,
        val preparation: DownloadPreparation? = null,
    ) : DownloadUiState

    /** URI opaca del archivo publicado en galería. */
    data class Completed(val savedUri: String, val savedBytes: Long? = null) : DownloadUiState

    data class Failed(val error: AppError) : DownloadUiState
}

enum class DownloadPreparation { Video, Frame }

/**
 * Puerto único de descarga para la capa de aplicación. Vive en plataforma
 * con scope de aplicación: rotar o salir de la pantalla no lo cancela
 * (un servicio en primer plano podrá observar el mismo estado en el Step 6
 * si se confirma; por defecto no se implementa).
 */
interface DownloadPort {

    val state: StateFlow<DownloadUiState>

    /** Flujo de progreso fino (bytes) además del estado agregado. */
    val progress: Flow<Pair<Long, Long?>>

    fun start(request: DownloadRequest)

    fun cancel()
}

/**
 * Sesión de copia desde una fuente ya abierta (p. ej. el temporal muxado)
 * hacia la galería. La implementación de plataforma la usa para publicar
 * sin pasar por la red otra vez.
 */
interface GalleryCopyPort {
    suspend fun publishFrom(input: InputStream, mimeType: String, expectedBytes: Long): String
}

/**
 * Logger seguro: los atributos nunca incluyen query strings firmadas,
 * cabeceras de sesión ni contenido de respuestas de Instagram.
 */
interface AppLogger {

    /** Evento de depuración con duración opcional (ms) y atributos sanitizados. */
    fun event(name: String, durationMs: Long? = null, attributes: Map<String, String> = emptyMap())

    /** Error grave ya sanitizado para diagnóstico. */
    fun error(error: AppError, detail: String? = null)
}
