package com.instarush.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.instarush.android.R
import com.instarush.domain.error.AppError
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.SharedContent
import com.instarush.domain.model.SharedMedia
import com.instarush.domain.port.DownloadUiState
import com.instarush.platform.preview.SharedPreviewLoader

private val CarouselOverlay = Color(0xF2101510)
private val CarouselSavedBadge = Color(0xFFB9F47B)
private val CarouselSavedIcon = Color(0xFF172015)

@Composable
internal fun CarouselArrowButton(previous: Boolean, onClick: () -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    FilledIconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp),
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = CarouselOverlay,
            contentColor = Color.White,
        ),
    ) {
        Icon(
            painterResource(R.drawable.ic_carousel_chevron),
            contentDescription = stringResource(
                if (previous) R.string.share_previous_slide else R.string.share_next_slide,
            ),
            modifier = Modifier.size(24.dp).scale(scaleX = if (previous != rtl) -1f else 1f, scaleY = 1f),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CarouselModeAction(
    media: SharedContent.Media?,
    state: QuickShareState,
    viewModel: QuickShareViewModel,
) {
    val carousel = state.carousel
    val visible = media != null && !carousel.running && carousel.attemptIds.isEmpty() &&
        (carousel.enabled || media.items.any(carousel::canSelect))
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        if (carousel.enabled) colors.primary else colors.secondaryContainer,
        tween(200),
        label = "Carousel selection button container",
    )
    val content by animateColorAsState(
        if (carousel.enabled) colors.onPrimary else colors.onSecondaryContainer,
        tween(200),
        label = "Carousel selection button content",
    )
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)) + scaleIn(tween(200), initialScale = 0.85f),
        exit = fadeOut(tween(150)),
    ) {
        val label = stringResource(
            if (carousel.enabled) R.string.carousel_cancel_selection else R.string.carousel_select_multiple,
        )
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState(),
            modifier = Modifier.padding(end = 4.dp),
        ) {
            FilledIconToggleButton(
                checked = carousel.enabled,
                onCheckedChange = { checked ->
                    if (checked) viewModel.enterSelectionMode() else viewModel.exitSelectionMode()
                },
                enabled = visible && (carousel.enabled || !state.busy),
                modifier = Modifier.semantics {
                    contentDescription = label
                    if (!visible) hideFromAccessibility()
                },
                colors = IconButtonDefaults.filledIconToggleButtonColors(
                    containerColor = container,
                    contentColor = content,
                    checkedContainerColor = container,
                    checkedContentColor = content,
                ),
            ) {
                Icon(painterResource(R.drawable.ic_carousel_select_multiple), contentDescription = null)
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
    val saved = result is DownloadUiState.Completed
    val video = asset.kind == MediaKind.Video
    val (mark, resultStatus) = when {
        asset.id == carousel.activeId -> "↓" to R.string.carousel_item_active
        saved -> "" to R.string.share_saved
        carousel.attemptIds.isNotEmpty() && asset.id in carousel.pendingIds -> "…" to R.string.carousel_item_pending
        carousel.attemptIds.isNotEmpty() && result is DownloadUiState.Failed -> "!" to R.string.carousel_item_failed
        carousel.enabled && asset.candidate == null -> "–" to R.string.carousel_item_unavailable
        else -> "" to null
    }
    val status = resultStatus ?: when {
        checked -> R.string.carousel_item_selected
        carousel.enabled -> R.string.carousel_item_not_selected
        else -> null
    }
    val description = stringResource(
        if (video) R.string.carousel_video_slide else R.string.share_slide,
        index + 1,
    )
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
        if (video) {
            CarouselBadge(Modifier.align(Alignment.TopStart)) {
                Icon(painterResource(R.drawable.ic_carousel_play), null, Modifier.size(14.dp), tint = Color.White)
            }
        }
        if (resultStatus != null) {
            CarouselBadge(Modifier.align(Alignment.BottomEnd), saved = saved) {
                if (saved) {
                    Icon(
                        painterResource(R.drawable.ic_carousel_check),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = CarouselSavedIcon,
                    )
                } else {
                    Text(mark, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        } else {
            AnimatedVisibility(
                visible = carousel.enabled,
                modifier = Modifier.align(Alignment.BottomEnd),
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(150)),
            ) {
                val colors = MaterialTheme.colorScheme
                Box(
                    Modifier.padding(3.dp).size(22.dp)
                        .background(CarouselOverlay, CircleShape)
                        .border(1.dp, Color.White, CircleShape)
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedVisibility(
                        visible = checked,
                        enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.8f),
                        exit = fadeOut(tween(120)),
                    ) {
                        Box(
                            Modifier.fillMaxSize().background(colors.primary, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_carousel_check),
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = colors.onPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CarouselBadge(modifier: Modifier, saved: Boolean = false, content: @Composable () -> Unit) {
    Box(
        modifier.padding(3.dp)
            .size(22.dp)
            .background(if (saved) CarouselSavedBadge else CarouselOverlay, CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CarouselSelectionBar(
    media: SharedContent.Media,
    carousel: CarouselSelectionState,
    visible: Boolean,
    onToggleAll: () -> Unit,
) {
    val count = carousel.selectedIds.size
    val available = media.items.count(carousel::canSelect)
    var previousCount by remember { mutableIntStateOf(count) }
    var previousAvailable by remember { mutableIntStateOf(available) }
    if (visible) {
        SideEffect {
            previousCount = count
            previousAvailable = available
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)) + expandVertically(tween(200), expandFrom = Alignment.Top),
        exit = fadeOut(tween(150)) + shrinkVertically(tween(150), shrinkTowards = Alignment.Top),
    ) {
        val displayedCount = if (visible) count else previousCount
        val displayedAvailable = if (visible) available else previousAvailable
        val selection = when {
            displayedCount == 0 -> ToggleableState.Off
            displayedCount == displayedAvailable -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
        val label = stringResource(when {
            selection == ToggleableState.On -> R.string.carousel_clear_selection
            media.incomplete || displayedAvailable < media.items.size -> R.string.carousel_select_available
            else -> R.string.carousel_select_all
        })
        val enabled = visible && displayedAvailable > 0
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                .padding(start = 12.dp, end = 4.dp)
                .semantics { if (!visible) hideFromAccessibility() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                pluralStringResource(
                    R.plurals.carousel_selected_count, displayedCount, displayedCount, displayedAvailable,
                ),
                modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                tooltip = { PlainTooltip { Text(label) } },
                state = rememberTooltipState(),
                enableUserInput = enabled,
            ) {
                TriStateCheckbox(
                    state = selection,
                    onClick = onToggleAll,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = label },
                    enabled = enabled,
                    colors = CheckboxDefaults.colors(uncheckedColor = MaterialTheme.colorScheme.primary),
                )
            }
        }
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
            Button(
                onClick = viewModel::downloadSelection,
                enabled = count > 0 && !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    if (count == 0) stringResource(R.string.carousel_save_selection)
                    else pluralStringResource(R.plurals.carousel_save_count, count, count),
                )
            }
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
