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
 * - Solo se borran los archivos de elementos que ya no están en el catálogo remoto.
 *
 * No depende de Android para poder probarse en la JVM.
 */
class CatalogSync(
    private val dir: File,
    /** Descarga `path` del servidor a `target`. Debe lanzar una excepción si falla. */
    private val download: (path: String, target: File) -> Unit,
) {

    data class Outcome(
        /** JSON del catálogo a guardar en la tablet: solo elementos completos. */
        val catalogJson: String,
        val complete: List<String>,
        /** id (o posición si no tiene id válido) -> motivo del fallo. */
        val failed: Map<String, String>,
    )

    /** Lanza una excepción solo si el propio catálogo no se puede interpretar. */
    fun apply(remoteJson: String): Outcome {
        val root = JSONObject(remoteJson)
        val items = root.getJSONArray("items")

        val completeItems = JSONArray()
        val complete = mutableListOf<String>()
        val failed = linkedMapOf<String, String>()
        val remoteIds = mutableSetOf<String>()

        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i)
            val id = item?.optString("id").orEmpty()
            if (!VALID_ID.matches(id)) {
                failed["#$i"] = "id no válido: '$id'"
                continue
            }
            remoteIds += id
            try {
                download(item!!.getString("video"), File(dir, "$id.mp4"))
                download(item.getString("thumb"), File(dir, "$id.jpg"))
                completeItems.put(item)
                complete += id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed[id] = e.message ?: e.javaClass.simpleName
            }
        }

        // Borra solo lo que ya no está en el catálogo remoto: lo que ha fallado se conserva
        // (si estaba a medias, se completará la próxima vez).
        dir.listFiles()?.forEach { f ->
            if ((f.extension == "mp4" || f.extension == "jpg") && f.nameWithoutExtension !in remoteIds) {
                f.delete()
            }
        }

        root.put("items", completeItems)
        return Outcome(root.toString(), complete, failed)
    }

    companion object {
        /** El id acaba en un nombre de archivo: nada de rutas ni caracteres raros. */
        private val VALID_ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
