package com.instarush.android.ui

import androidx.lifecycle.SavedStateHandle
import com.instarush.domain.model.BrowserSnapshot
import com.instarush.domain.model.DownloadRequest
import com.instarush.domain.model.MediaCandidate
import com.instarush.domain.model.MediaKind
import com.instarush.domain.model.SharedContent
import com.instarush.domain.model.SharedContentKind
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
        assertTrue(vm.state.value.showingPost)
        assertEquals(post.url, page.snapshot.url)
        assertTrue(vm.back())
        assertEquals(profile, vm.state.value.profile)
        assertEquals(post, vm.state.value.selectedPost)
        assertNull(vm.state.value.media)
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

    private fun model() = QuickShareViewModel(SavedStateHandle(), global) { request ->
        requests += request
        tracked
    }

    private class Page(var content: SharedContent, private var firstResponse: SharedContent? = null) : SharedPagePort {
        override var snapshot = BrowserSnapshot()
        override fun load(url: String) {
            snapshot = BrowserSnapshot(url = url)
        }
        override fun goBack(): Boolean = false
        override suspend fun inspect(target: String, allStories: Boolean, morePosts: Boolean): SharedContent =
            (firstResponse ?: content).also { firstResponse = null }
    }

    private fun asset(id: String) = SharedMedia(
        id, MediaKind.Image, MediaCandidate(MediaKind.Image, "https://cdninstagram.com/$id.jpg"), null,
    )
}
