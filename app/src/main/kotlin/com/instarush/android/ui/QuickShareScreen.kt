package com.instarush.android.ui

import android.os.Trace
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instarush.android.R
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.SharedContent
import com.instarush.domain.model.SharedContentKind
import com.instarush.domain.model.SharedMedia
import com.instarush.domain.model.SharedPost
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.MediaSizePort
import com.instarush.platform.QuickShareSession
import com.instarush.platform.preview.SharedPreviewLoader
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun QuickShareScreen(
    viewModel: QuickShareViewModel,
    session: QuickShareSession,
    previews: SharedPreviewLoader,
    mediaSize: MediaSizePort,
    onClose: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmClose by rememberSaveable(state.carousel.enabled) { mutableStateOf<Boolean?>(null) }
    val close = { if (state.carousel.running) confirmClose = true else onClose() }
    val back = {
        if (state.carousel.running) confirmClose = false else if (!viewModel.back()) onClose()
    }
    val dismissQuick by rememberUpdatedState(close)
    BackHandler(onBack = back)
    confirmClose?.let { closing ->
        AlertDialog(
            onDismissRequest = { confirmClose = null },
            title = { Text(stringResource(R.string.carousel_leave_title)) },
            text = { Text(stringResource(R.string.carousel_leave_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClose = null
                    viewModel.abandonBatch()
                    if (closing || !viewModel.back()) onClose()
                }) { Text(stringResource(R.string.carousel_leave)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClose = null }) { Text(stringResource(R.string.carousel_stay)) }
            },
        )
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { session.controller.webView },
            update = { webView ->
                webView.importantForAccessibility = if (state.authenticating) {
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                } else {
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                }
            },
            modifier = if (state.authenticating) {
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
                    .safeDrawingPadding().imePadding().padding(top = 64.dp)
            } else {
                Modifier.fillMaxSize().alpha(0f)
            },
        )
        if (state.authenticating) {
            AuthBar(viewModel::retry, onClose)
        } else {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.56f))
                    .pointerInput(Unit) { detectTapGestures { dismissQuick() } },
            )
            Box(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()
                        .pointerInput(Unit) { detectTapGestures { } },
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 12.dp,
                ) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val profile = state.profile?.takeUnless { state.showingDetail }
                        val title = when {
                            profile != null -> R.string.share_profile
                            state.showingDetail && state.tab == ProfileTab.Highlights -> R.string.share_highlights
                            else -> state.media.title()
                        }
                        val carouselMedia = state.media?.takeIf {
                            profile == null && it.kind == SharedContentKind.Carousel &&
                                !state.loading && state.issue == null
                        }
                        ShareHeader(
                            title = stringResource(title),
                            onClose = close,
                            onBack = if (state.showingDetail) back else null,
                        ) {
                            CarouselModeAction(carouselMedia, state, viewModel)
                        }
                        val weight = if (state.loading || state.issue != null) null else {
                            state.selectedMedia?.candidate?.let { quickFileWeight(it, state.download, mediaSize) }
                        }
                        if (profile != null) {
                            ProfilePanel(state, profile, previews, mediaSize, weight, viewModel)
                        } else {
                            state.media?.let { media ->
                                if (media.kind == SharedContentKind.HighlightCollection) {
                                    StoryStrip(
                                        media, state.selectedIndex, R.string.share_highlight_story_item,
                                        previews, weight, viewModel::select,
                                    )
                                } else {
                                    key(media) {
                                        MediaPanel(media, state, previews, weight, viewModel)
                                    }
                                }
                            }
                        }
                        when {
                            state.loading -> LoadingStrip()
                            state.issue != null -> ShareProblem(state.issue!!, viewModel, onOpenBrowser)
                            profile != null && state.tab == ProfileTab.Posts && state.selectedPost != null -> {
                                Button(onClick = viewModel::openPost, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(
                                        if (state.selectedPost?.carousel == true) R.string.share_view_carousel
                                        else R.string.share_view_post,
                                    ))
                                }
                            }
                            state.media?.kind == SharedContentKind.Carousel && state.carousel.enabled -> {
                                CarouselActions(state, viewModel)
                                if (state.media?.incomplete == true && !state.carousel.running) {
                                    PartialShare(onOpenBrowser)
                                }
                            }
                            state.selectedMedia != null -> {
                                val asset = state.selectedMedia!!
                                SavePanel(
                                    state, asset,
                                    onSave = { viewModel.downloadSelected() },
                                    onSaveFrame = { viewModel.downloadSelected(asFrame = true) },
                                )
                                val incompleteStories = profile != null && state.tab == ProfileTab.Stories &&
                                    state.stories?.incomplete == true
                                if (asset.candidate == null || state.media?.incomplete == true || incompleteStories) {
                                    PartialShare(onOpenBrowser)
                                }
                            }
                            profile != null && state.tab == ProfileTab.Posts && profile.posts.isEmpty() ->
                                ShareProblem(ShareIssue.NoPosts, viewModel, onOpenBrowser)
                            profile != null && state.tab == ProfileTab.Highlights -> {
                                if (profile.highlights.isEmpty()) {
                                    ShareProblem(ShareIssue.NoHighlights, viewModel, onOpenBrowser)
                                }
                            }
                            profile != null -> Text(
                                stringResource(R.string.share_not_available), style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PartialShare(onOpenBrowser: () -> Unit) {
    Text(
        stringResource(R.string.share_partial),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = onOpenBrowser) { Text(stringResource(R.string.share_open_browser)) }
}

@Composable
private fun AuthBar(onResume: () -> Unit, onClose: () -> Unit) {
    Surface(Modifier.fillMaxWidth()) {
        Row(
            Modifier.safeDrawingPadding().fillMaxWidth().height(64.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShareIconButton("×", R.string.share_close, onClose)
            Text(
                text = stringResource(R.string.sign_in),
                modifier = Modifier.weight(1f).padding(start = 6.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onResume) { Text(stringResource(R.string.share_return_link)) }
        }
    }
}

private fun SharedContent.Media?.title(): Int = when (this?.kind) {
    SharedContentKind.Carousel -> R.string.share_carousel
    SharedContentKind.Story -> R.string.share_story
    SharedContentKind.Stories -> R.string.share_stories
    SharedContentKind.Highlight -> R.string.share_highlight
    SharedContentKind.HighlightCollection -> R.string.share_highlights
    SharedContentKind.Post -> R.string.share_post
    SharedContentKind.Reel -> R.string.share_reel
    null -> R.string.share_quick_title
}

@Composable
private fun ShareHeader(
    title: String,
    onClose: () -> Unit,
    onBack: (() -> Unit)?,
    actions: @Composable () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            ShareIconButton("‹", R.string.share_back, onBack)
        } else {
            Image(
                painter = painterResource(R.drawable.instarush_quick_logo),
                contentDescription = null,
                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)),
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                stringResource(R.string.share_quick_target),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        actions()
        ShareIconButton("×", R.string.share_close, onClose)
    }
}

@Composable
private fun ShareIconButton(glyph: String, description: Int, onClick: () -> Unit) {
    val label = stringResource(description)
    FilledTonalIconButton(onClick, Modifier.semantics { contentDescription = label }) {
        Text(glyph, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun Preview(
    url: String?,
    previews: SharedPreviewLoader,
    label: String?,
    modifier: Modifier = Modifier,
    fit: Boolean = false,
    foreground: Boolean = false,
    traceCarousel: Boolean = false,
) {
    var bitmap by remember(url, previews) {
        mutableStateOf(url?.let(previews::cached)?.asImageBitmap())
    }
    LaunchedEffect(url, previews, foreground, traceCarousel) {
        if (url == null) return@LaunchedEffect
        if (bitmap != null) {
            if (traceCarousel) traceCarouselOperation("InstaRush carousel preview cached") {}
        } else {
            val load: suspend () -> Unit = { bitmap = previews.load(url, foreground)?.asImageBitmap() }
            if (traceCarousel) traceCarouselOperation("InstaRush carousel preview wait", load) else load()
        }
    }
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let {
            Image(
                it,
                contentDescription = label,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun MediaPanel(
    media: SharedContent.Media,
    state: QuickShareState,
    previews: SharedPreviewLoader,
    weight: String?,
    viewModel: QuickShareViewModel,
) {
    val selectedIndex = state.selectedIndex
    val isStory = media.kind == SharedContentKind.Story || media.kind == SharedContentKind.Highlight
    val label = stringResource(R.string.preview_description)
    if (media.kind != SharedContentKind.Carousel) {
        val asset = media.items.getOrNull(selectedIndex) ?: return
        Box(Modifier.fillMaxWidth().height(if (isStory) 238.dp else 198.dp).clip(RoundedCornerShape(18.dp))) {
            Preview(asset.previewUrl, previews, label, Modifier.fillMaxSize(), fit = true, foreground = true)
            if (asset.kind == MediaKind.Video) VideoTag(Modifier.align(Alignment.BottomStart).padding(8.dp))
            if (weight != null) Chip(weight, Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
        return
    }
    if (media.items.isEmpty()) return
    val carousel = state.carousel
    val pager = rememberPagerState(initialPage = selectedIndex) { media.items.size }
    val scope = rememberCoroutineScope()
    val traceCarousel = Trace.isEnabled()
    if (traceCarousel) {
        LaunchedEffect(pager) {
            snapshotFlow { pager.isScrollInProgress }.collectLatest { scrolling ->
                if (scrolling) traceCarouselOperation("InstaRush carousel scroll") { awaitCancellation() }
            }
        }
    }
    LaunchedEffect(pager, carousel.running, carousel.activeId) {
        if (carousel.running) {
            val index = media.items.indexOfFirst { it.id == carousel.activeId }
            if (index >= 0) pager.scrollToPage(index)
        } else {
            pager.scrollToPage(viewModel.state.value.selectedIndex)
            snapshotFlow { pager.currentPage }.collect(viewModel::select)
        }
    }
    LaunchedEffect(pager, previews, carousel.running) {
        if (!carousel.running) {
            snapshotFlow { pager.settledPage }.collectLatest { page ->
                for (index in listOf(page + 1, page - 1)) {
                    val url = media.items.getOrNull(index)?.previewUrl ?: continue
                    // Let a page entering the viewport join an ongoing prefetch during the swipe.
                    snapshotFlow { !pager.isScrollInProgress }.first { it }
                    if (pager.settledPage != page) break
                    previews.load(url)
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(198.dp).clip(RoundedCornerShape(18.dp))) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), userScrollEnabled = !carousel.running) { index ->
            val asset = media.items[index]
            Box(Modifier.fillMaxSize()) {
                Preview(
                    asset.previewUrl, previews, label, Modifier.fillMaxSize(),
                    fit = true, foreground = true, traceCarousel = traceCarousel,
                )
                if (asset.kind == MediaKind.Video) VideoTag(Modifier.align(Alignment.BottomStart).padding(8.dp))
                if (index == selectedIndex && weight != null) {
                    Chip(weight, Modifier.align(Alignment.BottomEnd).padding(8.dp))
                }
            }
        }
        Chip(stringResource(R.string.share_selection_count, pager.currentPage + 1, media.items.size),
            Modifier.align(Alignment.TopEnd).padding(8.dp))
        if (!carousel.running && pager.currentPage > 0) {
            Box(Modifier.align(Alignment.CenterStart).padding(4.dp)) {
                CarouselArrowButton(previous = true) {
                    scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }
                }
            }
        }
        if (!carousel.running && pager.currentPage < media.items.lastIndex) {
            Box(Modifier.align(Alignment.CenterEnd).padding(4.dp)) {
                CarouselArrowButton(previous = false) {
                    scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                }
            }
        }
    }
    val thumbs = rememberLazyListState(pager.currentPage)
    LaunchedEffect(pager.currentPage) { thumbs.animateScrollToItem(pager.currentPage) }
    Column {
        LazyRow(state = thumbs, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(media.items, key = { _, asset -> asset.id }) { index, asset ->
                val canLongPress = !carousel.enabled && !state.busy && !state.loading && state.issue == null &&
                    carousel.canSelect(asset)
                CarouselThumbnail(
                    asset, index, index == pager.currentPage, carousel, previews,
                    onLongClick = if (canLongPress) ({
                        viewModel.enterSelectionMode(index)
                        scope.launch { pager.scrollToPage(index) }
                    }) else null,
                ) {
                    if (carousel.enabled) viewModel.toggleSelection(index)
                    scope.launch { pager.animateScrollToPage(index) }
                }
            }
        }
        CarouselSelectionBar(
            media = media,
            carousel = carousel,
            visible = carousel.enabled && !carousel.running && carousel.attemptIds.isEmpty() &&
                !state.loading && state.issue == null,
            onToggleAll = viewModel::toggleSelectAll,
        )
    }
}

@Composable
private fun ProfilePanel(
    state: QuickShareState,
    profile: SharedContent.Profile,
    previews: SharedPreviewLoader,
    mediaSize: MediaSizePort,
    weight: String?,
    viewModel: QuickShareViewModel,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Preview(profile.avatar?.previewUrl, previews, null, Modifier.size(43.dp).clip(CircleShape))
        Text(
            stringResource(R.string.share_username, profile.username),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        val avatarSaved = state.avatarDownload is DownloadUiState.Completed
        val downloadLabel = stringResource(
            if (avatarSaved) R.string.share_avatar_saved else R.string.share_download_avatar,
        )
        FilledTonalButton(
            onClick = viewModel::downloadAvatar,
            enabled = state.canDownloadAvatar,
            modifier = Modifier.widthIn(max = 156.dp).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        ) {
            if (!avatarSaved) {
                Icon(
                    painterResource(R.drawable.ic_download),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                stringResource(if (avatarSaved) R.string.share_saved else R.string.share_avatar),
                modifier = Modifier.padding(start = if (avatarSaved) 0.dp else 6.dp)
                    .clearAndSetSemantics { contentDescription = downloadLabel },
            )
        }
    }
    if (state.avatarDownload == DownloadUiState.Idle || state.avatarDownload is DownloadUiState.Failed) {
        profile.avatar?.candidate?.let {
            MediaDownloadDetails(it, mediaSize, unknownDimensions = R.string.share_dimensions_unknown)
        }
    }
    if (state.avatarDownload != DownloadUiState.Idle) {
        DownloadFeedback(state.avatarDownload)
    }
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.fillMaxWidth().padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            val sections = listOf(
                ProfileTab.Stories to R.string.share_stories,
                ProfileTab.Highlights to R.string.share_highlights, ProfileTab.Posts to R.string.share_posts,
            )
            sections.forEach { (tab, label) ->
                val active = tab == state.tab
                Surface(
                    onClick = { viewModel.tab(tab) },
                    shape = RoundedCornerShape(20.dp),
                    color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { selected = active },
                ) {
                    Box(Modifier.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(label), style = MaterialTheme.typography.labelLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
    when (state.tab) {
        ProfileTab.Stories -> state.stories?.let { stories ->
            StoryStrip(stories, state.selectedStory, R.string.share_story_item, previews, weight, viewModel::select)
        }
        ProfileTab.Highlights -> if (profile.highlights.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(profile.highlights, key = { _, collection -> collection.id }) { index, collection ->
                    val label = collection.title ?: stringResource(R.string.share_highlight_item, index + 1)
                    Column(Modifier.width(88.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Tile(collection.previewUrl, label, false, false, false, previews, Modifier.size(72.dp)) {
                            viewModel.openHighlight(collection)
                        }
                        Text(
                            label, style = MaterialTheme.typography.labelMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clearAndSetSemantics { },
                        )
                    }
                }
            }
        }
        ProfileTab.Posts -> if (profile.posts.isNotEmpty()) {
            ProfileGrid(profile, state.selectedPost, state.loadingMore, previews, viewModel)
        }
    }
}

@Composable
private fun StoryStrip(
    media: SharedContent.Media,
    selectedIndex: Int,
    itemLabel: Int,
    previews: SharedPreviewLoader,
    weight: String?,
    onSelect: (Int) -> Unit,
) {
    val list = rememberLazyListState(selectedIndex)
    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(media.items, key = { _, asset -> asset.id }) { index, asset ->
            Tile(
                asset.previewUrl, stringResource(itemLabel, index + 1),
                asset.kind == MediaKind.Video, false, index == selectedIndex, previews,
                Modifier.size(width = 104.dp, height = 133.dp), weight = weight.takeIf { index == selectedIndex },
            ) { onSelect(index) }
        }
    }
}

@Composable
private fun ProfileGrid(
    profile: SharedContent.Profile,
    selected: SharedPost?,
    loadingMore: Boolean,
    previews: SharedPreviewLoader,
    viewModel: QuickShareViewModel,
) {
    val grid = rememberLazyGridState()
    val count = profile.posts.size
    LaunchedEffect(grid, count, profile.canLoadMore, loadingMore) {
        if (profile.canLoadMore && !loadingMore) {
            snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                .filter { it >= 0 && it >= count - 3 }.collect { viewModel.morePosts() }
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = grid,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 199.dp),
    ) {
        items(profile.posts, key = SharedPost::url) { post ->
            val index = profile.posts.indexOf(post)
            Tile(
                post.previewUrl, stringResource(R.string.share_post_item, index + 1), post.video, post.carousel,
                selected?.url == post.url, previews, Modifier.height(70.dp),
            ) { viewModel.selectPost(post) }
        }
    }
    if (loadingMore) LoadingStrip(R.string.share_loading_posts)
}

@Composable
private fun Tile(
    url: String?,
    label: String,
    video: Boolean,
    carousel: Boolean,
    active: Boolean,
    previews: SharedPreviewLoader,
    modifier: Modifier,
    weight: String? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val position = if (active) MaterialTheme.colorScheme.primary else Color.Transparent
    Box(
        modifier.clip(shape).border(2.dp, position, shape)
            .semantics { contentDescription = label; selected = active }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Preview(url, previews, null, Modifier.fillMaxSize().padding(2.dp).clip(RoundedCornerShape(8.dp)))
        if (carousel || video) Chip(if (carousel) "▣" else "▶", Modifier.align(Alignment.TopEnd).padding(4.dp))
        if (weight != null) Chip(weight, Modifier.align(Alignment.BottomEnd).padding(8.dp))
    }
}

@Composable
internal fun Chip(label: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = Color(0xD9101510),
        contentColor = Color(0xFFF2F5EF),
    ) {
        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun VideoTag(modifier: Modifier = Modifier) {
    Chip(stringResource(R.string.share_video), modifier)
}

private suspend fun traceCarouselOperation(section: String, block: suspend () -> Unit) {
    val cookie = System.identityHashCode(currentCoroutineContext())
    Trace.beginAsyncSection(section, cookie)
    try {
        block()
    } finally {
        Trace.endAsyncSection(section, cookie)
    }
}

@Composable
private fun quickFileWeight(candidate: MediaCandidate, download: DownloadUiState, mediaSize: MediaSizePort): String {
    val savedBytes = (download as? DownloadUiState.Completed)?.savedBytes
    if (savedBytes != null) return localizedBytes(savedBytes)
    val size = rememberTransferSize(candidate, mediaSize) ?: return stringResource(R.string.share_weight_loading)
    val bytes = size.bytes ?: return stringResource(R.string.share_weight_unknown)
    val weight = localizedBytes(bytes)
    return if (candidate.hasSeparateAudio) stringResource(R.string.share_weight_estimated, weight) else weight
}

@Composable
private fun SavePanel(
    state: QuickShareState,
    asset: SharedMedia,
    onSave: () -> Unit,
    onSaveFrame: () -> Unit,
) {
    val download = state.download
    val frame = state.frameDownload
    val video = asset.candidate?.kind == MediaKind.Video
    val busy = state.busy || download is DownloadUiState.Running || frame is DownloadUiState.Running
    val label = when {
        download is DownloadUiState.Completed && video -> R.string.video_saved
        download is DownloadUiState.Completed -> R.string.share_saved
        download is DownloadUiState.Running -> R.string.saving
        video -> R.string.save_video
        state.profile != null && !state.showingDetail && state.tab == ProfileTab.Stories -> R.string.share_download_story
        state.media?.kind == SharedContentKind.Carousel || state.media?.kind == SharedContentKind.HighlightCollection ->
            R.string.share_download_selection
        else -> R.string.share_download
    }
    if (frame !is DownloadUiState.Running && (download == DownloadUiState.Idle || download is DownloadUiState.Failed)) {
        asset.candidate?.let {
            Text(
                mediaDimensions(it, R.string.share_dimensions_unknown),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onSave,
            enabled = asset.candidate != null && !busy && download !is DownloadUiState.Completed,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) {
            Text(stringResource(label))
        }
        AnimatedVisibility(
            visible = video,
            enter = expandHorizontally(tween(260), expandFrom = Alignment.End) +
                fadeIn(tween(170, delayMillis = 80)) +
                scaleIn(tween(200, delayMillis = 60), initialScale = 0.88f),
            exit = shrinkHorizontally(tween(260), shrinkTowards = Alignment.End) +
                fadeOut(tween(130)) + scaleOut(tween(180), targetScale = 0.88f),
        ) {
            val frameLabel = stringResource(R.string.save_video_frame)
            val frameStatus = when (frame) {
                is DownloadUiState.Running -> stringResource(R.string.saving_frame)
                is DownloadUiState.Completed -> stringResource(R.string.frame_saved)
                else -> null
            }
            Box(Modifier.padding(start = 8.dp)) {
                OutlinedIconButton(
                    onClick = onSaveFrame,
                    enabled = video && !busy && frame !is DownloadUiState.Completed,
                    modifier = Modifier.size(48.dp).semantics {
                        if (!video) hideFromAccessibility()
                        if (frameStatus != null) stateDescription = frameStatus
                    },
                    shape = CircleShape,
                ) {
                    Icon(painterResource(R.drawable.ic_video_frame), contentDescription = frameLabel)
                }
            }
        }
    }
    if (download != DownloadUiState.Idle) DownloadFeedback(download)
    if (video && frame != DownloadUiState.Idle) {
        DownloadFeedback(frame, transferLabel = R.string.saving_frame, completedLabel = R.string.frame_saved)
    }
    if (download == DownloadUiState.Idle && frame == DownloadUiState.Idle) DownloadFeedback(download, busy)
}

@Composable
private fun DownloadFeedback(
    download: DownloadUiState,
    busy: Boolean = false,
    transferLabel: Int? = null,
    completedLabel: Int? = null,
) {
    val status = when {
        download is DownloadUiState.Running -> {
            DownloadProgressLine(download, transferLabel = transferLabel)
            return
        }
        download is DownloadUiState.Failed -> download.error.toUiMessage().toStringRes()
        download is DownloadUiState.Completed -> completedLabel ?: return
        download == DownloadUiState.Idle && busy -> R.string.share_download_busy
        else -> return
    }
    Text(
        stringResource(status),
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ShareProblem(issue: ShareIssue, viewModel: QuickShareViewModel, onOpenBrowser: () -> Unit) {
    val message = when (issue) {
        ShareIssue.InvalidLink -> R.string.invalid_link
        ShareIssue.Login -> R.string.share_login_needed
        ShareIssue.Challenge -> R.string.share_challenge
        ShareIssue.RateLimit -> R.string.rate_limit
        ShareIssue.PageError -> R.string.page_error
        ShareIssue.NotAvailable -> R.string.share_not_available
        ShareIssue.NoPosts -> R.string.share_no_posts
        ShareIssue.NoHighlights -> R.string.share_no_highlights
    }
    Text(
        stringResource(message),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
    )
    if (issue != ShareIssue.InvalidLink) {
        val action = if (issue == ShareIssue.Login || issue == ShareIssue.Challenge) {
            viewModel::signIn
        } else {
            viewModel::retry
        }
        Button(
            onClick = action,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(when (issue) {
                ShareIssue.Login -> R.string.sign_in
                ShareIssue.Challenge -> R.string.share_verify
                else -> R.string.share_retry
            }))
        }
        TextButton(onClick = onOpenBrowser) { Text(stringResource(R.string.share_open_browser)) }
    }
}

@Composable
private fun LoadingStrip(label: Int = R.string.loading) {
    LinearProgressIndicator(Modifier.fillMaxWidth())
    Text(
        stringResource(label),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
