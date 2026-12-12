package com.instarush.domain.model

/** Estado de página derivado para la UI; nunca se almacena como flags sueltos. */
enum class PageStatus {
    Loading,
    LoginNeeded,
    Challenge,
    RateLimited,
    PageError,
    OutsideInstagram,
    ContentIdle,
    NoMedia,
    StreamOnly,
    UnsupportedStream,
}

/** Instantánea inmutable de la navegación que emite el BrowserPort. */
data class BrowserSnapshot(
    val url: String? = null,
    val progress: Int = 0,
    /** Estado visible derivado; manda sobre [isLoading] si ambos discrepan. */
    val pageStatus: PageStatus = PageStatus.ContentIdle,
    val canGoBack: Boolean = false,
    val isLoading: Boolean = false,
) {
    init {
        require(progress in 0..100) { "progress fuera de 0..100" }
    }
    val loadProgress: Float get() = (progress.coerceIn(0, 100) / 100f)
}

/** Fase de pantalla de nivel superior (Welcome sigue siendo estado, no destino). */
enum class BrowserPhase { Welcome, Browsing, ClearingSession }
