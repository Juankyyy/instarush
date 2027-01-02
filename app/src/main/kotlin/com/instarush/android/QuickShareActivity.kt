package com.instarush.android

import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.instarush.android.ui.InstaRushTheme
import com.instarush.android.ui.QuickShareScreen
import com.instarush.android.ui.QuickShareViewModel
import com.instarush.platform.QuickShareSession
import com.instarush.platform.preview.SharedPreviewLoader
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class QuickShareActivity : ComponentActivity() {
    private val app: InstaRushApp get() = application as InstaRushApp
    private lateinit var session: QuickShareSession
    private var sessionRevision = -1L

    private val viewModel: QuickShareViewModel by viewModels {
        viewModelFactory {
            initializer {
                val ports = app.ports
                val revision = sessionRevision
                val downloads = ports.downloadManager
                QuickShareViewModel(createSavedStateHandle(), downloads.state) { request ->
                    if (ports.sessionClear.value.revision == revision) downloads.startTracked(request) else null
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = app.ports.sessionClear.value
        val previous = savedInstanceState?.getLong(SESSION_REVISION, clear.revision) ?: clear.revision
        if (clear.activeOperations > 0 || clear.revision != 0L && clear.revision != previous) {
            finish()
            return
        }
        sessionRevision = clear.revision
        lifecycleScope.launch {
            app.ports.sessionClear.first { it.revision != sessionRevision }
            viewModel.abandonBatch()
            finish()
        }
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        session = app.ports.quickShareSession(this)
        val previews = SharedPreviewLoader(app.ports.downloader, lifecycleScope)
        viewModel.attach(session.page)
        if (savedInstanceState == null) receiveShare(intent)
        setContent {
            InstaRushTheme {
                QuickShareScreen(
                    viewModel = viewModel,
                    session = session,
                    previews = previews,
                    mediaSize = app.ports.downloader,
                    onClose = ::finish,
                    onOpenBrowser = ::openBrowser,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveShare(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(SESSION_REVISION, sessionRevision)
        super.onSaveInstanceState(outState)
    }

    private fun receiveShare(intent: Intent?) {
        val text = if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        } else {
            null
        }
        viewModel.openShare(text)
    }

    private fun openBrowser() {
        val link = viewModel.browserLink ?: return
        startActivity(Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(Intent.EXTRA_TEXT, link)
        })
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (::session.isInitialized) session.controller.resume()
    }

    override fun onPause() {
        if (::session.isInitialized) session.controller.pause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        if (::session.isInitialized) {
            viewModel.detach(session.page)
            session.controller.destroy()
        }
        super.onDestroy()
    }

    private companion object {
        const val SESSION_REVISION = "shareSessionRevision"
    }
}
