package com.instarush.platform.fixtures

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Fixtures locales del detector DOM en un WebView real (sin red ni cuenta):
 * la página se sirve con base https://www.instagram.com/ para que el
 * contrato de orígenes del detector sea el mismo que en producción.
 */
@RunWith(AndroidJUnit4::class)
class DetectorFixtureTest {

    private fun detectOnHtml(html: String): JSONObject {
        val scenario = ActivityScenario.launch(FixtureActivity::class.java)
        try {
            // Los latch se esperan FUERA del hilo principal: los callbacks del
            // WebView corren en el main thread y esperar dentro lo bloquearía.
            val pageLatch = CountDownLatch(1)
            val evalLatch = CountDownLatch(1)
            var result: JSONObject? = null
            var failure: Throwable? = null
            scenario.onActivity { activity ->
                val webView: WebView = activity.webView
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        val script =
                            activity.assets.open("detector.js").bufferedReader().readText()
                        webView.evaluateJavascript(
                            script + "\n;window.__instaRushDetect('fixture-1');",
                        ) { value ->
                            try {
                                result = JSONObject(value)
                            } catch (error: Exception) {
                                failure = error
                            }
                            evalLatch.countDown()
                        }
                        pageLatch.countDown()
                    }
                }
                webView.settings.javaScriptEnabled = true
                webView.loadDataWithBaseURL(
                    "https://www.instagram.com/",
                    html,
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
            if (!pageLatch.await(20, TimeUnit.SECONDS)) {
                throw AssertionError("onPageFinished no llegó")
            }
            if (!evalLatch.await(15, TimeUnit.SECONDS)) {
                throw AssertionError("evaluateJavascript no respondió")
            }
            failure?.let { throw it }
            return result ?: throw AssertionError("sin resultado del detector")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun detectsVisibleVideoOnPostPage() {
        val payload = detectOnHtml(
            """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head>
            <body style="margin:0">
              <main>
                <video width="400" height="400" muted
                       src="https://scontent.cdninstagram.com/v/t50/video.mp4"></video>
              </main>
            </body></html>
            """.trimIndent(),
        )
        assertEquals("ready", payload.optString("status"))
        assertEquals("video", payload.optString("kind"))
        assertTrue(payload.optString("url").contains("cdninstagram.com"))
    }

    @Test
    fun detectsVisibleLoginForm() {
        val payload = detectOnHtml(
            """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head>
            <body style="margin:0">
              <form>
                <input type="text" style="width:300px;height:48px">
                <input type="password" style="width:300px;height:48px">
              </form>
            </body></html>
            """.trimIndent(),
        )
        assertEquals("login", payload.optString("status"))
    }

    @Test
    fun emptyPageHasNoMedia() {
        val payload = detectOnHtml(
            """
            <html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head>
            <body style="margin:0"><main><p>Sin medios aquí</p></main></body></html>
            """.trimIndent(),
        )
        assertEquals("empty", payload.optString("status"))
    }
}
