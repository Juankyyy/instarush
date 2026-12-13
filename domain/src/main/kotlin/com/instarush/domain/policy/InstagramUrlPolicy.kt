package com.instarush.domain.policy

import java.net.URI
import java.util.Base64
import java.util.Locale

/** Clasificación de una URL de Instagram ya validada por la política. */
enum class InstagramLinkKind {
    Home,
    Post,
    Reel,
    Story,
    Highlight,
    Profile,
    Share,
    Login,
    Challenge,
    AccountsCenter,
    Other,
}

/**
 * URL de Instagram normalizada a `https://www.instagram.com`.
 *
 * [storyMediaId] identifies an item, never a highlight collection.
 */
data class InstagramUrl(
    val canonical: String,
    val kind: InstagramLinkKind,
    val storyMediaId: String? = null,
)

/**
 * Política de URLs de Instagram: extracción desde texto compartido,
 * validación HTTPS estricta y clasificación. Sin dependencias de Android.
 *
 * Invariantes: esquema https, sin userinfo, puerto ausente o 443, y hosts
 * exactos (ningún sufijo engañoso). La misma matriz de casos se replica en
 * los tests del detector JS (Step 3).
 */
object InstagramUrlPolicy {

    const val HOME: String = "https://www.instagram.com/"
    const val LOGIN: String = HOME + "accounts/login/"

    const val WWW_HOST: String = "www.instagram.com"
    const val BARE_HOST: String = "instagram.com"
    const val ACCOUNTS_CENTER_HOST: String = "accountscenter.instagram.com"

    private val LINK = Regex(
        "(?:https?://|(?<![\\w.@/-])(?:www\\.)?instagram\\.com/)[^\\s<>\"“”]+",
        RegexOption.IGNORE_CASE,
    )
    private val POST = Regex("/(?:[A-Za-z0-9_.]{1,30}/)?(?:p|reels?|tv)/[A-Za-z0-9_-]+/?")
    private val REEL_OR_TV = Regex("/(?:[A-Za-z0-9_.]{1,30}/)?(?:reels?|tv)/[A-Za-z0-9_-]+/?")
    private val STORY = Regex("/stories/[A-Za-z0-9_.]{1,30}(?:/\\d+)?/?")
    private val PROFILE = Regex("/[A-Za-z0-9_.]{1,30}/?")
    private val SHARE = Regex("/(?:s|share(?:/(?:p|reels?))?)/[A-Za-z0-9_=-]+/?")
    private val SHORT_STORY = Regex("/s/([A-Za-z0-9_-]{1,54}(?:=|%3[dD]){0,2})/?")
    private val HIGHLIGHT_TOKEN = Regex("highlight:[0-9]{1,30}")
    private val STORY_QUERY = Regex("(?:^|&)story_media_id=(\\d+(?:_\\d+)?)(?:&|$)")
    private val CAROUSEL_INDEX = Regex("[1-9]\\d?")
    private val TRAILING_PUNCTUATION = Regex("[),.!?;\\]]+$")

    private val RESERVED = setOf(
        ".", "..", "accounts", "challenge", "checkpoint", "developer", "direct",
        "explore", "legal", "p", "reel", "reels", "share", "stories", "tv", "web",
    )

    /**
     * Extrae el primer enlace de Instagram aprovechable de un texto
     * (compartido o pegado) y lo normaliza. Devuelve null si no hay ninguno.
     */
    fun extractCanonical(text: String?): String? {
        if (text.isNullOrBlank()) return null
        for (match in LINK.findAll(text)) {
            var candidate = TRAILING_PUNCTUATION.replace(match.value, "")
            if (!candidate.contains("://")) candidate = "https://$candidate"
            val uri = httpsUri(candidate) ?: continue
            if (!isInstagramHost(uri.host)) continue
            val path = uri.rawPath ?: continue
            if (!isContentPath(path) && !isProfilePath(path) && !SHARE.matches(path)) continue
            return canonicalOf(uri, path)
        }
        return null
    }

    /** Clasifica una URL ya navegada; null si no es HTTPS de Instagram/accountscenter. */
    fun parse(url: String?): InstagramUrl? {
        val uri = httpsUri(url) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val path = uri.rawPath ?: return null
        if (host == ACCOUNTS_CENTER_HOST) {
            return InstagramUrl(
                canonical = "https://accountscenter.instagram.com$path",
                kind = InstagramLinkKind.AccountsCenter,
            )
        }
        if (!isInstagramHost(host)) return null
        val canonical = canonicalOf(uri, path)
        val storyId = storyMediaIdOf(uri, path)
        val kind = classify(path)
        return InstagramUrl(canonical = canonical, kind = kind, storyMediaId = storyId)
    }

