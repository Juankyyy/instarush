package com.instarush.platform.browser

import android.content.Context
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.instarush.domain.model.BrowserSnapshot
import com.instarush.domain.model.PageStatus
import com.instarush.domain.policy.InstagramUrlPolicy
import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.BrowserPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * Único dueño del WebView. Expone el snapshot de navegación como Flow y las
 * operaciones del BrowserPort; nunca salen WebView/Context por el dominio.
 *
 * Seguridad: solo Instagram/accountscenter como marco principal, sin acceso
 * a archivos/contenido, mixed content nunca, Safe Browsing y sin cookies de
 * terceros. El bootstrap de stories se inyecta en document-start solo en los
 * orígenes exactos y solo si la WebView soporta la función.
 *
 * El modo escritorio («Vista ordenador») solo cambia user-agent y viewport;
 * no altera la política de navegación ni de cookies descrita arriba.
 */
class BrowserController(
    context: Context,
    private val logger: AppLogger,
    quickShare: Boolean = false,
) : BrowserPort {

    val webView: WebView = WebView(context)

    private val _snapshot = MutableStateFlow(BrowserSnapshot())
    override val snapshot: StateFlow<BrowserSnapshot> = _snapshot.asStateFlow()

    private val navigationCounter = AtomicLong(0L)
    val navigationCount: Long get() = navigationCounter.get()

    @Volatile
    var clearing: Boolean = false
        internal set

    @Volatile
    var destroyed: Boolean = false
        private set

    @Volatile
    private var pageFailed: Boolean = false

    @Volatile
    private var pageStartedAtNanos: Long = 0L

    /** Default WebView user-agent, restored when desktop mode is off. */
    private var defaultUserAgent: String = ""

    @Volatile
    var desktopMode: Boolean = false
        private set

    val bridgeSupported: Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    val documentStartSupported: Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** Callback del bridge JS; lo instala el DetectorBridge. */
    @Volatile
    internal var bridgeListener: ((origin: String, isMainFrame: Boolean, data: String) -> Unit)? = null

    internal val allowedOrigins: Set<String> = setOf(
        "https://www.instagram.com",
        "https://instagram.com",
    )

    internal val bootstrapScript: String = loadAsset(context, "detector-bootstrap.js").let { bootstrap ->
        if (quickShare && bootstrap.isNotBlank()) "window.__instaRushQuickShareEnabled = true;\n$bootstrap" else bootstrap
    }
    internal val detectorScript: String = loadAsset(context, "detector.js")

    init {
        configureSettings()
        configureClients()
        if (documentStartSupported && bootstrapScript.isNotBlank()) {
            WebViewCompat.addDocumentStartJavaScript(webView, bootstrapScript, allowedOrigins)
        }
        if (bridgeSupported) {
            WebViewCompat.addWebMessageListener(webView, BRIDGE_NAME, allowedOrigins) { _, message, sourceOrigin, isMainFrame, _ ->
                bridgeListener?.invoke(sourceOrigin.toString(), isMainFrame, message.data ?: "")
            }
        }
    }

    private fun loadAsset(context: Context, name: String): String = try {
        context.assets.open(name).bufferedReader().use { it.readText() }
    } catch (error: Exception) {
        logger.error(
            com.instarush.domain.error.AppError.Unknown("asset $name"),
            error.message,
        )
        ""
    }

    private fun configureSettings() {
        val settings: WebSettings = webView.settings
        defaultUserAgent = WebSettings.getDefaultUserAgent(webView.context).orEmpty()
            .ifBlank { settings.userAgentString }
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSafeBrowsingEnabled(true)
        // Lets window.open attempts reach onCreateWindow (which logs and
        // refuses them for now) instead of being dropped silently.
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(webView, false)
    }

    private fun configureClients() {
        webView.webChromeClient = object : WebChromeClient() {
            // Single-WebView design: log popup attempts, never open a second
            // window. The target URL is not visible here; if a page relies on
            // window.open, the nav.* events show the missed navigation.
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message,
            ): Boolean {
                logger.event(
                    "nav.createWindow",
                    attributes = mapOf(
                        "dialog" to isDialog.toString(),
                        "userGesture" to isUserGesture.toString(),
                    ),
                )
                return false
            }

            override fun onProgressChanged(view: WebView, progress: Int) {
                if (clearing || destroyed) return
                _snapshot.update { snap ->
                    snap.copy(
                        progress = progress.coerceIn(0, 100),
                        isLoading = snap.isLoading && progress < 100,
                    )
                }
            }
        }
        webView.webViewClient = object : WebViewClient() {
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val blocked = request.isForMainFrame &&
                    !InstagramUrlPolicy.canNavigate(request.url.toString())
                logger.event(
                    "nav.override",
                    attributes = mapOf(
                        "url" to sanitizedUrl(request.url.toString()),
                        "mainFrame" to request.isForMainFrame.toString(),
                        "blocked" to blocked.toString(),
                    ),
                )
                if (blocked && !clearing) {
                    updateStatus(PageStatus.OutsideInstagram)
                }
                return blocked
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                if (request.isForMainFrame && !allowedPage(request.url.toString())) {
                    logger.event(
                        "nav.interceptBlocked",
                        attributes = mapOf("url" to sanitizedUrl(request.url.toString())),
                    )
                    return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                navigationCounter.incrementAndGet()
                pageStartedAtNanos = System.nanoTime()
                logger.event(
                    "nav.pageStarted",
                    attributes = mapOf(
                        "url" to sanitizedUrl(url),
                        "allowed" to allowedPage(url).toString(),
                    ),
                )
                if (clearing || destroyed) return
                if (!allowedPage(url)) {
                    view.stopLoading()
                    _snapshot.update {
                        it.copy(isLoading = false, progress = 0, pageStatus = PageStatus.OutsideInstagram)
                    }
                    pageFailed = true
                    return
                }
                pageFailed = false
                _snapshot.update {
                    it.copy(
                        url = url,
                        isLoading = true,
                        pageStatus = PageStatus.Loading,
                        canGoBack = view.canGoBack(),
                    )
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                if (clearing || destroyed || !InstagramUrlPolicy.canNavigate(url)) return
                val inStory = isStoryViewportPage(url)
                if (inStory || isStoryViewportPage(_snapshot.value.url)) refreshStoryViewport(view, inStory)
                _snapshot.update { it.copy(url = url, canGoBack = view.canGoBack()) }
                if (!_snapshot.value.isLoading && !isReload) {
                    updatePageStatus(url)
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (clearing || destroyed) return
                if (!allowedPage(url) || view.url != url) return
                if (pageStartedAtNanos > 0L) {
                    logger.event(
                        "page.load",
                        durationMs = (System.nanoTime() - pageStartedAtNanos) / 1_000_000L,
                        attributes = mapOf(
                            "failed" to pageFailed.toString(),
                            "url" to sanitizedUrl(url),
                            "hostKind" to if (InstagramUrlPolicy.isContent(url)) "content" else "other",
                        ),
                    )
                    pageStartedAtNanos = 0L
                }
                _snapshot.update {
                    it.copy(isLoading = false, progress = 100, canGoBack = view.canGoBack())
                }
                if (InstagramUrlPolicy.canNavigate(url)) {
                    _snapshot.update { it.copy(url = url) }
                }
                if (!pageFailed) updatePageStatus(url)
                if (!documentStartSupported && isStoryViewportPage(url)) refreshStoryViewport(view, inStory = true)
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                if (!request.isForMainFrame || clearing || destroyed) return
                logger.event(
                    "nav.httpError",
                    attributes = mapOf(
                        "status" to errorResponse.statusCode.toString(),
                        "url" to sanitizedUrl(request.url.toString()),
                    ),
                )
                pageFailed = true
                updateStatus(
                    when {
                        errorResponse.statusCode == 429 -> PageStatus.RateLimited
                        errorResponse.statusCode >= 500 -> PageStatus.PageError
                        else -> PageStatus.NoMedia
                    },
                )
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (!request.isForMainFrame || clearing || destroyed) return
                logger.event(
                    "nav.error",
                    attributes = mapOf(
                        "code" to error.errorCode.toString(),
                        "url" to sanitizedUrl(request.url.toString()),
                        "description" to error.description?.toString().orEmpty(),
                    ),
                )
                pageFailed = true
                updateStatus(PageStatus.PageError)
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: SslError,
            ) {
                logger.event(
                    "nav.sslError",
                    attributes = mapOf(
                        "url" to sanitizedUrl(error.url),
                        "primaryError" to error.primaryError.toString(),
                    ),
                )
                // Unchanged: cancel the load (WebView default).
                super.onReceivedSslError(view, handler, error)
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail,
            ): Boolean {
                logger.event(
                    "nav.renderGone",
                    attributes = mapOf("didCrash" to detail.didCrash().toString()),
                )
                return false
            }
        }
    }

    private fun isStoryViewportPage(url: String?): Boolean {
        val uri = InstagramUrlPolicy.httpsUri(url) ?: return false
        val path = uri.rawPath ?: return false
        return InstagramUrlPolicy.isInstagramHost(uri.host) &&
            path.startsWith("/stories/") &&
            InstagramUrlPolicy.isContentPath(path)
    }

    private fun refreshStoryViewport(view: WebView, inStory: Boolean) {
        val update = "if (window.__instaRushUpdateStoryViewport) window.__instaRushUpdateStoryViewport();"
        val script = if (inStory && !documentStartSupported && bootstrapScript.isNotBlank()) {
            "if (!window.__instaRushUpdateStoryViewport) {\n$bootstrapScript\n} else { $update }"
        } else {
            update
        }
        view.evaluateJavascript(script, null)
    }

    private fun allowedPage(url: String?): Boolean =
        url == "about:blank" || InstagramUrlPolicy.canNavigate(url)

    /** scheme://host/category only, never deeper path/query (debug logs). */
    internal fun sanitizedUrl(url: String?): String = NavLogUrl.sanitize(url)

    private fun updateStatus(status: PageStatus) {
        _snapshot.update { it.copy(pageStatus = status) }
    }

    private fun updatePageStatus(url: String?) {
        updateStatus(
            when {
                InstagramUrlPolicy.isLogin(url) -> PageStatus.LoginNeeded
                InstagramUrlPolicy.isChallenge(url) -> PageStatus.Challenge
                else -> PageStatus.ContentIdle
            },
        )
    }

    fun currentUrl(): String? = if (destroyed) null else webView.url

    override fun load(url: String) {
        if (destroyed || clearing) return
        if (!InstagramUrlPolicy.canNavigate(url)) {
            updateStatus(PageStatus.OutsideInstagram)
            return
        }
        webView.loadUrl(url)
    }

    override fun goBack(): Boolean {
        if (destroyed || clearing || !webView.canGoBack()) return false
        webView.goBack()
        return true
    }

    override fun reload() {
        if (!destroyed && !clearing) webView.reload()
    }

    override fun setDesktopMode(enabled: Boolean) {
        if (destroyed) return
        applyDesktopMode(enabled)
        logger.event(
            "nav.desktopMode",
            attributes = mapOf("enabled" to enabled.toString()),
        )
    }

    private fun applyDesktopMode(enabled: Boolean) {
        // eraseSession calls this from its finally: after a rotation destroyed
        // the WebView, any settings access would throw and skip the cleanup.
        if (destroyed) return
        val settings: WebSettings = webView.settings
        settings.userAgentString = if (enabled) {
            DesktopUserAgent.from(defaultUserAgent)
        } else {
            defaultUserAgent.ifBlank { settings.userAgentString }
        }
        settings.useWideViewPort = enabled
        settings.loadWithOverviewMode = enabled
        desktopMode = enabled
    }

    override fun saveState(): Any? {
        if (destroyed) return null
        val bundle = Bundle()
        webView.saveState(bundle)
        return bundle
    }

    override fun restoreState(state: Any?): Boolean {
        val bundle = state as? Bundle ?: return false
        if (destroyed) return false
        return webView.restoreState(bundle) != null
    }

    override fun pause() {
        if (!destroyed) webView.onPause()
    }

    override fun resume() {
        if (!destroyed) webView.onResume()
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        bridgeListener = null
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.destroy()
    }

    /**
     * Borrado de sesión: detiene la carga, va a about:blank, borra datos y
     * reinicia el snapshot. Devuelve true solo si el borrado fue completo.
     * Usado por SessionEraser (debe llamarse desde el hilo principal o con
     * un dispatcher Main; se fuerza aquí).
     */
    internal suspend fun eraseSession(): Boolean = withContext(Dispatchers.Main) {
        if (destroyed) return@withContext false
        clearing = true
        var complete = false
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            val done = CompletableDeferred<Boolean>()
            try {
                BrowserDataEraser.erase(webView) { result ->
                    if (!done.isCompleted) done.complete(result)
                }
            } catch (_: Exception) {
                // Fallo síncrono del borrado: degradar a incompleto, no colgar.
                complete = false
                return@withContext finishErase(complete)
            }
            complete = kotlinx.coroutines.withTimeoutOrNull(ERASE_TIMEOUT_MS) { done.await() } ?: false
            finishErase(complete)
        } finally {
            // Ante cualquier camino (timeout, excepción, éxito) el navegador
            // queda utilizable y en la pantalla inicial.
            applyDesktopMode(false)
            pageFailed = false
            pageStartedAtNanos = 0L
            _snapshot.value = BrowserSnapshot()
            clearing = false
        }
    }

    private fun finishErase(complete: Boolean): Boolean = complete

    companion object {
        const val BRIDGE_NAME: String = "__instaRushBridge"
        private const val ERASE_TIMEOUT_MS = 15_000L
    }
}
