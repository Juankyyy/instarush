package com.instarush.platform.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
class AndroidVideoFrameExtractorInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val extractor = AndroidVideoFrameExtractor()

    @get:Rule
    val temp = TemporaryFolder(context.cacheDir)

    @Test
    fun savesAnMp4FrameAtItsOriginalSize() = runBlocking {
        val video = storyVideo()
        val png = temp.newFile("frame.png")

        extractor.extract(video, png)

        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(video.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt()
            val actual = checkNotNull(BitmapFactory.decodeFile(png.absolutePath))
            try {
                assertEquals(width, actual.width)
                assertEquals(height, actual.height)
            } finally {
                actual.recycle()
            }
        }
    }

    @Test
    fun savesTheOnlyFrameWithTheVideosRotation() = runBlocking {
        val original = storyVideo()
        val video = temp.newFile("rotated-short.mp4")
        val unrotated = temp.newFile("short.mp4")
        copyFirstSample(original, video, rotation = 90)
        copyFirstSample(original, unrotated, rotation = 0)

        val png = temp.newFile("rotated-frame.png")
        val unrotatedPng = temp.newFile("frame.png")
        extractor.extract(video, png)
        extractor.extract(unrotated, unrotatedPng)
        val bitmap = checkNotNull(BitmapFactory.decodeFile(png.absolutePath))
        val firstFrame = checkNotNull(BitmapFactory.decodeFile(unrotatedPng.absolutePath))
        val rotation = Matrix().apply { postRotate(90f) }
        val expected = Bitmap.createBitmap(firstFrame, 0, 0, firstFrame.width, firstFrame.height, rotation, false)
        try {
            assertEquals(firstFrame.height, bitmap.width)
            assertEquals(firstFrame.width, bitmap.height)
            assertTrue(expected.sameAs(bitmap))
        } finally {
            expected.recycle()
            firstFrame.recycle()
            bitmap.recycle()
        }
    }

    private fun copyFirstSample(original: File, output: File, rotation: Int) {
        val source = MediaExtractor()
        try {
            source.setDataSource(original.absolutePath)
            source.selectTrack(0)
            val format = source.getTrackFormat(0)
            val sample = ByteBuffer.allocateDirect(source.sampleSize.toInt())
            val size = source.readSampleData(sample, 0)
            val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val track = muxer.addTrack(format)
                muxer.setOrientationHint(rotation)
                muxer.start()
                val info = MediaCodec.BufferInfo().apply {
                    set(0, size, 0L, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                }
                muxer.writeSampleData(track, sample, info)
                muxer.stop()
            } finally {
                muxer.release()
            }
        } finally {
            source.release()
        }
    }

    @Test
    fun decodesTheSixthFrameOfWebMWithoutAnIndex() = runBlocking {
        val video = temp.newFile("unindexed.webm")
        writeWebm(video)
        val png = temp.newFile("webm-frame.png")

        extractor.extract(video, png)

        val bitmap = checkNotNull(BitmapFactory.decodeFile(png.absolutePath))
        try {
            assertEquals(TEST_SIZE, bitmap.width)
            assertEquals(TEST_SIZE, bitmap.height)
            assertTrue(Color.red(bitmap.getPixel(TEST_SIZE / 2, TEST_SIZE / 2)) > 160)
        } finally {
            bitmap.recycle()
        }
    }

    private fun writeWebm(file: File) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_VP8, TEST_SIZE, TEST_SIZE).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar)
            setInteger(MediaFormat.KEY_FRAME_RATE, 10)
            setInteger(MediaFormat.KEY_BIT_RATE, 250_000)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format)
        assumeNotNull(encoder)
        val codec = MediaCodec.createByCodecName(checkNotNull(encoder))
        try {
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM)
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                writeSamples(codec, muxer)
            } finally {
                muxer.release()
            }
        } finally {
            codec.release()
        }
    }

    private fun writeSamples(codec: MediaCodec, muxer: MediaMuxer) {
        val info = MediaCodec.BufferInfo()
        val lumaSize = TEST_SIZE * TEST_SIZE
        val pixels = ByteArray(lumaSize * 3 / 2) { 128.toByte() }
        var queued = 0
        var track = -1
        val frames = 8
        repeat(250) {
            if (queued <= frames) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val timeUs = queued * 100_000L
                    if (queued == frames) {
                        codec.queueInputBuffer(index, 0, 0, timeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    } else {
                        // Only index 5 is bright. Getting the first, another keyframe or the last fails the test.
                        pixels.fill(if (queued == 5) 220.toByte() else 32.toByte(), 0, lumaSize)
                        checkNotNull(codec.getInputBuffer(index)).put(pixels)
                        codec.queueInputBuffer(index, 0, pixels.size, timeUs, 0)
                    }
                    queued++
                }
            }
            val index = codec.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
            } else if (index >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    muxer.writeSampleData(track, checkNotNull(codec.getOutputBuffer(index)), info)
                }
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    muxer.stop()
                    return
                }
            }
        }
        error("VP8 encoder did not finish")
    }

    private fun storyVideo(): File = temp.newFile("source.mp4").also { file ->
        context.assets.open("story-video.mp4").use { source ->
            file.outputStream().use { output -> source.copyTo(output) }
        }
    }

    private companion object {
        const val TEST_SIZE = 64
    }
}
