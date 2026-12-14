package com.clacasta.multimediacar.usage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.clacasta.multimediacar.MainActivity
import com.clacasta.multimediacar.admin.UnlockState

/**
 * Cuenta el tiempo de uso mientras la pantalla está encendida y la tablet bloqueada (con el
 * bloqueo desactivado por los padres no cuenta). Vive en el proceso de la app, que es la
 * pantalla de inicio, así que también cuenta el tiempo en Netflix.
 *
 * Al agotarse avisa a las pantallas abiertas ([addListener]); si no hay ninguna (por ejemplo,
 * Netflix delante), trae el launcher, que muestra la pantalla de «se acabó».
 */
class UsageTracker(context: Context) {

    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val clock = ScreenOnClock(maxStepMs = TICK_MS * 2)
    private val listeners = mutableListOf<() -> Unit>()

    private val tick = object : Runnable {
        override fun run() {
            record(clock.tick(SystemClock.elapsedRealtime()))
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val now = SystemClock.elapsedRealtime()
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> record(clock.stop(now))
                Intent.ACTION_SCREEN_ON -> clock.start(now)
            }
        }
    }

    fun start() {
        app.registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (power.isInteractive) clock.start(SystemClock.elapsedRealtime())
        handler.postDelayed(tick, TICK_MS)
    }

    /** Las pantallas se apuntan en onStart y se borran en onStop. */
    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    /** Suma lo transcurrido ya (p. ej. antes de comprobar si queda tiempo al abrir un vídeo). */
    fun flush() = record(clock.tick(SystemClock.elapsedRealtime()))

    private fun record(ms: Long) {
        if (ms <= 0) return
        val before = UsageTimer.load(app)
        if (!before.isActive || before.isExhausted || UnlockState.isUnlocked(app)) return
        val after = UsageTimer.addUsage(app, ms)
        if (after.isExhausted) onExhausted()
    }

    private fun onExhausted() {
        Log.i(TAG, "Se acabó el tiempo de uso")
        if (listeners.isEmpty()) {
            app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            listeners.toList().forEach { it() }
        }
    }

    companion object {
        private const val TAG = "UsageTracker"
        const val TICK_MS = 15_000L
    }
}
