package com.instarush.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.view.Window
import com.instarush.platform.browser.BrowserController
import com.instarush.platform.browser.SessionEraserImpl
import com.instarush.platform.bridge.DetectorBridge
import com.instarush.platform.download.DownloadManager
import com.instarush.platform.download.MediaStoreGalleryWriter
import com.instarush.platform.download.OkHttpMediaDownloader
import com.instarush.platform.logging.AndroidLogger
import com.instarush.platform.mux.AndroidTrackMuxer
import com.instarush.platform.preview.PreviewCapture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Sesión de navegador ligada a una Activity (WebView + puertos derivados). */
class BrowserSession(
    val controller: BrowserController,
    val detector: DetectorBridge,
    val eraser: SessionEraserImpl,
    val preview: PreviewCapture,
)

/**
 * Composition root de :platform para lo que no depende de la Activity:
 * logger, downloader, galería, muxer y DownloadManager con scope de
 * aplicación. La sesión de navegador se crea por Activity en [browserSession].
 */
class PlatformPorts(
    context: Context,
    appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val appContext: Context = context.applicationContext
    private val isDebug = appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    val logger: AndroidLogger = AndroidLogger(isDebug = isDebug)
    val downloader: OkHttpMediaDownloader = OkHttpMediaDownloader()
    val gallery: MediaStoreGalleryWriter = MediaStoreGalleryWriter(appContext)
    val muxer: AndroidTrackMuxer = AndroidTrackMuxer()
    val downloadManager: DownloadManager = DownloadManager(
        downloader = downloader,
        gallery = gallery,
        galleryCopy = gallery,
        muxer = muxer,
        tempRoot = File(appContext.cacheDir, "instarush-downloads"),
        logger = logger,
        appScope = appScope,
    )

    /** Crea el WebView de esta Activity y sus puertos (detector, sesión, preview). */
    fun browserSession(activityContext: Context, windowProvider: () -> Window?): BrowserSession {
        val controller = BrowserController(activityContext, logger)
        return BrowserSession(
            controller = controller,
            detector = DetectorBridge(controller, logger, diagnosticsEnabled = isDebug),
            eraser = SessionEraserImpl(controller, logger),
            preview = PreviewCapture(controller, windowProvider),
        )
    }
}
