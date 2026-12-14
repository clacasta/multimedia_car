package com.clacasta.multimediacar.sync

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class DeviceReportTest {

    private val madrid = TimeZone.getTimeZone("Europe/Madrid")
    // 2026-12-14 17:30:00 UTC = 18:30 en Madrid (invierno, +01:00)
    private val t = 1_797_269_400_000L

    private val report = DeviceReport(
        freeBytes = 3_000_000_000, totalBytes = 32_000_000_000, items = listOf("abc", "def"),
        lastSyncMs = t, result = "completa", appVersion = "0.1.0",
    )

    private val server = MockWebServer()

    @After fun stop() = server.shutdown()

    @Test
    fun `el cuerpo sigue el contrato de T-052`() {
        val json = JSONObject(report.toJson(madrid))
        assertEquals(
            setOf("free_bytes", "total_bytes", "items", "last_sync", "result", "app_version"),
            json.keySet(),
        )
        assertEquals(3_000_000_000L, json.getLong("free_bytes"))
        assertEquals(32_000_000_000L, json.getLong("total_bytes"))
        assertEquals(listOf("abc", "def"), json.getJSONArray("items").toList())
        assertEquals("2026-12-14T18:30:00+01:00", json.getString("last_sync"))
        assertEquals("completa", json.getString("result"))
        assertEquals("0.1.0", json.getString("app_version"))
    }

    @Test
    fun `fecha ISO con desfase negativo, de media hora y en UTC`() {
        assertEquals("2026-12-14T12:30:00-05:00", DeviceReport.isoOffset(t, TimeZone.getTimeZone("America/New_York")))
        assertEquals("2026-12-14T23:00:00+05:30", DeviceReport.isoOffset(t, TimeZone.getTimeZone("Asia/Kolkata")))
        assertEquals("2026-12-14T17:30:00+00:00", DeviceReport.isoOffset(t, TimeZone.getTimeZone("UTC")))
        // Verano en Madrid: +02:00
        assertEquals("2026-07-01T12:00:00+02:00", DeviceReport.isoOffset(1_782_900_000_000L, madrid))
    }

    @Test
    fun `cada estado se traduce al valor del contrato`() {
        assertEquals("completa", DeviceReport.resultFor(SyncStatus.Kind.COMPLETE))
        assertEquals("parcial", DeviceReport.resultFor(SyncStatus.Kind.PARTIAL))
        assertEquals("error", DeviceReport.resultFor(SyncStatus.Kind.ERROR))
        assertEquals("sin_wifi_casa", DeviceReport.resultFor(SyncStatus.Kind.NOT_HOME_WIFI))
        assertNull(DeviceReport.resultFor(SyncStatus.Kind.NOT_CONFIGURED))
    }

    @Test
    fun `se envia por POST a api device con el token`() {
        server.enqueue(MockResponse().setBody("""{"ok": true}"""))
        val ok = DeviceReporter.post(OkHttpClient(), server.url("/").toString(), "secreto", report)

        assertTrue(ok)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/device", req.path)
        assertEquals("secreto", req.getHeader("X-Token"))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("completa", JSONObject(req.body.readUtf8()).getString("result"))
    }

    @Test
    fun `un servidor sin el endpoint (404) no lanza excepcion`() {
        server.enqueue(MockResponse().setResponseCode(404))
        assertFalse(DeviceReporter.post(OkHttpClient(), server.url("/").toString(), "", report))
    }
}
