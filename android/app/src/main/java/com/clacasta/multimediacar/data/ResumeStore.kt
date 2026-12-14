package com.clacasta.multimediacar.data

import android.content.Context

/** Guarda por qué segundo iba cada vídeo para reanudarlo después. */
class ResumeStore(context: Context) {
    private val prefs = context.getSharedPreferences("resume", Context.MODE_PRIVATE)

    fun get(id: String): Long = prefs.getLong(id, 0L)

    fun set(id: String, positionMs: Long) = prefs.edit().putLong(id, positionMs).apply()

    fun clear(id: String) = prefs.edit().remove(id).apply()

    companion object {
        /** Margen antes del final en el que un vídeo se considera visto entero. */
        const val END_MARGIN_MS = 3_000L

        /**
         * Si la posición guardada está en el final, se empieza desde el principio. Cubre las
         * posiciones que guardaban las versiones anteriores al terminar un vídeo (T-071).
         *
         * @param durationMs null si aún no se conoce.
         * @param endedAtStart el reproductor llegó al final nada más colocarse en [savedMs].
         */
        fun restartFromBeginning(savedMs: Long, durationMs: Long?, endedAtStart: Boolean): Boolean {
            if (savedMs <= 0) return false
            if (endedAtStart) return true
            return durationMs != null && savedMs >= durationMs - END_MARGIN_MS
        }
    }
}
