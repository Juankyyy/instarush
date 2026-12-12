package com.instarush.platform.mux

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Instrumentado (requiere emulador/dispositivo): mux sin recodificar de las
 * muestras AV generadas para este arnés (ffmpeg 1s, ver assets) y rechazo
 * de entradas no multimedia. Las muestras no reutilizan assets de v0.2.0.
 */
@RunWith(AndroidJUnit4::class)
class AndroidTrackMuxerInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val muxer = AndroidTrackMuxer()

    private fun assetFile(name: String): File {
        val target = File(context.cacheDir, name)
        context.assets.open(name).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        return target
    }

    @Test
    fun muxesGeneratedStorySamplesWithoutReencoding() {
        runBlocking {
            val video = assetFile("story-video.mp4")
            val audio = assetFile("story-audio.m4a")
            val output = File(context.cacheDir, "muxed-output.mp4")
            if (output.exists()) output.delete()
            muxer.mux(video, audio, output)
            assertTrue(output.exists())
            assertTrue("salida demasiado pequeña: ${output.length()}", output.length() > 1000L)
            assertTrue(output.delete())
        }
    }

    @Test
    fun rejectsNonMediaInput() {
        runBlocking {
            val bogus = File(context.cacheDir, "bogus.mp4").apply { writeText("not a media file") }
            val audio = assetFile("story-audio.m4a")
            val output = File(context.cacheDir, "muxed-bogus.mp4")
            try {
                muxer.mux(bogus, audio, output)
                throw AssertionError("debió rechazar la entrada no multimedia")
            } catch (error: DomainException) {
                assertEquals(AppError.TrackMuxUnsupported, error.error)
            } finally {
                bogus.delete()
                if (output.exists()) output.delete()
            }
        }
    }
}
