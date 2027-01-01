package com.instarush.platform.download

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.instarush.domain.error.AppError
import com.instarush.domain.error.DomainException
import com.instarush.domain.port.VideoFrameExtractorPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal class AndroidVideoFrameExtractor : VideoFrameExtractorPort {
    override suspend fun extract(videoFile: File, outputFile: File) {
        withContext(Dispatchers.IO) {
            // WebM and fragmented MP4 can lack an index. Decode from the start
            // rather than guessing a timestamp or asking for a nearby keyframe.
            val frame = readIndexedFrame(videoFile) ?: SequentialVideoFrameDecoder.read(videoFile, FRAME_INDEX)
            try {
                currentCoroutineContext().ensureActive()
                outputFile.outputStream().use { output ->
                    if (!frame.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        throw DomainException(AppError.GalleryWriteFailed)
                    }
                }
                currentCoroutineContext().ensureActive()
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                throw DomainException(AppError.GalleryWriteFailed, error)
            } finally {
                frame.recycle()
            }
        }
    }

    private suspend fun readIndexedFrame(videoFile: File): Bitmap? {
        currentCoroutineContext().ensureActive()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            val count = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                ?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val params = MediaMetadataRetriever.BitmapParams().apply {
                preferredConfig = Bitmap.Config.ARGB_8888
            }
            // Android applies the video's rotation when returning the bitmap.
            return retriever.getFrameAtIndex(minOf(FRAME_INDEX, count - 1), params)
        } catch (error: CancellationException) {
            throw error
        } catch (_: RuntimeException) {
            currentCoroutineContext().ensureActive()
            return null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private companion object {
        const val FRAME_INDEX = 5
    }
}
