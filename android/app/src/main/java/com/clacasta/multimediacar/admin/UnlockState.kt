package com.clacasta.multimediacar.admin

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.clacasta.multimediacar.MainActivity

/**
 * Desbloqueo temporal desde el menú de padres.
 *
 * Se guarda en preferencias para que sobreviva a que Android cierre la app mientras los padres
 * están en Ajustes. Caduca a los [DURATION_MS] o al reiniciar la tablet, lo que ocurra antes.
 * Al caducar, una alarma vuelve a traer el launcher, que se bloquea en `onResume`.
 */
object UnlockState {

    const val DURATION_MS = 15 * 60 * 1000L

    private const val PREFS = "unlock"
    private const val KEY_UNTIL_ELAPSED = "until_elapsed"
    private const val KEY_BOOT_WALL = "boot_wall"

    /** Hora de reloj del último arranque: cambia si la tablet se reinicia. */
    private fun bootWallMs() = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun unlock(context: Context, durationMs: Long = DURATION_MS) {
        val until = SystemClock.elapsedRealtime() + durationMs
        prefs(context).edit()
            .putLong(KEY_UNTIL_ELAPSED, until)
            .putLong(KEY_BOOT_WALL, bootWallMs())
            .apply()
        alarmManager(context).setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, until, relockIntent(context))
    }

    fun relock(context: Context) {
        prefs(context).edit().clear().apply()
        alarmManager(context).cancel(relockIntent(context))
    }

    /** Milisegundos de desbloqueo que quedan; 0 si está bloqueado. */
    fun remainingMs(context: Context): Long {
        val p = prefs(context)
        return remainingMs(
            untilElapsed = p.getLong(KEY_UNTIL_ELAPSED, 0L),
            savedBootWallMs = p.getLong(KEY_BOOT_WALL, 0L),
            nowElapsed = SystemClock.elapsedRealtime(),
            nowBootWallMs = bootWallMs(),
        )
    }

    fun isUnlocked(context: Context) = remainingMs(context) > 0

    /** Lógica pura (probada en la JVM). */
    fun remainingMs(untilElapsed: Long, savedBootWallMs: Long, nowElapsed: Long, nowBootWallMs: Long): Long {
        if (untilElapsed <= 0L) return 0L
        // Tras un reinicio el reloj de arranque cambia: se vuelve a bloquear.
        // Se admite algo de margen porque currentTimeMillis puede ajustarse (NTP).
        if (Math.abs(nowBootWallMs - savedBootWallMs) > BOOT_TOLERANCE_MS) return 0L
        val remaining = untilElapsed - nowElapsed
        // Si el tiempo restante supera la duración máxima, el estado no es fiable.
        return if (remaining in 1..DURATION_MS) remaining else 0L
    }

    private const val BOOT_TOLERANCE_MS = 60 * 1000L

    private fun alarmManager(context: Context) =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun relockIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
