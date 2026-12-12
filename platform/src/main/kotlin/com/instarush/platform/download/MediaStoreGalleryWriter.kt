package com.instarush.platform.download

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.policy.DownloadLimits
import com.instarush.domain.policy.MediaMimePolicy
import com.instarush.domain.port.GalleryCopyPort
import com.instarush.domain.port.GallerySession
import com.instarush.domain.port.GalleryWriterPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Publicación en DCIM/InstaRush con IS_PENDING: la fila se inserta pendiente,
 * se copia por completo y solo entonces se publica; cualquier fallo borra la
 * fila pendiente (nunca queda un archivo utilizable a medias).
 */
class MediaStoreGalleryWriter(
    private val context: Context,
) : GalleryWriterPort, GalleryCopyPort {

    private val resolver: ContentResolver get() = context.contentResolver

    override suspend fun begin(mimeType: String, expectedBytes: Long): GallerySession =
        withContext(Dispatchers.IO) {
            val mime = MediaMimePolicy.normalizeMime(mimeType)
            val extension = MediaMimePolicy.extensionFor(mime)
                ?: throw DomainException(AppError.InvalidMediaFormat)
            if (expectedBytes > DownloadLimits.MAX_BYTES) {
                throw DomainException(AppError.MediaTooLarge(DownloadLimits.MAX_BYTES))
            }
            val isVideo = mime.startsWith("video/")
            val collection = if (isVideo) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date())
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "InstaRush_$timestamp$extension")
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/InstaRush")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val item = try {
                resolver.insert(collection, values)
            } catch (error: Exception) {
                // Incluye espacio insuficiente (SQLiteFullException) y
                // restricciones del volumen: la UI lo traduce a un mensaje
                // accionable que menciona conexión y espacio.
                throw DomainException(AppError.GalleryWriteFailed, error)
            } ?: throw DomainException(AppError.GalleryWriteFailed)
            val output = try {
                resolver.openOutputStream(item)
            } catch (error: Exception) {
                discardPending(item)
                throw DomainException(AppError.GalleryWriteFailed, error)
            }
            if (output == null) {
                discardPending(item)
                throw DomainException(AppError.GalleryWriteFailed)
            }
            SessionImpl(item, output, expectedBytes)
        }

    override suspend fun discard(uri: String) {
        withContext(Dispatchers.IO) {
            val parsed = Uri.parse(uri)
            discardPending(parsed)
        }
    }

    override suspend fun publishFrom(input: InputStream, mimeType: String, expectedBytes: Long): String =
        withContext(Dispatchers.IO) {
            var session: GallerySession? = null
            suspend fun abortQuietly() {
                // NonCancellable ya lo garantiza abort(); aquí solo se invoca.
                runBlockingAbort(session)
            }
            var copied = 0L
            try {
                val opened = begin(mimeType, expectedBytes)
                session = opened
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    copied += count
                    if (copied > DownloadLimits.MAX_BYTES) {
                        throw DomainException(AppError.MediaTooLarge(DownloadLimits.MAX_BYTES))
                    }
                    opened.output.write(buffer, 0, count)
                }
                opened.publish(copied)
                opened.uri
            } catch (error: kotlinx.coroutines.CancellationException) {
                abortQuietly()
                throw error
            } catch (error: DomainException) {
                abortQuietly()
                throw error
            } catch (error: IOException) {
                // Primero abortar (NonCancellable: corre aunque estemos
                // cancelados); después decidir cancelación vs mapeo de IO.
                abortQuietly()
                currentCoroutineContext().ensureActive()
                throw DomainException(AppError.GalleryWriteFailed, error)
            } catch (error: Exception) {
                abortQuietly()
                throw DomainException(AppError.GalleryWriteFailed, error)
            }
        }

    // abort() es suspendida y ya usa NonCancellable para su limpieza; desde
    // los catch (con la corrutina posiblemente cancelada) se llama en un
    // bloque NonCancellable explícito para que siempre se ejecute.
    private suspend fun runBlockingAbort(session: GallerySession?) {
        session ?: return
        withContext(kotlinx.coroutines.NonCancellable) { session.abort() }
    }

    private fun discardPending(item: Uri) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val options = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }
                resolver.delete(item, options)
            } else {
                resolver.delete(MediaStore.setIncludePending(item), null, null)
            }
        } catch (_: Exception) {
            // Entorno sin MediaStore (tests JVM): no es responsabilidad del llamador.
        }
    }

    private inner class SessionImpl(
        item: Uri,
        override val output: OutputStream,
        private val expectedBytes: Long,
    ) : GallerySession {

        override val uri: String = item.toString()
        private val itemUri: Uri = item

        @Volatile
        private var published = false

        @Volatile
        private var aborted = false

        override suspend fun publish(copiedBytes: Long) {
            withContext(Dispatchers.IO) {
                if (published) return@withContext
                if (copiedBytes <= 0L || (expectedBytes >= 0L && expectedBytes != copiedBytes)) {
                    abort()
                    throw DomainException(AppError.IncompleteDownload)
                }
                try {
                    output.flush()
                    output.close()
                } catch (error: IOException) {
                    abort()
                    throw DomainException(AppError.GalleryWriteFailed, error)
                }
                currentCoroutineContext().ensureActive()
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                val updated = try {
                    resolver.update(itemUri, values, null, null)
                } catch (error: Exception) {
                    abort()
                    throw DomainException(AppError.GalleryWriteFailed, error)
                }
                if (updated != 1) {
                    discardPending(itemUri)
                    aborted = true
                    throw DomainException(AppError.GalleryWriteFailed)
                }
                published = true
            }
        }

        override suspend fun abort() {
            if (published || aborted) return
            aborted = true
            closeQuietly()
            // NonCancellable: la limpieza debe correr también si la corrutina
            // ya está cancelada (cancelación del usuario o timeout total);
            // un withContext normal lanzaría CancellationException y la fila
            // IS_PENDING quedaría residual en MediaStore.
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                discardPending(itemUri)
            }
        }

        override fun close() {
            if (!published && !aborted) {
                aborted = true
                closeQuietly()
                // close() sin publish: descartar también la fila (síncrono, mejor esfuerzo).
                discardPending(itemUri)
            }
        }

        private fun closeQuietly() {
            try {
                output.close()
            } catch (_: Exception) {
                // Ya cerrado o sin destino: no enmascarar el error principal.
            }
        }
    }
}
