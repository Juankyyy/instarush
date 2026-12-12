package com.instarush.platform.mux

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.policy.DownloadLimits
import com.instarush.domain.port.TrackMuxerPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Mux sin recodificación (MediaExtractor/MediaMuxer): copia muestras de la
 * primera pista de vídeo AVC/HEVC y de la primera de audio AAC, valida que
 * no estén cifradas ni sean partial frames ni superen el tamaño seguro,
 * intercala por timestamp, conserva la rotación y comprueba la
 * cancelación entre muestras.
 */
class AndroidTrackMuxer : TrackMuxerPort {

    override suspend fun mux(videoFile: File, audioFile: File, outputFile: File) {
        withContext(Dispatchers.IO) {
            merge(videoFile, audioFile, outputFile)
        }
    }

    private suspend fun merge(video: File, audio: File, output: File) {
        currentCoroutineContext().ensureActive()
        val picture = Track(video, MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC)
        val sound = try {
            Track(audio, MediaFormat.MIMETYPE_AUDIO_AAC)
        } catch (error: Throwable) {
            // Protegido: un release que lance no debe enmascarar el error primario.
            runCatching { picture.close() }
            throw error
        }
        try {
            var muxer: MediaMuxer? = null
            try {
                val created = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = created
                val pictureIndex = created.addTrack(picture.format)
                val soundIndex = created.addTrack(sound.format)
                if (picture.format.containsKey(MediaFormat.KEY_ROTATION)) {
                    try {
                        created.setOrientationHint(picture.format.getInteger(MediaFormat.KEY_ROTATION))
                    } catch (_: ClassCastException) {
                        // Rotación mal tipada en el contenedor: se ignora el
                        // hint en vez de invalidar un mux por lo demás válido.
                    }
                }
                muxer.start()

                val info = MediaCodec.BufferInfo()
                var buffer = ByteBuffer.allocateDirect(64 * 1024)
                var pictureTime = picture.extractor.sampleTime
                var soundTime = sound.extractor.sampleTime
                while (pictureTime >= 0 || soundTime >= 0) {
                    currentCoroutineContext().ensureActive()
                    val usePicture = pictureTime >= 0 && (soundTime < 0 || pictureTime <= soundTime)
                    val source = if (usePicture) picture.extractor else sound.extractor
                    val declaredSampleSize = source.sampleSize
                    val flags = source.sampleFlags
                    if (declaredSampleSize <= 0L || declaredSampleSize > DownloadLimits.MAX_SAMPLE_BYTES ||
                        flags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or
                            MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0
                    ) {
                        throw DomainException(AppError.TrackMuxUnsupported)
                    }
                    val sampleSize = declaredSampleSize.toInt()
                    if (sampleSize > buffer.capacity()) {
                        val grown = Integer.highestOneBit(sampleSize - 1) shl 1
                        buffer = ByteBuffer.allocateDirect(grown)
                    }
                    buffer.clear()
                    val count = source.readSampleData(buffer, 0)
                    if (count != sampleSize) {
                        throw DomainException(AppError.IncompleteDownload)
                    }
                    info.set(
                        0,
                        count,
                        source.sampleTime,
                        if (flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else {
                            0
                        },
                    )
                    created.writeSampleData(if (usePicture) pictureIndex else soundIndex, buffer, info)
                    source.advance()
                    if (usePicture) {
                        pictureTime = source.sampleTime
                    } else {
                        soundTime = source.sampleTime
                    }
                }
                currentCoroutineContext().ensureActive()
                created.stop()
            } catch (error: DomainException) {
                throw error
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: IllegalArgumentException) {
                throw DomainException(AppError.TrackMuxUnsupported, error)
            } catch (error: IllegalStateException) {
                throw DomainException(AppError.TrackMuxUnsupported, error)
            } catch (error: IOException) {
                throw DomainException(AppError.TrackMuxUnsupported, error)
            } finally {
                // release() puede llamar a stop() internamente y lanzar; nunca
                // debe enmascarar la excepción primaria (cancelación o de dominio).
                runCatching { muxer?.release() }
            }
        } finally {
            // Cada release protegido: uno que lance no debe saltarse el otro
            // ni enmascarar el error primario.
            runCatching { picture.close() }
            runCatching { sound.close() }
        }
    }

    private class Track(file: File, vararg allowedMimeTypes: String) : AutoCloseable {
        val extractor: MediaExtractor = MediaExtractor()
        val format: MediaFormat

        init {
            var selected: MediaFormat? = null
            try {
                extractor.setDataSource(file.absolutePath)
                for (index in 0 until extractor.trackCount) {
                    val candidate = extractor.getTrackFormat(index)
                    val mimeType = candidate.getString(MediaFormat.KEY_MIME)
                    if (allowedMimeTypes.any { it == mimeType }) {
                        extractor.selectTrack(index)
                        if (extractor.sampleTime < 0) {
                            throw DomainException(AppError.TrackMuxUnsupported)
                        }
                        selected = candidate
                        break
                    }
                }
                format = selected ?: throw DomainException(AppError.TrackMuxUnsupported)
            } catch (error: DomainException) {
                runCatching { extractor.release() }
                throw error
            } catch (error: IOException) {
                runCatching { extractor.release() }
                throw DomainException(AppError.TrackMuxUnsupported, error)
            } catch (error: RuntimeException) {
                runCatching { extractor.release() }
                throw DomainException(AppError.TrackMuxUnsupported, error)
            }
        }

        override fun close() {
            // También protegido: close() se llama desde finally y desde el
            // catch de creación del otro Track; nunca debe enmascarar.
            runCatching { extractor.release() }
        }
    }
}