    /** Navegación principal permitida dentro del WebView. */
    fun canNavigate(url: String?): Boolean {
        val uri = httpsUri(url) ?: return false
        val host = uri.host ?: return false
        return isInstagramHost(host) || host.equals(ACCOUNTS_CENTER_HOST, ignoreCase = true)
    }

    fun isContent(url: String?): Boolean {
        val uri = httpsUri(url) ?: return false
        return isInstagramHost(uri.host) && isContentPath(uri.rawPath ?: return false)
    }

    fun isLogin(url: String?): Boolean {
        val uri = httpsUri(url) ?: return false
        return isInstagramHost(uri.host) && atSegment(uri.rawPath ?: "", "/accounts/login")
    }

    fun isChallenge(url: String?): Boolean {
        val uri = httpsUri(url) ?: return false
        if (!isInstagramHost(uri.host)) return false
        val path = uri.rawPath ?: return false
        return atSegment(path, "/challenge") || atSegment(path, "/checkpoint")
    }

    /** Frontera de segmento: `/challenge` y `/challenge/…` sí; `/challenger99/` no. */
    fun atSegment(path: String, prefix: String): Boolean =
        path == prefix || path.startsWith("$prefix/")

    fun isInstagramHost(host: String?): Boolean =
        host != null && (host.equals(WWW_HOST, ignoreCase = true) || host.equals(BARE_HOST, ignoreCase = true))

    fun isContentPath(path: String): Boolean =
        POST.matches(path) || (STORY.matches(path) && !HIGHLIGHTS_COLLECTION.matches(path)) || isShortHighlight(path)

    fun isProfilePath(path: String): Boolean {
        if (!PROFILE.matches(path)) return false
        val name = path.substring(1).replace("/", "").lowercase(Locale.ROOT)
        return name !in RESERVED
    }

    private val HIGHLIGHTS_COLLECTION = Regex("/stories/highlights/?")

    private fun isShortHighlight(path: String): Boolean {
        val token = SHORT_STORY.matchEntire(path)?.groupValues?.get(1) ?: return false
        return try {
            val decoded = Base64.getUrlDecoder().decode(token.replace("%3d", "=", ignoreCase = true))
            HIGHLIGHT_TOKEN.matches(String(decoded, Charsets.US_ASCII))
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun classify(path: String): InstagramLinkKind = when {
        atSegment(path, "/accounts/login") -> InstagramLinkKind.Login
        atSegment(path, "/challenge") || atSegment(path, "/checkpoint") -> InstagramLinkKind.Challenge
        isShortHighlight(path) -> InstagramLinkKind.Highlight
        // Share antes que Post/Reel: /share/p/… también casa el patrón con prefijo de usuario.
        SHARE.matches(path) -> InstagramLinkKind.Share
        REEL_OR_TV.matches(path) -> InstagramLinkKind.Reel
        POST.matches(path) -> InstagramLinkKind.Post
        STORY.matches(path) -> {
            val user = path.trim('/').split('/').getOrNull(1).orEmpty()
            if (user == "highlights") InstagramLinkKind.Highlight else InstagramLinkKind.Story
        }
        isProfilePath(path) -> InstagramLinkKind.Profile
        path.isBlank() || path == "/" -> InstagramLinkKind.Home
        else -> InstagramLinkKind.Other
    }

    private fun storyMediaIdOf(uri: URI, path: String): String? {
        if (!STORY.matches(path) && !path.startsWith("/s/")) return null
        // story_media_id en query…
        STORY_QUERY.find(uri.rawQuery ?: "")?.let { return it.groupValues[1] }
        // …o el ID numérico final de la ruta /stories/{user}/{id}.
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.size == 3 && segments[0] == "stories" &&
            segments[1] != "highlights" && segments[2].all(Char::isDigit)
        ) {
            return segments[2]
        }
        return null
    }

    private fun canonicalOf(uri: URI, path: String): String {
        val base = "https://www.instagram.com$path"
        val query = STORY_QUERY.find(uri.rawQuery ?: "")
        if (query != null && (STORY.matches(path) || path.startsWith("/s/"))) {
            return "$base?story_media_id=${query.groupValues[1]}"
        }
        if (classify(path) == InstagramLinkKind.Post || path.startsWith("/share/p/")) {
            val index = uri.rawQuery.orEmpty().split('&')
                .filter { it.substringBefore('=') == "img_index" }
                .singleOrNull()?.substringAfter('=', "")
            if (index != null && CAROUSEL_INDEX.matches(index)) return "$base?img_index=$index"
        }
        return base
    }

    /** HTTPS estricto: sin userinfo y sin puerto distinto de 443. */
    fun httpsUri(url: String?): URI? {
        if (url.isNullOrBlank()) return null
        return try {
            val uri = URI.create(url)
            if (!"https".equals(uri.scheme, ignoreCase = true) || uri.host == null ||
                uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)
            ) {
                null
            } else {
                uri
            }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
