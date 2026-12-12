package com.instarush.android

import android.app.Application
import com.instarush.android.di.BrowserSessionHolder
import com.instarush.platform.PlatformPorts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Composition root: dependencias de aplicación (scope propio, sobreviven a
 * la Activity) y el holder de la sesión de navegador ligada a cada Activity.
 */
class InstaRushApp : Application() {

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var ports: PlatformPorts
        private set

    val browserHolder = BrowserSessionHolder()

    override fun onCreate() {
        super.onCreate()
        ports = PlatformPorts(this, appScope)
    }
}
