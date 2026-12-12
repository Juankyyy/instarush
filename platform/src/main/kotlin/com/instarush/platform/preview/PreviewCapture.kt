package com.instarush.platform.preview

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import com.instarush.domain.model.VisibleRegion
import com.instarush.domain.port.PreviewCapturePort
import com.instarush.platform.browser.BrowserController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Captura PixelCopy recortada a la región visible (solo previews de imagen).
 * Devuelve PNG en bytes; el dueño decodifica y recicla. Si la ventana no
 * está disponible o la captura falla, devuelve null y la UI confirma sin
 * preview, como en la especificación.
 */
class PreviewCapture(
    private val controller: BrowserController,
    private val windowProvider: () -> Window?,
) : PreviewCapturePort {

    override suspend fun capture(region: VisibleRegion): ByteArray? = withContext(Dispatchers.Main) {
        val webView = controller.webView
        val window = windowProvider() ?: return@withContext null
        if (controller.destroyed || webView.width <= 0 || webView.height <= 0) return@withContext null

        val location = IntArray(2)
        webView.getLocationInWindow(location)
        val bounds = Rect(
            location[0] + (region.left * webView.width).toInt(),
            location[1] + (region.top * webView.height).toInt(),
            location[0] + (region.right * webView.width).toInt(),
            location[1] + (region.bottom * webView.height).toInt(),
        )
        if (bounds.isEmpty) return@withContext null

        val scale = minOf(1f, MAX_PREVIEW_PX / maxOf(bounds.width(), bounds.height()).toFloat())
        val preview = try {
            Bitmap.createBitmap(
                maxOf(1, (bounds.width() * scale).toInt()),
                maxOf(1, (bounds.height() * scale).toInt()),
                Bitmap.Config.ARGB_8888,
            )
        } catch (_: Exception) {
            // OOM u otro fallo creando el bitmap: sin preview (la confirmación
            // sigue siendo posible, como en la especificación).
            return@withContext null
        }
        suspendCancellableCoroutine<ByteArray?> { continuation ->
            try {
                PixelCopy.request(window, bounds, preview, { result ->
                    val png = if (result == PixelCopy.SUCCESS) {
                        val stream = ByteArrayOutputStream()
                        if (preview.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                            stream.toByteArray()
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                    preview.recycle()
                    if (continuation.isActive) continuation.resume(png)
                }, Handler(Looper.getMainLooper()))
            } catch (_: Exception) {
                preview.recycle()
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    companion object {
        private const val MAX_PREVIEW_PX = 480f
    }
}
