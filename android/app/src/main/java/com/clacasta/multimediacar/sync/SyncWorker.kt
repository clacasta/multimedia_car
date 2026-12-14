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
import com.clacasta.multimediacar.App
import com.clacasta.multimediacar.BuildConfig
import com.clacasta.multimediacar.data.Catalog
import com.clacasta.multimediacar.stats.StatsReporter
import okhttp3.OkHttpClient
import org.json.JSONObject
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
 * 4. Guarda el resultado para el menú de padres, informa al servidor (`POST /api/device`) y
 *    envía las sesiones de visionado pendientes (`POST /api/stats`).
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
            CatalogSync(dir, ::fetch, previousVersion = localVersion()).apply(json)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Sin catálogo (servidor caído, JSON ilegible…) no se toca nada de lo local.
            Log.w(TAG, "No se pudo obtener el catálogo", e)
            return finish(SyncStatus.Kind.ERROR, Result.retry(), report = true)
        }

        try {
            writeAtomically(Catalog.catalogFile(applicationContext), outcome.catalogJson)
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo guardar el catálogo", e)
            return finish(SyncStatus.Kind.ERROR, Result.retry(), report = true)
        }
        outcome.failed.forEach { (id, reason) -> Log.w(TAG, "Elemento $id no sincronizado: $reason") }
        outcome.photoFailures.forEach { (id, reason) -> Log.w(TAG, "Foto del perfil $id no sincronizada: $reason") }
        Log.i(TAG, "Sincronización: ${outcome.complete.size} completos, ${outcome.failed.size} con error")
        val status = SyncStatus.fromOutcome(System.currentTimeMillis(), outcome)
        status.save(applicationContext)
        sendReport(status, outcome.complete)
        sendStats()
        // Los fallos parciales no piden retry: la sincronización periódica los vuelve a intentar.
        return Result.success()
    }

    /**
     * Guarda el estado para el menú de padres y devuelve [result]. Con [report], también se
     * informa al servidor (si hubo conexión con él puede que lo reciba).
     */
    private fun finish(kind: SyncStatus.Kind, result: Result = Result.success(), report: Boolean = false): Result {
        val status = SyncStatus(System.currentTimeMillis(), kind)
        status.save(applicationContext)
        if (report) {
            val local = runCatching { Catalog.localItems(applicationContext).map { it.id } }.getOrDefault(emptyList())
            sendReport(status, local)
        }
        return result
    }

    /** Envía las sesiones de visionado pendientes (T-070). Un fallo no cambia el resultado. */
    private fun sendStats() {
        try {
            val accepted = StatsReporter.sendPending(
                http, BuildConfig.SERVER_URL, BuildConfig.API_TOKEN, App.sessionStore(applicationContext)
            )
            if (accepted > 0) Log.i(TAG, "Enviadas $accepted sesiones de visionado")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No se pudieron enviar las estadísticas", e)
        }
    }

    /** Informa al servidor (T-068). Un fallo aquí nunca cambia el resultado de la sincronización. */
    private fun sendReport(status: SyncStatus, items: List<String>) {
        val result = DeviceReport.resultFor(status.kind) ?: return
        val dir = Catalog.mediaDir(applicationContext)
        val report = DeviceReport(
            freeBytes = dir.usableSpace,
            totalBytes = dir.totalSpace,
            items = items,
            lastSyncMs = status.timeMs,
            result = result,
            appVersion = BuildConfig.VERSION_NAME,
        )
        try {
            if (!DeviceReporter.post(http, BuildConfig.SERVER_URL, BuildConfig.API_TOKEN, report)) {
                Log.w(TAG, "El servidor no aceptó el informe de la tablet")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo enviar el informe de la tablet", e)
        }
    }

    /** `version` del catálogo guardado en la tablet, o null si no hay o no se puede leer. */
    private fun localVersion(): Long? = runCatching {
        val file = Catalog.catalogFile(applicationContext)
        if (!file.exists()) null else JSONObject(file.readText()).optLong("version", -1L).takeIf { it >= 0 }
    }.getOrNull()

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
