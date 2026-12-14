package com.clacasta.multimediacar.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.widget.ImageView
import com.clacasta.multimediacar.R
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Carga las miniaturas fuera del hilo principal, reducidas al tamaño en que se ven, y las guarda
 * en una [LruCache] en memoria. Al reciclar una vista se descarta el resultado que llegue tarde.
 */
class ThumbnailLoader(
    /** Tamaño aproximado en píxeles de cada miniatura en pantalla. */
    private val targetWidth: Int,
    private val targetHeight: Int,
) {
    private val main = Handler(Looper.getMainLooper())
    private val executor: ExecutorService = Executors.newFixedThreadPool(2)

    private val cache = object : LruCache<String, Bitmap>(cacheSizeKb()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    fun load(path: String, view: ImageView) {
        // La ruta basta como clave: la sincronización nunca reescribe una miniatura existente
        // (solo descarga las que faltan). Consultar la fecha del archivo ya sería leer el disco.
        val key = path
        view.setTag(R.id.thumbnail_key, key)
        val cached = cache.get(key)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        view.setImageDrawable(null)
        executor.execute {
            val bitmap = decode(File(path))
            main.post {
                if (bitmap != null) cache.put(key, bitmap)
                // La vista puede haberse reciclado para otro vídeo mientras se decodificaba
                if (view.getTag(R.id.thumbnail_key) == key) view.setImageBitmap(bitmap)
            }
        }
    }

    fun shutdown() {
        executor.shutdownNow()
        cache.evictAll()
    }

    private fun decode(file: File): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) {
            null
        } else {
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetWidth, targetHeight)
                inPreferredConfig = Bitmap.Config.RGB_565 // sin transparencia: la mitad de memoria
            })
        }
    } catch (e: Exception) {
        Log.w(TAG, "No se pudo leer ${file.name}", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "Sin memoria para ${file.name}", e)
        null
    }

    companion object {
        private const val TAG = "ThumbnailLoader"

        /**
         * Mayor potencia de 2 que reduce la imagen sin quedar por debajo del tamaño en pantalla
         * en ninguno de los dos lados (la vista recorta con centerCrop).
         */
        fun sampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
            if (reqWidth <= 0 || reqHeight <= 0) return 1
            var sample = 1
            while (width / (sample * 2) >= reqWidth && height / (sample * 2) >= reqHeight) {
                sample *= 2
            }
            return sample
        }

        /** Un octavo de la memoria de la app (la bq tiene 2 GB en total). */
        private fun cacheSizeKb() = (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()
    }
}
