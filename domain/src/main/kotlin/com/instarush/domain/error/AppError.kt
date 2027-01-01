package com.instarush.domain.error

/**
 * Errores de dominio sellados. Cruzan los puertos como tipos de dominio;
 * la UI los mapea a si UiText/recurso localizado (nunca al revés).
 */
sealed interface AppError {

    /** Enlace pegado/compartido no válido o fuera de alcance. */
    data object InvalidLink : AppError

    /** La navegación principal intentó salir de Instagram. */
    data object OutsideInstagram : AppError

    /** Instagram pide iniciar sesión. */
    data object LoginRequired : AppError

    /** Instagram muestra challenge/checkpoint. */
    data object ChallengeRequired : AppError

    /** HTTP 429 o equivalente: límite temporal del servidor. */
    data object RateLimited : AppError

    /** La página no cargó (error de red o HTTP 5xx). */
    data object PageLoadFailed : AppError

    /** No se encontró un archivo visible en la página. */
    data object MediaNotFound : AppError

    /** Se ve un vídeo pero no se identificó un archivo guardable. */
    data object StreamOnly : AppError

    /** El flujo detectado no es compatible (cifrado, plantillas DASH, códec…). */
    data object UnsupportedStream : AppError

    /** MIME/extensión no corresponden al tipo esperado. */
    data object InvalidMediaFormat : AppError

    /** El servidor ya no sirve el archivo (4xx, host fuera de la allowlist o manifiesto). */
    data object MediaUnavailable : AppError

    /** La descarga supera el límite de bytes. */
    data class MediaTooLarge(val limitBytes: Long) : AppError

    /** Bytes recibidos vacíos o distintos de lo declarado. */
    data object IncompleteDownload : AppError

    /** Cancelación solicitada por el usuario o por el ciclo de vida. */
    data object DownloadCancelled : AppError

    /** Timeout total de la descarga. */
    data object DownloadTimeout : AppError

    /** El muxer no puede unir las pistas sin recodificar. */
    data object TrackMuxUnsupported : AppError

    data object FrameExtractionFailed : AppError

    /** MediaStore no pudo publicar el archivo. */
    data object GalleryWriteFailed : AppError

    /** No hay visor disponible para abrir el archivo guardado. */
    data object NoViewerAvailable : AppError

    /** Fallo no clasificado; [message] ya viene sanitizado (sin URLs firmadas). */
    data class Unknown(val message: String) : AppError
}

/** Excepción de plataforma que transporta un [AppError] a través de un puerto. */
class DomainException(
    val error: AppError,
    cause: Throwable? = null,
) : Exception(error.toString(), cause)
