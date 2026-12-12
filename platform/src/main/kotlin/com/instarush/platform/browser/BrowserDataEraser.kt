package com.instarush.platform.browser

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature

/**
 * Borrado de datos del WebView: historial, caché, formularios, preferencias
 * SSL, base de datos (formularios y auth HTTP), y —si la WebView lo soporta—
 * todos los datos de navegación. El fallback legado (cookies + storage)
 * reporta borrado incompleto para avisar de la limitación heredada.
 */
internal object BrowserDataEraser {

    fun erase(browser: WebView, completion: (Boolean) -> Unit) {
        browser.clearHistory()
        browser.clearCache(true)
        browser.clearFormData()
        browser.clearSslPreferences()
        val database = WebViewDatabase.getInstance(browser.context)
        database.clearFormData()
        database.clearHttpAuthUsernamePassword()

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            WebStorageCompat.deleteBrowsingData(WebStorage.getInstance()) {
                completion(true)
            }
        } else {
            val cookies = CookieManager.getInstance()
            cookies.removeAllCookies {
                cookies.flush()
                WebStorage.getInstance().deleteAllData()
                completion(false)
            }
        }
    }
}
