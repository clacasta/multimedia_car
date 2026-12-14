package com.clacasta.multimediacar

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.clacasta.multimediacar.admin.Kiosk
import com.clacasta.multimediacar.admin.UnlockState
import com.clacasta.multimediacar.data.Catalog
import com.clacasta.multimediacar.data.VideoItem
import com.clacasta.multimediacar.databinding.ActivityMainBinding
import com.clacasta.multimediacar.parent.ParentActivity
import com.clacasta.multimediacar.player.PlayerActivity
import com.clacasta.multimediacar.sync.SyncWorker

/** Pantalla de inicio para los niños: una cuadrícula de miniaturas grandes, sin texto. */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.grid.layoutManager = GridLayoutManager(this, 3)
        Kiosk.grantOwnPermissions(this)
        Kiosk.setPersistentHome(this)
        Kiosk.restrictSystemEscapes(this)
        SyncWorker.schedule(this)

        // Menú de padres oculto: pulsación larga en la esquina superior derecha
        binding.parentCorner.setOnLongClickListener {
            startActivity(Intent(this, ParentActivity::class.java)); true
        }
        binding.netflixButton.setOnClickListener { openNetflix() }
    }

    override fun onResume() {
        super.onResume()
        binding.grid.adapter = VideoAdapter(Catalog.localItems(this)) { item ->
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_ID, item.id)
                    .putExtra(PlayerActivity.EXTRA_PATH, item.videoPath)
            )
        }
        // Mantiene a los niños dentro de la app (lock task; sin diálogo si es device owner),
        // salvo que los padres lo hayan desactivado y aún no haya caducado
        lockIfNeeded()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) lockIfNeeded()
    }

    /**
     * Bloquea salvo que los padres lo hayan desactivado. Se llama también al ganar el foco:
     * tras arrancar, la app se reanuda detrás de la pantalla de bloqueo del sistema y ahí
     * startLockTask() no tiene efecto.
     */
    private fun lockIfNeeded() {
        if (!UnlockState.isUnlocked(this)) Kiosk.lock(this)
    }

    @Deprecated("Bloquea el botón atrás en el launcher")
    override fun onBackPressed() = Unit

    private fun openNetflix() {
        packageManager.getLaunchIntentForPackage(Kiosk.NETFLIX_PACKAGE)?.let {
            Kiosk.beforeOpeningNetflix(this)
            startActivity(it)
        }
    }
}

private class VideoAdapter(
    private val items: List<VideoItem>,
    private val onClick: (VideoItem) -> Unit,
) : RecyclerView.Adapter<VideoAdapter.Holder>() {

    class Holder(val image: ImageView) : RecyclerView.ViewHolder(image)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_video, parent, false) as ImageView
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
        holder.image.setImageBitmap(BitmapFactory.decodeFile(item.thumbPath, opts))
        holder.image.contentDescription = item.title
        holder.image.setOnClickListener { onClick(item) }
    }

    override fun getItemCount() = items.size
}
