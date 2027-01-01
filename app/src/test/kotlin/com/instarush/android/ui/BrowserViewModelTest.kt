package com.instarush.android.ui

import androidx.lifecycle.SavedStateHandle
import com.instarush.android.di.BrowserPorts
import com.instarush.domain.model.BrowserSnapshot
import com.instarush.domain.model.DetectionResult
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.InstagramCookieSummary
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.PageStatus
import com.instarush.domain.model.VisibleRegion
import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.BrowserPort
import com.instarush.domain.port.DownloadPort
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.MediaDetectorPort
import com.instarush.domain.port.PreviewCapturePort
import com.instarush.domain.port.SessionEraserPort
import com.instarush.domain.error.AppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private object NoopLogger : AppLogger {
        override fun event(name: String, durationMs: Long?, attributes: Map<String, String>) = Unit
        override fun error(error: AppError, detail: String?) = Unit
    }

    private class FakeBrowser : BrowserPort {
        private val _snapshot = MutableStateFlow(BrowserSnapshot())
        override val snapshot: StateFlow<BrowserSnapshot> = _snapshot.asStateFlow()
        val loaded = mutableListOf<String>()
        var backResult = false
        var goBackCalls = 0
        var reloadCalls = 0
        var desktopModeEnabled = false
        val desktopModeCalls = mutableListOf<Boolean>()

        override fun load(url: String) {
            loaded.add(url)
            _snapshot.value = BrowserSnapshot(url = url, pageStatus = PageStatus.ContentIdle, progress = 100)
        }

        override fun goBack(): Boolean {
            goBackCalls++
            return backResult
        }

        override fun reload() {
            reloadCalls++
        }

        override fun setDesktopMode(enabled: Boolean) {
            desktopModeEnabled = enabled
            desktopModeCalls.add(enabled)
        }

        override fun saveState(): Any? = null
        override fun restoreState(state: Any?): Boolean = false
        override fun pause() = Unit
        override fun resume() = Unit
        override fun destroy() = Unit

        fun emit(snapshot: BrowserSnapshot) {
            _snapshot.value = snapshot
        }
    }

    private class FakeDetector(var result: DetectionResult = DetectionResult.NoMedia) : MediaDetectorPort {
        var calls = 0
        override suspend fun detect(): DetectionResult {
            calls++
            return result
        }
    }

    private class FakeEraser(var complete: Boolean = true) : SessionEraserPort {
        var calls = 0
        var gate: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
        override suspend fun erase(): Boolean {
            calls++
            gate?.await()?.let { return it }
            return complete
        }
    }

    private class FakePreview(var png: ByteArray? = byteArrayOf(1, 2, 3)) : PreviewCapturePort {
        var calls = 0
        override suspend fun capture(region: VisibleRegion): ByteArray? {
            calls++
            return png
        }
    }

    private class FakeDownload : DownloadPort {
        private val _state = MutableStateFlow<DownloadUiState>(DownloadUiState.Idle)
        override val state: StateFlow<DownloadUiState> = _state.asStateFlow()
        override val progress: Flow<Pair<Long, Long?>> = emptyFlow()
        var started: DownloadRequest? = null
        var cancelled = false
        var failWith: AppError? = null

        override fun start(request: DownloadRequest) {
            started = request
            val failure = failWith
            _state.value = if (failure != null) {
                DownloadUiState.Failed(failure)
            } else {
                DownloadUiState.Completed("content://media/external/images/media/42")
            }
        }

        override fun cancel() {
            cancelled = true
        }

        fun emit(state: DownloadUiState) {
            _state.value = state
        }
    }

    private class Harness(
        val browser: FakeBrowser = FakeBrowser(),
        val detector: FakeDetector = FakeDetector(),
        val eraser: FakeEraser = FakeEraser(),
        val preview: FakePreview = FakePreview(),
        val download: FakeDownload = FakeDownload(),
    ) {
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val handle = SavedStateHandle()
        val viewModel: BrowserViewModel

        init {
            sessions.value = BrowserPorts(browser, detector, eraser, preview)
            viewModel = BrowserViewModel(sessions, download, NoopLogger, handle)
        }
    }

    @Test
    fun `valid shared link loads and enters browsing`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onShareText("mira https://www.instagram.com/reel/XYZ123/")
        advanceUntilIdle()
        assertEquals(listOf("https://www.instagram.com/reel/XYZ123/"), h.browser.loaded)
        assertEquals("https://www.instagram.com/reel/XYZ123/", h.viewModel.uiState.value.lastLink)
        assertEquals("https://www.instagram.com/reel/XYZ123/", h.handle["lastLink"])
    }

    @Test
    fun `open instagram home loads home and enters browsing`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onOpenInstagramHome()
        advanceUntilIdle()
        assertEquals(listOf("https://www.instagram.com/"), h.browser.loaded)
        assertEquals(
            com.instarush.domain.model.BrowserPhase.Browsing,
            h.viewModel.uiState.value.phase,
        )
    }

    @Test
    fun `settings refresh reflects changes in the local session`() = runTest(testDispatcher) {
        val h = Harness()
        val signedIn = InstagramCookieSummary(3, 512)
        var summary: InstagramCookieSummary? = signedIn
        h.sessions.value = h.sessions.value!!.copy(instagramSession = { summary })
        advanceUntilIdle()

        h.viewModel.onSettingsPressed()
        assertEquals(signedIn, h.viewModel.uiState.value.instagramCookies)

        summary = null
        h.viewModel.refreshInstagramCookies()
        assertNull(h.viewModel.uiState.value.instagramCookies)
    }

    @Test
    fun `sign in from settings loads login and returns to the browser`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onSettingsPressed()
        assertTrue(h.viewModel.uiState.value.settingsOpen)
        h.viewModel.onSignInPressed()
        advanceUntilIdle()
        assertFalse(h.viewModel.uiState.value.settingsOpen)
        assertEquals(listOf("https://www.instagram.com/accounts/login/"), h.browser.loaded)
        assertEquals(
            com.instarush.domain.model.BrowserPhase.Browsing,
            h.viewModel.uiState.value.phase,
        )
    }

    @Test
    fun `dismissing the erase confirmation and settings does not navigate or reload`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onOpenInstagramHome()
        advanceUntilIdle()

        h.viewModel.onSettingsPressed()
        assertFalse(h.viewModel.uiState.value.detectEnabled)
        h.viewModel.onDetectPressed()
        h.viewModel.onOpenLink("https://www.instagram.com/p/ABC123/")
        h.viewModel.onSignOutPressed()
        assertTrue(h.viewModel.uiState.value.confirmClearOpen)
        h.viewModel.onDismissSignOut()
        assertFalse(h.viewModel.uiState.value.confirmClearOpen)
        assertTrue(h.viewModel.uiState.value.settingsOpen)

        h.viewModel.onDismissSettings()
        advanceUntilIdle()
        assertFalse(h.viewModel.uiState.value.settingsOpen)
        assertTrue(h.viewModel.uiState.value.detectEnabled)
        assertEquals(0, h.detector.calls)
        assertEquals(listOf("https://www.instagram.com/"), h.browser.loaded)
        assertEquals(0, h.browser.reloadCalls)
    }

    @Test
    fun `toggle desktop mode applies to browser and reloads current page`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onOpenInstagramHome()
        advanceUntilIdle()

        h.viewModel.onToggleDesktopMode()
        advanceUntilIdle()
        assertTrue(h.viewModel.uiState.value.desktopMode)
        assertEquals(listOf(true), h.browser.desktopModeCalls)
        assertTrue(h.browser.desktopModeEnabled)
        assertEquals(1, h.browser.reloadCalls)

        h.viewModel.onToggleDesktopMode()
        advanceUntilIdle()
        assertFalse(h.viewModel.uiState.value.desktopMode)
        assertEquals(listOf(true, false), h.browser.desktopModeCalls)
        assertEquals(2, h.browser.reloadCalls)
    }

    @Test
    fun `toggle desktop mode ignored on welcome`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onToggleDesktopMode()
        advanceUntilIdle()
        assertFalse(h.viewModel.uiState.value.desktopMode)
        assertTrue(h.browser.desktopModeCalls.isEmpty())
        assertEquals(0, h.browser.reloadCalls)
    }

    @Test
    fun `session swap reapplies desktop mode to the new browser`() = runTest(testDispatcher) {
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val browser1 = FakeBrowser()
        val browser2 = FakeBrowser()
        val ports1 = BrowserPorts(browser1, FakeDetector(), FakeEraser(), FakePreview())
        val ports2 = BrowserPorts(browser2, FakeDetector(), FakeEraser(), FakePreview())
        sessions.value = ports1
        val vm = BrowserViewModel(sessions, FakeDownload(), NoopLogger, SavedStateHandle())
        advanceUntilIdle()
        vm.onOpenInstagramHome()
        advanceUntilIdle()
        vm.onToggleDesktopMode()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopMode)

        // Rotation: the new WebView starts in mobile mode, so the VM reapplies.
        sessions.value = ports2
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopMode)
        assertEquals(listOf(true), browser2.desktopModeCalls)
        assertTrue(browser2.desktopModeEnabled)
        assertEquals(1, browser2.reloadCalls)
    }

    @Test
    fun `sign out resets desktop mode`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onOpenInstagramHome()
        advanceUntilIdle()
        h.viewModel.onToggleDesktopMode()
        advanceUntilIdle()
        assertTrue(h.viewModel.uiState.value.desktopMode)

        h.viewModel.onConfirmSignOut()
        advanceUntilIdle()
        assertFalse(h.viewModel.uiState.value.desktopMode)
        assertEquals(listOf(true, false), h.browser.desktopModeCalls)
    }

    @Test
    fun `toggle desktop mode ignored while clearing`() = runTest(testDispatcher) {
        val h = Harness()
        val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        h.eraser.gate = gate
        advanceUntilIdle()
        h.viewModel.onOpenInstagramHome()
        advanceUntilIdle()
        h.viewModel.onToggleDesktopMode()
        advanceUntilIdle()
        assertTrue(h.viewModel.uiState.value.desktopMode)

        h.viewModel.onConfirmSignOut()
        advanceUntilIdle()
        assertTrue(h.viewModel.uiState.value.clearing)

        h.viewModel.onToggleDesktopMode()
        advanceUntilIdle()
        // Ignored: still on, no extra call to the browser, no extra reload.
        assertTrue(h.viewModel.uiState.value.desktopMode)
        assertEquals(listOf(true), h.browser.desktopModeCalls)
        assertEquals(1, h.browser.reloadCalls)

        gate.complete(true)
        advanceUntilIdle()
        assertFalse(h.viewModel.uiState.value.desktopMode)
        assertEquals(listOf(true, false), h.browser.desktopModeCalls)
    }

    @Test
    fun `swap during erase with desktop on does not reapply desktop mode`() = runTest(testDispatcher) {
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val browser1 = FakeBrowser()
        val browser2 = FakeBrowser()
        val eraser1 = FakeEraser()
        val gate1 = kotlinx.coroutines.CompletableDeferred<Boolean>()
        eraser1.gate = gate1
        val eraser2 = FakeEraser(complete = true)
        val ports1 = BrowserPorts(browser1, FakeDetector(), eraser1, FakePreview())
        val ports2 = BrowserPorts(browser2, FakeDetector(), eraser2, FakePreview())
        sessions.value = ports1
        val vm = BrowserViewModel(sessions, FakeDownload(), NoopLogger, SavedStateHandle())
        advanceUntilIdle()
        vm.onOpenInstagramHome()
        advanceUntilIdle()
        vm.onToggleDesktopMode()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.desktopMode)

        vm.onConfirmSignOut()
        advanceUntilIdle()
        assertEquals(1, eraser1.calls)
        assertTrue(vm.uiState.value.clearing)

        // Rotation mid-erase: the new session must NOT get desktop mode or a
        // reload before its own erase runs.
        sessions.value = null
        sessions.value = ports2
        advanceUntilIdle()
        assertEquals(1, eraser2.calls)
        // No reapply happened: the only call is the erase completion's reset
        // to mobile (false) — never setDesktopMode(true), never a reload.
        assertEquals(listOf(false), browser2.desktopModeCalls)
        assertEquals(0, browser2.reloadCalls)
        assertFalse(vm.uiState.value.desktopMode)
        gate1.complete(true)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.desktopMode)
    }

    @Test
    fun `invalid link shows error and does not load`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onOpenLink("https://evil.com/p/ABC/")
        advanceUntilIdle()
        assertTrue(h.browser.loaded.isEmpty())
        assertEquals(UiMessage.InvalidLink, h.viewModel.uiState.value.displayedMessage)
    }

    @Test
    fun `content snapshot enables detect and remembers last link`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/p/ABC123/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        val state = h.viewModel.uiState.value
        assertTrue(state.isContentPage)
        assertTrue(state.detectEnabled)
        assertEquals("https://www.instagram.com/p/ABC123/", state.lastLink)
        assertEquals(UiMessage.VisibleReady, state.displayedMessage)
    }

    @Test
    fun `home feed enables detection without replacing the last content link`() = runTest(testDispatcher) {
        val h = Harness()
        val post = "https://www.instagram.com/p/ABC123/"
        h.browser.emit(BrowserSnapshot(url = post, progress = 100, pageStatus = PageStatus.ContentIdle))
        advanceUntilIdle()
        h.browser.emit(
            BrowserSnapshot(url = "https://www.instagram.com/", progress = 100, pageStatus = PageStatus.ContentIdle),
        )
        advanceUntilIdle()

        val state = h.viewModel.uiState.value
        assertTrue(state.detectEnabled)
        assertEquals(UiMessage.VisibleReady, state.displayedMessage)
        assertEquals(post, state.lastLink)
        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        assertEquals(1, h.detector.calls)

        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/some.user/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        assertFalse(h.viewModel.uiState.value.detectEnabled)
        assertEquals(UiMessage.OpenItem, h.viewModel.uiState.value.displayedMessage)
    }

    @Test
    fun `detect ready image captures preview and confirm starts single download`() = runTest(testDispatcher) {
        val h = Harness()
        h.detector.result = DetectionResult.Ready(
            MediaCandidate(
                kind = MediaKind.Image,
                url = "https://scontent.cdninstagram.com/photo.jpg",
                width = 1080,
                height = 1350,
                region = VisibleRegion(0.1f, 0.2f, 0.9f, 0.8f),
            ),
        )
        advanceUntilIdle()
        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/p/ABC123/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        val pending = h.viewModel.uiState.value
        assertTrue(pending.candidate != null)
        assertEquals(1, h.preview.calls)
        assertTrue(pending.candidatePreviewPng != null)

        h.viewModel.onConfirmSave()
        advanceUntilIdle()
        val request = h.download.started
        assertTrue(request is DownloadRequest.Single)
        val state = h.viewModel.uiState.value
        assertNull(state.candidate)
        assertEquals("content://media/external/images/media/42", state.lastSavedUri)
    }

    @Test
    fun `detect stream and login map to messages without candidate`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/stories/some.user/123/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        h.detector.result = DetectionResult.StreamOnly
        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        assertEquals(UiMessage.StreamOnly, h.viewModel.uiState.value.displayedMessage)
        assertNull(h.viewModel.uiState.value.candidate)

        h.detector.result = DetectionResult.LoginRequired
        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        assertEquals(UiMessage.LoginNeeded, h.viewModel.uiState.value.displayedMessage)
    }

    @Test
    fun `confirm sign out erases session and returns to welcome`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onShareText("https://www.instagram.com/p/ABC123/")
        advanceUntilIdle()
        assertEquals(1, h.browser.loaded.size)

        h.viewModel.onSignOutPressed()
        assertTrue(h.viewModel.uiState.value.confirmClearOpen)
        h.viewModel.onConfirmSignOut()
        advanceUntilIdle()

        assertEquals(1, h.eraser.calls)
        val state = h.viewModel.uiState.value
        assertEquals(com.instarush.domain.model.BrowserPhase.Welcome, state.phase)
        assertNull(state.lastLink)
        assertEquals(UiMessage.SignedOut, state.displayedMessage)
    }

    @Test
    fun `back delegates to browser history first`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onShareText("https://www.instagram.com/p/ABC123/")
        advanceUntilIdle()
        h.browser.backResult = true
        assertTrue(h.viewModel.onBackPressed())
        assertEquals(1, h.browser.goBackCalls)
        h.browser.backResult = false
        assertFalse(h.viewModel.onBackPressed())
    }

    @Test
    fun `toolbar navigation requires a page and back also requires history`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()

        h.viewModel.onReloadPressed()
        assertEquals(0, h.browser.reloadCalls)

        h.viewModel.onOpenInstagramHome()
        advanceUntilIdle()
        h.viewModel.onPageBackPressed()
        h.viewModel.onReloadPressed()
        assertEquals(0, h.browser.goBackCalls)
        assertEquals(1, h.browser.reloadCalls)

        h.browser.emit(h.browser.snapshot.value.copy(canGoBack = true))
        advanceUntilIdle()
        h.viewModel.onPageBackPressed()
        assertEquals(1, h.browser.goBackCalls)

        h.viewModel.onSettingsPressed()
        h.viewModel.onPageBackPressed()
        h.viewModel.onReloadPressed()
        assertEquals(1, h.browser.goBackCalls)
        assertEquals(1, h.browser.reloadCalls)
    }

    @Test
    fun `cancel download delegates to download port`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onCancelDownload()
        assertTrue(h.download.cancelled)
    }

    @Test
    fun `session swap resubscribes and pending share applies on attach`() = runTest(testDispatcher) {
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val browser1 = FakeBrowser()
        val browser2 = FakeBrowser()
        val ports1 = BrowserPorts(browser1, FakeDetector(), FakeEraser(), FakePreview())
        val ports2 = BrowserPorts(browser2, FakeDetector(), FakeEraser(), FakePreview())
        val vm = BrowserViewModel(sessions, FakeDownload(), NoopLogger, SavedStateHandle())
        advanceUntilIdle()

        // Share antes de que exista sesión: queda pendiente y se aplica al adjuntar.
        vm.onShareText("https://www.instagram.com/p/PEND123/")
        advanceUntilIdle()
        assertTrue(browser1.loaded.isEmpty())

        sessions.value = ports1
        advanceUntilIdle()
        assertEquals(listOf("https://www.instagram.com/p/PEND123/"), browser1.loaded)

        // Rotación: la segunda sesión manda; el snapshot de la primera ya no.
        sessions.value = ports2
        advanceUntilIdle()
        browser2.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/reel/ROTATED/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        browser1.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/p/STALE/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        assertEquals("https://www.instagram.com/reel/ROTATED/", vm.uiState.value.url)
    }

    @Test
    fun `saved state handle prefilled restores last link and saved file`() = runTest(testDispatcher) {
        val handle = SavedStateHandle(
            mapOf(
                "lastLink" to "https://www.instagram.com/p/OLD123/",
                "lastSaved" to "content://media/external/images/media/7",
            ),
        )
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val vm = BrowserViewModel(sessions, FakeDownload(), NoopLogger, handle)
        advanceUntilIdle()
        assertEquals("https://www.instagram.com/p/OLD123/", vm.uiState.value.lastLink)
        assertEquals("content://media/external/images/media/7", vm.uiState.value.lastSavedUri)
    }

    @Test
    fun `navigation clears transient override and terminal download`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/stories/some.user/123/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        h.detector.result = DetectionResult.StreamOnly
        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        assertEquals(UiMessage.StreamOnly, h.viewModel.uiState.value.displayedMessage)

        // Fallo de descarga terminal…
        h.download.failWith = AppError.RateLimited
        h.detector.result = DetectionResult.Ready(
            MediaCandidate(kind = MediaKind.Video, url = "https://scontent.cdninstagram.com/v.mp4"),
        )
        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        h.viewModel.onConfirmSave()
        advanceUntilIdle()
        assertEquals(UiMessage.RateLimited, h.viewModel.uiState.value.displayedMessage)

        // …y navegar a otra página lo consume: vuelve el mensaje de página.
        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/p/NEXT123/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        assertEquals(UiMessage.VisibleReady, h.viewModel.uiState.value.displayedMessage)
        assertEquals(DownloadUiState.Idle, h.viewModel.uiState.value.download)
    }

    @Test
    fun `open link during clearing is ignored`() = runTest(testDispatcher) {
        val h = Harness()
        val gate = kotlinx.coroutines.CompletableDeferred<Boolean>()
        h.eraser.gate = gate
        advanceUntilIdle()
        h.viewModel.onShareText("https://www.instagram.com/p/ABC123/")
        advanceUntilIdle()
        assertEquals(1, h.browser.loaded.size)

        h.viewModel.onConfirmSignOut()
        advanceUntilIdle()
        assertTrue(h.viewModel.uiState.value.clearing)

        h.viewModel.onOpenLink("https://www.instagram.com/reel/DURINGCLEAR/")
        advanceUntilIdle()
        assertEquals(1, h.browser.loaded.size)

        gate.complete(true)
        advanceUntilIdle()
        assertFalse(h.viewModel.uiState.value.clearing)
    }

    @Test
    fun `rotation during erase re-erases against the new session`() = runTest(testDispatcher) {
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val eraser1 = FakeEraser()
        val gate1 = kotlinx.coroutines.CompletableDeferred<Boolean>()
        eraser1.gate = gate1
        val eraser2 = FakeEraser(complete = true)
        val ports1 = BrowserPorts(FakeBrowser(), FakeDetector(), eraser1, FakePreview())
        val ports2 = BrowserPorts(FakeBrowser(), FakeDetector(), eraser2, FakePreview())
        sessions.value = ports1
        val vm = BrowserViewModel(sessions, FakeDownload(), NoopLogger, SavedStateHandle())
        advanceUntilIdle()

        vm.onConfirmSignOut()
        advanceUntilIdle()
        assertEquals(1, eraser1.calls)
        assertTrue(vm.uiState.value.clearing)

        // Rotación sin parada intermedia observable (null y ports2 seguidos):
        // el colector dedicado debe disparar el re-borrado igualmente.
        sessions.value = null
        sessions.value = ports2
        advanceUntilIdle()
        assertEquals(1, eraser2.calls)
        assertFalse(vm.uiState.value.clearing)
        assertEquals(UiMessage.SignedOut, vm.uiState.value.displayedMessage)

        // La generación vieja no debe tocar el estado al completarse tarde.
        gate1.complete(true)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.clearing)
        assertEquals(UiMessage.SignedOut, vm.uiState.value.displayedMessage)
    }

    @Test
    fun `erase completion resets terminal download and pending tracks`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/stories/some.user/123/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        h.detector.result = DetectionResult.Ready(
            MediaCandidate(
                kind = MediaKind.Video,
                url = "https://scontent-b.cdninstagram.com/v.mp4",
                audioUrl = "https://scontent-b.fbcdn.net/a.m4a",
            ),
        )
        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        h.viewModel.onConfirmSave()
        advanceUntilIdle()
        assertTrue(h.viewModel.uiState.value.pendingTracks)

        h.viewModel.onConfirmSignOut()
        advanceUntilIdle()
        val afterErase = h.viewModel.uiState.value
        assertEquals(DownloadUiState.Idle, afterErase.download)
        assertFalse(afterErase.pendingTracks)
        assertEquals(UiMessage.SignedOut, afterErase.displayedMessage)

        // Primera navegación tras el borrado (url null -> HOME): el mensaje
        // es el de la página, no «Guardado».
        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        assertEquals(UiMessage.VisibleReady, h.viewModel.uiState.value.displayedMessage)
    }

    @Test
    fun `download survives session swap rotation`() = runTest(testDispatcher) {
        // FakeDownload con compuerta: Running hasta que la abramos.
        val download = object : DownloadPort {
            private val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            private val _state = MutableStateFlow<DownloadUiState>(DownloadUiState.Idle)
            override val state: StateFlow<DownloadUiState> = _state.asStateFlow()
            override val progress: Flow<Pair<Long, Long?>> = emptyFlow()
            override fun start(request: DownloadRequest) {
                _state.value = DownloadUiState.Running(0L, 100L)
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
                    .launch {
                        gate.await()
                        _state.value = DownloadUiState.Completed("content://media/1")
                    }
            }
            override fun cancel() = Unit
            fun finish() {
                gate.complete(Unit)
            }
        }
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val browser1 = FakeBrowser()
        val browser2 = FakeBrowser()
        val ports1 = BrowserPorts(browser1, FakeDetector(), FakeEraser(), FakePreview())
        val ports2 = BrowserPorts(browser2, FakeDetector(), FakeEraser(), FakePreview())
        sessions.value = ports1
        val vm = BrowserViewModel(sessions, download, NoopLogger, SavedStateHandle())
        advanceUntilIdle()

        browser1.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/p/ABC123/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        download.start(DownloadRequest.Single("https://scontent.cdninstagram.com/a.jpg", MediaKind.Image))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isDownloading)

        // Rotación: cambia la sesión; la descarga (scope de aplicación) sigue.
        sessions.value = ports2
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isDownloading)

        download.finish()
        advanceUntilIdle()
        assertEquals("content://media/1", vm.uiState.value.lastSavedUri)
        assertEquals(UiMessage.Saved, vm.uiState.value.displayedMessage)
    }

    @Test
    fun `late Failed after sign-out does not override SignedOut`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onShareText("https://www.instagram.com/p/ABC123/")
        advanceUntilIdle()
        h.viewModel.onConfirmSignOut()
        advanceUntilIdle()
        assertEquals(UiMessage.SignedOut, h.viewModel.uiState.value.displayedMessage)

        // El Failed inducido por el cancel() del propio sign-out llega tarde:
        // se consume como terminal obsoleto y no secuestra la bienvenida.
        h.download.emit(DownloadUiState.Failed(AppError.DownloadCancelled))
        advanceUntilIdle()
        assertEquals(UiMessage.SignedOut, h.viewModel.uiState.value.displayedMessage)
        assertEquals(DownloadUiState.Idle, h.viewModel.uiState.value.download)
    }

    @Test
    fun `late Running then Failed after sign-out never sticks`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.viewModel.onShareText("https://www.instagram.com/p/ABC123/")
        advanceUntilIdle()
        h.viewModel.onConfirmSignOut()
        advanceUntilIdle()
        assertEquals(UiMessage.SignedOut, h.viewModel.uiState.value.displayedMessage)

        // Un chunk tardío puede emitir Running tras el cancel(): no debe
        // aplicarse; y el Failed siguiente se consume reseteando a Idle.
        h.download.emit(DownloadUiState.Running(bytesCopied = 10L, totalBytes = 100L))
        advanceUntilIdle()
        assertEquals(DownloadUiState.Idle, h.viewModel.uiState.value.download)

        h.download.emit(DownloadUiState.Failed(AppError.DownloadCancelled))
        advanceUntilIdle()
        val state = h.viewModel.uiState.value
        assertEquals(DownloadUiState.Idle, state.download)
        assertFalse(state.isDownloading)
        assertEquals(UiMessage.SignedOut, state.displayedMessage)
    }

    @Test
    fun `confirming a story selects the full video or just the frame`() = runTest(testDispatcher) {
        val h = Harness()
        advanceUntilIdle()
        h.browser.emit(
            BrowserSnapshot(
                url = "https://www.instagram.com/stories/some.user/123/",
                progress = 100,
                pageStatus = PageStatus.ContentIdle,
            ),
        )
        advanceUntilIdle()
        h.detector.result = DetectionResult.Ready(
            MediaCandidate(
                kind = MediaKind.Video,
                url = "https://scontent-b.cdninstagram.com/v.mp4",
                audioUrl = "https://scontent-b.fbcdn.net/a.m4a",
            ),
        )
        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        h.viewModel.onConfirmSave()
        advanceUntilIdle()
        assertTrue(h.download.started is DownloadRequest.Tracks)
        assertTrue(h.viewModel.uiState.value.pendingTracks)

        h.viewModel.onDetectPressed()
        advanceUntilIdle()
        h.viewModel.onConfirmSave(asFrame = true)
        advanceUntilIdle()
        assertEquals(
            DownloadRequest.VideoFrame("https://scontent-b.cdninstagram.com/v.mp4", fromSeparateTracks = true),
            h.download.started,
        )
        assertFalse(h.viewModel.uiState.value.pendingTracks)
    }
}
