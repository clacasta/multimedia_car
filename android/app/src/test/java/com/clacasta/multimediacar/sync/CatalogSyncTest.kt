package com.clacasta.multimediacar.sync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class CatalogSyncTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun item(id: String) =
        """{"id":"$id","title":"$id","video":"/media/$id.mp4","thumb":"/thumbs/$id.jpg"}"""

    private fun catalog(vararg ids: String) =
        """{"version":7,"items":[${ids.joinToString(",") { item(it) }}]}"""

    /** Descarga simulada: escribe el archivo salvo para las rutas que fallan. */
    private class FakeServer(var failing: Set<String> = emptySet()) {
        val calls = mutableListOf<String>()
        fun download(path: String, target: File) {
            calls += path
            if (path in failing) throw IOException("HTTP 404 en $path")
            if (!target.exists()) target.writeText(path)
        }
    }

    private fun ids(json: String): List<String> {
        val items = JSONObject(json).getJSONArray("items")
        return (0 until items.length()).map { items.getJSONObject(it).getString("id") }
    }

    @Test
    fun `un elemento con 404 no impide descargar ni guardar el resto`() {
        val dir = tmp.root
        val server = FakeServer(failing = setOf("/media/b.mp4"))

        val out = CatalogSync(dir, server::download).apply(catalog("a", "b", "c"))

        assertEquals(listOf("a", "c"), out.complete)
        assertEquals(setOf("b"), out.failed.keys)
        assertEquals(listOf("a", "c"), ids(out.catalogJson))
        assertEquals(7, JSONObject(out.catalogJson).getInt("version"))
        assertTrue(File(dir, "a.mp4").exists() && File(dir, "c.jpg").exists())
        assertFalse(File(dir, "b.mp4").exists())
    }

    @Test
    fun `el elemento fallido se reintenta en la siguiente sincronizacion`() {
        val dir = tmp.root
        val server = FakeServer(failing = setOf("/thumbs/b.jpg"))
        CatalogSync(dir, server::download).apply(catalog("a", "b"))

        server.failing = emptySet()
        server.calls.clear()
        val out = CatalogSync(dir, server::download).apply(catalog("a", "b"))

        assertTrue("/thumbs/b.jpg" in server.calls)
        assertEquals(listOf("a", "b"), ids(out.catalogJson))
        assertTrue(out.failed.isEmpty())
    }

    @Test
    fun `solo se borra lo que ya no esta en el catalogo remoto`() {
        val dir = tmp.root
        listOf("viejo.mp4", "viejo.jpg", "b.mp4", "catalog.json").forEach { File(dir, it).writeText("x") }
        val server = FakeServer(failing = setOf("/thumbs/b.jpg"))

        CatalogSync(dir, server::download).apply(catalog("a", "b"))

        assertFalse(File(dir, "viejo.mp4").exists())
        assertFalse(File(dir, "viejo.jpg").exists())
        assertTrue("b sigue en el remoto: no se borra aunque falle", File(dir, "b.mp4").exists())
        assertTrue(File(dir, "catalog.json").exists())
    }

    @Test
    fun `un id con ruta se rechaza sin escribir fuera de la carpeta`() {
        val dir = File(tmp.root, "media").apply { mkdirs() }
        val server = FakeServer()

        val out = CatalogSync(dir, server::download).apply(catalog("../fuera", "a"))

        assertEquals(listOf("a"), out.complete)
        assertEquals(1, out.failed.size)
        assertFalse(File(tmp.root, "fuera.mp4").exists())
    }

    @Test(expected = Exception::class)
    fun `un catalogo ilegible lanza excepcion`() {
        CatalogSync(tmp.root) { _, _ -> }.apply("<html>error</html>")
    }
}
