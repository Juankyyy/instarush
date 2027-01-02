package com.instarush.platform.preview

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.model.MediaKind
import com.instarush.domain.policy.MediaMimePolicy
import com.instarush.domain.port.MediaDownloaderPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** Small in-memory image previews via the same CDN and MIME checks as downloads. */
class SharedPreviewLoader(private val downloader: MediaDownloaderPort, scope: CoroutineScope) {
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val requests = PreviewRequests(scope, ::cached, { url, bitmap -> cache.put(url, bitmap) }, ::fetch)

    fun cached(url: String): Bitmap? = cache.get(url)

    suspend fun load(url: String, foreground: Boolean = false): Bitmap? = requests.load(url, foreground)

    private suspend fun fetch(url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val buffer = ByteArrayOutputStream()
            downloader.downloadTo(
                url = url,
                validateMime = { mime ->
                    if (MediaMimePolicy.isCompatibleSingle(mime, MediaKind.Image)) null else AppError.InvalidMediaFormat
                },
                openSink = { _, length ->
                    checkSize(length ?: 0)
                    object : OutputStream() {
                        override fun write(b: Int) {
                            checkSize(buffer.size() + 1L)
                            buffer.write(b)
                        }

                        override fun write(b: ByteArray, off: Int, len: Int) {
                            checkSize(buffer.size() + len.toLong())
                            buffer.write(b, off, len)
                        }
                    }
                },
            )
            val bytes = buffer.toByteArray()
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return@withContext null
            var sample = 1
            while (maxOf(options.outWidth, options.outHeight) / sample > 768) sample *= 2
            options.inJustDecodeBounds = false
            options.inSampleSize = sample
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private fun checkSize(bytes: Long) {
        if (bytes > MAX_PREVIEW_BYTES) throw DomainException(AppError.MediaTooLarge(MAX_PREVIEW_BYTES))
    }

    private companion object {
        const val MAX_PREVIEW_BYTES = 3L * 1024 * 1024
    }
}
