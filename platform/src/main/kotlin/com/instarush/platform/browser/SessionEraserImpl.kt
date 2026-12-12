package com.instarush.platform.browser

import com.instarush.domain.port.AppLogger
import com.instarush.domain.port.SessionEraserPort

/** Borra la sesión completa del WebView vía el BrowserController dueño. */
class SessionEraserImpl(
    private val controller: BrowserController,
    private val logger: AppLogger,
) : SessionEraserPort {

    override suspend fun erase(): Boolean {
        val complete = controller.eraseSession()
        logger.event("session.erase", attributes = mapOf("complete" to complete.toString()))
        return complete
    }
}
