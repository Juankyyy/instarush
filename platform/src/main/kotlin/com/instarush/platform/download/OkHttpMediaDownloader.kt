package com.instarush.platform.download

import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.policy.DownloadLimits
import com.instarush.domain.policy.DownloadRequestPolicy
import com.instarush.domain.policy.MediaMimePolicy
import com.instarush.domain.policy.MediaUrlPolicy
import com.instarush.domain.port.MediaDownloaderPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * Descarga con OkHttp: followRedirects=false y política manual de máximo
 * [DownloadLimits.MAX_REDIRECTS] saltos, revalidando la allowlist CDN en
 * cada Location. Sin compresión transparente (identity) para conteo exacto.
 *
 * Los predicados de URL son inyectables solo como costura de tests
 * (MockWebServer usa http://localhost): en producción mandan los de dominio.
 */
class OkHttpMediaDownloader(
    private val client: OkHttpClient = defaultClient(),
    private val isAcceptableUrl: (String) -> Boolean = MediaUrlPolicy::isProgressiveMediaUrl,
    private val resolveRedirect: (currentUrl: String, location: String?) -> String? =
        MediaUrlPolicy::resolveRedirect,
) : MediaDownloaderPort {

    override suspend fun downloadTo(
        url: String,
        validateMime: (String) -> AppError?,
        openSink: suspend (mimeType: String, totalBytes: Long?) -> OutputStream,
        onProgress: (bytesCopied: Long, totalBytes: Long?) -> Unit,
    ): Long = withContext(Dispatchers.IO) {
        if (!isAcceptableUrl(url)) throw DomainException(AppError.MediaUnavailable)

        var currentUrl = url
        var redirects = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val request = Request.Builder()
                .url(currentUrl)
                .header("Accept-Encoding", "identity")
                .get()
                .build()
            val call = client.newCall(request)
            // La cancelación de la corrutina cancela también la llamada HTTP.
            val job = currentCoroutineContext()[kotlinx.coroutines.Job]
            val cancellationHandler = job?.let { parent ->
                CancellationHandle(parent.invokeOnCompletion { cause ->
                    if (cause is CancellationException) call.cancel()
                })
            }
            try {
                val response = call.execute()
                response.use {
                    val status = it.code
                    if (MediaUrlPolicy.isRedirectStatus(status)) {
                        val location = it.header("Location")
                        if (redirects >= DownloadLimits.MAX_REDIRECTS) {
                            throw DomainException(AppError.MediaUnavailable)
                        }
                        val next = resolveRedirect(currentUrl, location)
                            ?: throw DomainException(AppError.MediaUnavailable)
                        // resolveRedirect ya exige CDN progresivo; en tests la
                        // costura puede ser más permisiva: se respeta su veredicto.
                        redirects++
                        currentUrl = next
                        return@use
                    }
                    DownloadRequestPolicy.errorForHttpStatus(status)?.let { error ->
                        throw DomainException(error)
                    }
                    val mimeType = MediaMimePolicy.normalizeMime(it.header("Content-Type"))
                    validateMime(mimeType)?.let { error -> throw DomainException(error) }

                    val declaredLength = it.header("Content-Length")?.toLongOrNull()
                        ?: it.body.contentLength().takeIf { length -> length >= 0L }
                    if (declaredLength != null) {
                        DownloadRequestPolicy.validateDeclaredSize(declaredLength)?.let { error ->
                            throw DomainException(error)
                        }
                    }

                    val body = it.body
                    val sink = openSink(mimeType, declaredLength)
                    var copied = 0L
                    val buffer = Buffer()
                    try {
                        val source = body.source()
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = source.read(buffer, BUFFER_BYTES)
                            if (read == -1L) break
                            copied += read
                            if (copied > DownloadLimits.MAX_BYTES) {
                                throw DomainException(AppError.MediaTooLarge(DownloadLimits.MAX_BYTES))
                            }
                            sink.write(buffer.snapshot().toByteArray())
                            buffer.clear()
                            onProgress(copied, declaredLength)
                        }
                    } catch (error: DomainException) {
                        throw error
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: IOException) {
                        // Una lectura bloqueante cancelada (call.cancel()) llega
                        // como IOException: si la corrutina está cancelada, manda
                        // la cancelación, no el mapeo a Incomplete/Unknown.
                        currentCoroutineContext().ensureActive()
                        // EOF prematuro del servidor = descarga truncada.
                        if (copied == 0L || isTruncation(error)) {
                            throw DomainException(AppError.IncompleteDownload, error)
                        }
                        throw DomainException(AppError.Unknown("download IO"), error)
                    }
                    currentCoroutineContext().ensureActive()
                    if (copied == 0L) throw DomainException(AppError.IncompleteDownload)
                    if (declaredLength != null && declaredLength != copied) {
                        throw DomainException(AppError.IncompleteDownload)
                    }
                    return@withContext copied
                }
            } catch (error: DomainException) {
                throw error
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                // Igual que en la copia: cancelación durante execute() no debe
                // enmascararse como IncompleteDownload/Unknown.
                currentCoroutineContext().ensureActive()
                throw DomainException(
                    if (isTruncation(error)) AppError.IncompleteDownload else AppError.Unknown("download IO"),
                    error,
                )
            } finally {
                cancellationHandler?.dispose()
            }
            // Solo se llega aquí tras un redirect: continuar el bucle.
            if (redirects == 0) throw DomainException(AppError.MediaUnavailable)
        }
        @Suppress("UNREACHABLE_CODE")
        throw DomainException(AppError.MediaUnavailable)
    }

    private fun isTruncation(error: IOException): Boolean {
        if (error is java.io.EOFException) return true
        val message = generateSequence(error as Throwable?) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ") { it.lowercase() }
        return "unexpected end of stream" in message || "premature eof" in message
    }

    private companion object {
        const val BUFFER_BYTES: Long = 64L * 1024L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cache(null)
            .connectTimeout(DownloadLimits.CONNECT_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(DownloadLimits.READ_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(DownloadLimits.TIME_LIMIT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
            .build()
    }
}

/** Puente de cancelación sin acoplar el cuerpo a la API de Job en IO bloqueante. */
private class CancellationHandle(private val registration: kotlinx.coroutines.DisposableHandle) {
    fun dispose() = registration.dispose()
}
