package com.clacasta.multimediacar

import android.content.Intent
import android.os.Bundle
import android.os.StrictMode
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import com.clacasta.multimediacar.admin.Kiosk
import com.clacasta.multimediacar.admin.UnlockState
import com.clacasta.multimediacar.data.Catalog
import com.clacasta.multimediacar.databinding.ActivityMainBinding
import com.clacasta.multimediacar.launcher.ThumbnailLoader
import com.clacasta.multimediacar.launcher.VideoAdapter
import com.clacasta.multimediacar.parent.ParentActivity
import com.clacasta.multimediacar.player.PlayerActivity
import com.clacasta.multimediacar.sync.SyncWorker
import com.clacasta.multimediacar.ui.enterImmersive
import com.clacasta.multimediacar.usage.UsageTimer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Pantalla de inicio para los niños: una cuadrícula de miniaturas grandes, sin texto. */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var thumbnails: ThumbnailLoader
    private lateinit var adapter: VideoAdapter
    /** Lee el catálogo de la microSD fuera del hilo principal. */
    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.DEBUG) {
            // En depuración, avisa en el log de cualquier acceso a disco en el hilo principal
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().penaltyLog().build()
            )
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val columns = 3
        binding.grid.layoutManager = GridLayoutManager(this, columns)
        binding.grid.setHasFixedSize(true)
        thumbnails = ThumbnailLoader(
            targetWidth = resources.displayMetrics.widthPixels / columns,
            targetHeight = resources.getDimensionPixelSize(R.dimen.thumbnail_height),
        )
        adapter = VideoAdapter(thumbnails) { item ->
            if (showTimeUpIfNeeded()) return@VideoAdapter
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_ID, item.id)
                    .putExtra(PlayerActivity.EXTRA_PATH, item.videoPath)
            )
        }
        binding.grid.adapter = adapter
        // Políticas de device owner (idempotentes): el sistema escribe en disco al aplicarlas,
        // así que se hacen en otro hilo para no retrasar el arranque ni la carga del catálogo
        val app = applicationContext
        Thread({
            Kiosk.grantOwnPermissions(app)
            Kiosk.setPersistentHome(app)
            Kiosk.restrictSystemEscapes(app)
            SyncWorker.schedule(app)
        }, "kiosk-setup").start()

        // Menú de padres oculto: pulsación larga en la esquina superior derecha
        binding.parentCorner.setOnLongClickListener {
            startActivity(Intent(this, ParentActivity::class.java)); true
        }
        binding.netflixButton.setOnClickListener { openNetflix() }
    }

    private val usage get() = (application as App).usage
    private val onTimeUp: () -> Unit = { showTimeUpIfNeeded() }

    override fun onStart() {
        super.onStart()
        usage.addListener(onTimeUp)
    }

    override fun onStop() {
        usage.removeListener(onTimeUp)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        enterImmersive()
        showTimeUpIfNeeded()
        reloadCatalog()
        // Mantiene a los niños dentro de la app (lock task; sin diálogo si es device owner),
        // salvo que los padres lo hayan desactivado y aún no haya caducado
        lockIfNeeded()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enterImmersive()
            lockIfNeeded()
        }
    }

    /**
     * Bloquea salvo que los padres lo hayan desactivado. Se llama también al ganar el foco:
     * tras arrancar, la app se reanuda detrás de la pantalla de bloqueo del sistema y ahí
     * startLockTask() no tiene efecto.
     */
    private fun lockIfNeeded() {
        if (!UnlockState.isUnlocked(this)) Kiosk.lock(this)
    }

    /** Vuelve a leer el catálogo (puede haber cambiado tras sincronizar) y actualiza la lista. */
    private fun reloadCatalog() {
        io.execute {
            val items = runCatching { Catalog.localItems(applicationContext) }.getOrDefault(emptyList())
            runOnUiThread { if (!isDestroyed) adapter.submitList(items) }
        }
    }

    override fun onDestroy() {
        io.shutdownNow()
        thumbnails.shutdown()
        super.onDestroy()
    }

    @Deprecated("Bloquea el botón atrás en el launcher")
    override fun onBackPressed() = Unit

    /** Muestra u oculta la pantalla de «se acabó». Devuelve true si se ha acabado el tiempo. */
    private fun showTimeUpIfNeeded(): Boolean {
        usage.flush()
        val exhausted = UsageTimer.isExhausted(this)
        binding.timeUp.visibility = if (exhausted) View.VISIBLE else View.GONE
        return exhausted
    }

    private fun openNetflix() {
        if (showTimeUpIfNeeded()) return
        packageManager.getLaunchIntentForPackage(Kiosk.NETFLIX_PACKAGE)?.let {
            Kiosk.beforeOpeningNetflix(this)
            startActivity(it)
        }
    }
}
