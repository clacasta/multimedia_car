package com.clacasta.multimediacar

import android.app.Application
import com.clacasta.multimediacar.stats.SessionStore
import com.clacasta.multimediacar.usage.UsageTracker
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class App : Application() {

    lateinit var usage: UsageTracker
        private set

    /** Sesiones de visionado pendientes de enviar (T-070). */
    val sessions by lazy { sessionStore(this) }

    /** Escrituras pequeñas fuera del hilo principal (p. ej. guardar una sesión). */
    val io: ExecutorService = Executors.newSingleThreadExecutor()

    override fun onCreate() {
        super.onCreate()
        usage = UsageTracker(this).also { it.start() }
    }

    companion object {
        fun sessionStore(context: android.content.Context) =
            SessionStore(File(context.filesDir, "stats/sessions.json"))
    }
}
