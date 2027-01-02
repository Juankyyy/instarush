package com.instarush.platform.download

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.policy.DownloadLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Reads the first few decoded frames in presentation order when there is no seekable frame index. */
internal object SequentialVideoFrameDecoder {
    private const val POLL_US = 10_000L

    suspend fun read(file: File, frameIndex: Int): Bitmap {
        val source = MediaExtractor()
        try {
            currentCoroutineContext().ensureActive()
            source.setDataSource(file.absolutePath)
            val track = (0 until source.trackCount).firstOrNull { index ->
                source.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: throw DomainException(AppError.FrameExtractionFailed)
            source.selectTrack(track)
            val format = source.getTrackFormat(track)
            val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
            val rotation = format.getInteger(MediaFormat.KEY_ROTATION, 0)
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            // Some extractors omit the buffer hint or underestimate the opening keyframe.
            val firstSampleSize = source.sampleSize
            if (firstSampleSize !in 1L..DownloadLimits.MAX_SAMPLE_BYTES.toLong()) {
                throw DomainException(AppError.FrameExtractionFailed)
            }
            format.setInteger(
                MediaFormat.KEY_MAX_INPUT_SIZE,
                maxOf(format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 0), firstSampleSize.toInt())
                    .coerceAtMost(DownloadLimits.MAX_SAMPLE_BYTES),
            )

            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                return decode(codec, source, frameIndex, rotation)
            } finally {
                runCatching { codec.release() }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            throw DomainException(AppError.FrameExtractionFailed, error)
        } catch (error: RuntimeException) {
            currentCoroutineContext().ensureActive()
            throw DomainException(AppError.FrameExtractionFailed, error)
        } finally {
            runCatching { source.release() }
        }
    }

    private suspend fun decode(codec: MediaCodec, source: MediaExtractor, target: Int, rotation: Int): Bitmap {
        val info = MediaCodec.BufferInfo()
        var inputEnded = false
        var outputEnded = false
        var decoded = 0
        var last: Bitmap? = null
        try {
            while (decoded <= target && !outputEnded) {
                currentCoroutineContext().ensureActive()
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(0)
                    if (index >= 0) inputEnded = queueSample(codec, source, index)
                }
                val index = codec.dequeueOutputBuffer(info, POLL_US)
                if (index < 0) continue
                try {
                    outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val image = codec.getOutputImage(index) ?: throw DomainException(AppError.FrameExtractionFailed)
                        image.use {
                            last = copyPixels(it, codec.getOutputFormat(index), last)
                        }
                        decoded++
                    }
                } finally {
                    codec.releaseOutputBuffer(index, false)
                }
            }
            currentCoroutineContext().ensureActive()
            val frame = last ?: throw DomainException(AppError.FrameExtractionFailed)
            if (rotation != 0) {
                val transform = Matrix().apply { postRotate(rotation.toFloat()) }
                return Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, transform, false)
                    .also { if (it === frame) last = null }
            }
            last = null
            return frame
        } finally {
            last?.recycle()
        }
    }

    /** Queues a compressed sample or ends input once the video track runs out. */
    private fun queueSample(codec: MediaCodec, source: MediaExtractor, index: Int): Boolean {
        val size = source.sampleSize
        if (size < 0L) {
            codec.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return true
        }
        val input = checkNotNull(codec.getInputBuffer(index))
        if (size > minOf(input.capacity(), DownloadLimits.MAX_SAMPLE_BYTES) ||
            source.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0
        ) {
            throw DomainException(AppError.FrameExtractionFailed)
        }
        val bytes = source.readSampleData(input, 0)
        if (bytes.toLong() != size) throw DomainException(AppError.IncompleteDownload)
        val flags = if (source.sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) {
            MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        } else {
            0
        }
        codec.queueInputBuffer(index, 0, bytes, source.sampleTime, flags)
        source.advance()
        return false
    }

    private suspend fun copyPixels(frame: Image, format: MediaFormat, reuse: Bitmap?): Bitmap {
        if (frame.format != ImageFormat.YUV_420_888) throw DomainException(AppError.FrameExtractionFailed)
        val crop = frame.cropRect
        val width = crop.width()
        val height = crop.height()
        val (y, u, v) = frame.planes.map(::Plane)
        val matrix = YuvMatrix(format, height)
        val row = IntArray(width)
        val bitmap = if (reuse != null && reuse.width == width && reuse.height == height) reuse
        else Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, false)
        try {
            for (index in 0 until height) {
                currentCoroutineContext().ensureActive()
                val sourceY = crop.top + index
                for (column in row.indices) {
                    val sourceX = crop.left + column
                    row[column] = matrix.rgb(
                        y.sample(sourceX, sourceY),
                        u.sample(sourceX / 2, sourceY / 2),
                        v.sample(sourceX / 2, sourceY / 2),
                    )
                }
                bitmap.setPixels(row, 0, width, 0, index, width, 1)
            }
        } catch (error: Exception) {
            if (bitmap !== reuse) bitmap.recycle()
            throw error
        }
        if (bitmap !== reuse) reuse?.recycle()
        return bitmap
    }

    private class Plane(plane: Image.Plane) {
        private val buffer = plane.buffer
        private val start = buffer.position()
        private val rowStride = plane.rowStride
        private val pixelStride = plane.pixelStride

        fun sample(x: Int, y: Int): Int = buffer.get(start + y * rowStride + x * pixelStride).toInt() and 0xff
    }

    private class YuvMatrix(format: MediaFormat, height: Int) {
        private val full = format.getInteger(MediaFormat.KEY_COLOR_RANGE, 0) == MediaFormat.COLOR_RANGE_FULL
        private val primaries = when (format.getInteger(MediaFormat.KEY_COLOR_STANDARD, 0)) {
            MediaFormat.COLOR_STANDARD_BT709 -> 0.2126 to 0.0722
            MediaFormat.COLOR_STANDARD_BT2020 -> 0.2627 to 0.0593
            MediaFormat.COLOR_STANDARD_BT601_NTSC, MediaFormat.COLOR_STANDARD_BT601_PAL -> 0.299 to 0.114
            else -> if (height > 576) 0.2126 to 0.0722 else 0.299 to 0.114
        }
        private val red = primaries.first
        private val blue = primaries.second
        private val yOffset = if (full) 0 else 16
        private val yScale = if (full) 1.0 else 255.0 / 219.0
        private val chromaScale = if (full) 1.0 else 255.0 / 224.0
        private val redCr = 2 * (1 - red) * chromaScale
        private val blueCb = 2 * (1 - blue) * chromaScale
        private val greenCb = blue * blueCb / (1 - red - blue)
        private val greenCr = red * redCr / (1 - red - blue)

        fun rgb(y: Int, u: Int, v: Int): Int {
            val luma = (y - yOffset) * yScale
            val cb = u - 128
            val cr = v - 128
            val r = channel(luma + redCr * cr)
            val g = channel(luma - greenCb * cb - greenCr * cr)
            val b = channel(luma + blueCb * cb)
            return (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }

        private fun channel(value: Double): Int = value.roundToInt().coerceIn(0, 255)
    }
}
