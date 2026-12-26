package com.instarush.platform.bridge

import com.instarush.domain.model.BrowserSnapshot
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.PageStatus
import com.instarush.domain.model.SharedContent
import com.instarush.domain.model.SharedContentKind
import com.instarush.domain.model.SharedHighlight
import com.instarush.domain.model.SharedMedia
import com.instarush.domain.model.SharedPost
import com.instarush.domain.policy.DownloadRequestPolicy
import com.instarush.domain.policy.InstagramLinkKind
import com.instarush.domain.policy.InstagramUrlPolicy
import com.instarush.domain.policy.MediaUrlPolicy
import com.instarush.domain.port.SharedPagePort
import com.instarush.platform.browser.BrowserController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.coroutines.resume

/** Read-only, same-document evaluation in the dedicated Instagram WebView. */
class SharedPageResolver(private val controller: BrowserController) : SharedPagePort {
    private var navigationAtLoad = -1L

    override val snapshot: BrowserSnapshot
        get() = if (controller.navigationCount == navigationAtLoad) {
            BrowserSnapshot(pageStatus = PageStatus.Loading, isLoading = true)
        } else {
            controller.snapshot.value
        }

    override fun load(url: String) {
        navigationAtLoad = controller.navigationCount
        controller.load(url)
    }

    override fun goBack(): Boolean = controller.goBack()

    override suspend fun inspect(target: String, allStories: Boolean, morePosts: Boolean): SharedContent =
        withContext(Dispatchers.Main.immediate) {
            val page = controller.currentUrl() ?: return@withContext SharedContent.Pending
            val navigation = controller.navigationCount
            if (navigation == navigationAtLoad ||
                !InstagramUrlPolicy.isInstagramHost(InstagramUrlPolicy.httpsUri(page)?.host) ||
                InstagramUrlPolicy.extractCanonical(target) != target
            ) {
                return@withContext SharedContent.Pending
            }
            val script = buildString {
                if (!controller.documentStartSupported) {
                    append(controller.bootstrapScript)
                    append('\n')
                }
                append(controller.detectorScript)
                append("\n;window.__instaRushResolveShare?.(")
                append(JSONObject.quote(target))
                append(", $allStories, $morePosts);")
            }
            val result = withTimeoutOrNull(1_500L) {
                suspendCancellableCoroutine { continuation ->
                    controller.webView.evaluateJavascript(script) { value ->
                        if (continuation.isActive) continuation.resume(value)
                    }
                }
            }
            if (controller.currentUrl() != page || controller.navigationCount != navigation) {
                return@withContext SharedContent.Pending
            }
            SharedPayloadMapper.map(result, page)
        }
}

