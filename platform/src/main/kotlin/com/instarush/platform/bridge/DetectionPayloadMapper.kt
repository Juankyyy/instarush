package com.instarush.platform.bridge

import com.instarush.domain.model.DetectionResult
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.VisibleRegion
import com.instarush.domain.policy.DownloadRequestPolicy
import com.instarush.domain.policy.MediaUrlPolicy

/**
 * Mapeo puro del payload JS (ya convertido a Map) al modelo de dominio.
 * Revalida la allowlist CDN y la petición de descarga: ningún payload de la
 * página entra al dominio sin pasar la política dos veces.
 */
internal object DetectionPayloadMapper {

    fun fromPayload(payload: Map<String, Any?>, expectedPage: String?): DetectionResult {
        if (expectedPage != null && payload["page"] != expectedPage) {
            return DetectionResult.PageChanged
        }
        return when (payload["status"] as? String) {
            "login" -> DetectionResult.LoginRequired
            "stream" -> DetectionResult.StreamOnly
            "unsupported_stream" -> DetectionResult.UnsupportedStream
            "ready" -> ready(payload)
            else -> DetectionResult.NoMedia
        }
    }

    private fun ready(payload: Map<String, Any?>): DetectionResult {
        val kind = when (payload["kind"] as? String) {
            "video" -> MediaKind.Video
            "image" -> MediaKind.Image
            else -> return DetectionResult.NoMedia
        }
        val url = payload["url"] as? String ?: return DetectionResult.NoMedia
        val audioUrl = (payload["audioUrl"] as? String)?.takeIf { it.isNotBlank() }
        if (!MediaUrlPolicy.isMediaUrl(url)) return DetectionResult.NoMedia
        if (audioUrl != null && (kind != MediaKind.Video || !MediaUrlPolicy.isMediaUrl(audioUrl) || audioUrl == url)) {
            return DetectionResult.NoMedia
        }
        val candidate = try {
            MediaCandidate(
                kind = kind,
                url = url,
                audioUrl = audioUrl,
                width = number(payload["width"]),
                height = number(payload["height"]),
                region = region(payload["region"] as? Map<*, *>),
            )
        } catch (_: IllegalArgumentException) {
            return DetectionResult.NoMedia
        }
        // Segunda puerta: la petición completa (progresiva + pistas distintas).
        if (DownloadRequestPolicy.validate(candidate.toDownloadRequest()) != null) {
            return DetectionResult.NoMedia
        }
        return DetectionResult.Ready(candidate)
    }

    private fun number(value: Any?): Int = (value as? Number)?.toInt() ?: 0

    private fun region(value: Map<*, *>?): VisibleRegion? {
        if (value == null) return null
        fun fraction(key: String): Float? = (value[key] as? Number)?.toFloat()
        val left = fraction("left") ?: return null
        val top = fraction("top") ?: return null
        val right = fraction("right") ?: return null
        val bottom = fraction("bottom") ?: return null
        return VisibleRegion.clamped(left, top, right, bottom)
    }
}
