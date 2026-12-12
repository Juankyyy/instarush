package com.instarush.platform.download

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream

/**
 * Instrumentado (requiere emulador/dispositivo): la publicación atómica en
 * DCIM/InstaRush y que ningún fallo deja filas pendientes.
 */
@RunWith(AndroidJUnit4::class)
class MediaStoreGalleryWriterInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val writer = MediaStoreGalleryWriter(context)

    /**
     * Cuenta filas de InstaRush INCLUYENDO las pendientes: sin
     * MATCH_INCLUDE, MediaStore oculta las filas IS_PENDING=1 y el conteo
     * no vería una fila filtrada por cancelación (falso verde).
     * Se filtra por DISPLAY_NAME porque la ruta de una fila pendiente es
     * `/.pending-…`, no `DCIM/InstaRush`.
     */
    private fun countInstaRushRows(): Int {
        val baseUri = MediaStore.Files.getContentUri("external")
        val queryUri = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            baseUri
        } else {
            @Suppress("DEPRECATION")
            MediaStore.setIncludePending(baseUri)
        }
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("InstaRush_%")
        var count = 0
        val cursor = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            // En API 30+ el pending se incluye vía extras de la query con
            // MATCH_INCLUDE (la sobrecarga clásica no admite ese Bundle).
            val extras = android.os.Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            }
            context.contentResolver.query(baseUri, projection, extras, null)
        } else {
            context.contentResolver.query(queryUri, projection, selection, args, null)
        }
        cursor?.use {
            while (it.moveToNext()) count++
        }
        return count
    }

    @Test
    fun publishFromMakesRowVisibleAndCleaningWorks() = runBlocking {
        val before = countInstaRushRows()
        val payload = ByteArray(2048) { (it % 251).toByte() }
        val uri = writer.publishFrom(ByteArrayInputStream(payload), "image/jpeg", payload.size.toLong())
        try {
            assertEquals(before + 1, countInstaRushRows())
            context.contentResolver.openInputStream(Uri.parse(uri))?.use { input ->
                assertEquals(payload.size, input.readBytes().size)
            }
        } finally {
            writer.discard(uri)
        }
        assertEquals(before, countInstaRushRows())
    }

    @Test
    fun abortLeavesNoPendingRow() = runBlocking {
        val before = countInstaRushRows()
        val session = writer.begin("video/mp4", 100L)
        session.output.write(ByteArray(10))
        // Sanity check del helper: con MATCH_INCLUDE la fila pendiente SÍ cuenta.
        assertTrue(
            "el helper debe ver la fila pendiente recién creada",
            countInstaRushRows() == before + 1,
        )
        session.abort()
        assertTrue(countInstaRushRows() == before)
    }

    @Test
    fun cancellingPublishFromLeavesNoPendingRow() = runBlocking {
        val before = countInstaRushRows()
        // Fuente lenta: bloquea la copia para poder cancelar a mitad.
        val slow = object : java.io.InputStream() {
            private var delivered = 0
            override fun read(): Int {
                if (delivered >= 4096) {
                    Thread.sleep(50)
                }
                delivered++
                return 0x61
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (delivered >= 4096) Thread.sleep(50)
                val count = minOf(len, if (delivered < 4096) 4096 - delivered else len)
                java.util.Arrays.fill(b, off, off + count, 0x61)
                delivered += count
                return count
            }
        }
        val job = async {
            writer.publishFrom(slow, "video/mp4", -1L)
        }
        kotlinx.coroutines.delay(300)
        job.cancel()
        try {
            job.await()
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Esperado: la limpieza NonCancellable debe haber borrado la fila.
        }
        assertEquals("cancelar no debe dejar filas pendientes", before, countInstaRushRows())
    }
}
