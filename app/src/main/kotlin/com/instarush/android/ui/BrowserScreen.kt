package com.instarush.android.ui

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instarush.android.R
import com.instarush.android.di.BrowserSessionHolder
import com.instarush.domain.model.BrowserPhase
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.MediaSizePort
import com.instarush.platform.BrowserSession

@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    holder: BrowserSessionHolder,
    modifier: Modifier = Modifier,
    mediaSize: MediaSizePort? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val session by holder.sessionState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshInstagramCookies() }

    LaunchedEffect(viewModel) {
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is BrowserUiEffect.OpenSavedFile -> {
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(effect.uri))
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(intent)
                    } catch (_: android.content.ActivityNotFoundException) {
                        viewModel.onSavedFileViewerMissing()
                    }
                }
            }
        }
    }

    BackHandler(enabled = state.settingsOpen || state.phase == BrowserPhase.Browsing) {
        if (state.settingsOpen) {
            viewModel.onDismissSettings()
        } else if (!viewModel.onBackPressed()) {
            (context as? Activity)?.finish()
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .imePadding(),
        ) {
            val browserAccessibility = if (state.settingsOpen) {
                Modifier.clearAndSetSemantics { hideFromAccessibility() }
            } else {
                Modifier
            }
            BrowserContent(
                state = state,
                session = session,
                viewModel = viewModel,
                modifier = Modifier.fillMaxSize().then(browserAccessibility).layout { measurable, constraints ->
                    // Keep the browser measured and mounted, but remove it from hit testing and focus traversal.
                    val browser = measurable.measure(constraints)
                    layout(browser.width, browser.height) {
                        if (!state.settingsOpen) browser.placeRelative(0, 0)
                    }
                },
            )
            if (state.settingsOpen) {
                SettingsScreen(
                    state = state,
                    onBack = viewModel::onDismissSettings,
                    onDesktopMode = viewModel::onToggleDesktopMode,
                    onReopen = viewModel::onReopenLastPressed,
                    onSignIn = viewModel::onSignInPressed,
                    onSignOut = viewModel::onSignOutPressed,
                )
            }
        }
    }

    state.candidate?.let { candidate ->
        ConfirmSaveDialog(
            candidate = candidate,
            mediaSize = mediaSize,
            previewPng = state.candidatePreviewPng,
            onConfirm = { viewModel.onConfirmSave() },
            onSaveFrame = { viewModel.onConfirmSave(asFrame = true) },
            onCancel = viewModel::onCancelConfirmation,
        )
    }

    if (state.confirmClearOpen) {
        AlertDialog(
            onDismissRequest = viewModel::onDismissSignOut,
            title = {
                val title = if (state.instagramCookies != null) R.string.sign_out_title
                else R.string.clear_browser_data_title
                Text(stringResource(title))
            },
            text = { Text(stringResource(R.string.sign_out_body)) },
            confirmButton = {
                TextButton(onClick = viewModel::onConfirmSignOut) {
                    Text(stringResource(R.string.clear), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::onDismissSignOut) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun BrowserContent(
    state: BrowserUiState,
    session: BrowserSession?,
    viewModel: BrowserViewModel,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val dismissEditor: () -> Unit = {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    val openSettings = {
        dismissEditor()
        viewModel.onSettingsPressed()
    }
    val openLink = {
        viewModel.onOpenLink(state.addressText)
        dismissEditor()
    }
    val browserInteractive = !state.settingsOpen && !state.clearing
    val settingsEnabled = browserInteractive && !state.detecting && state.candidate == null

    Column(modifier = modifier) {
        if (state.phase == BrowserPhase.Welcome) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(R.drawable.instarush_logo),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)),
                )
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                SettingsButton(onClick = openSettings, enabled = settingsEnabled)
            }
            WelcomeContent(
                state = state,
                onOpenInstagram = viewModel::onOpenInstagramHome,
                onAddressChanged = viewModel::onAddressChanged,
                onOpenLink = openLink,
                onViewSaved = viewModel::onViewSavedFile,
                enabled = browserInteractive,
                modifier = Modifier.weight(1f),
            )
        } else {
            Box {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AddressBar(
                        text = state.addressText,
                        enabled = browserInteractive,
                        onChange = viewModel::onAddressChanged,
                        onOpen = openLink,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.phase == BrowserPhase.Browsing && state.url != null) {
                        IconButton(
                            onClick = {
                                dismissEditor()
                                viewModel.onPageBackPressed()
                            },
                            enabled = state.pageNavigationEnabled && state.canGoBack,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_back),
                                contentDescription = stringResource(R.string.browser_back),
                            )
                        }
                        IconButton(
                            onClick = {
                                dismissEditor()
                                viewModel.onReloadPressed()
                            },
                            enabled = state.pageNavigationEnabled,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_reload),
                                contentDescription = stringResource(R.string.reload_page),
                            )
                        }
                    }
                    SettingsButton(onClick = openSettings, enabled = settingsEnabled)
                }
                if (state.isLoading) {
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter),
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (session != null) {
                    AndroidView(
                        factory = { session.controller.webView },
                        update = { webView ->
                            if (state.settingsOpen) {
                                webView.clearFocus()
                                webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                webView.visibility = View.INVISIBLE
                            } else {
                                webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                                webView.visibility = View.VISIBLE
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            // Let editing use the available space. Only detect once the keyboard has left the viewport.
            if (!imeVisible || state.clearing || state.detecting || state.candidate != null) {
                BrowserActions(
                    state = state,
                    onDetect = viewModel::onDetectPressed,
                    onCancel = viewModel::onCancelDownload,
                    onViewSaved = viewModel::onViewSavedFile,
                )
            }
        }
    }
}

@Composable
private fun SettingsButton(onClick: () -> Unit, enabled: Boolean) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            painter = painterResource(R.drawable.ic_settings),
            contentDescription = stringResource(R.string.settings),
        )
    }
}

