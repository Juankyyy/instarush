package com.instarush.platform.fixtures

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView

/** Actividad mínima para alojar un WebView en los fixtures del detector. */
class FixtureActivity : Activity() {
    lateinit var webView: WebView
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
