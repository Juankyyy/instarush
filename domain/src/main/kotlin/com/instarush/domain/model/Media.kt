package com.instarush.domain.model

/** Tipo de archivo visible detectado. */
enum class MediaKind { Image, Video }

/**
 * Región normalizada (0..1, origen arriba-izquierda) del elemento visible.
 * La usa la preview recortada; los estados imposibles no se construyen.
 */
data class VisibleRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(left in 0f..1f && top in 0f..1f && right in 0f..1f && bottom in 0f..1f) {
            "VisibleRegion fuera de 0..1"
        }
        require(right > left && bottom > top) { "VisibleRegion vacía" }
    }

    val widthFraction: Float get() = right - left
    val heightFraction: Float get() = bottom - top

    companion object {
        /** Recorta y valida; devuelve null si el rectángulo resultante es vacío o hay NaN. */
        fun clamped(left: Float, top: Float, right: Float, bottom: Float): VisibleRegion? {
            if (left.isNaN() || top.isNaN() || right.isNaN() || bottom.isNaN()) return null
            val l = left.coerceIn(0f, 1f)
            val t = top.coerceIn(0f, 1f)
            val r = right.coerceIn(0f, 1f)
            val b = bottom.coerceIn(0f, 1f)
            if (r <= l || b <= t) return null
            return VisibleRegion(l, t, r, b)
        }
    }
}

/**
 * Candidato confirmado por el detector.
 *
 * [audioUrl] solo aparece en una story con pistas separadas (vídeo + audio
 * MP4); en ese caso [kind] es siempre [MediaKind.Video].
 */
data class MediaCandidate(
    val kind: MediaKind,
    val url: String,
    val audioUrl: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val region: VisibleRegion? = null,
) {
    init {
        require(url.isNotBlank()) { "MediaCandidate.url en blanco" }
        require(width >= 0 && height >= 0) { "MediaCandidate con dimensiones negativas" }
        require(audioUrl == null || audioUrl.isNotBlank()) { "MediaCandidate.audioUrl en blanco" }
        require(audioUrl == null || kind == MediaKind.Video) {
            "audioUrl separado solo en candidato de vídeo (story)"
        }
        require(audioUrl == null || audioUrl != url) { "audioUrl debe ser distinta de url" }
    }

    val hasSeparateAudio: Boolean get() = !audioUrl.isNullOrBlank()

    /** Petición de descarga equivalente, ya validable por la política de descarga. */
    fun toDownloadRequest(): DownloadRequest =
        if (hasSeparateAudio) {
            DownloadRequest.Tracks(videoUrl = url, audioUrl = audioUrl.orEmpty())
        } else {
            DownloadRequest.Single(url = url, kind = kind)
        }

    fun toFrameRequest(): DownloadRequest.VideoFrame? =
        if (kind == MediaKind.Video) DownloadRequest.VideoFrame(url, hasSeparateAudio) else null
}

/** Resultado sellado de la detección bajo demanda. */
sealed interface DetectionResult {

    data class Ready(val candidate: MediaCandidate) : DetectionResult

    /** La página cambió entre la petición y la respuesta del detector. */
    data object PageChanged : DetectionResult

    data object NoMedia : DetectionResult

    data object LoginRequired : DetectionResult

    data object StreamOnly : DetectionResult

    data object UnsupportedStream : DetectionResult
}

/** Petición de descarga ya clasificada; la validación vive en la política de descarga. */
sealed interface DownloadRequest {

    val kind: MediaKind

    /** Un único archivo (foto, vídeo progresivo o vídeo de story sin audio separado). */
    data class Single(
        val url: String,
        override val kind: MediaKind,
    ) : DownloadRequest

    /** Story con vídeo y audio en archivos separados: descargar en paralelo y muxar. */
    data class Tracks(
        val videoUrl: String,
        val audioUrl: String,
    ) : DownloadRequest {
        override val kind: MediaKind = MediaKind.Video
    }

    /** Extract a PNG from the video source, without downloading a separate audio track. */
    data class VideoFrame(
        val videoUrl: String,
        val fromSeparateTracks: Boolean,
    ) : DownloadRequest {
        override val kind: MediaKind = MediaKind.Video
    }
}

/** Progreso emitido por el puerto de descarga (bytes, sin URLs). */
sealed interface DownloadProgress {

    data class Running(
        val bytesCopied: Long,
        /** null si el servidor no declaró Content-Length. */
        val totalBytes: Long? = null,
    ) : DownloadProgress {
        init {
            require(bytesCopied >= 0L) { "bytesCopied negativo" }
            require(totalBytes == null || totalBytes >= 0L) { "totalBytes negativo" }
        }
    }

    /** URI opaca del archivo publicado (la UI decide cómo abrirla). */
    data class Completed(val savedUri: String) : DownloadProgress {
        init {
            require(savedUri.isNotBlank()) { "savedUri en blanco" }
        }
    }

    data class Failed(val error: com.instarush.domain.error.AppError) : DownloadProgress
}
