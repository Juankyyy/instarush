package com.instarush.platform.download

import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.policy.MediaMimePolicy
import com.instarush.domain.model.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Tests del downloader contra MockWebServer. La costura de política de URL
 * se sustituye por una permisiva (recordando la regla: nada de evil.com),
 * porque MockWebServer sirve en http://localhost; la política real de CDN
 * está cubierta en :domain.
 */
class OkHttpMediaDownloaderTest {

    private lateinit var server: MockWebServer
    private lateinit var downloader: OkHttpMediaDownloader

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        downloader = OkHttpMediaDownloader(
            client = OkHttpClient.Builder()
                // Igual que producción: sin esto OkHttp seguiría los redirects
                // internamente y la rama manual quedaría sin ejercitar.
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build(),
            isAcceptableUrl = { url -> !url.contains("evil") },
            resolveRedirect = { current, location ->
                when {
                    location.isNullOrBlank() -> null
                    location.contains("evil") -> null
                    else -> try {
                        URI(current).resolve(location).toString()
                    } catch (_: Exception) {
                        null
                    }
                }
            },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(path: String): String = server.url(path).toString()

    private suspend fun download(url: String, sink: ByteArrayOutputStream): Long =
        downloader.downloadTo(
            url = url,
            validateMime = { null },
            openSink = { _, _ -> sink },
        )

    @Test
    fun `downloads 200 with progress and exact bytes`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "image/jpeg").setBody("fake-jpeg-bytes"))
        val sink = ByteArrayOutputStream()
        val progress = mutableListOf<Pair<Long, Long?>>()
        val copied = downloader.downloadTo(
            url = url("/photo.jpg"),
            validateMime = { null },
            openSink = { _, _ -> sink },
            onProgress = { bytes, total -> progress.add(bytes to total) },
        )
        assertEquals(15L, copied)
        assertEquals("fake-jpeg-bytes", sink.toString(Charsets.UTF_8.name()))
        assertEquals(0L to 15L, progress.first())
        assertEquals(15L to 15L, progress.last())
    }

    @Test
    fun `size probe uses the complete length from a one-byte range after HEAD has no length`() = runBlocking {
        val localClient = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
        }.build()
        val sizeProbe = OkHttpMediaDownloader(client = localClient)
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").removeHeader("Content-Length"))
        server.enqueue(
            MockResponse().setResponseCode(206).setHeader("Content-Type", "image/jpeg")
                .setHeader("Content-Range", "bytes 0-0/32000").setBody("x"),
        )

        val size = sizeProbe.transferBytes(
            DownloadRequest.Single("https://scontent.cdninstagram.com/photo.jpg", MediaKind.Image),
        )

        assertEquals(32000L, size)
        assertEquals("HEAD", server.takeRequest(1, TimeUnit.SECONDS)?.method)
        val range = server.takeRequest(1, TimeUnit.SECONDS)
        assertEquals("GET", range?.method)
        assertEquals("bytes=0-0", range?.getHeader("Range"))
    }

    @Test
    fun `a size reported by HEAD does not change the bytes copied from GET`() = runBlocking {
        val localClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
        }.build()
        val downloader = OkHttpMediaDownloader(client = localClient)
        val photoUrl = "https://scontent.cdninstagram.com/photo.jpg"
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setHeader("Content-Length", "3000000"))
        val bytes = byteArrayOf(1, 2, 3, 4)
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(okio.Buffer().write(bytes)))

        val reported = downloader.transferBytes(DownloadRequest.Single(photoUrl, MediaKind.Image))
        val output = ByteArrayOutputStream()
        val copied = downloader.downloadTo(photoUrl, validateMime = { null }, openSink = { _, _ -> output })

        assertEquals(3_000_000L, reported)
        assertEquals(bytes.size.toLong(), copied)
        org.junit.Assert.assertArrayEquals(bytes, output.toByteArray())
    }

    @Test
    fun `follows manual redirect once`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final"))
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "video/mp4").setBody("video!"))
        val sink = ByteArrayOutputStream()
        val copied = download(url("/start.mp4"), sink)
        assertEquals(6L, copied)
        assertEquals(2, server.requestCount)
        assertEquals("video!", sink.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun `redirect outside the allowlist is rejected`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://evil.com/steal"))
        try {
            download(url("/start.mp4"), ByteArrayOutputStream())
            fail("debió rechazar el redirect a evil.com")
        } catch (error: DomainException) {
            assertEquals(AppError.MediaUnavailable, error.error)
        }
        // La política corta el primer salto: MockWebServer no recibe nada más
        // (y nunca se sale a evil.com real).
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `fourth redirect exceeds the manual limit`() = runBlocking {
        repeat(4) { index ->
            server.enqueue(
                MockResponse().setResponseCode(302).setHeader("Location", "/hop${index + 1}"),
            )
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody("never reached"))
        try {
            download(url("/hop0"), ByteArrayOutputStream())
            fail("el cuarto redirect debió superar el máximo de 3")
        } catch (error: DomainException) {
            assertEquals(AppError.MediaUnavailable, error.error)
        }
        // 1 petición inicial + 3 saltos seguidos; el 4º se rechaza sin pedirlo.
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `429 maps to rate limited and 404 to unavailable`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429))
        try {
            download(url("/a"), ByteArrayOutputStream())
            fail("429 debió fallar")
        } catch (error: DomainException) {
            assertEquals(AppError.RateLimited, error.error)
        }
        server.enqueue(MockResponse().setResponseCode(404))
        try {
            download(url("/b"), ByteArrayOutputStream())
            fail("404 debió fallar")
        } catch (error: DomainException) {
            assertEquals(AppError.MediaUnavailable, error.error)
        }
    }

    @Test
    fun `wrong mime is rejected before opening the sink`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody("<html/>"))
        var sinkOpened = false
        try {
            downloader.downloadTo(
                url = url("/photo.jpg"),
                validateMime = { mime ->
                    if (MediaMimePolicy.isCompatibleSingle(mime, MediaKind.Image)) null else AppError.InvalidMediaFormat
                },
                openSink = { _, _ ->
                    sinkOpened = true
                    ByteArrayOutputStream()
                },
            )
            fail("MIME incorrecto debió fallar")
        } catch (error: DomainException) {
            assertEquals(AppError.InvalidMediaFormat, error.error)
        }
        assertFalse(sinkOpened)
    }

    @Test
    fun `truncated body is incomplete`() = runBlocking {
        // Servidor HTTP crudo: declara Content-Length 100 y envía solo 5 bytes.
        val socket = java.net.ServerSocket(0)
        val thread = Thread {
            try {
                socket.use { serverSocket ->
                    serverSocket.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader()
                        // Consumir la petición hasta la línea en blanco.
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val response = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: video/mp4\r\n" +
                            "Content-Length: 100\r\n" +
                            "Connection: close\r\n\r\n" +
                            "short"
                        client.getOutputStream().write(response.toByteArray(Charsets.US_ASCII))
                        client.getOutputStream().flush()
                    }
                }
            } catch (_: Exception) {
                // Cliente se va al detectar el truncado: esperado.
            }
        }
        thread.isDaemon = true
        thread.start()
        try {
            download("http://127.0.0.1:${socket.localPort}/v.mp4", ByteArrayOutputStream())
            fail("cuerpo truncado debió fallar")
        } catch (error: DomainException) {
            assertEquals(AppError.IncompleteDownload, error.error)
        } finally {
            thread.interrupt()
        }
    }

    @Test
    fun `cancelling a blocked read surfaces CancellationException not DomainException`() = runBlocking {
        // Socket crudo: cabeceras + 100 bytes de un cuerpo declarado de 1 MB,
        // y la conexión queda abierta: el cliente bloquea en read().
        val socket = java.net.ServerSocket(0)
        val thread = Thread {
            try {
                socket.use { serverSocket ->
                    serverSocket.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val headers = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: video/mp4\r\n" +
                            "Content-Length: 1000000\r\n\r\n"
                        val out = client.getOutputStream()
                        out.write(headers.toByteArray(Charsets.US_ASCII))
                        out.write(ByteArray(100))
                        out.flush()
                        // Mantener abierta sin enviar más: read() queda bloqueado.
                        Thread.sleep(30_000)
                    }
                }
            } catch (_: Exception) {
                // Cierre del socket al cancelar/cerrar el test: esperado.
            }
        }
        thread.isDaemon = true
        thread.start()
        try {
            val partialBodyRead = CompletableDeferred<Unit>()
            val deferred = async {
                downloader.downloadTo(
                    url = "http://127.0.0.1:${socket.localPort}/v.mp4",
                    validateMime = { null },
                    openSink = { _, _ -> ByteArrayOutputStream() },
                    onProgress = { bytes, _ ->
                        if (bytes == 100L) partialBodyRead.complete(Unit)
                    },
                )
            }
            withTimeout(5_000) { partialBodyRead.await() }
            deferred.cancel()
            try {
                withTimeout(2_000) { deferred.await() }
                fail("debió lanzar CancellationException")
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                fail("la cancelación no llegó antes del timeout: se ignoró el cancel()")
            } catch (_: CancellationException) {
                // Correcto: la cancelación durante read() bloqueante no se
                // enmascara como IncompleteDownload/Unknown.
            }
        } finally {
            runCatching { socket.close() }
            thread.interrupt()
        }
    }

    @Test
    fun `cancellation aborts the download promptly`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "video/mp4")
                .setBody(okio.Buffer().apply { write(ByteArray(256 * 1024)) }),
        )
        // Sink lento: cada escritura tarda; la cancelación debe cortar pronto.
        val written = java.util.concurrent.atomic.AtomicLong(0L)
        val slowSink = object : java.io.OutputStream() {
            override fun write(b: Int) {
                Thread.sleep(50)
                written.incrementAndGet()
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                Thread.sleep(50)
                written.addAndGet(len.toLong())
            }
        }
        val deferred = async {
            downloader.downloadTo(
                url = url("/slow.mp4"),
                validateMime = { null },
                openSink = { _, _ -> slowSink },
            )
        }
        delay(400)
        deferred.cancel()
        try {
            withTimeout(5_000) { deferred.await() }
            fail("la descarga cancelada debió lanzar CancellationException")
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            fail("la cancelación no llegó antes del timeout: se ignoró el cancel()")
        } catch (_: CancellationException) {
            // Esperado: no llega a copiar los 256 KiB ni espera al timeout.
            assertTrue(written.get() < 256 * 1024L)
        }
    }
}
