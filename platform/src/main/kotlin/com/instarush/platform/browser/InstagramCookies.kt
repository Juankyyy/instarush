package com.instarush.platform.browser

import android.webkit.CookieManager
import com.instarush.domain.model.InstagramCookieSummary
import com.instarush.domain.policy.InstagramUrlPolicy
import com.instarush.domain.port.InstagramSessionPort

object InstagramCookies : InstagramSessionPort {
    override fun cookieSummary(): InstagramCookieSummary? =
        summarizeInstagramCookies(CookieManager.getInstance().getCookie(InstagramUrlPolicy.HOME))
}

internal fun summarizeInstagramCookies(header: String?): InstagramCookieSummary? {
    if (header.isNullOrBlank()) return null
    val cookies = header.split(';').map(String::trim).filter { it.indexOf('=') > 0 }
    val hasSession = cookies.any { cookie ->
        cookie.substringBefore('=').trimEnd() == "sessionid" &&
            cookie.substringAfter('=').trim().trim('"').isNotBlank()
    }
    return if (hasSession) InstagramCookieSummary(cookies.size, header.toByteArray(Charsets.UTF_8).size.toLong())
    else null
}
