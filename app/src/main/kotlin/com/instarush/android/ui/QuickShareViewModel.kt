package com.instarush.android.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.instarush.domain.error.AppError
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.PageStatus
import com.instarush.domain.model.SharedContent
import com.instarush.domain.model.SharedContentKind
import com.instarush.domain.model.SharedHighlight
import com.instarush.domain.model.SharedMedia
import com.instarush.domain.model.SharedPost
import com.instarush.domain.policy.InstagramLinkKind
import com.instarush.domain.policy.InstagramUrlPolicy
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.SharedPagePort
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URLEncoder

internal enum class ProfileTab { Stories, Posts, Highlights }
internal enum class ShareIssue { InvalidLink, Login, Challenge, RateLimit, PageError, NotAvailable, NoPosts, NoHighlights }

internal data class QuickShareState(
    val media: SharedContent.Media? = null,
    val profile: SharedContent.Profile? = null,
    val stories: SharedContent.Media? = null,
    val tab: ProfileTab = ProfileTab.Posts,
    val showingDetail: Boolean = false,
    val selectedIndex: Int = 0,
    val selectedStory: Int = 0,
    val selectedPost: SharedPost? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val issue: ShareIssue? = null,
    val authenticating: Boolean = false,
    val busy: Boolean = false,
    val download: DownloadUiState = DownloadUiState.Idle,
    val frameDownload: DownloadUiState = DownloadUiState.Idle,
    val avatarDownload: DownloadUiState = DownloadUiState.Idle,
    val carousel: CarouselSelectionState = CarouselSelectionState(),
) {
    val canDownloadAvatar: Boolean
        get() = profile?.avatar?.candidate != null && !showingDetail && !authenticating && !busy &&
            avatarDownload !is DownloadUiState.Running && avatarDownload !is DownloadUiState.Completed

    val selectedMedia: SharedMedia?
        get() = when {
            showingDetail || profile == null -> media?.items?.getOrNull(selectedIndex)
            tab == ProfileTab.Stories -> stories?.items?.getOrNull(selectedStory)
            else -> null
        }
}

