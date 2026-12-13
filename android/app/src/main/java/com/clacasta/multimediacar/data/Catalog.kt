package com.clacasta.multimediacar.data

import android.content.Context
import org.json.JSONObject
import java.io.File

data class VideoItem(
    val id: String,
    val title: String,
    val category: String,
    val videoPath: String,
    val thumbPath: String,
    val size: Long,
)

/** Catálogo guardado en la tablet: el último JSON descargado del servidor. */
object Catalog {

    /** Carpeta de la app en la microSD si existe; si no, almacenamiento interno. */
    fun mediaDir(context: Context): File {
        val dirs = context.getExternalFilesDirs(null).filterNotNull()
        val base = dirs.getOrNull(1) ?: dirs.firstOrNull() ?: context.filesDir
        return File(base, "media").apply { mkdirs() }
    }

    fun catalogFile(context: Context) = File(mediaDir(context), "catalog.json")

    fun parse(json: String): List<JSONObject> {
        val items = JSONObject(json).getJSONArray("items")
        return (0 until items.length()).map { items.getJSONObject(it) }
    }

    /** Solo devuelve los vídeos que ya están completos en la tablet. */
    fun localItems(context: Context): List<VideoItem> {
        val file = catalogFile(context)
        if (!file.exists()) return emptyList()
        val dir = mediaDir(context)
        return parse(file.readText()).mapNotNull { o ->
            val id = o.getString("id")
            val video = File(dir, "$id.mp4")
            val thumb = File(dir, "$id.jpg")
            if (!video.exists()) null else VideoItem(
                id = id,
                title = o.optString("title", id),
                category = o.optString("category", "General"),
                videoPath = video.absolutePath,
                thumbPath = thumb.absolutePath,
                size = video.length(),
            )
        }
    }
}
