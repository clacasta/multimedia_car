package com.clacasta.multimediacar.player

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.clacasta.multimediacar.App
import com.clacasta.multimediacar.data.Profiles
import com.clacasta.multimediacar.data.ResumeStore
import com.clacasta.multimediacar.databinding.ActivityPlayerBinding
import com.clacasta.multimediacar.stats.PlayTime
import com.clacasta.multimediacar.stats.ViewingSession
import com.clacasta.multimediacar.ui.enterImmersive
import com.clacasta.multimediacar.usage.UsageBudget
import com.clacasta.multimediacar.usage.UsageTimer
import java.io.File
import java.util.UUID

/** Reproductor a pantalla completa con reanudación y límite de volumen. */
class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private var player: ExoPlayer? = null
    /** El vídeo ha llegado al final en esta sesión. */
    private var ended = false
    private lateinit var resume: ResumeStore
    private lateinit var videoId: String
    private lateinit var resumeKey: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        resume = ResumeStore(this)
        videoId = intent.getStringExtra(EXTRA_ID)!!
        // Cada perfil lleva su propio progreso (T-069)
        resumeKey = Profiles.resumeKey(videoId, intent.getStringExtra(EXTRA_PROFILE))
    }

    private val usage get() = (application as App).usage

    /** Tiempo realmente reproducido en esta visita (T-070); se crea en cada onStart. */
    private var playTime: PlayTime? = null

    /** Se acabó el tiempo viendo el vídeo: termina si queda poco; si no, se pausa y sale. */
    private val onTimeUp: () -> Unit = {
        player?.let { p ->
            val left = if (p.duration == C.TIME_UNSET) Long.MAX_VALUE else p.duration - p.currentPosition
            if (!UsageBudget.letVideoFinish(left)) {
                p.pause()
                finish() // el launcher muestra la pantalla de «se acabó»
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (UsageTimer.isExhausted(this)) {
            finish()
            return
        }
        usage.addListener(onTimeUp)
        val path = intent.getStringExtra(EXTRA_PATH)!!
        player = ExoPlayer.Builder(this).build().also { p ->
            binding.playerView.player = p
            // Atenúa la señal dentro del propio reproductor: aunque se suba el volumen del
            // sistema al máximo, el sonido nunca pasa del MAX_VOLUME_RATIO de la salida.
            p.volume = MAX_VOLUME_RATIO
            p.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
            val saved = resume.get(resumeKey)
            p.seekTo(saved)
            var startChecked = false
            ended = false
            val counter = PlayTime(SystemClock::elapsedRealtime, System::currentTimeMillis)
            playTime = counter
            p.addListener(object : Player.Listener {
                // Las pausas, el buffering y el final no cuentan como tiempo visto
                override fun onIsPlayingChanged(isPlaying: Boolean) = counter.setPlaying(isPlaying)

                override fun onPlaybackStateChanged(state: Int) {
                    val settled = state == Player.STATE_READY || state == Player.STATE_ENDED
                    if (!startChecked && settled) {
                        startChecked = true
                        val duration = if (p.duration == C.TIME_UNSET) null else p.duration
                        // Posición guardada en el final (vídeo ya visto): se empieza de nuevo
                        if (ResumeStore.restartFromBeginning(saved, duration, state == Player.STATE_ENDED)) {
                            p.seekTo(0)
                            return
                        }
                    }
                    if (state == Player.STATE_ENDED) {
                        ended = true
                        resume.clear(resumeKey)
                        finish()
                    }
                }
            })
            p.prepare()
            p.play()
        }
    }

    override fun onResume() {
        super.onResume()
        enterImmersive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersive()
    }

    override fun onStop() {
        super.onStop()
        usage.removeListener(onTimeUp)
        // Si ha terminado no se guarda nada: la posición sería el final y no se podría volver a ver
        if (!ended) player?.let { resume.set(resumeKey, it.currentPosition) }
        saveSession()
        player?.release()
        player = null
    }

    /** Guarda la sesión de esta visita si se vio al menos un segundo. */
    private fun saveSession() {
        val counter = playTime ?: return
        playTime = null
        counter.setPlaying(false)
        val started = counter.startedAtMs ?: return
        val seconds = counter.seconds()
        if (seconds < 1) return
        val session = ViewingSession(
            id = UUID.randomUUID().toString(),
            itemId = videoId,
            profileId = intent.getStringExtra(EXTRA_PROFILE),
            startedAtMs = started,
            seconds = seconds,
        )
        val app = application as App
        app.io.execute {
            runCatching { app.sessions.add(session) }
                .onFailure { Log.w("PlayerActivity", "No se pudo guardar la sesión", it) }
        }
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_PATH = "path"
        /** Perfil elegido (T-069); ausente si no hay perfiles. */
        const val EXTRA_PROFILE = "profile"
        /**
         * Ganancia lineal aplicada por ExoPlayer (0.0–1.0). Sustituye al antiguo `limitVolume()`,
         * que solo bajaba el volumen del sistema al abrir el vídeo y se podía volver a subir.
         */
        private const val MAX_VOLUME_RATIO = 0.6f
    }
}
