package com.instarush.android.ui

import com.instarush.domain.error.AppError
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.port.DownloadUiState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

internal class CarouselDownloadCoordinator(
    private val startDownload: (DownloadRequest) -> StateFlow<DownloadUiState>?,
) {
    /** A null result means the shared manager did not accept the request. */
    suspend fun download(
        request: DownloadRequest,
        onProgress: (DownloadUiState.Running) -> Unit,
    ): DownloadUiState? {
        val tracked = startDownload(request) ?: return null
        return tracked.first { update ->
            if (update is DownloadUiState.Running) onProgress(update)
            update is DownloadUiState.Completed || update is DownloadUiState.Failed
        }
    }

    fun shouldPause(error: AppError): Boolean = when (error) {
        AppError.RateLimited, AppError.LoginRequired, AppError.ChallengeRequired,
        AppError.GalleryWriteFailed, AppError.DownloadCancelled -> true
        else -> false
    }
}
