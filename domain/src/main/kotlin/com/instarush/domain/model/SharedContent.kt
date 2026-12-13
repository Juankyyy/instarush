package com.instarush.domain.model

data class SharedMedia(
    val id: String,
    val kind: MediaKind,
    val candidate: MediaCandidate?,
    val previewUrl: String?,
)

data class SharedPost(val url: String, val previewUrl: String?, val carousel: Boolean, val video: Boolean)

data class SharedHighlight(val id: String, val title: String?, val previewUrl: String?)

enum class SharedContentKind { Post, Reel, Carousel, Story, Highlight, Stories, HighlightCollection }

sealed interface SharedContent {
    data class Media(
        val kind: SharedContentKind,
        val items: List<SharedMedia>,
        val selectedIndex: Int,
        val incomplete: Boolean,
    ) : SharedContent

    data class Profile(
        val username: String,
        val avatar: SharedMedia?,
        val posts: List<SharedPost>,
        val canLoadMore: Boolean,
        val highlights: List<SharedHighlight> = emptyList(),
    ) : SharedContent

    data object Pending : SharedContent
    data object LoginRequired : SharedContent
    data object Unsupported : SharedContent
}
