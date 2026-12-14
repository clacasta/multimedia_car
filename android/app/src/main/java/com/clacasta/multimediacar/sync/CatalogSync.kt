package com.clacasta.multimediacar.sync

import com.clacasta.multimediacar.data.Profiles
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Aplica un catálogo remoto a la carpeta local, tolerando fallos por elemento.
 *
 * - Cada elemento se descarga por separado: si uno falla (404, corte de red…), los demás siguen.
 * - El catálogo resultante solo contiene los elementos completos (vídeo y miniatura). Los que
 *   fallan no aparecen en la tablet y se vuelven a intentar en la siguiente sincronización.
 * - Solo se borran los archivos de elementos que ya no están en el catálogo remoto, y se borran
 *   antes de descargar para dejar sitio a lo nuevo.
 * - Antes de cada descarga se comprueba que cabe (`size` del catálogo + [marginBytes]). Si no
 *   cabe, el elemento se salta y se anota en [Outcome.noSpace]; lo que ya había sigue intacto.
 *
 * No depende de Android para poder probarse en la JVM.
 */
class CatalogSync(
    private val dir: File,
    /** Descarga `path` del servidor a `target`. Debe lanzar una excepción si falla. */
    private val download: (path: String, target: File) -> Unit,
    /** Bytes libres en la carpeta de destino (la microSD). */
    private val freeBytes: () -> Long = { dir.usableSpace },
    /** Espacio que siempre se deja libre tras cada descarga. */
    private val marginBytes: Long = DEFAULT_MARGIN_BYTES,
    /**
     * `version` del catálogo local anterior (null si no había). Si cambia, se vuelven a bajar
     * las fotos de perfil: al cambiar una foto su ruta no cambia, solo sube `version` (T-051).
     */
    private val previousVersion: Long? = null,
) {

    data class Outcome(
        /** JSON del catálogo a guardar en la tablet: solo elementos completos. */
        val catalogJson: String,
        val complete: List<String>,
        /** id (o posición si no tiene id válido) -> motivo del fallo. */
        val failed: Map<String, String>,
        /** Elementos saltados por falta de espacio (también están en [failed]). */
        val noSpace: List<String> = emptyList(),
        /** Fotos de perfil que no se pudieron bajar (id -> motivo). No impiden nada más. */
        val photoFailures: Map<String, String> = emptyMap(),
    )

    /** Lanza una excepción solo si el propio catálogo no se puede interpretar. */
    fun apply(remoteJson: String): Outcome {
        val root = JSONObject(remoteJson)
        val items = root.getJSONArray("items")

        val completeItems = JSONArray()
        val complete = mutableListOf<String>()
        val failed = linkedMapOf<String, String>()
        val noSpace = mutableListOf<String>()

        val remoteIds = (0 until items.length())
            .mapNotNull { items.optJSONObject(it)?.optString("id") }
            .filter { VALID_ID.matches(it) }
            .toSet()
        // Borra primero lo que ya no está en el catálogo remoto: así deja sitio a lo nuevo.
        // Lo que ha fallado se conserva (si estaba a medias, se completará la próxima vez).
        dir.listFiles()?.forEach { f ->
            if ((f.extension == "mp4" || f.extension == "jpg") && f.nameWithoutExtension !in remoteIds) {
                f.delete()
            }
        }

        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i)
            val id = item?.optString("id").orEmpty()
            if (!VALID_ID.matches(id)) {
                failed["#$i"] = "id no válido: '$id'"
                continue
            }
            val needed = bytesToDownload(item!!, id)
            if (needed > 0) {
                val free = freeBytes()
                if (free < needed + marginBytes) {
                    failed[id] = "sin espacio: necesita ${mb(needed)} MB + ${mb(marginBytes)} MB de margen, " +
                        "hay ${mb(free)} MB libres"
                    noSpace += id
                    continue
                }
            }
            try {
                downloadIfMissing(item.getString("video"), File(dir, "$id.mp4"))
                downloadIfMissing(item.getString("thumb"), File(dir, "$id.jpg"))
                completeItems.put(item)
                complete += id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed[id] = e.message ?: e.javaClass.simpleName
            }
        }

        root.put("items", completeItems)
        val photoFailures = syncProfilePhotos(root)
        return Outcome(root.toString(), complete, failed, noSpace, photoFailures)
    }

    /**
     * Fotos de perfil (T-069) en `profiles/<id>.jpg`: borra las de perfiles que ya no existen o
     * ya no tienen foto, y baja las que faltan, o todas si cambió la versión del catálogo.
     * Se bajan a `<id>.jpg.new` y luego sustituyen a la anterior: si falla, queda la vieja.
     */
    private fun syncProfilePhotos(root: JSONObject): Map<String, String> {
        val photoDir = Profiles.photoDir(dir)
        val wanted = linkedMapOf<String, String>() // id -> ruta en el servidor
        val profiles = root.optJSONArray("profiles")
        if (profiles != null) {
            for (i in 0 until profiles.length()) {
                val p = profiles.optJSONObject(i) ?: continue
                val id = p.optString("id")
                val path = if (p.isNull("photo")) "" else p.optString("photo")
                if (Profiles.VALID_ID.matches(id) && path.isNotEmpty()) wanted[id] = path
            }
        }
        photoDir.listFiles()?.forEach { f ->
            if (f.isFile && f.extension == "jpg" && f.nameWithoutExtension !in wanted) f.delete()
        }
        if (wanted.isEmpty()) return emptyMap()

        photoDir.mkdirs()
        val versionChanged = previousVersion == null || root.optLong("version", -1L) != previousVersion
        val failures = linkedMapOf<String, String>()
        for ((id, path) in wanted) {
            val target = Profiles.photoFile(dir, id)
            if (target.exists() && !versionChanged) continue
            val fresh = File(photoDir, "$id.jpg.new")
            try {
                fresh.delete()
                download(path, fresh)
                if (!fresh.renameTo(target)) {
                    target.delete()
                    check(fresh.renameTo(target)) { "No se pudo guardar la foto de $id" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fresh.delete()
                failures[id] = e.message ?: e.javaClass.simpleName
            }
        }
        return failures
    }

    private fun downloadIfMissing(path: String, target: File) {
        if (!target.exists()) download(path, target)
    }

    /** Bytes que faltan por bajar de este elemento (0 si ya está completo). */
    private fun bytesToDownload(item: JSONObject, id: String): Long {
        var bytes = 0L
        if (!File(dir, "$id.mp4").exists()) bytes += item.optLong("size", 0L).coerceAtLeast(0L)
        if (!File(dir, "$id.jpg").exists()) bytes += THUMB_ESTIMATE_BYTES
        return bytes
    }

    private fun mb(bytes: Long) = bytes / (1024 * 1024)

    companion object {
        /**
         * Borra las descargas a medias (`.part`) y los catálogos temporales (`.tmp`) que haya
         * dejado una sincronización interrumpida (corte de red, reinicio, proceso terminado).
         * Devuelve cuántos archivos ha borrado.
         */
        fun removePartials(dir: File): Int = listOf(dir, Profiles.photoDir(dir)).sumOf { d ->
            d.listFiles()
                ?.filter { f ->
                    f.isFile && (f.name.endsWith(".part") || f.name.endsWith(".tmp") || f.name.endsWith(".new"))
                }
                ?.count { it.delete() }
                ?: 0
        }

        const val DEFAULT_MARGIN_BYTES = 500L * 1024 * 1024
        /** Las miniaturas no traen tamaño en el catálogo; son JPEG pequeños. */
        private const val THUMB_ESTIMATE_BYTES = 512L * 1024

        /** El id acaba en un nombre de archivo: nada de rutas ni caracteres raros. */
        private val VALID_ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
