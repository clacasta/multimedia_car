package com.clacasta.multimediacar.player

import android.content.Context
import android.content.Intent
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
import com.clacasta.multimediacar.data.VideoItem
import com.clacasta.multimediacar.databinding.ActivityPlayerBinding
import com.clacasta.multimediacar.stats.PlayTime
import com.clacasta.multimediacar.stats.ViewingSession
import com.clacasta.multimediacar.ui.enterImmersive
import com.clacasta.multimediacar.usage.UsageBudget
import com.clacasta.multimediacar.usage.UsageTimer
import java.io.File
import java.util.UUID

/**
 * Reproductor a pantalla completa con límite de volumen. Reproduce un vídeo (reanudando donde
 * se quedó) o una lista encadenada (T-054, cada vídeo desde el principio).
 */
class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private var player: ExoPlayer? = null
    private lateinit var resume: ResumeStore
    private lateinit var ids: List<String>
    private lateinit var paths: List<String>
    private var profileId: String? = null
    /** Lista encadenada: sin reanudación al empezar. */
    private val isPlaylist get() = ids.size > 1

    /** Vídeo que se está contando para las estadísticas y su tiempo reproducido (T-070). */
    private var sessionItemId: String? = null
    private var playTime: PlayTime? = null

    private val usage get() = (application as App).usage

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        resume = ResumeStore(this)
        ids = intent.getStringArrayExtra(EXTRA_IDS)?.toList() ?: listOf(intent.getStringExtra(EXTRA_ID)!!)
        paths = intent.getStringArrayExtra(EXTRA_PATHS)?.toList() ?: listOf(intent.getStringExtra(EXTRA_PATH)!!)
        profileId = intent.getStringExtra(EXTRA_PROFILE)
    }

    /** Cada perfil lleva su propio progreso (T-069). */
    private fun resumeKey(id: String) = Profiles.resumeKey(id, profileId)

    /**
     * Se acabó el tiempo viendo un vídeo: si le queda poco, termina y no empieza el siguiente;
     * si no, se pausa y sale.
     */
    private val onTimeUp: () -> Unit = {
        player?.let { p ->
            val left = if (p.duration == C.TIME_UNSET) Long.MAX_VALUE else p.duration - p.currentPosition
            if (UsageBudget.letVideoFinish(left)) {
                p.pauseAtEndOfMediaItems = true // ver onPlayWhenReadyChanged
            } else {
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
        player = ExoPlayer.Builder(this).build().also { p ->
            binding.playerView.player = p
            // Atenúa la señal dentro del propio reproductor: aunque se suba el volumen del
            // sistema al máximo, el sonido nunca pasa del MAX_VOLUME_RATIO de la salida.
            p.volume = MAX_VOLUME_RATIO
            p.setMediaItems(ids.indices.map { i ->
                MediaItem.Builder().setMediaId(ids[i]).setUri(Uri.fromFile(File(paths[i]))).build()
            })
            val saved = if (isPlaylist) 0L else resume.get(resumeKey(ids[0]))
            p.seekTo(0, saved)
            startSession(ids[0])
            p.addListener(listener(p, saved))
            p.prepare()
            p.play()
        }
    }

    private fun listener(p: ExoPlayer, saved: Long) = object : Player.Listener {
        private var startChecked = false

        // Las pausas, el buffering y el final no cuentan como tiempo visto
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playTime?.setPlaying(isPlaying)
        }

        override fun onPlaybackStateChanged(state: Int) {
            val settled = state == Player.STATE_READY || state == Player.STATE_ENDED
            if (!startChecked && settled) {
                startChecked = true
                val duration = if (p.duration == C.TIME_UNSET) null else p.duration
                // Posición guardada en el final (vídeo ya visto): se empieza de nuevo
                if (ResumeStore.restartFromBeginning(saved, duration, state == Player.STATE_ENDED)) {
                    p.seekTo(0, 0)
                    return
                }
            }
            if (state == Player.STATE_ENDED) {
                finishedCurrent()
                finish()
            }
        }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            // Al pasar solo al siguiente, el anterior se ha visto entero
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                sessionItemId?.let { resume.clear(resumeKey(it)) }
            }
            saveSession()
            item?.mediaId?.let { startSession(it) }
            playTime?.setPlaying(p.isPlaying)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Pausa al final de un vídeo porque se acabó el tiempo: no se empieza el siguiente
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                finishedCurrent()
                finish()
            }
        }
    }

    /** El vídeo actual ha terminado: se olvida su posición para poder volver a verlo (T-071). */
    private fun finishedCurrent() {
        sessionItemId?.let { resume.clear(resumeKey(it)) }
        finishedId = sessionItemId
    }

    /** Vídeo que ha terminado en esta visita: no se guarda su posición al salir. */
    private var finishedId: String? = null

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
        player?.let { p ->
            val current = p.currentMediaItem?.mediaId
            // Si ha terminado no se guarda nada: la posición sería el final y no se podría volver a ver
            if (current != null && current != finishedId) resume.set(resumeKey(current), p.currentPosition)
        }
        saveSession()
        player?.release()
        player = null
    }

    private fun startSession(itemId: String) {
        sessionItemId = itemId
        playTime = PlayTime(SystemClock::elapsedRealtime, System::currentTimeMillis)
    }

    /** Guarda la sesión del vídeo actual si se vio al menos un segundo. */
    private fun saveSession() {
        val counter = playTime ?: return
        val itemId = sessionItemId ?: return
        playTime = null
        counter.setPlaying(false)
        val started = counter.startedAtMs ?: return
        val seconds = counter.seconds()
        if (seconds < 1) return
        val session = ViewingSession(
            id = UUID.randomUUID().toString(),
            itemId = itemId,
            profileId = profileId,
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
        /** Lista encadenada (T-054): ids y rutas en el mismo orden. */
        const val EXTRA_IDS = "ids"
        const val EXTRA_PATHS = "paths"
        /** Perfil elegido (T-069); ausente si no hay perfiles. */
        const val EXTRA_PROFILE = "profile"
        /**
         * Ganancia lineal aplicada por ExoPlayer (0.0–1.0). Sustituye al antiguo `limitVolume()`,
         * que solo bajaba el volumen del sistema al abrir el vídeo y se podía volver a subir.
         */
        private const val MAX_VOLUME_RATIO = 0.6f

        fun single(context: Context, item: VideoItem, profileId: String?) =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_ID, item.id)
                .putExtra(EXTRA_PATH, item.videoPath)
                .putExtra(EXTRA_PROFILE, profileId)

        fun playlist(context: Context, items: List<VideoItem>, profileId: String?) =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_IDS, items.map { it.id }.toTypedArray())
                .putExtra(EXTRA_PATHS, items.map { it.videoPath }.toTypedArray())
                .putExtra(EXTRA_PROFILE, profileId)
    }
}
