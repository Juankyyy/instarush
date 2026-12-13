package com.instarush.android.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instarush.android.R
import com.instarush.android.di.BrowserSessionHolder
import com.instarush.domain.model.BrowserPhase
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.port.DownloadUiState
import com.instarush.platform.BrowserSession
import android.graphics.BitmapFactory

/**
 * Pantalla única: bienvenida y navegador son estado, no destinos. Compose
 * solo consume UiState y BrowserSession (para envolver la WebView); no
 * conoce WebView, OkHttp ni MediaStore.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    holder: BrowserSessionHolder,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val session by holder.sessionState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current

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

    BackHandler(enabled = state.phase == BrowserPhase.Browsing) {
        if (!viewModel.onBackPressed()) {
            (context as? Activity)?.finish()
        }
    }

    // imePadding es el mecanismo único de teclado en edge-to-edge; el
    // adjustResize del manifest no añade un segundo desplazamiento en los
    // niveles soportados (a verificar visualmente en emulador, Step 8).
    // Surface raíz: aporta fondo Y color de contenido (onBackground).
    // Sin él, en modo claro la ventana XML (#101510) se transparentaba tras
    // el Column, y en oscuro los textos heredaban el negro por defecto
    // (ambos vistos en capturas del emulador).
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding(),
    ) {
        // Barra superior: identidad + Vista ordenador/móvil + Cuenta.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp),
            )
            TextButton(
                onClick = viewModel::onToggleDesktopMode,
                enabled = state.phase == BrowserPhase.Browsing && !state.clearing,
            ) {
                Text(
                    stringResource(
                        if (state.desktopMode) R.string.mobile_mode else R.string.desktop_mode,
                    ),
                )
            }
            TextButton(
                onClick = viewModel::onAccountPressed,
                enabled = !state.clearing,
            ) {
                Text(stringResource(R.string.account))
            }
        }

        // Barra de direcciones.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.addressText,
                onValueChange = viewModel::onAddressChanged,
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.link_hint)) },
                placeholder = { Text(stringResource(R.string.link_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(
                    onGo = {
                        if (!state.clearing) {
                            viewModel.onOpenLink(state.addressText)
                        }
                        keyboard?.hide()
                    },
                ),
            )
            TextButton(
                onClick = {
                    viewModel.onOpenLink(state.addressText)
                    keyboard?.hide()
                },
                enabled = state.addressText.isNotBlank() && !state.clearing,
            ) {
                Text(stringResource(R.string.open_link))
            }
        }

        if (state.isLoading || state.phase == BrowserPhase.ClearingSession) {
            LinearProgressIndicator(
                progress = { state.progress },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Contenido: bienvenida o WebView.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (state.phase) {
                BrowserPhase.Welcome -> WelcomeContent(
                    onOpenInstagram = viewModel::onOpenInstagramHome,
                )
                BrowserPhase.Browsing, BrowserPhase.ClearingSession -> {
                    val currentSession = session
                    if (currentSession != null) {
                        WebViewHost(session = currentSession, modifier = Modifier.fillMaxSize())
                    } else {
                        WelcomeContent(onOpenInstagram = viewModel::onOpenInstagramHome)
                    }
                    if (state.phase == BrowserPhase.ClearingSession) {
                        Text(
                            text = stringResource(R.string.clearing_session),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        // Barra de estado y acciones.
        Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                Text(
                    text = stringResource(state.displayedMessage.toStringRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                DownloadProgressLine(state = state)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.lastSavedUri != null) {
                        TextButton(onClick = viewModel::onViewSavedFile) {
                            Text(stringResource(R.string.view_file))
                        }
                    }
                    if (state.isDownloading) {
                        TextButton(onClick = viewModel::onCancelDownload) {
                            Text(stringResource(R.string.cancel_download))
                        }
                    } else if (state.phase == BrowserPhase.Browsing) {
                        Button(
                            onClick = viewModel::onDetectPressed,
                            enabled = state.detectEnabled,
                        ) {
                            Text(stringResource(R.string.detect))
                        }
                    }
                }
            }
        }
    }
    } // Surface raíz

    state.candidate?.let { candidate ->
        ConfirmSaveDialog(
            candidate = candidate,
            previewPng = state.candidatePreviewPng,
            onConfirm = viewModel::onConfirmSave,
            onCancel = viewModel::onCancelConfirmation,
        )
    }

    if (state.accountOpen) {
        AccountSheet(
            hasLastLink = state.lastLink != null,
            onSignIn = viewModel::onSignInPressed,
            onReopen = viewModel::onReopenLastPressed,
            onSignOut = viewModel::onSignOutPressed,
            onDismiss = viewModel::onDismissAccount,
        )
    }

    if (state.confirmClearOpen) {
        AlertDialog(
            onDismissRequest = viewModel::onDismissSignOut,
            title = { Text(stringResource(R.string.sign_out)) },
            text = { Text(stringResource(R.string.sign_out_body)) },
            confirmButton = {
                Button(onClick = viewModel::onConfirmSignOut) {
                    Text(stringResource(R.string.clear))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::onDismissSignOut) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun WebViewHost(session: BrowserSession, modifier: Modifier = Modifier) {
    // Único uso de AndroidView: envolver la WebView creada por la Activity.
    AndroidView(factory = { session.controller.webView }, modifier = modifier)
}

@Composable
private fun WelcomeContent(onOpenInstagram: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.start_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.start_body),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(top = 12.dp),
        )
        Button(
            onClick = onOpenInstagram,
            modifier = Modifier.padding(top = 20.dp),
        ) {
            Text(stringResource(R.string.open_instagram))
        }
    }
}

@Composable
private fun DownloadProgressLine(state: BrowserUiState) {
    val running = state.download as? DownloadUiState.Running ?: return
    val copied = formatBytes(running.bytesCopied)
    val declaredTotal = running.totalBytes
    val label = if (declaredTotal != null) {
        stringResource(R.string.download_progress_of, copied, formatBytes(declaredTotal))
    } else {
        stringResource(R.string.download_progress, copied)
    }
    Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp),
    )
    val total = running.totalBytes
    if (total != null && total > 0L) {
        LinearProgressIndicator(
            progress = { (running.bytesCopied.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
    }
}

@Composable
private fun ConfirmSaveDialog(
    candidate: MediaCandidate,
    previewPng: ByteArray?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val previewBitmap = remember(previewPng) {
        previewPng?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                stringResource(
                    if (candidate.kind == MediaKind.Video) R.string.confirm_video else R.string.confirm_image,
                ),
            )
        },
        text = {
            Column {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.preview_description),
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 210.dp)
                            .padding(bottom = 12.dp),
                    )
                }
                if (candidate.width > 0 && candidate.height > 0) {
                    Text(
                        stringResource(R.string.media_dimensions, candidate.width, candidate.height),
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                if (candidate.hasSeparateAudio) {
                    Text(
                        stringResource(R.string.story_tracks_info),
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                Text(stringResource(R.string.confirm_body))
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountSheet(
    hasLastLink: Boolean,
    onSignIn: () -> Unit,
    onReopen: () -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.account),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            TextButton(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sign_in), modifier = Modifier.fillMaxWidth())
            }
            if (hasLastLink) {
                TextButton(onClick = onReopen, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.reopen), modifier = Modifier.fillMaxWidth())
                }
            }
            TextButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sign_out), modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
