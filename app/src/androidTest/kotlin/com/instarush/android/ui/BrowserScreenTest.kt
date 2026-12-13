package com.instarush.android.ui

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import com.instarush.android.InstaRushApp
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

/**
 * Smoke test Compose (requiere emulador/dispositivo en el Step 8): la
 * pantalla de bienvenida se pinta sin sesión y ofrece Abrir Instagram.
 * Compose no conoce WebView/OkHttp: todo entra por puertos falsos.
 */
class BrowserScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private object NoopLogger : AppLogger {
        override fun event(name: String, durationMs: Long?, attributes: Map<String, String>) = Unit
        override fun error(error: AppError, detail: String?) = Unit
    }

    private class FakeBrowser : BrowserPort {
        val loadedUrls = mutableListOf<String>()
        override val snapshot: StateFlow<BrowserSnapshot> =
            MutableStateFlow(BrowserSnapshot()).asStateFlow()
        override fun load(url: String) {
            loadedUrls.add(url)
        }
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
        val browser = FakeBrowser()
        val sessions = MutableStateFlow<BrowserPorts?>(
            BrowserPorts(
                browser = browser,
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
        composeRule.onNodeWithContentDescription("Ajustes").performClick()
        composeRule.onNodeWithText("Cuenta de Instagram").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Volver").performClick()
        composeRule.onNodeWithText("Abrir Instagram").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Abrir enlace").assertDoesNotExist()
        val address = composeRule.onNodeWithContentDescription("Enlace de Instagram")
        address.performClick().performImeAction()
        composeRule.runOnIdle { assertEquals(emptyList<String>(), browser.loadedUrls) }

        val url = "https://www.instagram.com/p/ABC123/"
        address.performTextInput(url)
        address.performImeAction()
        composeRule.runOnIdle { assertEquals(listOf(url), browser.loadedUrls) }
    }

    @Test
    fun settingsHideBrowserControlsAndKeepWebViewMounted() {
        val sessions = MutableStateFlow<BrowserPorts?>(null)
        val viewModel = BrowserViewModel(sessions, FakeDownload(), NoopLogger, SavedStateHandle())
        val holder = BrowserSessionHolder()
        val activity = composeRule.activity
        val session = composeRule.runOnUiThread {
            val app = activity.application as InstaRushApp
            app.ports.browserSession(activity) { activity.window }.also(holder::attach)
        }
        val webView = session.controller.webView

        try {
            composeRule.setContent {
                InstaRushTheme {
                    BrowserScreen(viewModel = viewModel, holder = holder)
                }
            }
            composeRule.onNodeWithText("Detectar archivo").assertDoesNotExist()

            // No VM ports are needed: this enters Browsing without a live network request.
            composeRule.runOnIdle {
                viewModel.onOpenLink("https://www.instagram.com/p/ABC123/")
            }
            composeRule.onNodeWithText("Detectar archivo").assertIsDisplayed()
            val webViewParent = composeRule.runOnIdle { webView.parent }
            assertNotNull(webViewParent)

            composeRule.onNodeWithContentDescription("Ajustes").performClick()
            composeRule.onNodeWithText("Cuenta de Instagram").assertIsDisplayed()
            composeRule.onNodeWithText("Detectar archivo").assertIsNotDisplayed()
            composeRule.onNodeWithContentDescription("Enlace de Instagram").assertIsNotDisplayed()
            composeRule.runOnIdle {
                assertEquals(View.INVISIBLE, webView.visibility)
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, webView.importantForAccessibility)
                assertSame(webViewParent, webView.parent)
            }

            composeRule.onNodeWithContentDescription("Volver").performClick()
            composeRule.onNodeWithText("Detectar archivo").assertIsDisplayed()
            composeRule.runOnIdle {
                assertEquals(View.VISIBLE, webView.visibility)
                assertSame(webViewParent, webView.parent)
            }
        } finally {
            composeRule.runOnIdle { holder.detach(session) }
            composeRule.runOnIdle { session.controller.destroy() }
        }
    }
}
