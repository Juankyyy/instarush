package com.instarush.android.di

import com.instarush.domain.port.BrowserPort
import com.instarush.domain.port.InstagramSessionPort
import com.instarush.domain.port.MediaDetectorPort
import com.instarush.domain.port.PreviewCapturePort
import com.instarush.domain.port.SessionEraserPort
import com.instarush.platform.BrowserSession
import com.instarush.platform.browser.InstagramCookies
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Puertos que el ViewModel consume, ya desacoplados de objetos Android
 * concretos (WebView incluida). La Activity los publica al crear su
 * BrowserSession y los retira al destruirla; el ViewModel solo ve dominio.
 */
data class BrowserPorts(
    val browser: BrowserPort,
    val detector: MediaDetectorPort,
    val eraser: SessionEraserPort,
    val preview: PreviewCapturePort,
    val instagramSession: InstagramSessionPort = InstagramSessionPort { null },
)

/** Puente entre la sesión ligada a la Activity y el ViewModel que la sobrevive. */
class BrowserSessionHolder {

    private val _portsState = MutableStateFlow<BrowserPorts?>(null)

    /** Puertos de la sesión actual (null entre destrucción y recreación). */
    val portsState: StateFlow<BrowserPorts?> = _portsState.asStateFlow()

    private val _sessionState = MutableStateFlow<BrowserSession?>(null)

    /** Sesión con WebView para envolver en AndroidView desde Compose. */
    val sessionState: StateFlow<BrowserSession?> = _sessionState.asStateFlow()

    fun attach(session: BrowserSession) {
        _sessionState.value = session
        _portsState.value = BrowserPorts(
            browser = session.controller,
            detector = session.detector,
            eraser = session.eraser,
            preview = session.preview,
            instagramSession = InstagramCookies,
        )
    }

    fun detach(session: BrowserSession) {
        if (_sessionState.value === session) {
            _sessionState.value = null
            _portsState.value = null
        }
    }
}
