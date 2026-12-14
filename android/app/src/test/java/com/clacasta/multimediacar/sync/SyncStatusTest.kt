package com.clacasta.multimediacar.sync

import com.clacasta.multimediacar.sync.SyncStatus.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncStatusTest {

    private val time: (Long) -> String = { "14/12/26 22:46" }

    private fun describe(s: SyncStatus?) = SyncStatus.describe(s, time)

    @Test
    fun `sin ninguna sincronizacion dice nunca`() {
        assertEquals("Última sincronización: nunca", describe(null))
    }

    @Test
    fun `completa muestra fecha y numero de videos`() {
        assertEquals(
            "Última sincronización: 14/12/26 22:46 · completa (5 vídeos)",
            describe(SyncStatus(1L, Kind.COMPLETE, complete = 5)),
        )
        assertEquals(
            "Última sincronización: 14/12/26 22:46 · completa (1 vídeo)",
            describe(SyncStatus(1L, Kind.COMPLETE, complete = 1)),
        )
    }

    @Test
    fun `parcial cuenta los que faltan y los que no caben`() {
        assertEquals(
            "Última sincronización: 14/12/26 22:46 · parcial (3 de 5 vídeos; 1 sin espacio)",
            describe(SyncStatus(1L, Kind.PARTIAL, complete = 3, failed = 2, noSpace = 1)),
        )
        assertEquals(
            "Última sincronización: 14/12/26 22:46 · parcial (0 de 1 vídeo)",
            describe(SyncStatus(1L, Kind.PARTIAL, complete = 0, failed = 1)),
        )
    }

    @Test
    fun `error y Wi-Fi tienen su propio texto`() {
        assertEquals(
            "Última sincronización: 14/12/26 22:46 · sin Wi-Fi de casa",
            describe(SyncStatus(1L, Kind.NOT_HOME_WIFI)),
        )
        assertEquals(
            "Última sincronización: 14/12/26 22:46 · Wi-Fi de casa sin configurar",
            describe(SyncStatus(1L, Kind.NOT_CONFIGURED)),
        )
        assertEquals(
            "Última sincronización: 14/12/26 22:46 · error, se reintentará (sin respuesta del servidor)",
            describe(SyncStatus(1L, Kind.ERROR)),
        )
    }

    @Test
    fun `el resultado de aplicar el catalogo decide completa o parcial`() {
        val ok = CatalogSync.Outcome("{}", complete = listOf("a", "b"), failed = emptyMap())
        assertEquals(SyncStatus(9L, Kind.COMPLETE, complete = 2), SyncStatus.fromOutcome(9L, ok))

        val partial = CatalogSync.Outcome(
            "{}", complete = listOf("a"), failed = mapOf("b" to "404", "c" to "sin espacio"),
            noSpace = listOf("c"),
        )
        assertEquals(
            SyncStatus(9L, Kind.PARTIAL, complete = 1, failed = 2, noSpace = 1),
            SyncStatus.fromOutcome(9L, partial),
        )
    }

    @Test
    fun `espacio libre en GB con un decimal`() {
        assertEquals("Espacio libre: 12,3 GB", SyncStatus.describeFreeSpace(12_340_000_000L))
        assertEquals("Espacio libre: 0,0 GB", SyncStatus.describeFreeSpace(0L))
    }
}
