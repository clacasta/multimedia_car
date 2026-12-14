package com.clacasta.multimediacar

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.StrictMode
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import androidx.recyclerview.widget.GridLayoutManager
import com.clacasta.multimediacar.admin.Kiosk
import com.clacasta.multimediacar.admin.UnlockState
import com.clacasta.multimediacar.data.Catalog
import com.clacasta.multimediacar.data.Profile
import com.clacasta.multimediacar.data.ProfileState
import com.clacasta.multimediacar.data.Profiles
import com.clacasta.multimediacar.data.VideoItem
import com.clacasta.multimediacar.databinding.ActivityMainBinding
import com.clacasta.multimediacar.launcher.Categories
import com.clacasta.multimediacar.launcher.Shuffle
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
    /** Perfiles del catálogo y el elegido (null = sin filtro: 0 o 1 perfil, o aún sin elegir). */
    private var profiles: List<Profile> = emptyList()
    private var profileId: String? = null
    private var shownProfiles: List<Profile>? = null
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
            startActivity(PlayerActivity.single(this, item, profileId))
        }
        binding.shuffleButton.setOnClickListener {
            if (showTimeUpIfNeeded()) return@setOnClickListener
            val list = Shuffle.playlist(adapter.currentList)
            if (list.isNotEmpty()) startActivity(PlayerActivity.playlist(this, list, profileId))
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
            val app = applicationContext
            val items = runCatching { Catalog.localItems(app) }.getOrDefault(emptyList())
            val loadedProfiles = runCatching { Catalog.localProfiles(app) }.getOrDefault(emptyList())
            val saved = ProfileState.savedId(app)
            // Fotos pequeñas (256×256): se leen aquí, fuera del hilo principal
            val photos = loadedProfiles.associate { p ->
                p.id to p.photo?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
            }
            runOnUiThread {
                if (!isDestroyed) {
                    allItems = items
                    profiles = loadedProfiles
                    profileId = Profiles.current(loadedProfiles, saved)
                    showProfilePicker(photos)
                    showCategories()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_CATEGORY, category)
    }

    /** Con 2 o más perfiles y ninguno elegido, tapa el launcher con las fotos para elegir. */
    private fun showProfilePicker(photos: Map<String, Bitmap?>) {
        val needed = profiles.size >= 2 && profileId == null
        binding.profilePicker.visibility = if (needed) View.VISIBLE else View.GONE
        if (!needed || profiles == shownProfiles) return
        shownProfiles = profiles
        binding.profileRow.removeAllViews()
        profiles.forEach { binding.profileRow.addView(profileTile(it, photos[it.id])) }
    }

    private fun profileTile(profile: Profile, photo: Bitmap?) = ImageView(this).apply {
        val size = resources.getDimensionPixelSize(R.dimen.profile_photo)
        layoutParams = LinearLayout.LayoutParams(size, size).apply {
            val m = size / 6
            setMargins(m, m, m, m)
        }
        contentDescription = profile.name
        if (photo != null) {
            setImageDrawable(RoundedBitmapDrawableFactory.create(resources, photo).apply { isCircular = true })
        } else {
            // Sin foto: silueta sobre un círculo de color fijo para cada perfil
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Categories.color(profile.id))
            }
            val pad = size / 5
            setPadding(pad, pad, pad, pad)
            setImageResource(R.drawable.ic_profile)
        }
        setOnClickListener {
            ProfileState.set(this@MainActivity, profile.id)
            profileId = profile.id
            binding.profilePicker.visibility = View.GONE
            showCategories(scrollToTop = true)
        }
    }

    /** Pinta las pestañas (solo si han cambiado) y la cuadrícula de la categoría elegida. */
    private fun showCategories(scrollToTop: Boolean = false) {
        val visible = Profiles.filter(allItems, profileId)
        val tabs = Categories.tabs(visible)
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
        val shown = Categories.filter(visible, category)
        binding.shuffleButton.visibility = if (Shuffle.available(shown)) View.VISIBLE else View.GONE
        adapter.submitList(shown) {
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
