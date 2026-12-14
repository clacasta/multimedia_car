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

    private fun item(id: String, size: Long = 1000) =
        """{"id":"$id","title":"$id","video":"/media/$id.mp4","thumb":"/thumbs/$id.jpg","size":$size}"""

    private fun catalog(vararg ids: String) =
        """{"version":7,"items":[${ids.joinToString(",") { item(it) }}]}"""

    private fun catalogWithSizes(vararg items: Pair<String, Long>) =
        """{"version":7,"items":[${items.joinToString(",") { item(it.first, it.second) }}]}"""

    private val MB = 1024L * 1024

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

    @Test
    fun `sin espacio se salta el elemento y se descargan los que caben`() {
        val dir = tmp.root
        var free = 1000 * MB
        val server = FakeServer()
        val download: (String, File) -> Unit = { path, target ->
            server.download(path, target)
            if (path.endsWith(".mp4")) free -= if ("grande" in path) 800 * MB else 100 * MB
        }

        val out = CatalogSync(dir, download, freeBytes = { free }, marginBytes = 500 * MB)
            .apply(catalogWithSizes("grande" to 800 * MB, "peque" to 100 * MB))

        assertEquals(listOf("peque"), out.complete)
        assertEquals(listOf("grande"), out.noSpace)
        assertTrue("grande" in out.failed)
        assertFalse("no se escribe lo que no cabe", File(dir, "grande.mp4").exists())
        assertFalse("/media/grande.mp4" in server.calls)
    }

    @Test
    fun `sin espacio se conserva lo que ya estaba completo`() {
        val dir = tmp.root
        File(dir, "a.mp4").writeText("x"); File(dir, "a.jpg").writeText("x")
        val server = FakeServer()

        val out = CatalogSync(dir, server::download, freeBytes = { 10 * MB }, marginBytes = 500 * MB)
            .apply(catalog("a", "b"))

        assertEquals(listOf("a"), out.complete)
        assertEquals(listOf("b"), out.noSpace)
        assertTrue(server.calls.none { "/a." in it })
        assertTrue(File(dir, "a.mp4").exists())
    }

    @Test
    fun `se borra lo antiguo antes de descargar para hacer sitio`() {
        val dir = tmp.root
        val viejo = File(dir, "viejo.mp4").apply { writeText("x") }
        val server = FakeServer()
        // Solo hay sitio si el vídeo viejo ya se ha borrado
        val out = CatalogSync(dir, server::download, freeBytes = { if (viejo.exists()) 0 else 1000 * MB }, marginBytes = 500 * MB)
            .apply(catalog("nuevo"))

        assertEquals(listOf("nuevo"), out.complete)
    }

    @Test
    fun `al empezar se borran las descargas a medias y se completa la descarga`() {
        val dir = tmp.newFolder()
        File(dir, "a.mp4").writeText("completo")
        File(dir, "b.mp4.part").writeText("a medias")
        File(dir, "catalog.json.tmp").writeText("{")
        File(dir, "catalog.json").writeText("{}")

        assertEquals(2, CatalogSync.removePartials(dir))
        CatalogSync(dir, FakeServer()::download).apply(catalog("a", "b"))

        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") || it.name.endsWith(".tmp") })
        assertEquals("completo", File(dir, "a.mp4").readText())
        assertTrue(File(dir, "b.mp4").exists())
        assertTrue(File(dir, "catalog.json").exists())
    }

    @Test
    fun `sin descargas a medias no se borra nada`() {
        val dir = tmp.newFolder()
        File(dir, "a.mp4").writeText("x")
        assertEquals(0, CatalogSync.removePartials(dir))
        assertEquals(0, CatalogSync.removePartials(File(dir, "no-existe")))
        assertTrue(File(dir, "a.mp4").exists())
    }

    private fun withProfiles(version: Int, vararg profiles: Pair<String, String?>) =
        """{"version":$version,"profiles":[${profiles.joinToString(",") { (id, photo) ->
            """{"id":"$id","name":"$id","photo":${photo?.let { "\"$it\"" } ?: "null"}}"""
        }}],"items":[${item("a")}]}"""

    @Test
    fun `se bajan las fotos de perfil y se borran las que sobran`() {
        val dir = tmp.newFolder()
        val photos = File(dir, "profiles").apply { mkdirs() }
        File(photos, "viejo.jpg").writeText("x")
        val server = FakeServer()

        val out = CatalogSync(dir, server::download).apply(
            withProfiles(1, "L" to "/profiles/L.jpg", "P" to null, "../x" to "/profiles/x.jpg")
        )

        assertEquals("/profiles/L.jpg", File(photos, "L.jpg").readText())
        assertFalse(File(photos, "P.jpg").exists())
        assertFalse(File(photos, "viejo.jpg").exists())
        assertFalse(File(dir, "x.jpg").exists())
        assertTrue(out.photoFailures.isEmpty())
        assertEquals(listOf("a"), ids(out.catalogJson))
    }

    @Test
    fun `la foto se vuelve a bajar solo si cambia la version`() {
        val dir = tmp.newFolder()
        val photo = File(File(dir, "profiles").apply { mkdirs() }, "L.jpg")
        photo.writeText("antigua")
        File(dir, "a.mp4").writeText("v"); File(dir, "a.jpg").writeText("t")

        val same = FakeServer()
        CatalogSync(dir, same::download, previousVersion = 1).apply(withProfiles(1, "L" to "/profiles/L.jpg"))
        assertEquals("antigua", photo.readText())
        assertTrue(same.calls.isEmpty())

        val changed = FakeServer()
        CatalogSync(dir, changed::download, previousVersion = 1).apply(withProfiles(2, "L" to "/profiles/L.jpg"))
        assertEquals("/profiles/L.jpg", photo.readText())
        assertEquals(listOf("/profiles/L.jpg"), changed.calls)
    }

    @Test
    fun `si falla la foto se conserva la anterior y el video sigue`() {
        val dir = tmp.newFolder()
        val photo = File(File(dir, "profiles").apply { mkdirs() }, "L.jpg")
        photo.writeText("antigua")
        val server = FakeServer(failing = setOf("/profiles/L.jpg"))

        val out = CatalogSync(dir, server::download, previousVersion = 1).apply(withProfiles(2, "L" to "/profiles/L.jpg"))

        assertEquals("antigua", photo.readText())
        assertEquals(setOf("L"), out.photoFailures.keys)
        assertTrue(out.failed.isEmpty())
        assertEquals(listOf("a"), ids(out.catalogJson))
        assertFalse(File(photo.parentFile, "L.jpg.new").exists())
    }

    @Test(expected = Exception::class)
    fun `un catalogo ilegible lanza excepcion`() {
        CatalogSync(tmp.root, download = { _, _ -> }).apply("<html>error</html>")
    }
}
