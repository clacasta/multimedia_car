package com.clacasta.multimediacar.launcher

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.clacasta.multimediacar.R
import com.clacasta.multimediacar.data.VideoItem

/**
 * Cuadrícula de miniaturas. Se crea una vez; cada `onResume` le pasa la lista nueva con
 * [submitList] y solo se redibujan los vídeos que han cambiado.
 */
class VideoAdapter(
    private val thumbnails: ThumbnailLoader,
    private val onClick: (VideoItem) -> Unit,
) : ListAdapter<VideoItem, VideoAdapter.Holder>(Diff) {

    class Holder(val image: ImageView) : RecyclerView.ViewHolder(image)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_video, parent, false) as ImageView
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        thumbnails.load(item.thumbPath, holder.image)
        holder.image.contentDescription = item.title
        holder.image.setOnClickListener { onClick(item) }
    }

    private object Diff : DiffUtil.ItemCallback<VideoItem>() {
        override fun areItemsTheSame(a: VideoItem, b: VideoItem) = a.id == b.id
        override fun areContentsTheSame(a: VideoItem, b: VideoItem) = a == b
    }
}
