package com.instarush.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.instarush.android.R
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.port.DownloadPreparation
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.MediaSizePort
import kotlinx.coroutines.CancellationException

@Composable
internal fun MediaDownloadDetails(
    candidate: MediaCandidate,
    mediaSize: MediaSizePort?,
    modifier: Modifier = Modifier,
    unknownDimensions: Int = R.string.media_dimensions_unknown,
) {
    val size = rememberTransferSize(candidate, mediaSize)
    val bytes = size?.bytes
    val weight = when {
        bytes != null && candidate.hasSeparateAudio ->
            stringResource(R.string.media_tracks_weight, localizedBytes(bytes))
        bytes != null -> localizedBytes(bytes)
        size == null && mediaSize != null -> stringResource(R.string.media_weight_loading)
        else -> stringResource(R.string.media_weight_unknown)
    }
    val details = if (candidate.kind == MediaKind.Video) R.string.media_video_download_details
    else R.string.media_download_details
    Text(
        text = stringResource(details, mediaDimensions(candidate, unknownDimensions), weight),
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun rememberTransferSize(candidate: MediaCandidate, mediaSize: MediaSizePort?): TransferSize? {
    val request = candidate.toDownloadRequest()
    return key(request, mediaSize) {
        val result by produceState<TransferSize?>(null) {
            val bytes = try {
                mediaSize?.transferBytes(request)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            value = TransferSize(bytes)
        }
        result
    }
}

@Composable
internal fun mediaDimensions(candidate: MediaCandidate, unknownDimensions: Int): String =
    if (candidate.width > 0 && candidate.height > 0) {
        stringResource(R.string.media_dimensions, candidate.width, candidate.height)
    } else {
        stringResource(unknownDimensions)
    }

internal data class TransferSize(val bytes: Long?)

@Composable
internal fun DownloadProgressLine(
    running: DownloadUiState.Running,
    modifier: Modifier = Modifier,
    transferLabel: Int? = null,
) {
    val copied = localizedBytes(running.bytesCopied)
    val total = running.totalBytes?.takeIf { it > 0L }
    val fraction = total?.let { (running.bytesCopied.toDouble() / it).coerceIn(0.0, 1.0) }
    val amount = when {
        total == null || fraction == null -> stringResource(R.string.download_progress, copied)
        running.preparation == DownloadPreparation.Video ->
            stringResource(R.string.download_progress_tracks, copied, localizedBytes(total))
        else -> stringResource(
            R.string.download_progress_of, copied, localizedBytes(total), (fraction * 100).toInt(),
        )
    }
    val statusLabel = when (running.preparation) {
        DownloadPreparation.Video -> R.string.preparing_video
        DownloadPreparation.Frame -> R.string.preparing_frame
        null -> transferLabel
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (statusLabel != null) {
            Text(
                text = stringResource(statusLabel),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (fraction == null || running.preparation != null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(progress = { fraction.toFloat() }, modifier = Modifier.fillMaxWidth())
        }
        Text(amount, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun localizedBytes(bytes: Long): String = formatBytes(bytes, LocalConfiguration.current.locales[0])
