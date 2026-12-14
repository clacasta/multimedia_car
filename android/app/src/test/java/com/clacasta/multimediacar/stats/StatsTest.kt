package com.clacasta.multimediacar.stats

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.TimeZone

class PlayTimeTest {

    private var now = 0L
    private val time = PlayTime(clock = { now }, wallClock = { 1_000_000L + now })

    @Test
    fun `las pausas no cuentan`() {
        time.setPlaying(true)          // 0 s
        now = 30_000; time.setPlaying(false) // 30 s vistos
        now = 90_000; time.setPlaying(true)  // 60 s en pausa
        now = 100_500; time.setPlaying(false) // 10,5 s más
        now = 200_000
        assertEquals(41, time.seconds()) // 40,5 s redondeados
        assertEquals(1_000_000L, time.startedAtMs)
    }

    @Test
    fun `cuenta lo que esta en marcha y no duplica avisos`() {
        now = 5_000; time.setPlaying(true)
        now = 6_000; time.setPlaying(true) // aviso repetido: no reinicia
        now = 17_000
        assertEquals(12, time.seconds())
        time.setPlaying(false); time.setPlaying(false)
        assertEquals(12, time.seconds())
    }

    @Test
    fun `sin reproducir no hay hora de inicio`() {
        time.setPlaying(false)
        assertNull(time.startedAtMs)
        assertEquals(0, time.seconds())
    }
}

class SessionStoreTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun session(id: String, profile: String? = "L") = ViewingSession(id, "v1", profile, 1_797_269_400_000L, 600)

    @Test
    fun `las sesiones se acumulan y se borran solo las indicadas`() {
        val file = File(tmp.root, "stats/sessions.json")
        SessionStore(file).add(session("a"))
        SessionStore(file).add(session("b", profile = null))
        SessionStore(file).add(session("c"))
        SessionStore(file).remove(listOf("a", "c", "desconocida"))

        val left = SessionStore(file).pending()
        assertEquals(listOf("b"), left.map { it.id })
        assertNull(left[0].profileId)
        assertEquals(600, left[0].seconds)
    }

    @Test
    fun `un archivo danado no bloquea`() {
        val file = tmp.newFile("sessions.json").apply { writeText("{no es json") }
        assertEquals(emptyList<ViewingSession>(), SessionStore(file).pending())
        SessionStore(file).add(session("a"))
        assertEquals(listOf("a"), SessionStore(file).pending().map { it.id })
    }

    @Test
    fun `el cuerpo sigue el contrato de T-053`() {
        val json = session("a").toJson(TimeZone.getTimeZone("Europe/Madrid"))
        assertEquals(setOf("id", "item_id", "profile_id", "started_at", "seconds"), json.keySet())
        assertEquals("2026-12-14T18:30:00+01:00", json.getString("started_at"))
        assertEquals("L", json.getString("profile_id"))
        assertTrue(session("b", profile = null).toJson().isNull("profile_id"))
    }
}

class StatsReporterTest {

    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()

    @After fun stop() = server.shutdown()

    private fun store(vararg ids: String) = SessionStore(File(tmp.root, "s.json")).apply {
        ids.forEach { add(ViewingSession(it, "v1", null, 0L, 10)) }
    }

    @Test
    fun `solo se borran las aceptadas`() {
        val store = store("a", "b", "c")
        server.enqueue(MockResponse().setBody("""{"accepted": ["a", "c"]}"""))

        val n = StatsReporter.sendPending(OkHttpClient(), server.url("/").toString(), "tok", store)

        assertEquals(2, n)
        assertEquals(listOf("b"), store.pending().map { it.id })
        val req = server.takeRequest()
        assertEquals("/api/stats", req.path)
        assertEquals("tok", req.getHeader("X-Token"))
        val sent = JSONObject(req.body.readUtf8()).getJSONArray("sessions")
        assertEquals(3, sent.length())
    }

    @Test
    fun `si el servidor falla no se borra nada`() {
        val store = store("a", "b")
        server.enqueue(MockResponse().setResponseCode(422))
        assertEquals(0, StatsReporter.sendPending(OkHttpClient(), server.url("/").toString(), "", store))
        assertEquals(listOf("a", "b"), store.pending().map { it.id })
    }

    @Test
    fun `se envian por lotes`() {
        val ids = (1..StatsReporter.BATCH + 5).map { "s$it" }.toTypedArray()
        val store = store(*ids)
        server.enqueue(MockResponse().setBody("""{"accepted": [${ids.take(StatsReporter.BATCH).joinToString(",") { "\"$it\"" }}]}"""))
        server.enqueue(MockResponse().setBody("""{"accepted": [${ids.drop(StatsReporter.BATCH).joinToString(",") { "\"$it\"" }}]}"""))

        assertEquals(ids.size, StatsReporter.sendPending(OkHttpClient(), server.url("/").toString(), "", store))
        assertEquals(2, server.requestCount)
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun `sin sesiones no se llama al servidor`() {
        assertEquals(0, StatsReporter.sendPending(OkHttpClient(), server.url("/").toString(), "", store()))
        assertEquals(0, server.requestCount)
    }
}
