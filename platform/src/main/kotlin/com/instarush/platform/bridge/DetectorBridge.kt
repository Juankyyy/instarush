package com.instarush.platform.bridge

import com.instarush.domain.model.DetectionResult
import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.MediaDetectorPort
import com.instarush.platform.browser.BrowserController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID

/**
 * Bridge tipado JS↔Kotlin con el mismo detector en ambos caminos:
 *
 * - Con WebMessageListener: el JS publica {schema, requestId, page, type,
 *   payload}; aquí se valida origen del emisor, isMainFrame, requestId en
 *   vuelo y página esperada antes de mapear el payload al dominio.
 * - Sin listener: evaluateJavascript devuelve el payload y se aplica la
 *   misma validación de página/requestId.
 *
 * El bridge nunca expone navegación, descarga ni acceso a archivos: solo
 * acepta resultados de detección de las páginas permitidas. Un mensaje de
 * origen o página inesperados se ignora y se registra (sin contenido).
 */
class DetectorBridge(
    private val controller: BrowserController,
    private val logger: AppLogger,
) : MediaDetectorPort {

    private class Pending(
        val requestId: String,
        val page: String,
        val navigation: Long,
        val deferred: CompletableDeferred<DetectionResult>,
    )

    private val lock = Any()

    /** Single-flight: una sola detección en vuelo; la segunda espera a la primera. */
    private val detectMutex = Mutex()

    @Volatile
    private var pending: Pending? = null

    init {
        controller.bridgeListener = { origin, isMainFrame, data ->
            onBridgeMessage(origin, isMainFrame, data)
        }
    }

    override suspend fun detect(): DetectionResult = detectMutex.withLock {
        withContext(Dispatchers.Main) { detectOnce() }
    }

    private suspend fun detectOnce(): DetectionResult {
        val startedAt = System.nanoTime()
        val page = controller.currentUrl() ?: return DetectionResult.NoMedia
        if (controller.detectorScript.isBlank()) return DetectionResult.NoMedia
        val navigation = controller.navigationCount
        val requestId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<DetectionResult>()
        synchronized(lock) { pending = Pending(requestId, page, navigation, deferred) }

        val script = buildString {
            // Sin document-start (WebView antigua) el registry no está instalado:
            // se inyecta antes del detector en cada detección (instalación
            // idempotente guardada por su propia clave en JS).
            if (!controller.documentStartSupported) {
                append(controller.bootstrapScript)
                append("\n")
            }
            append(controller.detectorScript)
            append("\n;window.__instaRushDetect && window.__instaRushDetect(\"")
            append(requestId)
            append("\");")
        }
        controller.webView.evaluateJavascript(script) { result ->
            // Si el JS devolvió el payload como valor (sin bridge en este
            // origen, p. ej. accountscenter, o sin WebMessageListener), se
            // trata como fallback con la misma validación. undefined -> "null".
            val mapped = parseFallbackResult(result, page)
            if (mapped != null) {
                complete(requestId, checkPageChanged(page, navigation) ?: mapped)
            }
        }

        val result = try {
            withTimeoutOrNull(DETECT_TIMEOUT_MS) { deferred.await() }
        } finally {
            // También ante cancelación del llamador: sin Pending huérfanos.
            synchronized(lock) {
                if (pending?.requestId == requestId) pending = null
            }
        }
        logger.event(
            "detect",
            durationMs = (System.nanoTime() - startedAt) / 1_000_000,
            attributes = mapOf("result" to (result?.javaClass?.simpleName ?: "timeout")),
        )
        return result ?: DetectionResult.NoMedia
    }

    private fun onBridgeMessage(origin: String, isMainFrame: Boolean, data: String) {
        val current = pending ?: return
        if (!isMainFrame || !isAllowedOrigin(origin)) {
            logger.event("detect.bridgeRejected", attributes = mapOf("reason" to "origin"))
            return
        }
        val message = try {
            JSONObject(data)
        } catch (_: Exception) {
            logger.event("detect.bridgeRejected", attributes = mapOf("reason" to "json"))
            return
        }
        if (message.optInt("schema") != SCHEMA_VERSION ||
            message.optString("type") != "detect-result" ||
            message.optString("requestId") != current.requestId
        ) {
            logger.event("detect.bridgeRejected", attributes = mapOf("reason" to "envelope"))
            return
        }
        val payloadJson = message.optJSONObject("payload") ?: run {
            logger.event("detect.bridgeRejected", attributes = mapOf("reason" to "payload"))
            return
        }
        val mapped = DetectionPayloadMapper.fromPayload(jsonToMap(payloadJson), current.page)
        val final = checkPageChanged(current.page, current.navigation) ?: mapped
        complete(current.requestId, final)
    }

    private fun isAllowedOrigin(origin: String): Boolean {
        val normalized = origin.trim().trimEnd('/')
        return normalized in controller.allowedOrigins
    }

    private fun checkPageChanged(page: String, navigation: Long): DetectionResult? =
        if (navigation != controller.navigationCount || controller.currentUrl() != page) {
            DetectionResult.PageChanged
        } else {
            null
        }

    private fun complete(requestId: String, result: DetectionResult) {
        val current = synchronized(lock) { pending }
        if (current?.requestId != requestId) return
        if (!current.deferred.isCompleted) {
            current.deferred.complete(result)
        }
    }

    /** Resultado de evaluateJavascript (fallback sin WebMessageListener). */
    private fun parseFallbackResult(result: String?, expectedPage: String): DetectionResult? {
        val text = result?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return null
        val payload = parseJsonValue(text) ?: return null
        // Misma validación de página que la ruta bridge (simetría total).
        return DetectionPayloadMapper.fromPayload(payload, expectedPage)
    }

    private fun parseJsonValue(text: String): Map<String, Any?>? {
        // Forma habitual: el objeto JSON devuelto tal cual.
        try {
            return jsonToMap(JSONObject(text))
        } catch (_: Exception) {
            // Forma alternativa: cadena JSON entrecomillada por el wrapper.
            try {
                val wrapped = JSONObject("{\"value\":$text}")
                val inner = wrapped.optString("value")
                if (inner.isNotBlank()) return jsonToMap(JSONObject(inner))
            } catch (_: Exception) {
                return null
            }
            return null
        }
    }

    private fun jsonToMap(json: JSONObject): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            result[key] = when (val value = json.opt(key)) {
                is JSONObject -> jsonToMap(value)
                is org.json.JSONArray -> List(value.length()) { index ->
                    val item = value.opt(index)
                    if (item is JSONObject) jsonToMap(item) else item
                }
                JSONObject.NULL -> null
                else -> value
            }
        }
        return result
    }

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val DETECT_TIMEOUT_MS = 10_000L
    }
}
