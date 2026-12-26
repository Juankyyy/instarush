package com.instarush.android

import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.instarush.android.ui.BrowserScreen
import com.instarush.android.ui.BrowserViewModel
import com.instarush.android.ui.InstaRushTheme
import com.instarush.platform.BrowserSession

/**
 * Owns the browser session, saves and restores WebView state, and handles incoming
 * links without replaying them on recreation.
 */
class MainActivity : ComponentActivity() {

    private val app: InstaRushApp get() = application as InstaRushApp

    private lateinit var session: BrowserSession

    private val viewModel: BrowserViewModel by viewModels {
        viewModelFactory {
            initializer {
                val handle: SavedStateHandle = createSavedStateHandle()
                BrowserViewModel(
                    sessions = app.browserHolder.portsState,
                    downloadPort = app.ports.downloadManager,
                    logger = app.ports.logger,
                    savedStateHandle = handle,
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        session = app.ports.browserSession(this) { window }
        app.browserHolder.attach(session)

        val browserState = savedInstanceState?.getBundle(KEY_BROWSER_STATE)
        if (browserState != null) {
            session.controller.restoreState(browserState)
        }

        setContent {
            InstaRushTheme {
                BrowserScreen(viewModel = viewModel, holder = app.browserHolder, mediaSize = app.ports.downloader)
            }
        }

        if (savedInstanceState == null) {
            receiveBrowserLink(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveBrowserLink(intent)
    }

    private fun receiveBrowserLink(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> Unit
            Intent.ACTION_SEND -> if (intent.type != "text/plain") return
            else -> return
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        viewModel.onShareText(text)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Durante el borrado NO se persiste el estado del WebView (paridad
        // v0.2.0): restaurar la sesión pre-borrado resucitaría la cuenta
        // que el usuario acaba de borrar.
        if (::session.isInitialized && !viewModel.uiState.value.clearing) {
            val bundle = session.controller.saveState() as? Bundle
            if (bundle != null) {
                outState.putBundle(KEY_BROWSER_STATE, bundle)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (::session.isInitialized) {
            session.controller.pause()
        }
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        if (::session.isInitialized) {
            session.controller.resume()
        }
    }

    override fun onDestroy() {
        if (::session.isInitialized) {
            app.browserHolder.detach(session)
            session.controller.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val KEY_BROWSER_STATE = "browser"
    }
}