internal class QuickShareViewModel(
    private val savedState: SavedStateHandle,
    private val globalDownload: StateFlow<DownloadUiState>,
    private val startDownload: (DownloadRequest) -> StateFlow<DownloadUiState>?,
) : ViewModel() {
    private enum class Destination { Root, Post, Stories, Highlight }
    private data class SelectedDownload(val key: String, val state: DownloadUiState)

    private var root: String? = savedState[ROOT]
    private var target: String? = root
    private var destination = Destination.Root
    private var page: SharedPagePort? = null
    private var loadedUrl: String? = null
    private var pageJob: Job? = null
    private var downloadJob: Job? = null
    private var downloadGeneration = 0
    private var lastDownload: SelectedDownload? = null
    private var lastFrameDownload: SelectedDownload? = null
    private val carouselDownloads = CarouselDownloadCoordinator(startDownload)
    private var batchJob: Job? = null
    private val _state = MutableStateFlow(QuickShareState(busy = globalDownload.value is DownloadUiState.Running))
    val state = _state.asStateFlow()
    val browserLink: String? get() = target ?: root

    init {
        viewModelScope.launch {
            globalDownload.collect { observed -> _state.update { it.copy(busy = observed is DownloadUiState.Running) } }
        }
    }

    fun attach(session: SharedPagePort) {
        page = session
        loadedUrl = null
        when {
            _state.value.authenticating -> signIn()
            _state.value.loading || (_state.value.profile == null && _state.value.media == null &&
                _state.value.issue == null && root != null) -> resolve()
        }
    }

    fun detach(session: SharedPagePort) {
        if (page !== session) return
        pageJob?.cancel()
        page = null
        loadedUrl = null
        _state.update { it.copy(loadingMore = false) }
    }

    fun openShare(text: String?) {
        pageJob?.cancel()
        batchJob?.cancel()
        downloadGeneration++
        downloadJob?.cancel()
        lastDownload = null
        lastFrameDownload = null
        root = InstagramUrlPolicy.extractCanonical(text)
        savedState[ROOT] = root
        target = root
        destination = Destination.Root
        _state.update { QuickShareState(issue = if (root == null) ShareIssue.InvalidLink else null, busy = it.busy) }
        if (root != null) resolve()
    }

    fun select(index: Int) {
        val current = _state.value
        if (current.profile != null && !current.showingDetail && current.tab == ProfileTab.Stories) {
            if (current.stories?.items?.indices?.contains(index) != true) return
            _state.update { it.copy(selectedStory = index).withSelectedDownload() }
        } else {
            if (current.media?.items?.indices?.contains(index) != true) return
            _state.update { it.copy(selectedIndex = index).withSelectedDownload() }
        }
    }

    fun selectPost(post: SharedPost) {
        _state.update { it.copy(selectedPost = post) }
    }

    fun openPost() {
        val post = _state.value.selectedPost ?: return
        _state.update {
            it.copy(
                showingDetail = true, issue = null, media = null, loadingMore = false,
                carousel = CarouselSelectionState(),
            ).withSelectedDownload()
        }
        target = post.url
        destination = Destination.Post
        resolve()
    }

    fun openHighlight(collection: SharedHighlight) {
        val current = _state.value
        if (current.showingDetail || current.tab != ProfileTab.Highlights ||
            current.profile?.highlights?.contains(collection) != true
        ) return
        _state.update { it.copy(showingDetail = true, issue = null, media = null, loadingMore = false) }
        target = "${InstagramUrlPolicy.HOME}stories/highlights/${collection.id}/"
        destination = Destination.Highlight
        showSelectedDownload()
        resolve()
    }

    fun tab(tab: ProfileTab) {
        val profile = _state.value.profile ?: return
        if (tab == _state.value.tab || _state.value.showingDetail) return
        pageJob?.cancel()
        destination = if (tab == ProfileTab.Stories) Destination.Stories else Destination.Root
        target = if (tab == ProfileTab.Stories) "${InstagramUrlPolicy.HOME}stories/${profile.username}/" else root
        _state.update { it.copy(tab = tab, loading = false, issue = null, loadingMore = false).withSelectedDownload() }
        if ((tab == ProfileTab.Stories && _state.value.stories == null) ||
            (tab == ProfileTab.Highlights && profile.highlights.isEmpty())
        ) resolve()
    }

    fun back(): Boolean {
        if (_state.value.authenticating) {
            if (page?.goBack() == true) return true
            retry()
            return true
        }
        if (_state.value.carousel.enabled) {
            exitSelectionMode()
            return true
        }
        if (!_state.value.showingDetail) return false
        pageJob?.cancel()
        target = root
        destination = Destination.Root
        _state.update {
            it.copy(
                showingDetail = false, media = null, issue = null, loading = false, carousel = CarouselSelectionState(),
            ).withSelectedDownload()
        }
        return true
    }

    fun retry() {
        _state.update { it.copy(authenticating = false) }
        resolve()
    }

    fun signIn() {
        val session = page ?: return
        val link = target ?: return
        pageJob?.cancel()
        val current = _state.value
        val continuingChallenge = session.snapshot.pageStatus == PageStatus.Challenge &&
            (current.issue == ShareIssue.Challenge || current.carousel.pauseReason == AppError.ChallengeRequired)
        val returnPath = link.removePrefix(InstagramUrlPolicy.HOME)
        val encoded = URLEncoder.encode("/$returnPath", Charsets.UTF_8.name())
        _state.update { it.copy(authenticating = true, loading = false, loadingMore = false, issue = null) }
        if (!continuingChallenge) session.load("${InstagramUrlPolicy.LOGIN}?next=$encoded")
        loadedUrl = null
        pageJob = viewModelScope.launch {
            repeat(LOGIN_ATTEMPTS) {
                val snap = session.snapshot
                val kind = InstagramUrlPolicy.parse(snap.url)?.kind
                if (snap.pageStatus == PageStatus.ContentIdle &&
                    (kind == InstagramLinkKind.Home || kind in RESOLVED_LINKS)
                ) {
                    _state.update { it.copy(authenticating = false) }
                    // Instagram may normalize the username or expand a share link after sign-in.
                    // Always reload the requested link rather than binding to the destination of the login redirect.
                    resolve()
                    return@launch
                }
                delay(250)
            }
        }
    }

    fun morePosts() {
        val current = _state.value
        val previous = current.profile ?: return
        val session = page ?: return
        if (!previous.canLoadMore || current.loadingMore || current.showingDetail || current.tab != ProfileTab.Posts) {
            return
        }
        val url = "${InstagramUrlPolicy.HOME}${previous.username}/"
        _state.update { it.copy(loadingMore = true) }
        pageJob?.cancel()
        if (loadedUrl != url) {
            loadedUrl = url
            session.load(url)
        }
        pageJob = viewModelScope.launch {
            var collected = previous
            repeat(PAGINATION_ATTEMPTS) {
                val next = session.inspect(url, morePosts = true) as? SharedContent.Profile
                if (next != null && next.username.equals(previous.username, ignoreCase = true)) {
                    collected = mergeProfile(next, collected)
                    val merged = (previous.posts + next.posts).associateBy(SharedPost::url).values.take(MAX_POSTS)
                    if (merged.size > previous.posts.size) {
                        _state.update {
                            it.copy(
                                profile = collected.copy(
                                    posts = merged,
                                    canLoadMore = next.canLoadMore && merged.size < MAX_POSTS,
                                ),
                                loadingMore = false,
                            )
                        }
                        return@launch
                    }
                }
                delay(400)
            }
            _state.update {
                it.copy(profile = collected.copy(posts = previous.posts, canLoadMore = false), loadingMore = false)
            }
        }
    }

    fun downloadSelected(asFrame: Boolean = false) {
        val current = _state.value
        val asset = current.selectedMedia ?: return
        val candidate = asset.candidate ?: return
        val key = fileKey() ?: return
        val downloadTarget = target
        if (current.loading || current.authenticating || current.carousel.enabled) return
        val shown = if (asFrame) current.frameDownload else current.download
        if (shown is DownloadUiState.Completed || shown is DownloadUiState.Running) return
        val request = if (asFrame) candidate.toFrameRequest() ?: return else candidate.toDownloadRequest()
        trackDownload(request) { update ->
            val tracked = SelectedDownload(key, update)
            when {
                asFrame -> {
                    lastFrameDownload = tracked
                    showSelectedDownload()
                }
                current.media?.kind == SharedContentKind.Carousel -> {
                    if (target == downloadTarget && _state.value.media?.kind == SharedContentKind.Carousel) {
                        updateCarousel { it.copy(results = it.results + (asset.id to update)) }
                    }
                }
                else -> {
                    lastDownload = tracked
                    showSelectedDownload()
                }
            }
        }
    }

    fun enterSelectionMode(index: Int = _state.value.selectedIndex) {
        val current = _state.value
        val items = carouselItems(current)
        if (current.carousel.enabled || !canStartDownload() || items.none(current.carousel::canSelect)) return
        select(index)
        val selected = items.getOrNull(index)?.takeIf(current.carousel::canSelect)
        updateCarousel { it.copy(enabled = true, selectedIds = setOfNotNull(selected?.id)) }
    }

    fun toggleSelection(index: Int) {
        val current = _state.value
        val carousel = current.carousel
        if (!carousel.enabled || carousel.running) return
        val asset = carouselItems(current).getOrNull(index) ?: return
        select(index)
        if (carousel.attemptIds.isNotEmpty() || !carousel.canSelect(asset)) return
        updateCarousel {
            val ids = if (asset.id in it.selectedIds) it.selectedIds - asset.id else it.selectedIds + asset.id
            it.copy(selectedIds = ids)
        }
    }

    fun toggleSelectAll() {
        val current = _state.value
        val carousel = current.carousel
        if (!carousel.enabled || carousel.running || carousel.attemptIds.isNotEmpty()) return
        val ids = carouselItems(current).filter(carousel::canSelect).map(SharedMedia::id).toSet()
        updateCarousel { it.copy(selectedIds = if (it.selectedIds == ids) emptySet() else ids) }
    }

    fun exitSelectionMode() {
        if (!_state.value.carousel.running) updateCarousel(CarouselSelectionState::exit)
    }

    fun stopBatch() {
        if (_state.value.carousel.running) updateCarousel { it.copy(stopping = true) }
    }

    fun abandonBatch() {
        batchJob?.cancel()
        updateCarousel(CarouselSelectionState::exit)
    }

    fun downloadSelection() {
        val current = _state.value
        if (current.carousel.attemptIds.isNotEmpty()) return
        startBatch(carouselItems(current).filter {
            it.id in current.carousel.selectedIds && current.carousel.canSelect(it)
        }.map(SharedMedia::id))
    }

    fun retryFailed() {
        val current = _state.value
        if (current.carousel.pendingIds.isNotEmpty()) return
        val failures = current.carousel.failedIds.toSet()
        val ordered = carouselItems(current).map(SharedMedia::id).filter { it in failures }
        startBatch(ordered + (failures - ordered.toSet()))
    }

    fun resumePending() {
        val carousel = _state.value.carousel
        startBatch(carousel.pendingIds, carousel.attemptIds)
    }

    private fun startBatch(ids: List<String>, attemptIds: List<String> = ids) {
        val current = _state.value
        if (ids.isEmpty() || !current.carousel.enabled || current.loading || current.authenticating ||
            current.issue != null || !canStartDownload()
        ) return
        updateCarousel {
            it.copy(
                attemptIds = attemptIds, pendingIds = ids, activeId = null, progress = null,
                running = true, stopping = false, pauseReason = null,
            )
        }
        batchJob = viewModelScope.launch {
            for (id in ids) {
                if (_state.value.carousel.stopping) break
                val pageError = when (page?.snapshot?.pageStatus) {
                    PageStatus.LoginNeeded -> AppError.LoginRequired
                    PageStatus.Challenge -> AppError.ChallengeRequired
                    PageStatus.RateLimited -> AppError.RateLimited
                    else -> null
                }
                if (pageError != null) {
                    updateCarousel { it.copy(pauseReason = pageError) }
                    break
                }
                val items = carouselItems(_state.value)
                val index = items.indexOfFirst { it.id == id }
                val asset = items.getOrNull(index)
                val candidate = asset?.candidate
                val result = if (candidate == null) {
                    DownloadUiState.Failed(AppError.MediaUnavailable)
                } else {
                    select(index)
                    updateCarousel { it.copy(activeId = id, progress = DownloadUiState.Running(0)) }
                    carouselDownloads.download(candidate.toDownloadRequest()) { progress ->
                        updateCarousel { it.copy(progress = progress) }
                    } ?: break
                }
                val error = (result as? DownloadUiState.Failed)?.error
                val pause = error?.takeIf(carouselDownloads::shouldPause)
                updateCarousel {
                    it.copy(
                        results = it.results + (id to result),
                        pendingIds = if (pause == null) it.pendingIds - id else it.pendingIds,
                        activeId = null, progress = null, pauseReason = pause,
                    )
                }
                if (pause != null) break
            }
            updateCarousel { it.copy(activeId = null, progress = null, running = false, stopping = false) }
        }
    }

    private fun carouselItems(state: QuickShareState): List<SharedMedia> =
        state.media?.takeIf { it.kind == SharedContentKind.Carousel }?.items.orEmpty()

    private fun updateCarousel(transform: (CarouselSelectionState) -> CarouselSelectionState) {
        _state.update { it.copy(carousel = transform(it.carousel)).withSelectedDownload() }
    }

    fun downloadAvatar() {
        val current = _state.value
        if (!current.canDownloadAvatar) return
        val avatar = current.profile?.avatar?.candidate ?: return
        trackDownload(avatar.toDownloadRequest()) { update -> _state.update { it.copy(avatarDownload = update) } }
    }

    private fun trackDownload(request: DownloadRequest, onUpdate: (DownloadUiState) -> Unit) {
        if (!canStartDownload()) return
        val tracked = startDownload(request) ?: return
        downloadJob?.cancel()
        val downloadId = ++downloadGeneration
        onUpdate(tracked.value)
        downloadJob = viewModelScope.launch {
            tracked.first { update ->
                if (downloadId == downloadGeneration) onUpdate(update)
                update is DownloadUiState.Completed || update is DownloadUiState.Failed
            }
        }
    }

    private fun canStartDownload(): Boolean =
        !_state.value.carousel.running && globalDownload.value !is DownloadUiState.Running && downloadJob?.isActive != true

    private fun resolve() {
        val link = target ?: return
        val session = page ?: return
        val requested = destination
        pageJob?.cancel()
        _state.update { it.copy(loading = true, issue = null, loadingMore = false) }
        loadedUrl = link
        session.load(link)
        pageJob = viewModelScope.launch {
            var partial: SharedContent.Media? = null
            var observedProfile: SharedContent.Profile? = null
            var identity = link
            var firstPartialAt: Int? = null
            var loginHints = 0
            val original = InstagramUrlPolicy.parse(link)
            repeat(RESOLUTION_ATTEMPTS) { attempt ->
                val snap = session.snapshot
                val error = when (snap.pageStatus) {
                    PageStatus.LoginNeeded -> ShareIssue.Login
                    PageStatus.Challenge -> ShareIssue.Challenge
                    PageStatus.RateLimited -> ShareIssue.RateLimit
                    PageStatus.PageError, PageStatus.OutsideInstagram -> ShareIssue.PageError
                    else -> null
                }
                if (error != null) {
                    fail(error)
                    return@launch
                }
                if (identity == link && original?.kind == InstagramLinkKind.Share &&
                    original.storyMediaId == null && !link.contains("?img_index=")
                ) {
                    val redirected = InstagramUrlPolicy.parse(snap.url)
                    if (redirected != null && redirected.kind in RESOLVED_LINKS) identity = redirected.canonical
                }
                val content = session.inspect(identity, requested == Destination.Stories || requested == Destination.Highlight)
                loginHints = if (content == SharedContent.LoginRequired) loginHints + 1 else 0
                when (content) {
                    is SharedContent.Media -> {
                        if (requested == Destination.Highlight && content.kind != SharedContentKind.HighlightCollection) {
                            delay(250)
                            return@repeat
                        }
                        if (!content.incomplete) {
                            display(content, requested)
                            return@launch
                        }
                        val readyAssets = content.items.count { it.candidate != null }
                        if (readyAssets > 0 || content.items.any { it.previewUrl != null }) {
                            val previous = partial
                            val previousAssets = previous?.items?.count { it.candidate != null } ?: 0
                            if (previous == null || readyAssets > previousAssets ||
                                readyAssets == previousAssets && content.items.size >= previous.items.size
                            ) {
                                partial = content
                            }
                            val started = firstPartialAt ?: attempt.also { firstPartialAt = it }
                            if (attempt - started >= PARTIAL_WAIT_ATTEMPTS) {
                                finishResolution(partial, requested)
                                return@launch
                            }
                        }
                    }
                    is SharedContent.Profile -> {
                        if (requested != Destination.Root) {
                            delay(250)
                            return@repeat
                        }
                        val profile = mergeProfile(content, observedProfile)
                        val ready = if (_state.value.tab == ProfileTab.Highlights) {
                            profile.highlights.isNotEmpty()
                        } else {
                            profile.posts.isNotEmpty()
                        }
                        if (ready) {
                            displayProfile(profile)
                            return@launch
                        }
                        // The header can appear before the profile's requested section.
                        observedProfile = profile
                    }
                    SharedContent.LoginRequired -> {
                        if (loginHints >= LOGIN_HINT_ATTEMPTS) {
                            fail(ShareIssue.Login)
                            return@launch
                        }
                    }
                    SharedContent.Unsupported -> {
                        finishResolution(partial, requested)
                        return@launch
                    }
                    SharedContent.Pending -> Unit
                }
                delay(250)
            }
            val profile = observedProfile
            if (profile != null && partial == null) displayProfile(profile) else finishResolution(partial, requested)
        }
    }

    private fun displayProfile(profile: SharedContent.Profile) {
        loadedUrl = "${InstagramUrlPolicy.HOME}${profile.username}/"
        _state.update { current ->
            val previous = current.profile?.takeIf { it.username.equals(profile.username, ignoreCase = true) }
            val refreshed = mergeProfile(profile, previous)
            val merged = if (current.tab == ProfileTab.Highlights && previous?.posts?.isNotEmpty() == true) {
                refreshed.copy(posts = previous.posts, canLoadMore = previous.canLoadMore)
            } else {
                refreshed
            }
            current.copy(
                profile = merged,
                selectedPost = merged.posts.firstOrNull { it.url == current.selectedPost?.url }
                    ?: merged.posts.firstOrNull(),
                loading = false,
            )
        }
        showSelectedDownload()
    }

    private fun mergeProfile(profile: SharedContent.Profile, previous: SharedContent.Profile?): SharedContent.Profile {
        if (previous == null || !previous.username.equals(profile.username, ignoreCase = true)) return profile
        val knownHighlights = previous.highlights.associateBy(SharedHighlight::id)
        val highlights = profile.highlights.map { current ->
            val known = knownHighlights[current.id]
            current.copy(title = current.title ?: known?.title, previewUrl = current.previewUrl ?: known?.previewUrl)
        }
        return profile.copy(
            avatar = profile.avatar ?: previous.avatar,
            posts = profile.posts.ifEmpty { previous.posts },
            canLoadMore = if (profile.posts.isEmpty()) previous.canLoadMore else profile.canLoadMore,
            highlights = (highlights + previous.highlights).distinctBy(SharedHighlight::id).take(MAX_HIGHLIGHTS),
        )
    }

    private fun finishResolution(partial: SharedContent.Media?, requested: Destination) {
        if (partial != null) display(partial, requested) else fail(ShareIssue.NotAvailable)
    }

    private fun display(content: SharedContent.Media, requested: Destination) {
        _state.update {
            if (requested == Destination.Stories) {
                it.copy(stories = content, selectedStory = content.selectedIndex, loading = false).withSelectedDownload()
            } else {
                val carousel = if (content.kind == SharedContentKind.Carousel) {
                    it.carousel.copy(pauseReason = null)
                } else {
                    CarouselSelectionState()
                }
                it.copy(
                    media = content, selectedIndex = content.selectedIndex, loading = false, carousel = carousel,
                ).withSelectedDownload()
            }
        }
    }

    private fun fail(issue: ShareIssue) {
        _state.update { it.copy(loading = false, issue = issue) }
    }

    private fun fileKey(state: QuickShareState = _state.value): String? =
        state.selectedMedia?.let { "$target|${it.id}" }

    private fun showSelectedDownload() {
        _state.update { it.withSelectedDownload() }
    }

    private fun QuickShareState.withSelectedDownload(): QuickShareState {
        val key = fileKey(this)
        return copy(
            download = if (media?.kind == SharedContentKind.Carousel) {
                carousel.results[selectedMedia?.id] ?: DownloadUiState.Idle
            } else {
                lastDownload?.takeIf { it.key == key }?.state ?: DownloadUiState.Idle
            },
            frameDownload = lastFrameDownload?.takeIf { it.key == key }?.state ?: DownloadUiState.Idle,
        )
    }

    private companion object {
        const val ROOT = "shareRoot"
        const val MAX_POSTS = 160
        const val MAX_HIGHLIGHTS = 160
        const val RESOLUTION_ATTEMPTS = 36
        const val PARTIAL_WAIT_ATTEMPTS = 4
        const val LOGIN_HINT_ATTEMPTS = 4
        const val LOGIN_ATTEMPTS = 1_200
        const val PAGINATION_ATTEMPTS = 12
        val RESOLVED_LINKS = setOf(
            InstagramLinkKind.Post, InstagramLinkKind.Reel, InstagramLinkKind.Profile,
            InstagramLinkKind.Story, InstagramLinkKind.Highlight,
        )
    }
}
