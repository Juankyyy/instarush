package com.instarush.android.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.instarush.android.di.BrowserPorts
import com.instarush.domain.error.AppError
import com.instarush.domain.model.BrowserPhase
import com.instarush.domain.model.DetectionResult
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.InstagramCookieSummary
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.PageStatus
import com.instarush.domain.policy.InstagramLinkKind
import com.instarush.domain.policy.InstagramUrlPolicy
import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.DownloadPort
import com.instarush.domain.port.DownloadUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Estado inmutable de la pantalla de navegador (única fuente por pantalla). */
data class BrowserUiState(
    val phase: BrowserPhase = BrowserPhase.Welcome,
    val addressText: String = "",
    val url: String? = null,
    val progress: Float = 0f,
    val pageStatus: PageStatus = PageStatus.ContentIdle,
    val canGoBack: Boolean = false,
    val isLoading: Boolean = false,
    val message: UiMessage = UiMessage.Initial,
    /** Mensaje transitorio con prioridad sobre el derivado de la página. */
    val statusOverride: UiMessage? = null,
    val detecting: Boolean = false,
    /** Footer message to retain while detecting or showing the resulting preview. */
    val detectionStartMessage: UiMessage? = null,
    val candidate: MediaCandidate? = null,
    val candidatePreviewPng: ByteArray? = null,
    val download: DownloadUiState = DownloadUiState.Idle,
    val lastSavedUri: String? = null,
    val lastLink: String? = null,
    val settingsOpen: Boolean = false,
    val instagramCookies: InstagramCookieSummary? = null,
    val confirmClearOpen: Boolean = false,
    val clearing: Boolean = false,
    val isContentPage: Boolean = false,
    /** true mientras la descarga en curso sea de pistas separadas (story). */
    val pendingTracks: Boolean = false,
    /** «Vista ordenador»: current page rendered with a desktop user-agent. */
    val desktopMode: Boolean = false,
) {
    val isDownloading: Boolean get() = download is DownloadUiState.Running

    val pageNavigationEnabled: Boolean
        get() = phase == BrowserPhase.Browsing && url != null &&
            !settingsOpen && !clearing && !detecting && candidate == null

    private val canDetectOnPage: Boolean
        get() = isContentPage || InstagramUrlPolicy.parse(url)?.kind == InstagramLinkKind.Home

    /** Disponibilidad derivada del botón Detectar (no flags independientes). */
    val detectEnabled: Boolean
        get() = phase == BrowserPhase.Browsing &&
            !settingsOpen &&
            !clearing &&
            !detecting &&
            !isDownloading &&
            !isLoading &&
            canDetectOnPage &&
            pageStatus == PageStatus.ContentIdle

    /** Mensaje a mostrar: override > descarga > detección > estado de página. */
    val displayedMessage: UiMessage
        get() = statusOverride ?: when {
            clearing -> UiMessage.ClearingSession
            detecting -> UiMessage.Detecting
            download is DownloadUiState.Running ->
                if (pendingTracks) UiMessage.SavingStoryTracks else UiMessage.Saving
            download is DownloadUiState.Failed -> download.error.toUiMessage()
            download is DownloadUiState.Completed -> UiMessage.Saved
            phase == BrowserPhase.Welcome -> UiMessage.Initial
            else -> pageStatus.toUiMessage(canDetectOnPage)
        }
}

private fun PageStatus.toUiMessage(canDetectOnPage: Boolean): UiMessage = when (this) {
    PageStatus.Loading -> UiMessage.Loading
    PageStatus.LoginNeeded -> UiMessage.LoginNeeded
    PageStatus.Challenge -> UiMessage.Challenge
    PageStatus.RateLimited -> UiMessage.RateLimited
    PageStatus.PageError -> UiMessage.PageError
    PageStatus.OutsideInstagram -> UiMessage.OutsideInstagram
    PageStatus.NoMedia -> UiMessage.NoMedia
    PageStatus.StreamOnly -> UiMessage.StreamOnly
    PageStatus.UnsupportedStream -> UiMessage.UnsupportedStream
    PageStatus.ContentIdle -> if (canDetectOnPage) UiMessage.VisibleReady else UiMessage.OpenItem
}

