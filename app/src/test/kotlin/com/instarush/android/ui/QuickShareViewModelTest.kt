package com.instarush.android.ui

import androidx.lifecycle.SavedStateHandle
import com.instarush.domain.error.AppError
import com.instarush.domain.model.BrowserSnapshot
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.PageStatus
import com.instarush.domain.model.SharedContent
import com.instarush.domain.model.SharedContentKind
import com.instarush.domain.model.SharedHighlight
import com.instarush.domain.model.SharedMedia
import com.instarush.domain.model.SharedPost
import com.instarush.domain.port.DownloadUiState
import com.instarush.domain.port.SharedPagePort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QuickShareViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val global = MutableStateFlow<DownloadUiState>(DownloadUiState.Idle)
    private val tracked = MutableStateFlow<DownloadUiState>(DownloadUiState.Running(0))
    private val requests = mutableListOf<DownloadRequest>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `downloads only the selected carousel asset and its own completion`() = runTest {
        val vm = model()
        val items = listOf(asset("1"), asset("2"), asset("3"))
        val page = Page(SharedContent.Media(SharedContentKind.Carousel, items, 1, false))
        vm.attach(page)
        vm.openShare("https://instagram.com/p/Carousel/?img_index=2")
        advanceUntilIdle()
        assertEquals(1, vm.state.value.selectedIndex)
        vm.select(2)
        vm.downloadSelected()
        assertEquals(listOf(items[2].candidate!!.toDownloadRequest()), requests)
        tracked.value = DownloadUiState.Completed("content://test/3")
        advanceUntilIdle()
        assertTrue(vm.state.value.download is DownloadUiState.Completed)
        vm.select(0)
        assertEquals(DownloadUiState.Idle, vm.state.value.download)
    }

    @Test
    fun `downloads the available selection in carousel order and retries only failures`() = runTest {
        val handles = mutableListOf<MutableStateFlow<DownloadUiState>>()
        val vm = batchModel(handles)
        val video = MediaCandidate(MediaKind.Video, "https://cdninstagram.com/second.mp4")
        val items = listOf(asset("1"), SharedMedia("2", MediaKind.Video, video, null), asset("3").copy(candidate = null))
        vm.attach(Page(SharedContent.Media(SharedContentKind.Carousel, items, 1, true)))
        vm.openShare("https://instagram.com/p/Carousel/?img_index=2")
        advanceUntilIdle()

        vm.enterSelectionMode()
        assertEquals(setOf("2"), vm.state.value.carousel.selectedIds)
        vm.select(0)
        vm.toggleSelection(2)
        assertEquals(setOf("2"), vm.state.value.carousel.selectedIds)
        vm.toggleSelectAll()
        assertEquals(setOf("1", "2"), vm.state.value.carousel.selectedIds)
        vm.downloadSelection()
        vm.downloadSelection()
        runCurrent()
        assertEquals(listOf(items[0].candidate!!.toDownloadRequest()), requests)
        assertEquals("1", vm.state.value.carousel.activeId)

        val first = DownloadUiState.Completed("content://test/first", 123)
        handles[0].value = first
        runCurrent()
        assertEquals(video.toDownloadRequest(), requests[1])
        handles[1].value = DownloadUiState.Failed(AppError.InvalidMediaFormat)
        runCurrent()
        assertEquals(listOf("2"), vm.state.value.carousel.failedIds)

        vm.retryFailed()
        runCurrent()
        assertEquals(video.toDownloadRequest(), requests[2])
        handles[2].value = DownloadUiState.Completed("content://test/second", 456)
        runCurrent()
        assertEquals(2, vm.state.value.carousel.savedCount)
        vm.exitSelectionMode()
        vm.select(0)
        assertEquals(first, vm.state.value.download)
        vm.downloadSelected()
        assertEquals(3, requests.size)
    }

    @Test
    fun `stops after the active file and resumes only pending files`() = runTest {
        val handles = mutableListOf<MutableStateFlow<DownloadUiState>>()
        val vm = batchModel(handles)
        val items = listOf(asset("1"), asset("2"))
        vm.attach(Page(SharedContent.Media(SharedContentKind.Carousel, items, 0, false)))
        vm.openShare("https://instagram.com/p/Carousel/")
        runCurrent()
        vm.enterSelectionMode()
        vm.toggleSelectAll()
        vm.downloadSelection()
        runCurrent()
        vm.stopBatch()
        handles[0].value = DownloadUiState.Completed("content://test/first")
        runCurrent()
        assertEquals(1, requests.size)
        assertEquals(listOf("2"), vm.state.value.carousel.pendingIds)

        vm.resumePending()
        runCurrent()
        assertEquals(items[1].candidate!!.toDownloadRequest(), requests[1])
        assertEquals(listOf("1", "2"), vm.state.value.carousel.attemptIds)
        handles[1].value = DownloadUiState.Completed("content://test/second")
        runCurrent()
        assertTrue(vm.state.value.carousel.pendingIds.isEmpty())
    }

    @Test
    fun `pauses after rate limiting and refreshes the same carousel before resuming`() = runTest {
        val handles = mutableListOf<MutableStateFlow<DownloadUiState>>()
        val vm = batchModel(handles)
        val items = listOf(asset("1"), asset("2"))
        val page = Page(SharedContent.Media(SharedContentKind.Carousel, items, 0, false))
        vm.attach(page)
        vm.openShare("https://instagram.com/p/Carousel/")
        runCurrent()
        vm.enterSelectionMode()
        vm.toggleSelectAll()
        vm.downloadSelection()
        runCurrent()
        handles[0].value = DownloadUiState.Failed(AppError.RateLimited)
        runCurrent()
        assertEquals(1, requests.size)
        assertEquals(AppError.RateLimited, vm.state.value.carousel.pauseReason)
        assertEquals(listOf("1", "2"), vm.state.value.carousel.pendingIds)

        val refreshed = items[0].copy(candidate = items[0].candidate!!.copy(url = "https://cdninstagram.com/fresh.jpg"))
        page.content = SharedContent.Media(SharedContentKind.Carousel, listOf(refreshed, items[1]), 0, false)
        vm.retry()
        runCurrent()
        vm.resumePending()
        runCurrent()
        assertEquals(refreshed.candidate!!.toDownloadRequest(), requests[1])
        handles[1].value = DownloadUiState.Completed("content://test/refreshed")
        runCurrent()
        handles[2].value = DownloadUiState.Completed("content://test/second")
        runCurrent()
        assertEquals(2, vm.state.value.carousel.savedCount)
    }

    @Test
    fun `sharing a new carousel stops the old queue and ignores its active result`() = runTest {
        val handles = mutableListOf<MutableStateFlow<DownloadUiState>>()
        val vm = batchModel(handles)
        val page = Page(SharedContent.Media(SharedContentKind.Carousel, listOf(asset("1"), asset("2")), 0, false))
        vm.attach(page)
        vm.openShare("https://instagram.com/p/First/")
        runCurrent()
        vm.enterSelectionMode()
        vm.toggleSelectAll()
        vm.downloadSelection()
        runCurrent()

        page.content = SharedContent.Media(SharedContentKind.Carousel, listOf(asset("1"), asset("3")), 0, false)
        vm.openShare("https://instagram.com/p/Second/")
        handles[0].value = DownloadUiState.Completed("content://test/old")
        runCurrent()
        assertEquals(1, requests.size)
        assertEquals(CarouselSelectionState(), vm.state.value.carousel)
        assertEquals(DownloadUiState.Idle, vm.state.value.download)
    }

    @Test
    fun `continues the open Instagram challenge without discarding the batch`() = runTest {
        val handles = mutableListOf<MutableStateFlow<DownloadUiState>>()
        val vm = batchModel(handles)
        val items = listOf(asset("1"), asset("2"))
        val page = Page(SharedContent.Media(SharedContentKind.Carousel, items, 0, false))
        val carouselUrl = "https://www.instagram.com/p/Carousel/"
        val challenge = "https://www.instagram.com/challenge/"
        vm.attach(page)
        vm.openShare(carouselUrl)
        runCurrent()
        vm.enterSelectionMode()
        vm.toggleSelectAll()
        vm.downloadSelection()
        runCurrent()

        page.snapshot = BrowserSnapshot(url = challenge, pageStatus = PageStatus.Challenge)
        handles[0].value = DownloadUiState.Completed("content://test/first")
        runCurrent()
        assertEquals(AppError.ChallengeRequired, vm.state.value.carousel.pauseReason)
        assertEquals(listOf("2"), vm.state.value.carousel.pendingIds)

        vm.signIn()
        runCurrent()
        assertEquals(challenge, page.snapshot.url)
        assertTrue(vm.state.value.authenticating)
        page.snapshot = BrowserSnapshot(url = carouselUrl, pageStatus = PageStatus.ContentIdle)
        advanceUntilIdle()
        vm.resumePending()
        runCurrent()
        assertEquals(items[1].candidate!!.toDownloadRequest(), requests[1])
        handles[1].value = DownloadUiState.Completed("content://test/second")
        runCurrent()
        assertEquals(2, vm.state.value.carousel.savedCount)
    }

    @Test
    fun `a video and its frame can be saved separately while photos cannot save frames`() = runTest {
        val vm = model()
        val candidate = MediaCandidate(MediaKind.Video, "https://cdninstagram.com/reel.mp4")
        val items = listOf(SharedMedia("1", MediaKind.Video, candidate, null), asset("2"))
        vm.attach(Page(SharedContent.Media(SharedContentKind.Carousel, items, 0, false)))
        vm.openShare("https://instagram.com/p/Carousel/")
        advanceUntilIdle()

        vm.downloadSelected(asFrame = true)
        vm.downloadSelected()
        assertEquals(listOf(DownloadRequest.VideoFrame(candidate.url, fromSeparateTracks = false)), requests)
        val frame = DownloadUiState.Completed("content://test/frame")
        tracked.value = frame
        runCurrent()
        assertEquals(frame, vm.state.value.frameDownload)
        assertEquals(DownloadUiState.Idle, vm.state.value.download)

        vm.select(1)
        assertEquals(DownloadUiState.Idle, vm.state.value.frameDownload)
        vm.downloadSelected(asFrame = true)
        assertEquals(1, requests.size)

        vm.select(0)
        tracked.value = DownloadUiState.Running(0)
        vm.downloadSelected()
        assertEquals(candidate.toDownloadRequest(), requests[1])
        val video = DownloadUiState.Completed("content://test/video")
        tracked.value = video
        runCurrent()
        assertEquals(video, vm.state.value.download)
        assertEquals(frame, vm.state.value.frameDownload)
    }

    @Test
    fun `keeps a resolved story across recreation if Instagram has advanced`() = runTest {
        val vm = model()
        val requested = asset("101")
        val page = Page(SharedContent.Media(SharedContentKind.Story, listOf(requested), 0, false))
        vm.attach(page)
        vm.openShare("https://www.instagram.com/stories/lucia/101/")
        advanceUntilIdle()
        vm.detach(page)
        vm.attach(Page(SharedContent.Media(SharedContentKind.Story, listOf(asset("102")), 0, false)))
        vm.downloadSelected()
        assertEquals(listOf(requested.candidate!!.toDownloadRequest()), requests)
    }

    @Test
    fun `opens a chosen profile post and returns to the same profile selection`() = runTest {
        val vm = model()
        val avatar = asset("lucia")
        val post = SharedPost("https://www.instagram.com/p/Carousel/", null, true, false)
        val profile = SharedContent.Profile("lucia", avatar, listOf(post), false)
        val page = Page(profile)
        vm.attach(page)
        vm.openShare("https://www.instagram.com/lucia/")
        advanceUntilIdle()
        page.content = SharedContent.Media(SharedContentKind.Carousel, listOf(asset("1"), asset("2")), 0, false)
        vm.selectPost(post)
        vm.openPost()
        advanceUntilIdle()
        assertTrue(vm.state.value.showingDetail)
        assertEquals(post.url, page.snapshot.url)
        assertTrue(vm.back())
        assertEquals(profile, vm.state.value.profile)
        assertEquals(post, vm.state.value.selectedPost)
        assertNull(vm.state.value.media)
    }

    @Test
    fun `avatar download from stories preserves the story selection and tracks the photo separately`() = runTest {
        val vm = model()
        val avatar = asset("lucia")
        val avatarRequest = requireNotNull(avatar.candidate).toDownloadRequest()
        val post = SharedPost("https://www.instagram.com/p/Photo/", null, false, false)
        val page = Page(SharedContent.Profile("lucia", avatar, listOf(post), false))
        vm.attach(page)
        vm.openShare("https://www.instagram.com/lucia/")
        advanceUntilIdle()
        val story = asset("102")
        page.content = SharedContent.Media(SharedContentKind.Stories, listOf(asset("101"), story), 0, false)
        vm.tab(ProfileTab.Stories)
        advanceUntilIdle()
        vm.select(1)

        global.value = DownloadUiState.Running(0)
        vm.downloadAvatar()
        assertTrue(requests.isEmpty())
        global.value = DownloadUiState.Idle
        runCurrent()

        vm.downloadAvatar()
        vm.downloadSelected()
        assertEquals(listOf(avatarRequest), requests)
        assertEquals(story, vm.state.value.selectedMedia)
        assertEquals(DownloadUiState.Idle, vm.state.value.download)
        val savedAvatar = DownloadUiState.Completed("content://test/avatar")
        tracked.value = savedAvatar
        runCurrent()
        assertEquals(savedAvatar, vm.state.value.avatarDownload)

        tracked.value = DownloadUiState.Running(0)
        vm.downloadSelected()
        assertEquals(listOf(avatarRequest, story.candidate!!.toDownloadRequest()), requests)
        assertEquals(savedAvatar, vm.state.value.avatarDownload)
        vm.tab(ProfileTab.Posts)
        assertNull(vm.state.value.selectedMedia)
    }

    @Test
    fun `opens a profile highlight and downloads only the selected story before returning to highlights`() = runTest {
        val vm = model()
        val collection = SharedHighlight("456", "Trips", null)
        val post = SharedPost("https://www.instagram.com/p/Photo/", null, false, false)
        val profile = SharedContent.Profile("lucia", null, listOf(post), false, listOf(collection))
        val page = Page(profile)
        vm.attach(page)
        vm.openShare("https://www.instagram.com/lucia/")
        advanceUntilIdle()
        vm.downloadAvatar()
        assertTrue(requests.isEmpty())
        vm.tab(ProfileTab.Highlights)
        val video = SharedMedia(
            "102", MediaKind.Video, MediaCandidate(MediaKind.Video, "https://cdninstagram.com/story.mp4"), null,
        )
        val unavailable = SharedMedia("103", MediaKind.Image, null, null)
        page.content = SharedContent.Media(
            SharedContentKind.HighlightCollection, listOf(asset("101"), video, unavailable), 0, true,
        )
        vm.openHighlight(collection)
        advanceUntilIdle()

        assertEquals("https://www.instagram.com/stories/highlights/456/", vm.browserLink)
        assertTrue(page.requestedAllStories)
        vm.select(2)
        vm.downloadSelected()
        assertTrue(requests.isEmpty())
        vm.select(1)
        vm.downloadSelected()
        assertEquals(listOf(video.candidate!!.toDownloadRequest()), requests)
        assertTrue(vm.back())
        assertEquals(ProfileTab.Highlights, vm.state.value.tab)
        assertEquals(profile, vm.state.value.profile)
        assertNull(vm.state.value.selectedMedia)
        assertEquals("https://www.instagram.com/lucia/", vm.browserLink)
    }

    @Test
    fun `waits for late highlights without dropping previously loaded posts`() = runTest {
        val vm = model()
        val post = SharedPost("https://www.instagram.com/p/Photo/", null, false, false)
        val profile = SharedContent.Profile("lucia", null, listOf(post), true)
        val page = Page(profile)
        vm.attach(page)
        vm.openShare("https://www.instagram.com/lucia/")
        runCurrent()
        vm.tab(ProfileTab.Highlights)
        advanceTimeBy(500)
        assertTrue(vm.state.value.loading)

        val collection = SharedHighlight("456", "Trips", null)
        page.content = profile.copy(posts = emptyList(), canLoadMore = false, highlights = listOf(collection))
        runCurrent()
        assertEquals(profile.copy(highlights = listOf(collection)), vm.state.value.profile)
        assertEquals(false, vm.state.value.loading)
    }

    @Test
    fun `waits for posts after the shared profile header appears`() = runTest {
        val vm = model()
        val avatar = asset("lucia")
        val post = SharedPost("https://www.instagram.com/p/Photo/", null, false, false)
        val page = Page(SharedContent.Profile("lucia", avatar, emptyList(), false))
        vm.attach(page)
        vm.openShare("https://www.instagram.com/lucia/")

        advanceTimeBy(750)
        assertTrue(vm.state.value.loading)
        assertNull(vm.state.value.selectedPost)
        assertNull(vm.state.value.issue)

        page.content = SharedContent.Profile("lucia", null, listOf(post), true)
        runCurrent()
        assertEquals(SharedContent.Profile("lucia", avatar, listOf(post), true), vm.state.value.profile)
        assertEquals(post, vm.state.value.selectedPost)
        assertEquals(false, vm.state.value.loading)
    }

    @Test
    fun `keeps an empty profile after waiting and can retry its posts`() = runTest {
        val vm = model()
        val profile = SharedContent.Profile("lucia", asset("lucia"), emptyList(), false)
        val page = Page(profile.copy(avatar = null))
        val url = "https://www.instagram.com/lucia/"
        vm.attach(page)
        vm.openShare(url)
        advanceTimeBy(750)
        assertTrue(vm.state.value.loading)

        page.content = profile
        advanceUntilIdle()

        assertEquals(profile, vm.state.value.profile)
        assertEquals(false, vm.state.value.loading)
        assertNull(vm.state.value.issue)
        assertEquals(url, vm.browserLink)

        val post = SharedPost("https://www.instagram.com/p/Photo/", null, false, false)
        page.content = profile.copy(avatar = null, posts = listOf(post))
        vm.retry()
        runCurrent()
        assertEquals(profile.copy(posts = listOf(post)), vm.state.value.profile)
        assertEquals(post, vm.state.value.selectedPost)
    }

    @Test
    fun `an inline login form that disappears does not interrupt a valid session`() = runTest {
        val vm = model()
        val story = SharedContent.Media(SharedContentKind.Story, listOf(asset("101")), 0, false)
        val page = Page(story, firstResponse = SharedContent.LoginRequired)
        vm.attach(page)
        vm.openShare("https://www.instagram.com/stories/lucia/101/")
        advanceUntilIdle()
        assertEquals(story, vm.state.value.media)
        assertNull(vm.state.value.issue)
    }

    @Test
    fun `sign in reloads the shared link when Instagram normalizes a profile name`() = runTest {
        val vm = model()
        val url = "https://www.instagram.com/Lucia/"
        val page = Page(SharedContent.LoginRequired)
        vm.attach(page)
        vm.openShare(url)
        advanceUntilIdle()
        assertEquals(ShareIssue.Login, vm.state.value.issue)
        vm.signIn()
        runCurrent()
        assertTrue(vm.state.value.authenticating)
        val profile = SharedContent.Profile("lucia", asset("lucia"), emptyList(), false)
        page.content = profile
        page.snapshot = BrowserSnapshot(url = "https://www.instagram.com/lucia/")
        advanceTimeBy(250)
        advanceUntilIdle()
        assertEquals(profile, vm.state.value.profile)
        assertEquals(url, page.snapshot.url)
    }

    private fun batchModel(handles: MutableList<MutableStateFlow<DownloadUiState>>) =
        QuickShareViewModel(SavedStateHandle(), global) { request ->
            requests += request
            MutableStateFlow<DownloadUiState>(DownloadUiState.Running(0)).also(handles::add)
        }

    private fun model() = QuickShareViewModel(SavedStateHandle(), global) { request ->
        requests += request
        tracked
    }

    private class Page(var content: SharedContent, private var firstResponse: SharedContent? = null) : SharedPagePort {
        override var snapshot = BrowserSnapshot()
        var requestedAllStories = false
        override fun load(url: String) {
            snapshot = BrowserSnapshot(url = url)
        }
        override fun goBack(): Boolean = false
        override suspend fun inspect(target: String, allStories: Boolean, morePosts: Boolean): SharedContent {
            requestedAllStories = allStories
            return (firstResponse ?: content).also { firstResponse = null }
        }
    }

    private fun asset(id: String) = SharedMedia(
        id, MediaKind.Image, MediaCandidate(MediaKind.Image, "https://cdninstagram.com/$id.jpg"), null,
    )
}
