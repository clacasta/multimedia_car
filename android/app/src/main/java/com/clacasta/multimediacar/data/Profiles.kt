package com.clacasta.multimediacar.data

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.io.File

/** Perfil de un niño (T-051). [photo] es la foto descargada en la tablet, si la hay. */
data class Profile(val id: String, val name: String, val photo: File?)

/** Filtrado por perfil y claves por perfil. Lógica pura, probada en la JVM. */
object Profiles {

    /** Mismo formato que los ids de vídeo: acaban en nombres de archivo. */
    val VALID_ID = Regex("[A-Za-z0-9_-]{1,128}")

    /** Carpeta de las fotos dentro de la carpeta de vídeos. */
    fun photoDir(mediaDir: File) = File(mediaDir, "profiles")

    fun photoFile(mediaDir: File, id: String) = File(photoDir(mediaDir), "$id.jpg")

    /** Perfiles del catálogo; un catálogo antiguo sin `profiles` da una lista vacía. */
    fun parse(root: JSONObject, mediaDir: File): List<Profile> {
        val array = root.optJSONArray("profiles") ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            if (!VALID_ID.matches(id)) return@mapNotNull null
            val photo = photoFile(mediaDir, id).takeIf { o.optString("photo").isNotEmpty() && !o.isNull("photo") }
            Profile(id, o.optString("name", id), photo)
        }
    }

    /** Ids de perfil de un elemento; vacío o ausente = lo ven todos. */
    fun itemProfiles(item: JSONObject): List<String> {
        val array = item.optJSONArray("profiles") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotEmpty() } }
    }

    /** Sin perfil elegido se ve todo; si no, los vídeos de ese perfil y los de «todos». */
    fun isVisible(item: VideoItem, profileId: String?) =
        profileId == null || item.profiles.isEmpty() || profileId in item.profiles

    fun filter(items: List<VideoItem>, profileId: String?) = items.filter { isVisible(it, profileId) }

    /** Clave de reanudación: cada perfil lleva su propio progreso. Sin perfil, la de siempre. */
    fun resumeKey(videoId: String, profileId: String?) =
        if (profileId == null) videoId else "$profileId/$videoId"

    /** Hay que elegir perfil si hay 2 o más y el guardado ya no existe (o no hay ninguno). */
    fun current(profiles: List<Profile>, savedId: String?): String? =
        if (profiles.size < 2) null else savedId?.takeIf { id -> profiles.any { it.id == id } }
}

/**
 * Perfil elegido en el selector. Dura hasta reiniciar la tablet (al encenderla se vuelve a
 * preguntar) o hasta que los padres lo cambien desde su menú.
 */
object ProfileState {
    private const val PREFS = "profile"
    private const val KEY_ID = "id"
    private const val KEY_BOOT_WALL = "boot_wall"
    private const val BOOT_TOLERANCE_MS = 60_000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun bootWallMs() = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    /** Id guardado en este arranque, sin comprobar que el perfil siga existiendo. */
    fun savedId(context: Context): String? {
        val p = prefs(context)
        val id = p.getString(KEY_ID, null) ?: return null
        val sameBoot = Math.abs(p.getLong(KEY_BOOT_WALL, 0L) - bootWallMs()) <= BOOT_TOLERANCE_MS
        return id.takeIf { sameBoot }
    }

    fun set(context: Context, id: String) {
        prefs(context).edit().putString(KEY_ID, id).putLong(KEY_BOOT_WALL, bootWallMs()).apply()
    }

    fun clear(context: Context) = prefs(context).edit().clear().apply()
}