internal object SharedPayloadMapper {
    fun map(raw: String?, page: String): SharedContent {
        if (raw.isNullOrEmpty() || raw.length > MAX_PAYLOAD_CHARS) return SharedContent.Pending
        val json = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return SharedContent.Pending
        }
        if (json.optInt("schema") != 1 || json.optString("page") != page) return SharedContent.Pending
        return when (json.optString("status")) {
            "media" -> media(json, page)
            "profile" -> profile(json, page)
            "login" -> SharedContent.LoginRequired
            "unsupported" -> SharedContent.Unsupported
            else -> SharedContent.Pending
        }
    }

    private fun media(json: JSONObject, page: String): SharedContent {
        val kind = when (json.optString("kind")) {
            "post" -> SharedContentKind.Post
            "reel" -> SharedContentKind.Reel
            "carousel" -> SharedContentKind.Carousel
            "story" -> SharedContentKind.Story
            "highlight" -> SharedContentKind.Highlight
            "highlightCollection" -> SharedContentKind.HighlightCollection
            "stories" -> SharedContentKind.Stories
            else -> return SharedContent.Pending
        }
        val expectedRoute = when (kind) {
            SharedContentKind.Post, SharedContentKind.Carousel -> InstagramLinkKind.Post
            SharedContentKind.Reel -> InstagramLinkKind.Reel
            SharedContentKind.Story, SharedContentKind.Stories -> InstagramLinkKind.Story
            SharedContentKind.Highlight, SharedContentKind.HighlightCollection -> InstagramLinkKind.Highlight
        }
        if (InstagramUrlPolicy.parse(page)?.kind != expectedRoute) return SharedContent.Pending
        val array = json.optJSONArray("items") ?: return SharedContent.Pending
        val range = when (kind) {
            SharedContentKind.Carousel -> 2..20
            SharedContentKind.Stories, SharedContentKind.HighlightCollection -> 1..64
            else -> 1..1
        }
        if (array.length() !in range) return SharedContent.Pending
        val items = (0 until array.length()).map { index ->
            asset(array.optJSONObject(index)) ?: return SharedContent.Pending
        }
        val index = json.optInt("selectedIndex", -1)
        if (index !in items.indices || items.distinctBy(SharedMedia::id).size != items.size) {
            return SharedContent.Pending
        }
        val incomplete = json.optBoolean("incomplete") || items.any { it.candidate == null }
        return SharedContent.Media(kind, items, index, incomplete)
    }

    private fun profile(json: JSONObject, page: String): SharedContent {
        val parsed = InstagramUrlPolicy.parse(page)
        val username = json.optString("username")
        if (parsed?.kind != InstagramLinkKind.Profile ||
            !InstagramUrlPolicy.httpsUri(page)?.rawPath.orEmpty().trim('/').equals(username, ignoreCase = true)
        ) {
            return SharedContent.Pending
        }
        val avatar = asset(json.optJSONObject("avatar"))?.takeIf { it.id == username && it.kind == MediaKind.Image }
        val rawPosts = json.optJSONArray("posts") ?: JSONArray()
        val posts = (0 until rawPosts.length().coerceAtMost(160)).mapNotNull { index ->
            val post = rawPosts.optJSONObject(index) ?: return@mapNotNull null
            val path = post.optString("url")
            if (!POST_PATH.matches(path)) return@mapNotNull null
            val url = "https://${InstagramUrlPolicy.WWW_HOST}$path"
            SharedPost(url, preview(post), post.optBoolean("carousel"), post.optBoolean("video"))
        }.distinctBy(SharedPost::url)
        val rawHighlights = json.optJSONArray("highlights") ?: JSONArray()
        val highlights = (0 until rawHighlights.length().coerceAtMost(160)).mapNotNull { index ->
            val collection = rawHighlights.optJSONObject(index) ?: return@mapNotNull null
            val id = collection.optString("id").takeIf(HIGHLIGHT_ID::matches) ?: return@mapNotNull null
            val title = (collection.opt("title") as? String)?.trim()?.take(120)?.takeIf(String::isNotEmpty)
            SharedHighlight(id, title, preview(collection))
        }.distinctBy(SharedHighlight::id)
        return SharedContent.Profile(username, avatar, posts, json.optBoolean("canLoadMore"), highlights)
    }

    private fun asset(json: JSONObject?): SharedMedia? {
        json ?: return null
        val id = json.optString("id").takeIf { ASSET_ID.matches(it) } ?: return null
        val kind = when (json.optString("kind")) {
            "image" -> MediaKind.Image
            "video" -> MediaKind.Video
            else -> return null
        }
        val url = json.optString("url").takeIf(MediaUrlPolicy::isProgressiveMediaUrl)
        val audio = json.optString("audioUrl").takeIf(String::isNotBlank)
        val candidate = if (url != null && (audio == null || kind == MediaKind.Video && audio != url)) {
            MediaCandidate(
                kind = kind,
                url = url,
                audioUrl = audio,
                width = json.optInt("width").coerceAtLeast(0),
                height = json.optInt("height").coerceAtLeast(0),
            ).takeIf { DownloadRequestPolicy.validate(it.toDownloadRequest()) == null }
        } else {
            null
        }
        return SharedMedia(id, kind, candidate, preview(json) ?: url?.takeIf { kind == MediaKind.Image })
    }

    private fun preview(json: JSONObject): String? =
        json.optString("previewUrl").takeIf(MediaUrlPolicy::isProgressiveMediaUrl)

    private val POST_PATH = Regex("/(?:p|reel)/[A-Za-z0-9_-]{1,64}/")
    private val HIGHLIGHT_ID = Regex("[0-9]{1,30}")
    private val ASSET_ID = Regex("[A-Za-z0-9_.-]{1,64}")
    private const val MAX_PAYLOAD_CHARS = 1_600_000
}
