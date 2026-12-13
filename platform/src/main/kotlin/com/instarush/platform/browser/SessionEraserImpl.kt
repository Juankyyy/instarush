package com.instarush.platform.browser

import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.SessionEraserPort

/** Borra la sesión completa del WebView vía el BrowserController dueño. */
class SessionEraserImpl(
    private val controller: BrowserController,
    private val logger: AppLogger,
    private val onErase: (started: Boolean) -> Unit,
) : SessionEraserPort {

    override suspend fun erase(): Boolean {
        onErase(true)
        return try {
            val complete = controller.eraseSession()
            logger.event("session.erase", attributes = mapOf("complete" to complete.toString()))
            complete
        } finally {
            onErase(false)
        }
    }
}
