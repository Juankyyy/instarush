package com.instarush.android.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.instarush.android.R
import com.instarush.domain.error.AppError
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.SharedContent
import com.instarush.domain.model.SharedMedia
import com.instarush.domain.port.DownloadUiState
import com.instarush.platform.preview.SharedPreviewLoader

@Composable
internal fun CarouselModeAction(
    media: SharedContent.Media,
    state: QuickShareState,
    viewModel: QuickShareViewModel,
) {
    val carousel = state.carousel
    if (carousel.running || carousel.attemptIds.isNotEmpty()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (carousel.enabled) {
            TextButton(onClick = viewModel::exitSelectionMode) { Text(stringResource(R.string.carousel_cancel_selection)) }
        } else if (media.items.any(carousel::canSelect)) {
            TextButton(onClick = { viewModel.enterSelectionMode() }, enabled = !state.busy) {
                Text(stringResource(R.string.carousel_select_multiple))
            }
        }
    }
}

@Composable
internal fun CarouselThumbnail(
    asset: SharedMedia,
    index: Int,
    visible: Boolean,
    carousel: CarouselSelectionState,
    previews: SharedPreviewLoader,
    onLongClick: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val checked = carousel.enabled && asset.id in carousel.selectedIds
    val result = carousel.results[asset.id]
    val (mark, status) = when {
        asset.id == carousel.activeId -> "↓" to R.string.carousel_item_active
        result is DownloadUiState.Completed -> "✓" to R.string.share_saved
        carousel.attemptIds.isNotEmpty() && asset.id in carousel.pendingIds -> "…" to R.string.carousel_item_pending
        carousel.attemptIds.isNotEmpty() && result is DownloadUiState.Failed -> "!" to R.string.carousel_item_failed
        carousel.enabled && asset.candidate == null -> "–" to R.string.carousel_item_unavailable
        checked -> "✓" to R.string.carousel_item_selected
        carousel.enabled -> "○" to R.string.carousel_item_not_selected
        else -> "" to null
    }
    val description = stringResource(R.string.share_slide, index + 1)
    val statusDescription = status?.let { stringResource(it) }
    Box(
        Modifier.size(width = 57.dp, height = 48.dp)
            .clip(shape)
            .border(
                if (visible) 2.dp else 1.dp,
                if (visible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape,
            )
            .combinedClickable(
                enabled = !carousel.running,
                role = Role.Button,
                onLongClickLabel = if (onLongClick != null) stringResource(R.string.carousel_select_multiple) else null,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics {
                contentDescription = description
                selected = if (carousel.enabled) checked else visible
                if (statusDescription != null) stateDescription = statusDescription
            },
    ) {
        Preview(asset.previewUrl, previews, null, Modifier.fillMaxSize().padding(2.dp).clip(shape))
        if (asset.kind == MediaKind.Video) Chip("▶", Modifier.align(Alignment.TopStart).padding(3.dp))
        if (status != null) Chip(mark, Modifier.align(Alignment.BottomEnd).padding(3.dp))
    }
}

@Composable
internal fun CarouselActions(state: QuickShareState, viewModel: QuickShareViewModel) {
    val carousel = state.carousel
    state.selectedMedia?.candidate?.let {
        Text(
            mediaDimensions(it, R.string.share_dimensions_unknown),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    when {
        carousel.running -> {
            val position = carousel.attemptIds.indexOf(carousel.activeId) + 1
            if (position > 0) {
                CarouselStatus(stringResource(R.string.carousel_batch_progress, position, carousel.attemptIds.size))
            }
            carousel.progress?.let { DownloadProgressLine(it) }
            if (carousel.pendingIds.size > 1 || carousel.stopping) {
                TextButton(onClick = viewModel::stopBatch, enabled = !carousel.stopping) {
                    Text(stringResource(
                        if (carousel.stopping) R.string.carousel_stopping else R.string.carousel_stop_after_current,
                    ))
                }
            }
        }
        carousel.attemptIds.isEmpty() -> {
            val count = carousel.selectedIds.size
            val media = state.media ?: return
            val available = media.items.count(carousel::canSelect)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    pluralStringResource(R.plurals.carousel_selected_count, count, count),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::toggleSelectAll, enabled = available > 0) {
                    Text(stringResource(
                        when {
                            count == available && available > 0 -> R.string.carousel_clear_selection
                            media.incomplete || available < media.items.size -> R.string.carousel_select_available
                            else -> R.string.carousel_select_all
                        },
                    ))
                }
            }
            Button(
                onClick = viewModel::downloadSelection,
                enabled = count > 0 && !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(pluralStringResource(R.plurals.carousel_download_count, count, count)) }
        }
        else -> CarouselSummary(state, viewModel)
    }
}

@Composable
private fun CarouselSummary(state: QuickShareState, viewModel: QuickShareViewModel) {
    val carousel = state.carousel
    val failed = carousel.failedIds.size
    val pending = carousel.pendingIds.size
    val saved = carousel.savedCount
    CarouselStatus(stringResource(
        R.string.carousel_summary,
        pluralStringResource(R.plurals.carousel_saved_count, saved, saved),
        pluralStringResource(R.plurals.carousel_failed_count, failed, failed),
        pluralStringResource(R.plurals.carousel_pending_count, pending, pending),
    ))
    val error = (state.download as? DownloadUiState.Failed)?.error
    if (error != null && error != carousel.pauseReason) {
        Text(stringResource(error.toUiMessage().toStringRes()), style = MaterialTheme.typography.bodySmall)
    }
    carousel.pauseReason?.let {
        CarouselStatus(stringResource(it.toUiMessage().toStringRes()))
    }
    if (state.busy) CarouselStatus(stringResource(R.string.share_download_busy))
    if (pending > 0) {
        val needsVerification = carousel.pauseReason == AppError.ChallengeRequired
        val needsLogin = carousel.pauseReason == AppError.LoginRequired
        val needsReload = carousel.pauseReason == AppError.RateLimited
        Button(
            onClick = when {
                needsLogin || needsVerification -> viewModel::signIn
                needsReload -> viewModel::retry
                else -> viewModel::resumePending
            },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(when {
                needsVerification -> R.string.share_verify
                needsLogin -> R.string.sign_in
                needsReload -> R.string.carousel_reload
                else -> R.string.carousel_resume
            }))
        }
    } else if (failed > 0) {
        Button(
            onClick = viewModel::retryFailed,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(pluralStringResource(R.plurals.carousel_retry_count, failed, failed)) }
    }
    TextButton(onClick = viewModel::exitSelectionMode) { Text(stringResource(R.string.carousel_done)) }
}

@Composable
private fun CarouselStatus(text: String) {
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}
