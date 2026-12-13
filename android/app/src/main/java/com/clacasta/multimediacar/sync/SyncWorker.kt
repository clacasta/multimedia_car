package com.clacasta.multimediacar.sync

import android.content.Context
import android.net.wifi.WifiManager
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

/**
 * Sincroniza con el servidor casero:
 * 1. Descarga el catálogo.
 * 2. Descarga los vídeos y miniaturas nuevos (primero a .part, luego renombra).
 * 3. Solo cuando todo lo nuevo está completo, borra lo que ya no está en el catálogo.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    override suspend fun doWork(): Result {
        if (!onHomeWifi()) return Result.success()
        return try {
            val dir = Catalog.mediaDir(applicationContext)
            val json = get("/api/catalog").use { it.body!!.string() }
            val remote = Catalog.parse(json)

            for (item in remote) {
                val id = item.getString("id")
                fetch(item.getString("video"), File(dir, "$id.mp4"))
                fetch(item.getString("thumb"), File(dir, "$id.jpg"))
            }

            Catalog.catalogFile(applicationContext).writeText(json)

            val keep = remote.map { it.getString("id") }.toSet()
            dir.listFiles()?.forEach { f ->
                val id = f.nameWithoutExtension
                if ((f.extension == "mp4" || f.extension == "jpg") && id !in keep) f.delete()
            }
            Result.success()
        } catch (e: Exception) {
            Result.retry()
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
    ).execute().also { if (!it.isSuccessful) error("HTTP ${it.code} en $path") }

    private fun fetch(path: String, target: File) {
        if (target.exists()) return
        val part = File(target.parentFile, target.name + ".part")
        get(path).use { resp ->
            part.outputStream().use { out -> resp.body!!.byteStream().copyTo(out) }
        }
        part.renameTo(target)
    }

    companion object {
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
