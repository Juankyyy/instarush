package com.instarush.platform.browser

/**
 * Builds a desktop Chrome user-agent from the WebView default.
 *
 * Keeps the installed Chrome version so the string stays plausible, and
 * drops the Android / `wv` / `Mobile` tokens that make sites serve their
 * mobile (or in-app) flow instead of the desktop page.
 */
internal object DesktopUserAgent {

    private val CHROME_VERSION = Regex("""Chrome/(\d+(?:\.\d+){3})""")
    private const val FALLBACK_CHROME_VERSION = "140.0.0.0"

    fun from(defaultUserAgent: String): String {
        val chromeVersion = CHROME_VERSION.find(defaultUserAgent)?.groupValues?.get(1)
            ?: FALLBACK_CHROME_VERSION
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$chromeVersion Safari/537.36"
    }
}
