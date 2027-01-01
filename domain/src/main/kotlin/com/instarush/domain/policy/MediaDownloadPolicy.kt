package com.instarush.domain.policy

import com.instarush.domain.error.AppError
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.MediaKind
import java.net.URI
import java.util.Locale

/** Límites únicos de descarga, redirectores y mux. Fuente única para Kotlin y tests. */
object DownloadLimits {
    /** 512 MiB por descarga simple; en pistas separadas, límite conjunto. */
    const val MAX_BYTES: Long = 512L * 1024 * 1024

    /** Timeout total del caso de uso de descarga. */
    const val TIME_LIMIT_MILLIS: Long = 180_000L

    /** Redirectores manuales máximos, revalidando el host en cada salto. */
    const val MAX_REDIRECTS: Int = 3

    const val CONNECT_TIMEOUT_MILLIS: Int = 15_000
    const val READ_TIMEOUT_MILLIS: Int = 30_000

    /** Tamaño máximo de una muestra MP4 que el muxer acepta copiar. */
    const val MAX_SAMPLE_BYTES: Int = 32 * 1024 * 1024

    /** Longitud máxima de una URL CDN que el registro/detector acepta. */
    const val MAX_MEDIA_URL_LENGTH: Int = 8192
}

/**
 * Política de URLs de medios (CDN) y de la petición de descarga.
 * La misma allowlist se aplica en URL policy, detector JS, redirector y downloader.
 */
object MediaUrlPolicy {

    private val CDN_HOSTS = listOf("cdninstagram.com", "fbcdn.net")

    /**
     * Manifiesto/segmento en la ruta: extensión seguida de separador real
     * (/, ?, #, ;, \) o fin. La clase amplia cubre separadores que solo
     * aparecen tras decodificar (`%3F`, `%5C`).
     */
    private val NON_PROGRESSIVE = Regex("\\.(?:mpd|m3u8|m4s)(?:/|$|[?#;\\\\])", RegexOption.IGNORE_CASE)

    /** HTTPS estricto y host exacto o subdominio de un CDN permitido. */
    fun isMediaUrl(url: String?): Boolean {
        if (url.isNullOrBlank() || url.length > DownloadLimits.MAX_MEDIA_URL_LENGTH) return false
        val uri = InstagramUrlPolicy.httpsUri(url) ?: return false
        return isCdnHost(uri.host)
    }

    fun isCdnHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val normalized = host.lowercase(Locale.ROOT)
        return CDN_HOSTS.any { domain -> normalized == domain || normalized.endsWith(".$domain") }
    }

    /**
     * URL de medio apta como archivo progresivo (descartando manifiestos/segmentos).
     * Se comprueba sobre la ruta decodificada y sobre la cruda en minúsculas,
     * para que `%2E`/ `%3F` no oculten la extensión (`playlist.m3u8%3Ftok=1`).
     */
    fun isProgressiveMediaUrl(url: String?): Boolean {
        if (!isMediaUrl(url)) return false
        val uri = InstagramUrlPolicy.httpsUri(url) ?: return false
        val rawPath = (uri.rawPath ?: "").lowercase(Locale.ROOT)
        val decodedPath = (uri.path ?: "").lowercase(Locale.ROOT)
        if (NON_PROGRESSIVE.containsMatchIn(rawPath) || NON_PROGRESSIVE.containsMatchIn(decodedPath)) return false
        // Punto y/o separador codificados (%2e, %2f, %3f, %5c): normalizar el
        // punto y volver a comprobar, p. ej. file%2empd%3Ftok=1 -> file.mpd?tok=1.
        val rawNormalized = rawPath.replace("%2e", ".")
        if (NON_PROGRESSIVE.containsMatchIn(rawNormalized)) return false
        val suspect = Regex("\\.(?:mpd|m3u8|m4s)(?:%2f|%3f|%5c|%2e|$)")
        return !suspect.containsMatchIn(rawPath) && !decodedPath.contains("%")
    }

    /**
     * Resuelve un `Location` de redirect y lo revalida contra la allowlist CDN.
     * Devuelve la URL absoluta validada o null si no es aceptable.
     */
    fun resolveRedirect(currentUrl: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        if (!isMediaUrl(currentUrl)) return null
        val current = InstagramUrlPolicy.httpsUri(currentUrl) ?: return null
        val resolved = try {
            current.resolve(location.trim())
        } catch (_: IllegalArgumentException) {
            return null
        }
        val candidate = resolved.toString()
        return if (isProgressiveMediaUrl(candidate)) candidate else null
    }

    /** ¿Debe seguirse este código como redirect manual? */
    fun isRedirectStatus(status: Int): Boolean = status in setOf(301, 302, 303, 307, 308)
}

/** MIME y extensión: la respuesta debe corresponder al tipo esperado. */
object MediaMimePolicy {

    const val PNG_MIME: String = "image/png"

