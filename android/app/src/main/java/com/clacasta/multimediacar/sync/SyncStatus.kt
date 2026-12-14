package com.clacasta.multimediacar.sync

import android.content.Context
import android.content.SharedPreferences

/**
 * Resultado de la última sincronización, para el menú de padres.
 *
 * Se guarda en las preferencias "sync" al acabar cada pasada de [SyncWorker]. El texto se forma
 * con [describe], que no depende de Android para poder probarse en la JVM.
 */
data class SyncStatus(
    /** Hora de reloj (ms desde 1970) en que acabó la pasada. */
    val timeMs: Long,
    val kind: Kind,
    /** Vídeos completos en la tablet tras la pasada. */
    val complete: Int = 0,
    /** Vídeos que no se pudieron descargar (incluye los de [noSpace]). */
    val failed: Int = 0,
    /** Vídeos saltados por falta de espacio. */
    val noSpace: Int = 0,
) {
    enum class Kind {
        /** Todo el catálogo está en la tablet. */
        COMPLETE,
        /** Algún vídeo falló o no cabía; se reintenta en la próxima pasada. */
        PARTIAL,
        /** No se pudo obtener o guardar el catálogo (servidor caído, token…). */
        ERROR,
        /** La tablet no estaba en la Wi-Fi de casa. */
        NOT_HOME_WIFI,
        /** HOME_WIFI_SSID vacío en la compilación: nunca sincroniza. */
        NOT_CONFIGURED,
    }

    fun save(context: Context) {
        prefs(context).edit()
            .putLong(KEY_TIME, timeMs)
            .putString(KEY_KIND, kind.name)
            .putInt(KEY_COMPLETE, complete)
            .putInt(KEY_FAILED, failed)
            .putInt(KEY_NO_SPACE, noSpace)
            .apply()
    }

    companion object {
        private const val PREFS = "sync"
        private const val KEY_TIME = "time"
        private const val KEY_KIND = "kind"
        private const val KEY_COMPLETE = "complete"
        private const val KEY_FAILED = "failed"
        private const val KEY_NO_SPACE = "no_space"

        fun prefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** La última guardada, o null si aún no ha habido ninguna. */
        fun load(context: Context): SyncStatus? {
            val p = prefs(context)
            val kind = p.getString(KEY_KIND, null)
                ?.let { name -> Kind.values().firstOrNull { it.name == name } }
                ?: return null
            return SyncStatus(
                timeMs = p.getLong(KEY_TIME, 0L),
                kind = kind,
                complete = p.getInt(KEY_COMPLETE, 0),
                failed = p.getInt(KEY_FAILED, 0),
                noSpace = p.getInt(KEY_NO_SPACE, 0),
            )
        }

        /** Estado tras aplicar un catálogo. */
        fun fromOutcome(timeMs: Long, outcome: CatalogSync.Outcome) = SyncStatus(
            timeMs = timeMs,
            kind = if (outcome.failed.isEmpty()) Kind.COMPLETE else Kind.PARTIAL,
            complete = outcome.complete.size,
            failed = outcome.failed.size,
            noSpace = outcome.noSpace.size,
        )

        /**
         * «Última sincronización: <fecha> · <resultado>».
         * @param formatTime convierte [timeMs] en texto (fecha y hora locales).
         */
        fun describe(status: SyncStatus?, formatTime: (Long) -> String): String {
            if (status == null) return "Última sincronización: nunca"
            val result = when (status.kind) {
                Kind.COMPLETE -> "completa (${videos(status.complete)})"
                Kind.PARTIAL -> {
                    val total = status.complete + status.failed
                    val space = if (status.noSpace > 0) "; ${status.noSpace} sin espacio" else ""
                    "parcial (${status.complete} de ${videos(total)}$space)"
                }
                Kind.ERROR -> "error, se reintentará (sin respuesta del servidor)"
                Kind.NOT_HOME_WIFI -> "sin Wi-Fi de casa"
                Kind.NOT_CONFIGURED -> "Wi-Fi de casa sin configurar"
            }
            return "Última sincronización: ${formatTime(status.timeMs)} · $result"
        }

        /** «Espacio libre: 12,3 GB» (GB decimales, como los muestra Android). */
        fun describeFreeSpace(bytes: Long): String =
            "Espacio libre: %.1f GB".format(java.util.Locale("es", "ES"), bytes / 1e9)

        private fun videos(n: Int) = if (n == 1) "1 vídeo" else "$n vídeos"
    }
}
