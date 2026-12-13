package com.clacasta.multimediacar.player

import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.clacasta.multimediacar.data.ResumeStore
import com.clacasta.multimediacar.databinding.ActivityPlayerBinding
import java.io.File

/** Reproductor a pantalla completa con reanudación y límite de volumen. */
class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private var player: ExoPlayer? = null
    private lateinit var resume: ResumeStore
    private lateinit var videoId: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        resume = ResumeStore(this)
        videoId = intent.getStringExtra(EXTRA_ID)!!
        limitVolume()
    }

    override fun onStart() {
        super.onStart()
        val path = intent.getStringExtra(EXTRA_PATH)!!
        player = ExoPlayer.Builder(this).build().also { p ->
            binding.playerView.player = p
            p.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
            p.seekTo(resume.get(videoId))
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) {
                        resume.clear(videoId)
                        finish()
                    }
                }
            })
            p.prepare()
            p.play()
        }
    }

    override fun onStop() {
        super.onStop()
        player?.let { resume.set(videoId, it.currentPosition) }
        player?.release()
        player = null
    }

    /** Limita el volumen al 60 % del máximo. */
    private fun limitVolume() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val limit = (max * MAX_VOLUME_RATIO).toInt()
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) > limit) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, limit, 0)
        }
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_PATH = "path"
        private const val MAX_VOLUME_RATIO = 0.6
    }
}
