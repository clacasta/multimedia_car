package com.clacasta.multimediacar.usage

/**
 * Tiempo de uso fijado por los padres y el ya consumido. Lógica pura, probada en la JVM.
 *
 * @param limitMs 0 = sin límite.
 */
data class UsageBudget(val limitMs: Long = 0L, val usedMs: Long = 0L) {

    val isActive get() = limitMs > 0

    val isExhausted get() = isActive && usedMs >= limitMs

    /** Lo que queda; [Long.MAX_VALUE] sin límite. */
    val remainingMs get() = if (!isActive) Long.MAX_VALUE else (limitMs - usedMs).coerceAtLeast(0L)

    /** Suma uso (nunca pasa del límite). Sin límite o ya agotado no cambia nada. */
    fun plus(ms: Long): UsageBudget =
        if (!isActive || isExhausted || ms <= 0) this else copy(usedMs = (usedMs + ms).coerceAtMost(limitMs))

    companion object {
        /** Opciones del menú de padres, en minutos. */
        val CHOICES_MIN = listOf(30, 60, 90)

        /**
         * Si el tiempo se acaba con un vídeo a medias: se deja terminar si le quedan como mucho
         * [FINISH_GRACE_MS]; si no, se pausa (no se va a quedar una película de 2 h sin control).
         */
        const val FINISH_GRACE_MS = 15 * 60 * 1000L

        fun letVideoFinish(videoRemainingMs: Long) = videoRemainingMs in 0..FINISH_GRACE_MS

        /** Texto del menú de padres. */
        fun describe(b: UsageBudget): String {
            val limit = minutesCeil(b.limitMs)
            return when {
                !b.isActive -> "Tiempo de uso: sin límite"
                b.isExhausted -> "Tiempo de uso: se acabó ($limit min)"
                else -> "Tiempo de uso: quedan ${minutesCeil(b.remainingMs)} de $limit min"
            }
        }

        private fun minutesCeil(ms: Long) = ((ms + 59_999) / 60_000).toInt()
    }
}

/**
 * Mide intervalos con la pantalla encendida a partir de un reloj monótono
 * (`SystemClock.elapsedRealtime`). Cada paso se limita a [maxStepMs]: si el proceso estuvo
 * congelado o el aviso de pantalla apagada no llegó, no se cuenta de golpe un rato largo.
 */
class ScreenOnClock(private val maxStepMs: Long) {
    private var last: Long? = null

    val isRunning get() = last != null

    fun start(now: Long) {
        if (last == null) last = now
    }

    /** Tiempo desde el paso anterior; el reloj sigue en marcha. */
    fun tick(now: Long): Long {
        val prev = last ?: return 0L
        last = now
        return (now - prev).coerceIn(0L, maxStepMs)
    }

    /** Tiempo desde el paso anterior; el reloj se para (pantalla apagada). */
    fun stop(now: Long): Long = tick(now).also { last = null }
}
