package com.instarush.platform.logging

import android.util.Log
import com.instarush.domain.error.AppError
import com.instarush.domain.port.AppLogger

/**
 * Logger Android sencillo, sin dependencias nuevas.
 *
 * Debug: tiempos y atributos sanitizados ya sin URLs. Release: no-op para
 * eventos; los errores graves solo registran la clase del error de dominio
 * (sin detalle ni contenido). Nunca llegan query strings firmadas, cabeceras
 * de sesión ni respuestas de Instagram: cualquier valor con aspecto de URL
 * se trunca antes de la query.
 */
class AndroidLogger(
    private val isDebug: Boolean = false,
) : AppLogger {

    override fun event(name: String, durationMs: Long?, attributes: Map<String, String>) {
        if (!isDebug) return
        val suffix = buildString {
            if (durationMs != null) append(" ").append(durationMs).append("ms")
            for ((key, value) in attributes) {
                append(" ").append(key).append("=").append(sanitize(value))
            }
        }
        Log.d(TAG, "$name$suffix")
    }

    override fun error(error: AppError, detail: String?) {
        if (isDebug) {
            Log.w(TAG, "error=${error.javaClass.simpleName} detail=${sanitize(detail.orEmpty())}")
        } else {
            Log.w(TAG, "error=${error.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TAG = "InstaRush"

        /** Elimina cualquier query/fragmento con aspecto de URL firmada. */
        internal fun sanitize(value: String): String {
            val queryStart = value.indexOf('?')
            val fragmentStart = value.indexOf('#')
            val cut = listOf(queryStart, fragmentStart).filter { it >= 0 }.minOrNull() ?: return value
            return value.substring(0, cut)
        }
    }
}
