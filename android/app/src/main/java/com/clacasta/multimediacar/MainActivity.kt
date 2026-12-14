package com.clacasta.multimediacar

import android.content.Intent
import android.os.Bundle
import android.os.StrictMode
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import com.clacasta.multimediacar.admin.Kiosk
import com.clacasta.multimediacar.admin.UnlockState
import com.clacasta.multimediacar.data.Catalog
import com.clacasta.multimediacar.data.VideoItem
import com.clacasta.multimediacar.databinding.ActivityMainBinding
import com.clacasta.multimediacar.launcher.Categories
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
    /** Catálogo completo y pestaña de categoría elegida ([Categories.ALL] = todos). */
    private var allItems: List<VideoItem> = emptyList()
    private var category = Categories.ALL
    private var shownTabs: List<String> = emptyList()

    /** Lee el catálogo de la microSD fuera del hilo principal. */
    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        category = savedInstanceState?.getString(STATE_CATEGORY) ?: Categories.ALL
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
            runOnUiThread {
                if (!isDestroyed) {
                    allItems = items
                    showCategories()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CATEGORY, category)
    }

    /** Pinta las pestañas (solo si han cambiado) y la cuadrícula de la categoría elegida. */
    private fun showCategories(scrollToTop: Boolean = false) {
        val tabs = Categories.tabs(allItems)
        category = Categories.keepSelection(tabs, category)
        if (tabs != shownTabs) {
            shownTabs = tabs
            binding.categoryBar.removeAllViews()
            tabs.forEach { binding.categoryBar.addView(categoryTab(it)) }
            binding.categoryScroll.visibility = if (tabs.isEmpty()) View.GONE else View.VISIBLE
        }
        for (i in 0 until binding.categoryBar.childCount) {
            binding.categoryBar.getChildAt(i).isSelected = tabs.getOrNull(i) == category
        }
        adapter.submitList(Categories.filter(allItems, category)) {
            // Al cambiar de categoría se empieza arriba; al volver de un vídeo, donde se estaba
            if (scrollToTop) binding.grid.scrollToPosition(0)
        }
    }

    private fun categoryTab(name: String) = ImageButton(this).apply {
        val size = resources.getDimensionPixelSize(R.dimen.category_tab)
        layoutParams = LinearLayout.LayoutParams(size, size).apply { bottomMargin = size / 10 }
        val pad = resources.getDimensionPixelSize(R.dimen.category_tab_padding)
        setPadding(pad, pad, pad, pad)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundResource(R.drawable.bg_category_tab)
        setImageResource(Categories.icon(name))
        setColorFilter(Categories.color(name))
        contentDescription = if (name == Categories.ALL) getString(R.string.category_all) else name
        setOnClickListener {
            if (category != name) {
                category = name
                showCategories(scrollToTop = true)
            }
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

    companion object {
        private const val STATE_CATEGORY = "category"
    }
}
