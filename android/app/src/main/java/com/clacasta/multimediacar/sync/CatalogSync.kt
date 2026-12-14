package com.clacasta.multimediacar.sync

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
) {

    data class Outcome(
        /** JSON del catálogo a guardar en la tablet: solo elementos completos. */
        val catalogJson: String,
        val complete: List<String>,
        /** id (o posición si no tiene id válido) -> motivo del fallo. */
        val failed: Map<String, String>,
        /** Elementos saltados por falta de espacio (también están en [failed]). */
        val noSpace: List<String> = emptyList(),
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
        return Outcome(root.toString(), complete, failed, noSpace)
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
        fun removePartials(dir: File): Int =
            dir.listFiles()
                ?.filter { it.isFile && (it.name.endsWith(".part") || it.name.endsWith(".tmp")) }
                ?.count { it.delete() }
                ?: 0

        const val DEFAULT_MARGIN_BYTES = 500L * 1024 * 1024
        /** Las miniaturas no traen tamaño en el catálogo; son JPEG pequeños. */
        private const val THUMB_ESTIMATE_BYTES = 512L * 1024

        /** El id acaba en un nombre de archivo: nada de rutas ni caracteres raros. */
        private val VALID_ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
