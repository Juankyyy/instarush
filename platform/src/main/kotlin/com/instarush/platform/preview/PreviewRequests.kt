package com.instarush.platform.preview

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore

/** Shares active transfers and reserves a slot for the large preview. */
internal class PreviewRequests<T : Any>(
    private val scope: CoroutineScope,
    private val cached: (String) -> T?,
    private val store: (String, T) -> Unit,
    private val fetch: suspend (String) -> T?,
) {
    private val lock = Any()
    private val active = mutableMapOf<String, Request<T>>()
    private val foregroundSlots = Semaphore(1)
    private val backgroundSlots = Semaphore(2)

    suspend fun load(url: String, foreground: Boolean = false): T? {
        val existing = synchronized(lock) {
            cached(url)?.let { return it }
            join(url)
        }
        if (existing != null) return await(url, existing)

        // Register only after acquiring a slot: a visible request can overtake a queued thumbnail.
        val slots = if (foreground) foregroundSlots else backgroundSlots
        slots.acquire()
        var ownsSlot = true
        val request = try {
            synchronized(lock) {
                cached(url)?.let { return it }
                join(url) ?: start(url, slots).also { ownsSlot = false }
            }
        } finally {
            if (ownsSlot) slots.release()
        }
        return await(url, request)
    }

    private fun join(url: String): Request<T>? =
        active[url]?.takeUnless { it.result.isCompleted }?.also { it.waiters++ }

    private fun start(url: String, slots: Semaphore): Request<T> {
        lateinit var request: Request<T>
        val result = scope.async(start = CoroutineStart.LAZY) {
            fetch(url)?.also { value ->
                ensureActive()
                synchronized(lock) {
                    if (active[url] === request) store(url, value)
                }
            }
        }
        request = Request(result)
        active[url] = request
        result.invokeOnCompletion {
            synchronized(lock) {
                if (active[url] === request) active.remove(url)
            }
            slots.release()
        }
        return request
    }

    private suspend fun await(url: String, request: Request<T>): T? = try {
        request.result.await()
    } finally {
        val abandoned = synchronized(lock) {
            request.waiters--
            if (request.waiters == 0 && active[url] === request) {
                active.remove(url)
                true
            } else {
                false
            }
        }
        if (abandoned) request.result.cancel()
    }

    private class Request<T>(val result: Deferred<T?>, var waiters: Int = 1)
}
