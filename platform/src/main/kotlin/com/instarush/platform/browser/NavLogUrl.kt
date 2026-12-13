package com.instarush.platform.browser

import java.net.URI

/**
 * URL form allowed in debug navigation logs: scheme + host + first path
 * segment (the page category, e.g. `p`, `reel`, `stories`, `direct`).
 *
 * Never userinfo, query, fragment or deeper path segments, which may carry
 * usernames, thread/story ids or tokens.
 */
internal object NavLogUrl {

    fun sanitize(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            val uri = URI(url)
            val scheme = uri.scheme.orEmpty()
            val host = uri.host.orEmpty()
            if (host.isEmpty()) {
                scheme.ifBlank { "invalid" }
            } else {
                val category = uri.path.orEmpty()
                    .split('/')
                    .firstOrNull { it.isNotEmpty() }
                buildString {
                    append(scheme)
                    append("://")
                    append(host)
                    if (category != null) {
                        append('/')
                        append(category)
                    }
                }
            }
        } catch (_: Exception) {
            "invalid"
        }
    }
}
