package com.clacasta.multimediacar.stats

import com.clacasta.multimediacar.sync.DeviceReport
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.TimeZone

/** Una sesión de visionado (T-070), con el contrato de T-053. */
data class ViewingSession(
    /** UUID generado en la tablet: el servidor descarta los repetidos. */
    val id: String,
    val itemId: String,
    val profileId: String?,
    /** Hora de reloj en que empezó a reproducirse. */
    val startedAtMs: Long,
    /** Segundos realmente reproducidos (sin pausas). */
    val seconds: Int,
) {
    fun toJson(tz: TimeZone = TimeZone.getDefault()): JSONObject = JSONObject()
        .put("id", id)
        .put("item_id", itemId)
        .put("profile_id", profileId ?: JSONObject.NULL)
        .put("started_at", DeviceReport.isoOffset(startedAtMs, tz))
        .put("seconds", seconds.coerceAtLeast(0))

    /** Formato del archivo local (la hora en ms, sin zona). */
    internal fun toStored(): JSONObject = JSONObject()
        .put("id", id)
        .put("item_id", itemId)
        .put("profile_id", profileId ?: JSONObject.NULL)
        .put("started_at_ms", startedAtMs)
        .put("seconds", seconds)

    companion object {
        internal fun fromStored(o: JSONObject) = ViewingSession(
            id = o.getString("id"),
            itemId = o.getString("item_id"),
            profileId = if (o.isNull("profile_id")) null else o.optString("profile_id"),
            startedAtMs = o.getLong("started_at_ms"),
            seconds = o.getInt("seconds"),
        )
    }
}

/**
 * Sesiones pendientes de enviar, en un archivo JSON de la memoria interna. Sin conexión se
 * acumulan; se borran solo las que el servidor confirma. Seguro entre hilos (reproductor y
 * sincronización) dentro del proceso.
 */
class SessionStore(private val file: File) {

    fun add(session: ViewingSession) = synchronized(LOCK) {
        val all = readAll() + session
        // Tope de seguridad: si la tablet no sincroniza en meses, se descartan las más antiguas
        write(all.takeLast(MAX_PENDING))
    }

    fun pending(): List<ViewingSession> = synchronized(LOCK) { readAll() }

    /** Borra las sesiones con esos ids; las demás siguen pendientes. */
    fun remove(ids: Collection<String>) = synchronized(LOCK) {
        if (ids.isEmpty()) return@synchronized
        val set = ids.toSet()
        write(readAll().filterNot { it.id in set })
    }

    private fun readAll(): List<ViewingSession> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { i ->
                runCatching { ViewingSession.fromStored(array.getJSONObject(i)) }.getOrNull()
            }
        } catch (e: Exception) {
            emptyList() // archivo dañado: mejor perder estadísticas que bloquear la app
        }
    }

    private fun write(sessions: List<ViewingSession>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(JSONArray(sessions.map { it.toStored() }).toString())
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "No se pudo guardar ${file.name}" }
        }
    }

    companion object {
        private val LOCK = Any()
        const val MAX_PENDING = 5_000
    }
}

/** Envía sesiones con `POST /api/stats`. Sin dependencias de Android para probarlo en la JVM. */
object StatsReporter {
    private val JSON = "application/json; charset=utf-8".toMediaType()
    const val BATCH = 200

    /**
     * Envía las pendientes por lotes y borra las aceptadas. Devuelve cuántas se aceptaron.
     * Para en el primer lote que falla (las restantes siguen pendientes). Lanza [IOException]
     * si no hay conexión.
     */
    @Throws(IOException::class)
    fun sendPending(http: OkHttpClient, serverUrl: String, token: String, store: SessionStore): Int {
        var accepted = 0
        for (batch in store.pending().chunked(BATCH)) {
            val body = JSONObject().put("sessions", JSONArray(batch.map { it.toJson() })).toString()
            val request = Request.Builder()
                .url(serverUrl.trimEnd('/') + "/api/stats")
                .header("X-Token", token)
                .post(body.toRequestBody(JSON))
                .build()
            val ids = http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return accepted
                val array = JSONObject(resp.body!!.string()).optJSONArray("accepted") ?: JSONArray()
                (0 until array.length()).map { array.getString(it) }
            }
            store.remove(ids)
            accepted += ids.size
        }
        return accepted
    }
}

/**
 * Cuenta el tiempo realmente reproducido: solo mientras el reproductor está en marcha.
 * [clock] es un reloj monótono (elapsedRealtime) y [wallClock] da la hora de inicio.
 */
class PlayTime(private val clock: () -> Long, private val wallClock: () -> Long) {
    private var runningSince: Long? = null
    private var accumulatedMs = 0L

    /** Hora de reloj de la primera vez que se puso en marcha (null si nunca). */
    var startedAtMs: Long? = null
        private set

    fun setPlaying(playing: Boolean) {
        val now = clock()
        if (playing && runningSince == null) {
            runningSince = now
            if (startedAtMs == null) startedAtMs = wallClock()
        } else if (!playing) {
            runningSince?.let { accumulatedMs += (now - it).coerceAtLeast(0) }
            runningSince = null
        }
    }

    /** Segundos reproducidos hasta ahora (lo que está en marcha incluido). */
    fun seconds(): Int {
        val running = runningSince?.let { clock() - it } ?: 0L
        return ((accumulatedMs + running + 500) / 1000).toInt() // redondeo al segundo más cercano
    }
}
