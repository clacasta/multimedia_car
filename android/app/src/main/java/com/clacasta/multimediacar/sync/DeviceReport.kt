package com.clacasta.multimediacar.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.TimeZone

/**
 * Informe que la tablet envía al servidor tras sincronizar (`POST /api/device`).
 * Contrato fijado en T-052 (ver server/README.md):
 *
 * ```json
 * {"free_bytes": 3000000000, "total_bytes": 32000000000, "items": ["<id>"],
 *  "last_sync": "2026-12-14T18:30:00+01:00", "result": "completa|parcial|error|sin_wifi_casa",
 *  "app_version": "0.1.0"}
 * ```
 */
data class DeviceReport(
    val freeBytes: Long,
    val totalBytes: Long,
    /** Vídeos completos en la tablet. */
    val items: List<String>,
    /** Hora de reloj en que acabó la sincronización. */
    val lastSyncMs: Long,
    val result: String,
    val appVersion: String,
) {
    fun toJson(tz: TimeZone = TimeZone.getDefault()): String = JSONObject()
        .put("free_bytes", freeBytes.coerceAtLeast(0))
        .put("total_bytes", totalBytes.coerceAtLeast(0))
        .put("items", JSONArray(items))
        .put("last_sync", isoOffset(lastSyncMs, tz))
        .put("result", result)
        .put("app_version", appVersion)
        .toString()

    companion object {
        /**
         * Valor de `result` para cada estado de [SyncStatus]; null si no se envía informe.
         * Sin Wi-Fi de casa no hay conexión con el servidor, así que en la práctica solo se
         * envían completa, parcial y error.
         */
        fun resultFor(kind: SyncStatus.Kind): String? = when (kind) {
            SyncStatus.Kind.COMPLETE -> "completa"
            SyncStatus.Kind.PARTIAL -> "parcial"
            SyncStatus.Kind.ERROR -> "error"
            SyncStatus.Kind.NOT_HOME_WIFI -> "sin_wifi_casa"
            SyncStatus.Kind.NOT_CONFIGURED -> null
        }

        /**
         * ISO-8601 con la zona como desfase: `2026-12-14T18:30:00+01:00`. Se forma a mano porque
         * el patrón `XXX` de SimpleDateFormat no existe en API 23.
         */
        fun isoOffset(timeMs: Long, tz: TimeZone): String {
            val cal = java.util.Calendar.getInstance(tz, Locale.ROOT).apply { timeInMillis = timeMs }
            val offsetMin = tz.getOffset(timeMs) / 60_000
            val sign = if (offsetMin < 0) '-' else '+'
            val abs = Math.abs(offsetMin)
            return String.format(
                Locale.ROOT, "%04d-%02d-%02dT%02d:%02d:%02d%c%02d:%02d",
                cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1,
                cal.get(java.util.Calendar.DAY_OF_MONTH), cal.get(java.util.Calendar.HOUR_OF_DAY),
                cal.get(java.util.Calendar.MINUTE), cal.get(java.util.Calendar.SECOND),
                sign, abs / 60, abs % 60,
            )
        }
    }
}

/** Envía el informe. Sin dependencias de Android para probarlo en la JVM. */
object DeviceReporter {
    private val JSON = "application/json; charset=utf-8".toMediaType()

    /**
     * @return true si el servidor lo aceptó; false si respondió con error (p. ej. 404 en un
     * servidor sin T-052). Lanza [IOException] si no hay conexión.
     */
    @Throws(IOException::class)
    fun post(http: OkHttpClient, serverUrl: String, token: String, report: DeviceReport): Boolean {
        val request = Request.Builder()
            .url(serverUrl.trimEnd('/') + "/api/device")
            .header("X-Token", token)
            .post(report.toJson().toRequestBody(JSON))
            .build()
        return http.newCall(request).execute().use { it.isSuccessful }
    }
}