@Composable
private fun AddressBar(
    text: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hint = stringResource(R.string.link_hint)
    val canOpen = enabled && text.isNotBlank()
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(16.dp)) {
        BasicTextField(
            value = text,
            onValueChange = onChange,
            enabled = enabled,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (canOpen) onOpen() }),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
            decorationBox = { field ->
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(hint, style = MaterialTheme.typography.bodyMedium)
                    }
                    field()
                }
            },
        )
    }
}

@Composable
private fun WelcomeContent(
    state: BrowserUiState,
    onOpenInstagram: () -> Unit,
    onAddressChanged: (String) -> Unit,
    onOpenLink: () -> Unit,
    onViewSaved: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_download),
                            contentDescription = null,
                            modifier = Modifier.padding(10.dp).size(24.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.start_title),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(stringResource(R.string.start_body), style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onOpenInstagram, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.open_instagram))
                    }
                }
            }
            AddressBar(
                text = state.addressText,
                enabled = enabled,
                onChange = onAddressChanged,
                onOpen = onOpenLink,
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(top = 16.dp),
            )
            Column(modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(top = 8.dp)) {
                StatusMessage(state.displayedMessage)
                if (state.lastSavedUri != null) {
                    TextButton(onClick = onViewSaved, enabled = enabled) { Text(stringResource(R.string.view_file)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowserActions(
    state: BrowserUiState,
    onDetect: () -> Unit,
    onCancel: () -> Unit,
    onViewSaved: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        // Keep the viewport stable until detection and preview capture have finished.
        val message = if (state.detecting || state.candidate != null) {
            state.detectionStartMessage ?: state.displayedMessage
        } else {
            state.displayedMessage
        }
        val running = state.download as? DownloadUiState.Running
        val savedBytes = (state.download as? DownloadUiState.Completed)?.savedBytes
        if (running != null && !state.clearing) {
            if (running.preparation == null || message == UiMessage.CancellingDownload) StatusMessage(message)
            DownloadProgressLine(running, Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        } else {
            StatusMessage(message, savedBytes)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            if (state.lastSavedUri != null && !state.clearing) {
                TextButton(onClick = onViewSaved, enabled = !state.settingsOpen) {
                    Text(stringResource(R.string.view_file))
                }
            }
            if (state.isDownloading && !state.clearing) {
                TextButton(onClick = onCancel, enabled = !state.settingsOpen) {
                    Text(stringResource(R.string.cancel_download))
                }
            } else if (state.phase == BrowserPhase.Browsing) {
                val detectingLabel = stringResource(R.string.detecting)
                Box {
                    Button(
                        onClick = onDetect,
                        enabled = state.detectEnabled,
                        modifier = Modifier.semantics {
                            if (state.detecting) {
                                stateDescription = detectingLabel
                                liveRegion = LiveRegionMode.Polite
                            }
                        },
                    ) {
                        Text(stringResource(R.string.detect))
                    }
                    if (state.detecting) {
                        LinearProgressIndicator(
                            modifier = Modifier.align(Alignment.BottomCenter).size(width = 32.dp, height = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusMessage(message: UiMessage, savedBytes: Long? = null) {
    if (message == UiMessage.Initial || message == UiMessage.VisibleReady || message == UiMessage.Loading) return
    Text(
        text = if (message == UiMessage.Saved && savedBytes != null) {
            stringResource(R.string.saved_with_size, localizedBytes(savedBytes))
        } else {
            stringResource(message.toStringRes())
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun ConfirmSaveDialog(
    candidate: MediaCandidate,
    mediaSize: MediaSizePort?,
    previewPng: ByteArray?,
    onConfirm: () -> Unit,
    onSaveFrame: () -> Unit,
    onCancel: () -> Unit,
) {
    val video = candidate.kind == MediaKind.Video
    val previewBitmap = remember(previewPng) {
        previewPng?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                stringResource(
                    if (video) R.string.confirm_video else R.string.confirm_image,
                ),
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.preview_description),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 12.dp)
                            .heightIn(max = 210.dp)
                            .aspectRatio(previewBitmap.width.toFloat() / previewBitmap.height),
                    )
                }
                MediaDownloadDetails(candidate, mediaSize, Modifier.padding(bottom = 8.dp))
                if (candidate.hasSeparateAudio) {
                    Text(
                        stringResource(R.string.video_tracks_info),
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                Text(stringResource(R.string.confirm_body))
                if (video) {
                    OutlinedButton(
                        onClick = onSaveFrame,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) {
                        Text(stringResource(R.string.save_video_frame))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(stringResource(if (video) R.string.save_video else R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        },
    )
}
