package com.instarush.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import com.instarush.android.di.BrowserPorts
import com.instarush.android.di.BrowserSessionHolder
import com.instarush.domain.error.AppError
import com.instarush.domain.model.BrowserSnapshot
import com.instarush.domain.model.DetectionResult
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.PageStatus
import com.instarush.domain.model.VisibleRegion
import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.BrowserPort
import com.instarush.domain.port.DownloadPort
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.MediaDetectorPort
import com.instarush.domain.port.PreviewCapturePort
import com.instarush.domain.port.SessionEraserPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test

/**
 * Smoke test Compose (requiere emulador/dispositivo en el Step 8): la
 * pantalla de bienvenida se pinta sin sesión y ofrece Abrir Instagram.
 * Compose no conoce WebView/OkHttp: todo entra por puertos falsos.
 */
class BrowserScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private object NoopLogger : AppLogger {
        override fun event(name: String, durationMs: Long?, attributes: Map<String, String>) = Unit
        override fun error(error: AppError, detail: String?) = Unit
    }

    private class FakeBrowser : BrowserPort {
        override val snapshot: StateFlow<BrowserSnapshot> =
            MutableStateFlow(BrowserSnapshot()).asStateFlow()
        override fun load(url: String) = Unit
        override fun goBack(): Boolean = false
        override fun reload() = Unit
        override fun setDesktopMode(enabled: Boolean) = Unit
        override fun saveState(): Any? = null
        override fun restoreState(state: Any?): Boolean = false
        override fun pause() = Unit
        override fun resume() = Unit
        override fun destroy() = Unit
    }

    private class FakeDownload : DownloadPort {
        override val state: StateFlow<DownloadUiState> =
            MutableStateFlow<DownloadUiState>(DownloadUiState.Idle).asStateFlow()
        override val progress: Flow<Pair<Long, Long?>> = emptyFlow()
        override fun start(request: DownloadRequest) = Unit
        override fun cancel() = Unit
    }

    @Test
    fun welcomeShowsOpenInstagram() {
        val sessions = MutableStateFlow<BrowserPorts?>(
            BrowserPorts(
                browser = FakeBrowser(),
                detector = object : MediaDetectorPort {
                    override suspend fun detect(): DetectionResult = DetectionResult.NoMedia
                },
                eraser = object : SessionEraserPort {
                    override suspend fun erase(): Boolean = true
                },
                preview = object : PreviewCapturePort {
                    override suspend fun capture(region: VisibleRegion): ByteArray? = null
                },
            ),
        )
        val viewModel = BrowserViewModel(sessions, FakeDownload(), NoopLogger, SavedStateHandle())
        val holder = BrowserSessionHolder()

        composeRule.setContent {
            InstaRushTheme {
                BrowserScreen(viewModel = viewModel, holder = holder)
            }
        }

        composeRule.onNodeWithText("Abrir Instagram").assertIsDisplayed()
        composeRule.onNodeWithText("Guarda lo que estás viendo").assertIsDisplayed()
        composeRule.onNodeWithText("Cuenta").assertIsDisplayed()
    }

    @Test
    fun browsingShowsDetectButton() {
        // Sin el botón en Welcome; tras abrir un enlace válido la pantalla
        // pasa a Browsing y el botón Detectar aparece (deshabilitado sin
        // contenido cargado, pero presente en el árbol).
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val viewModel = BrowserViewModel(sessions, FakeDownload(), NoopLogger, SavedStateHandle())
        composeRule.setContent {
            InstaRushTheme {
                BrowserScreen(viewModel = viewModel, holder = BrowserSessionHolder())
            }
        }
        composeRule.onNodeWithText("Detectar archivo").assertDoesNotExist()

        composeRule.runOnIdle {
            viewModel.onOpenLink("https://www.instagram.com/p/ABC123/")
        }
        composeRule.onNodeWithText("Detectar archivo").assertExists()
    }
}