    private val IMAGE_EXTENSIONS = mapOf(
        "image/jpeg" to ".jpg",
        PNG_MIME to ".png",
        "image/gif" to ".gif",
        "image/webp" to ".webp",
        "image/avif" to ".avif",
        "image/heic" to ".heic",
        "image/heif" to ".heif",
    )
    private val VIDEO_EXTENSIONS = mapOf(
        "video/mp4" to ".mp4",
        "video/webm" to ".webm",
        "video/quicktime" to ".mov",
    )

    /** Extensión asociada (normaliza el MIME recibido; idempotente). */
    fun extensionFor(mimeType: String): String? {
        val normalized = normalizeMime(mimeType)
        return IMAGE_EXTENSIONS[normalized] ?: VIDEO_EXTENSIONS[normalized]
    }

    /** Normaliza el Content-Type: sin parámetros, minúsculas, sin espacios. */
    fun normalizeMime(header: String?): String =
        header.orEmpty().split(";", limit = 2)[0].trim().lowercase(Locale.ROOT)

    /** Descarga simple: el MIME debe ser de la familia y tener extensión conocida. */
    fun isCompatibleSingle(mimeType: String, kind: MediaKind): Boolean {
        val normalized = normalizeMime(mimeType)
        if (extensionFor(normalized) == null) return false
        return normalized.startsWith(if (kind == MediaKind.Video) "video/" else "image/")
    }

    /**
     * Pista de story: se acepta el MIME esperado, `video/mp4` (un AAC-only
     * puede servirse así; el muxer valida la pista real) u octet-stream.
     */
    fun isCompatibleTrack(mimeType: String, expectedMimeType: String): Boolean {
        val normalized = normalizeMime(mimeType)
        val expected = normalizeMime(expectedMimeType)
        return normalized == expected || normalized == "video/mp4" ||
            normalized == "application/octet-stream"
    }

    fun isCompatibleFrameSource(mimeType: String, fromSeparateTracks: Boolean): Boolean =
        if (fromSeparateTracks) isCompatibleTrack(mimeType, VIDEO_TRACK_MIME)
        else isCompatibleSingle(mimeType, MediaKind.Video)

    /** MIME con el que se publica el resultado muxado. */
    const val MUXED_MIME: String = "video/mp4"
    const val VIDEO_TRACK_MIME: String = "video/mp4"
    const val AUDIO_TRACK_MIME: String = "audio/mp4"
}

/**
 * Validación pura de la petición de descarga y de sus tamaños.
 * Devuelve el [AppError] o null si la petición es aceptable.
 */
object DownloadRequestPolicy {

    fun validate(request: DownloadRequest): AppError? = when (request) {
        is DownloadRequest.Single ->
            if (MediaUrlPolicy.isProgressiveMediaUrl(request.url)) null else AppError.MediaUnavailable

        is DownloadRequest.VideoFrame ->
            if (MediaUrlPolicy.isProgressiveMediaUrl(request.videoUrl)) null else AppError.MediaUnavailable

        is DownloadRequest.Tracks -> when {
            !MediaUrlPolicy.isProgressiveMediaUrl(request.videoUrl) -> AppError.MediaUnavailable
            !MediaUrlPolicy.isProgressiveMediaUrl(request.audioUrl) -> AppError.MediaUnavailable
            request.videoUrl == request.audioUrl -> AppError.InvalidMediaFormat
            else -> null
        }
    }

    /** Tamaño declarado por el servidor frente al límite (simple o por pista). */
    fun validateDeclaredSize(declaredBytes: Long, limitBytes: Long = DownloadLimits.MAX_BYTES): AppError? =
        if (declaredBytes > limitBytes) AppError.MediaTooLarge(limitBytes) else null

    /**
     * Límite conjunto de pistas separadas: lo que queda para la siguiente
     * pista tras descargar las anteriores. Impide eludir el límite total
     * descargando cada pista bajo el límite individual.
     */
    fun remainingBytesAfter(downloadedBytes: Long, limitBytes: Long = DownloadLimits.MAX_BYTES): Long =
        (limitBytes - downloadedBytes).coerceAtLeast(0L)

    fun validateTrackSizes(sizes: List<Long>, limitBytes: Long = DownloadLimits.MAX_BYTES): AppError? {
        // Invariante: total <= limitBytes al entrar en cada vuelta. Comprobar
        // antes de sumar evita el overflow de Long con tamaños declarados enormes.
        var total = 0L
        for (size in sizes) {
            if (size < 0L) return AppError.IncompleteDownload
            if (size > limitBytes - total) return AppError.MediaTooLarge(limitBytes)
            total += size
        }
        return if (total == 0L) AppError.IncompleteDownload else null
    }

    /** Mapeo de estados HTTP de la descarga a errores de dominio. */
    fun errorForHttpStatus(status: Int): AppError? = when {
        MediaUrlPolicy.isRedirectStatus(status) -> null
        status == 200 -> null
        status == 429 -> AppError.RateLimited
        status in 400..499 -> AppError.MediaUnavailable
        else -> AppError.Unknown("HTTP $status")
    }

    /** URI de referencia para resolver redirects relativos en tests/plataforma. */
    fun mediaUri(url: String): URI? = InstagramUrlPolicy.httpsUri(url)
}
