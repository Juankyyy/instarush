package com.instarush.android.ui

import androidx.annotation.StringRes
import com.instarush.android.R
import com.instarush.domain.error.AppError

/** Mensajes de estado persistentes de la pantalla (nunca toasts como único canal). */
enum class UiMessage {
    Initial,
    Loading,
    VisibleReady,
    OpenItem,
    LoginNeeded,
    Challenge,
    RateLimited,
    PageError,
    OutsideInstagram,
    NoMedia,
    StreamOnly,
    UnsupportedStream,
    Detecting,
    PageChanged,
    InvalidLink,
    Saving,
    SavingStoryTracks,
    CancellingDownload,
    Saved,
    DownloadCancelled,
    DownloadTimeout,
    FileTooLarge,
    FileUnavailable,
    FileFormat,
    FrameExtractionFailed,
    SaveFailed,
    SignedOut,
    SignedOutLegacy,
    NoViewer,
    ClearingSession,
}

/** Mapeo error de dominio → mensaje de UI (solo en esta capa). */
fun AppError.toUiMessage(): UiMessage = when (this) {
    AppError.InvalidLink -> UiMessage.InvalidLink
    AppError.OutsideInstagram -> UiMessage.OutsideInstagram
    AppError.LoginRequired -> UiMessage.LoginNeeded
    AppError.ChallengeRequired -> UiMessage.Challenge
    AppError.RateLimited -> UiMessage.RateLimited
    AppError.PageLoadFailed -> UiMessage.PageError
    AppError.MediaNotFound -> UiMessage.NoMedia
    AppError.StreamOnly -> UiMessage.StreamOnly
    AppError.UnsupportedStream -> UiMessage.UnsupportedStream
    AppError.InvalidMediaFormat -> UiMessage.FileFormat
    AppError.MediaUnavailable -> UiMessage.FileUnavailable
    is AppError.MediaTooLarge -> UiMessage.FileTooLarge
    AppError.IncompleteDownload -> UiMessage.SaveFailed
    AppError.DownloadCancelled -> UiMessage.DownloadCancelled
    AppError.DownloadTimeout -> UiMessage.DownloadTimeout
    AppError.TrackMuxUnsupported -> UiMessage.UnsupportedStream
    AppError.FrameExtractionFailed -> UiMessage.FrameExtractionFailed
    AppError.GalleryWriteFailed -> UiMessage.SaveFailed
    AppError.NoViewerAvailable -> UiMessage.NoViewer
    is AppError.Unknown -> UiMessage.SaveFailed
}

@StringRes
fun UiMessage.toStringRes(): Int = when (this) {
    UiMessage.Initial -> R.string.initial_status
    UiMessage.Loading -> R.string.loading
    UiMessage.VisibleReady -> R.string.visible_status
    UiMessage.OpenItem -> R.string.open_item
    UiMessage.LoginNeeded -> R.string.login_needed
    UiMessage.Challenge -> R.string.challenge
    UiMessage.RateLimited -> R.string.rate_limit
    UiMessage.PageError -> R.string.page_error
    UiMessage.OutsideInstagram -> R.string.outside_instagram
    UiMessage.NoMedia -> R.string.no_media
    UiMessage.StreamOnly -> R.string.stream_only
    UiMessage.UnsupportedStream -> R.string.unsupported_stream
    UiMessage.Detecting -> R.string.detecting
    UiMessage.PageChanged -> R.string.page_changed
    UiMessage.InvalidLink -> R.string.invalid_link
    UiMessage.Saving -> R.string.saving
    UiMessage.SavingStoryTracks -> R.string.saving_story_tracks
    UiMessage.CancellingDownload -> R.string.cancelling_download
    UiMessage.Saved -> R.string.saved
    UiMessage.DownloadCancelled -> R.string.download_cancelled
    UiMessage.DownloadTimeout -> R.string.download_timeout
    UiMessage.FileTooLarge -> R.string.file_too_large
    UiMessage.FileUnavailable -> R.string.file_unavailable
    UiMessage.FileFormat -> R.string.file_format
    UiMessage.FrameExtractionFailed -> R.string.frame_extraction_failed
    UiMessage.SaveFailed -> R.string.save_failed
    UiMessage.SignedOut -> R.string.signed_out
    UiMessage.SignedOutLegacy -> R.string.signed_out_legacy
    UiMessage.NoViewer -> R.string.no_viewer
    UiMessage.ClearingSession -> R.string.clearing_session
}

/** Formats transfer sizes using the current display locale. */
fun formatBytes(bytes: Long, locale: java.util.Locale): String {
    if (bytes < 1024L) return "$bytes B"
    val units = listOf("KB", "MB", "GB")
    var value = bytes.toDouble()
    var unitIndex = -1
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return "%.1f %s".format(locale, value, units[unitIndex])
}
