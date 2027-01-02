package com.instarush.android.ui

import com.instarush.domain.error.AppError
import com.instarush.domain.model.SharedMedia
import com.instarush.domain.port.DownloadUiState

internal data class CarouselSelectionState(
    val enabled: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val results: Map<String, DownloadUiState> = emptyMap(),
    val attemptIds: List<String> = emptyList(),
    val pendingIds: List<String> = emptyList(),
    val activeId: String? = null,
    val progress: DownloadUiState.Running? = null,
    val running: Boolean = false,
    val stopping: Boolean = false,
    val pauseReason: AppError? = null,
) {
    val failedIds: List<String>
        get() = selectedIds.filter { it !in pendingIds && results[it] is DownloadUiState.Failed }

    val savedCount: Int
        get() = selectedIds.count { results[it] is DownloadUiState.Completed }

    fun canSelect(asset: SharedMedia): Boolean =
        asset.candidate != null && results[asset.id] !is DownloadUiState.Completed

    fun exit(): CarouselSelectionState = CarouselSelectionState(results = results)
}
