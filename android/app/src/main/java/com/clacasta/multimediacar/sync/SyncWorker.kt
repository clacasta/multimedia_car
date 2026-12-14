package com.clacasta.multimediacar.sync

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.clacasta.multimediacar.BuildConfig
import com.clacasta.multimediacar.data.Catalog
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Sincroniza con el servidor casero:
 * 0. Borra las descargas a medias de una pasada interrumpida.
 * 1. Descarga el catálogo. Si falla, se reintenta más tarde (`retry`).
 * 2. Descarga los vídeos y miniaturas nuevos (primero a .part, luego renombra). Un elemento que
 *    falla no frena a los demás: se omite del catálogo local y se reintenta en la próxima pasada.
 * 3. Guarda el catálogo con los elementos completos y borra lo que ya no está en el remoto.
 *
 * La lógica por elemento está en [CatalogSync].
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    override suspend fun doWork(): Result {
        val dir = Catalog.mediaDir(applicationContext)
        // Ninguna otra sincronización corre a la vez (trabajo único), así que todo .part es basura.
        // Se borra aunque no se esté en la Wi-Fi de casa: así no ocupa la microSD hasta volver.
        CatalogSync.removePartials(dir).takeIf { it > 0 }
            ?.let { Log.i(TAG, "Borradas $it descargas a medias") }
        when {
            BuildConfig.HOME_WIFI_SSID.isEmpty() -> return finish(SyncStatus.Kind.NOT_CONFIGURED)
            !onHomeWifi() -> return finish(SyncStatus.Kind.NOT_HOME_WIFI)
        }
        val outcome = try {
            val json = get("/api/catalog").use { it.body!!.string() }
            CatalogSync(dir, ::fetch).apply(json)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Sin catálogo (servidor caído, JSON ilegible…) no se toca nada de lo local.
            Log.w(TAG, "No se pudo obtener el catálogo", e)
            return finish(SyncStatus.Kind.ERROR, Result.retry())
        }

        try {
            writeAtomically(Catalog.catalogFile(applicationContext), outcome.catalogJson)
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo guardar el catálogo", e)
            return finish(SyncStatus.Kind.ERROR, Result.retry())
        }
        outcome.failed.forEach { (id, reason) -> Log.w(TAG, "Elemento $id no sincronizado: $reason") }
        Log.i(TAG, "Sincronización: ${outcome.complete.size} completos, ${outcome.failed.size} con error")
        SyncStatus.fromOutcome(System.currentTimeMillis(), outcome).save(applicationContext)
        // Los fallos parciales no piden retry: la sincronización periódica los vuelve a intentar.
        return Result.success()
    }

    /** Guarda el estado para el menú de padres y devuelve [result]. */
    private fun finish(kind: SyncStatus.Kind, result: Result = Result.success()): Result {
        SyncStatus(System.currentTimeMillis(), kind).save(applicationContext)
        return result
    }

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            check(tmp.renameTo(target)) { "No se pudo guardar ${target.name}" }
        }
    }

    private fun onHomeWifi(): Boolean {
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val ssid = wifi.connectionInfo?.ssid?.trim('"') ?: return false
        return ssid == BuildConfig.HOME_WIFI_SSID
    }

    private fun get(path: String) = http.newCall(
        Request.Builder()
            .url(BuildConfig.SERVER_URL + path)
            .header("X-Token", BuildConfig.API_TOKEN)
            .build()
    ).execute().also {
        // Cerrar antes de fallar: tras un 404 la sincronización sigue con el resto de elementos
        if (!it.isSuccessful) { it.close(); error("HTTP ${it.code} en $path") }
    }

    private fun fetch(path: String, target: File) {
        if (target.exists()) return
        val part = File(target.parentFile, target.name + ".part")
        try {
            get(path).use { resp ->
                part.outputStream().use { out -> resp.body!!.byteStream().copyTo(out) }
            }
            check(part.renameTo(target)) { "No se pudo renombrar ${part.name}" }
        } catch (e: Throwable) {
            part.delete() // no dejar el .part ocupando la microSD hasta la próxima pasada
            throw e
        }
    }

    companion object {
        private const val TAG = "SyncWorker"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresCharging(true)
                .build()
            val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "sync", ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }
}
