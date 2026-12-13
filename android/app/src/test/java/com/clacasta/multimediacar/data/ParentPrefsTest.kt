package com.clacasta.multimediacar.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentPrefsTest {

    private class MapStore : ParentPrefs.Store {
        val map = mutableMapOf<String, Any?>()
        override fun getString(key: String) = map[key] as String?
        override fun getInt(key: String) = map[key] as Int? ?: 0
        override fun getLong(key: String) = map[key] as Long? ?: 0L
        override fun edit(block: MutableMap<String, Any?>.() -> Unit) { map.block() }
    }

    private var clock = 1_000_000L
    private val store = MapStore()
    private fun prefs() = ParentPrefs(store, initialPin = "1234", now = { clock })

    @Test fun `el PIN de compilacion vale mientras no se cambie`() {
        assertEquals(ParentPrefs.Result.Ok, prefs().check("1234"))
        assertTrue(prefs().check("9999") is ParentPrefs.Result.Wrong)
    }

    @Test fun `el PIN nuevo sustituye al inicial y sobrevive a reabrir`() {
        prefs().setPin("4321")
        val reopened = prefs() // simula reiniciar: mismo almacén, objeto nuevo
        assertEquals(ParentPrefs.Result.Ok, reopened.check("4321"))
        assertTrue(reopened.check("1234") is ParentPrefs.Result.Wrong)
    }

    @Test fun `el PIN no se guarda en claro`() {
        prefs().setPin("4321")
        assertFalse(store.map.values.any { it.toString().contains("4321") })
        assertEquals(64, (store.map["pin_hash"] as String).length) // 256 bits en hex
    }

    @Test fun `la misma clave con dos sales da hashes distintos`() {
        prefs().setPin("4321"); val h1 = store.map["pin_hash"]
        prefs().setPin("4321"); val h2 = store.map["pin_hash"]
        assertTrue(h1 != h2)
    }

    @Test fun `tras 5 fallos hay que esperar un minuto`() {
        val p = prefs()
        repeat(4) { assertTrue(p.check("0000") is ParentPrefs.Result.Wrong) }
        assertEquals(ParentPrefs.Result.LockedOut(60_000L), p.check("0000"))
        // Ni el PIN correcto entra durante la espera
        assertTrue(p.check("1234") is ParentPrefs.Result.LockedOut)
        clock += 30_000
        assertEquals(ParentPrefs.Result.LockedOut(30_000L), p.check("1234"))
        clock += 30_001
        assertEquals(ParentPrefs.Result.Ok, p.check("1234"))
    }

    @Test fun `un acierto reinicia el contador de fallos`() {
        val p = prefs()
        repeat(4) { p.check("0000") }
        assertEquals(ParentPrefs.Result.Ok, p.check("1234"))
        assertEquals(ParentPrefs.Result.Wrong(4), p.check("0000"))
    }

    @Test fun `si el reloj se atrasa la espera no pasa de un minuto`() {
        val p = prefs()
        repeat(5) { p.check("0000") }
        clock -= 3_600_000
        assertEquals(60_000L, p.lockoutRemainingMs())
    }

    @Test fun `solo se aceptan PIN de 4 a 8 cifras`() {
        assertTrue(ParentPrefs.isValidPin("1234"))
        assertTrue(ParentPrefs.isValidPin("12345678"))
        assertFalse(ParentPrefs.isValidPin("123"))
        assertFalse(ParentPrefs.isValidPin("123456789"))
        assertFalse(ParentPrefs.isValidPin("12a4"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `setPin rechaza un PIN no valido`() = prefs().setPin("12")
}