/** Efectos únicos para la Activity (abrir el archivo en un visor externo). */
sealed interface BrowserUiEffect {
    data class OpenSavedFile(val uri: String) : BrowserUiEffect
}

/**
 * ViewModel sin WebView, Activity, Context ni Resources: recibe puertos del
 * dominio y un SavedStateHandle. Los eventos suben; el UiState baja.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModel(
    private val sessions: StateFlow<BrowserPorts?>,
    private val downloadPort: DownloadPort,
    private val logger: AppLogger,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        BrowserUiState(
            lastSavedUri = savedStateHandle[KEY_LAST_SAVED],
            lastLink = savedStateHandle[KEY_LAST_LINK],
        ),
    )
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val effects = Channel<BrowserUiEffect>(Channel.BUFFERED)
    val effectFlow: Flow<BrowserUiEffect> = effects.receiveAsFlow()

    @Volatile
    private var addressEdited = false

    @Volatile
    private var pendingShareLink: String? = null

    /** Generación del borrado en curso: solo la última puede tocar el estado. */
    private val eraseGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * Tras cerrar un borrado, el primer terminal de descarga que llegue es el
     * inducido por el propio cancel() del sign-out: se consume sin aplicar
     * (no debe resucitar un Failed/Completed sobre la bienvenida). Una
     * descarga nueva iniciada después limpia la marca al confirmar.
     */
    @Volatile
    private var suppressStaleTerminal: Boolean = false

    @Volatile
    private var lastPorts: BrowserPorts? = null

    init {
        // Colector dedicado de cambio de sesión: dueño único de lastPorts.
        // Si la sesión cambia durante el borrado (rotación), re-ejecuta el
        // borrado contra los puertos nuevos, sin depender de que el stream
        // de snapshots supere distinctUntilChanged (que puede suprimir una
        // emisión idéntica y dejar clearing pegado).
        viewModelScope.launch {
            sessions.collect { ports ->
                if (ports != null && ports !== lastPorts) {
                    val previous = lastPorts
                    lastPorts = ports
                    // A fresh session (rotation) starts in mobile mode: reapply
                    // desktop mode (and reload what it restored) if it was on.
                    // Never during a session erase: that reload would revive
                    // the page the user just asked to erase.
                    if (_uiState.value.desktopMode && !_uiState.value.clearing) {
                        ports.browser.setDesktopMode(true)
                        ports.browser.reload()
                    }
                    if (previous != null && _uiState.value.clearing) {
                        performErase(ports)
                    }
                    if (_uiState.value.settingsOpen) refreshInstagramCookies()
                }
            }
        }

        // Instantáneas de navegación de la sesión actual (sobrevive a rotación:
        // al cambiar de sesión se resuscribe a la nueva WebView).
        viewModelScope.launch {
            sessions
                .flatMapLatest { ports ->
                    if (ports == null) {
                        flowOf(null)
                    } else {
                        ports.browser.snapshot
                    }
                }
                .distinctUntilChanged()
                .collect { snapshot ->
                    if (snapshot == null) return@collect
                    val ports = sessions.value ?: return@collect
                    val previousUrl = _uiState.value.url
                    // Incluye la transición null -> primera URL (p. ej. tras
                    // borrar la sesión): también consume override y terminal.
                    val urlChanged = snapshot.url != null && snapshot.url != previousUrl
                    if (urlChanged) {
                        addressEdited = false
                    }
                    val content = InstagramUrlPolicy.isContent(snapshot.url)
                    val canonical = snapshot.url?.let { InstagramUrlPolicy.extractCanonical(it) }
                    if (content && canonical != null) {
                        savedStateHandle[KEY_LAST_LINK] = canonical
                    }
                    _uiState.update { state ->
                        // Al navegar caducan el mensaje transitorio y el estado
                        // terminal de descarga (Completed/Failed no secuestran
                        // el estado de la página siguiente).
                        val resetTerminalDownload = urlChanged &&
                            (state.download is DownloadUiState.Completed || state.download is DownloadUiState.Failed)
                        state.copy(
                            url = snapshot.url,
                            progress = snapshot.loadProgress,
                            pageStatus = snapshot.pageStatus,
                            canGoBack = snapshot.canGoBack,
                            isLoading = snapshot.isLoading,
                            isContentPage = content,
                            statusOverride = if (urlChanged) null else state.statusOverride,
                            download = if (resetTerminalDownload) DownloadUiState.Idle else state.download,
                            pendingTracks = if (resetTerminalDownload) false else state.pendingTracks,
                            lastLink = if (content && canonical != null) canonical else state.lastLink,
                            addressText = if (addressEdited) state.addressText else (canonical ?: state.addressText),
                            phase = if (snapshot.url != null && state.phase == BrowserPhase.Welcome) {
                                BrowserPhase.Browsing
                            } else {
                                state.phase
                            },
                        )
                    }
                    // Enlace compartido que llegó antes de que existiera sesión.
                    pendingShareLink?.let { link ->
                        pendingShareLink = null
                        loadLink(link, ports)
                    }
                }
        }

        viewModelScope.launch {
            downloadPort.state.collect { downloadState ->
                val isTerminal = downloadState is DownloadUiState.Completed || downloadState is DownloadUiState.Failed
                if (suppressStaleTerminal) {
                    if (isTerminal) {
                        // Terminal obsoleto del cancel() del sign-out: se
                        // consume y se resetea también un Running tardío que
                        // hubiera podido colarse (nunca debe quedar pegado).
                        suppressStaleTerminal = false
                        _uiState.update {
                            it.copy(download = DownloadUiState.Idle, pendingTracks = false)
                        }
                    }
                    // Running tardío tras el borrado: se descarta sin aplicar;
                    // la marca sigue hasta que llegue el terminal obsoleto.
                    return@collect
                }
                _uiState.update { state ->
                    val saved = (downloadState as? DownloadUiState.Completed)?.savedUri
                    if (saved != null) {
                        savedStateHandle[KEY_LAST_SAVED] = saved
                    }
                    state.copy(
                        download = downloadState,
                        lastSavedUri = saved ?: state.lastSavedUri,
                        // Un Failed tardío inducido por el propio sign-out (que
                        // cancela la descarga) no debe borrar el SignedOut.
                        statusOverride = if (downloadState is DownloadUiState.Failed &&
                            state.statusOverride !in setOf(UiMessage.SignedOut, UiMessage.SignedOutLegacy)
                        ) {
                            null
                        } else {
                            state.statusOverride
                        },
                    )
                }
            }
        }
    }

    // -- Eventos de UI -------------------------------------------------------

    fun onShareText(text: String?) {
        if (_uiState.value.clearing) return
        val canonical = InstagramUrlPolicy.extractCanonical(text) ?: return
        onDismissSettings()
        val ports = sessions.value
        if (ports == null) {
            pendingShareLink = canonical
        } else {
            loadLink(canonical, ports)
        }
    }

    fun onAddressChanged(text: String) {
        addressEdited = true
        _uiState.update { it.copy(addressText = text, statusOverride = null) }
    }

    fun onOpenLink(text: String) {
        if (_uiState.value.clearing || _uiState.value.settingsOpen) return
        val canonical = InstagramUrlPolicy.extractCanonical(text)
        if (canonical == null) {
            _uiState.update { it.copy(statusOverride = UiMessage.InvalidLink) }
            return
        }
        val ports = sessions.value
        if (ports == null) {
            pendingShareLink = canonical
            _uiState.update { it.copy(phase = BrowserPhase.Browsing, addressText = canonical) }
            return
        }
        loadLink(canonical, ports)
    }

    fun onOpenInstagramHome() {
        val ports = sessions.value ?: return
        loadLink(InstagramUrlPolicy.HOME, ports)
    }

    /** Devuelve true si el retroceso lo consumió el historial del WebView. */
    fun onBackPressed(): Boolean {
        val ports = sessions.value ?: return false
        if (_uiState.value.phase != BrowserPhase.Browsing) return false
        return ports.browser.goBack()
    }

    fun onPageBackPressed() {
        val state = _uiState.value
        if (state.pageNavigationEnabled && state.canGoBack) onBackPressed()
    }

    fun onReloadPressed() {
        if (_uiState.value.pageNavigationEnabled) sessions.value?.browser?.reload()
    }

    fun onDetectPressed() {
        val ports = sessions.value ?: return
        val state = _uiState.value
        if (!state.detectEnabled) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(detecting = true, detectionStartMessage = it.displayedMessage, statusOverride = null)
            }
            val startedAt = System.nanoTime()
            val result = try {
                ports.detector.detect()
            } catch (error: CancellationException) {
                _uiState.update { it.copy(detecting = false) }
                throw error
            } catch (error: Exception) {
                // WebView destruida a mitad de detección, etc.: degradar a
                // NoMedia accionable en vez de dejar la UI bloqueada/crashear.
                logger.error(AppError.Unknown("detect failed"), error.message)
                _uiState.update { it.copy(detecting = false, statusOverride = UiMessage.NoMedia) }
                return@launch
            }
            logger.event(
                "detect.ui",
                durationMs = (System.nanoTime() - startedAt) / 1_000_000L,
                attributes = mapOf("result" to result.javaClass.simpleName),
            )
            when (result) {
                is DetectionResult.Ready -> {
                    val candidate = result.candidate
                    _uiState.update {
                        it.copy(
                            detecting = false,
                            candidate = candidate,
                            candidatePreviewPng = null,
                        )
                    }
                    // Preview solo para imágenes con región visible; si la
                    // captura falla, la confirmación sigue sin preview.
                    val region = candidate.region
                    if (candidate.kind == MediaKind.Image && region != null) {
                        val png = try {
                            ports.preview.capture(region)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            logger.error(AppError.Unknown("preview failed"), error.message)
                            null
                        }
                        _uiState.update { current ->
                            if (current.candidate == candidate) {
                                current.copy(candidatePreviewPng = png)
                            } else {
                                current
                            }
                        }
                    }
                }
                DetectionResult.LoginRequired ->
                    _uiState.update { it.copy(detecting = false, statusOverride = UiMessage.LoginNeeded) }
                DetectionResult.StreamOnly ->
                    _uiState.update { it.copy(detecting = false, statusOverride = UiMessage.StreamOnly) }
                DetectionResult.UnsupportedStream ->
                    _uiState.update { it.copy(detecting = false, statusOverride = UiMessage.UnsupportedStream) }
                DetectionResult.PageChanged ->
                    _uiState.update { it.copy(detecting = false, statusOverride = UiMessage.PageChanged) }
                DetectionResult.NoMedia ->
                    _uiState.update { it.copy(detecting = false, statusOverride = UiMessage.NoMedia) }
            }
        }
    }

    fun onConfirmSave(asFrame: Boolean = false) {
        val candidate = _uiState.value.candidate ?: return
        val request = if (asFrame) candidate.toFrameRequest() ?: return else candidate.toDownloadRequest()
        _uiState.update {
            it.copy(
                candidate = null,
                candidatePreviewPng = null,
                statusOverride = null,
                pendingTracks = request is DownloadRequest.Tracks,
            )
        }
        suppressStaleTerminal = false
        downloadPort.start(request)
    }

    fun onCancelConfirmation() {
        _uiState.update { it.copy(candidate = null, candidatePreviewPng = null) }
    }

    fun onCancelDownload() {
        _uiState.update { it.copy(statusOverride = UiMessage.CancellingDownload) }
        downloadPort.cancel()
    }

    fun onViewSavedFile() {
        val uri = _uiState.value.lastSavedUri ?: return
        viewModelScope.launch { effects.send(BrowserUiEffect.OpenSavedFile(uri)) }
    }

    fun onSavedFileViewerMissing() {
        _uiState.update { it.copy(statusOverride = UiMessage.NoViewer) }
    }

    fun onSettingsPressed() {
        val state = _uiState.value
        if (state.clearing || state.detecting || state.candidate != null) return
        val summary = readInstagramCookies()
        _uiState.update { it.copy(settingsOpen = true, instagramCookies = summary) }
    }

    fun refreshInstagramCookies() {
        if (!_uiState.value.settingsOpen) return
        val summary = readInstagramCookies()
        _uiState.update { it.copy(instagramCookies = summary) }
    }

    private fun readInstagramCookies(): InstagramCookieSummary? {
        return try {
            sessions.value?.instagramSession?.cookieSummary()
        } catch (_: RuntimeException) {
            null
        }
    }

    fun onDismissSettings() {
        _uiState.update { it.copy(settingsOpen = false, instagramCookies = null) }
    }

    /** Toggles desktop rendering of the current page and reloads it. */
    fun onToggleDesktopMode() {
        val state = _uiState.value
        if (state.clearing || state.phase != BrowserPhase.Browsing) return
        val ports = sessions.value ?: return
        val next = !state.desktopMode
        _uiState.update { it.copy(desktopMode = next) }
        ports.browser.setDesktopMode(next)
        ports.browser.reload()
    }

    fun onSignInPressed() {
        onDismissSettings()
        val ports = sessions.value ?: return
        loadLink(InstagramUrlPolicy.LOGIN, ports)
    }

    fun onReopenLastPressed() {
        onDismissSettings()
        val link = _uiState.value.lastLink ?: return
        val ports = sessions.value ?: return
        loadLink(link, ports)
    }

    fun onSignOutPressed() {
        _uiState.update { it.copy(confirmClearOpen = true) }
    }

    fun onDismissSignOut() {
        _uiState.update { it.copy(confirmClearOpen = false) }
    }

    fun onConfirmSignOut() {
        val ports = sessions.value ?: return
        _uiState.update {
            it.copy(
                settingsOpen = false,
                confirmClearOpen = false,
                clearing = true,
                phase = BrowserPhase.ClearingSession,
            )
        }
        downloadPort.cancel()
        performErase(ports)
    }

    /**
     * Ejecuta el borrado contra [ports]. Si la sesión cambia durante el
     * borrado (rotación), el colector vuelve a llamarla con los puertos
     * nuevos; la generación garantiza que solo la última toca el estado.
     */
    private fun performErase(ports: BrowserPorts) {
        val generation = eraseGeneration.incrementAndGet()
        viewModelScope.launch {
            val complete = try {
                ports.eraser.erase()
            } catch (error: CancellationException) {
                if (generation == eraseGeneration.get()) {
                    _uiState.update { it.copy(clearing = false) }
                }
                throw error
            } catch (error: Exception) {
                logger.error(AppError.Unknown("erase failed"), error.message)
                false
            }
            if (generation != eraseGeneration.get()) return@launch
            suppressStaleTerminal = true
            savedStateHandle[KEY_LAST_LINK] = null
            // Desktop mode does not survive a session erase.
            ports.browser.setDesktopMode(false)
            _uiState.update {
                it.copy(
                    clearing = false,
                    desktopMode = false,
                    phase = BrowserPhase.Welcome,
                    settingsOpen = false,
                    instagramCookies = null,
                    candidate = null,
                    candidatePreviewPng = null,
                    lastLink = null,
                    addressText = "",
                    url = null,
                    isContentPage = false,
                    // El terminal de descarga no sobrevive al borrado.
                    download = DownloadUiState.Idle,
                    pendingTracks = false,
                    statusOverride = if (complete) UiMessage.SignedOut else UiMessage.SignedOutLegacy,
                )
            }
        }
    }

    fun onWelcomeAgain() {
        _uiState.update {
            it.copy(phase = BrowserPhase.Welcome, statusOverride = UiMessage.Initial)
        }
    }

    // -- Internos ------------------------------------------------------------

    private fun loadLink(canonical: String, ports: BrowserPorts) {
        if (_uiState.value.clearing) return
        addressEdited = false
        savedStateHandle[KEY_LAST_LINK] = canonical
        _uiState.update {
            it.copy(
                phase = BrowserPhase.Browsing,
                addressText = canonical,
                statusOverride = null,
                lastLink = canonical,
            )
        }
        ports.browser.load(canonical)
    }

    companion object {
        private const val KEY_LAST_LINK = "lastLink"
        private const val KEY_LAST_SAVED = "lastSaved"
    }
}
