package com.instarush.platform.preview

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PreviewRequestsTest {
    @Test
    fun `thumbnail and visible preview share a transfer even if the first caller leaves`() = runTest {
        val ready = CompletableDeferred<String>()
        val cache = mutableMapOf<String, String>()
        var transfers = 0
        val requests = PreviewRequests(backgroundScope, cache::get, cache::set) {
            transfers++
            ready.await()
        }
        val thumbnail = async { requests.load("photo") }
        runCurrent()
        val visible = async { requests.load("photo", foreground = true) }
        runCurrent()

        thumbnail.cancelAndJoin()
        ready.complete("bitmap")

        assertEquals("bitmap", visible.await())
        assertEquals("bitmap", cache["photo"])
        assertEquals(1, transfers)
    }

    @Test
    fun `cache hits skip occupied slots and the visible preview can overtake a queued thumbnail`() = runTest {
        val cache = mutableMapOf("cached" to "bitmap")
        val busy = CompletableDeferred<Unit>()
        val transfers = mutableListOf<String>()
        val requests = PreviewRequests(backgroundScope, cache::get, cache::set) { url ->
            transfers += url
            if (url.startsWith("busy")) busy.await()
            url
        }
        val first = async { requests.load("busy1") }
        val second = async { requests.load("busy2") }
        runCurrent()
        val thumbnail = async { requests.load("photo") }
        val cached = async { requests.load("cached") }
        val visible = async { requests.load("photo", foreground = true) }
        runCurrent()

        assertTrue(cached.isCompleted)
        assertEquals("bitmap", cached.await())
        assertTrue(visible.isCompleted)
        assertEquals("photo", visible.await())
        assertFalse(thumbnail.isCompleted)
        busy.complete(Unit)
        assertEquals("photo", thumbnail.await())
        first.await()
        second.await()
        assertEquals(listOf("busy1", "busy2", "photo"), transfers)
    }

    @Test
    fun `abandoned work is cancelled and a failed preview can be retried`() = runTest {
        val cache = mutableMapOf<String, String>()
        var transfers = 0
        var cancelled = false
        val requests = PreviewRequests(backgroundScope, cache::get, cache::set) {
            when (++transfers) {
                1 -> try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
                2 -> null
                else -> "bitmap"
            }
        }
        val prefetch = async { requests.load("photo") }
        runCurrent()
        prefetch.cancelAndJoin()
        runCurrent()

        assertTrue(cancelled)
        assertNull(requests.load("photo"))
        assertEquals("bitmap", requests.load("photo"))
        assertEquals(3, transfers)
    }
}
