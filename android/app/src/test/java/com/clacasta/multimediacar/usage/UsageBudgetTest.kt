package com.clacasta.multimediacar.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageBudgetTest {

    private val min = 60_000L

    @Test
    fun `sin limite no se agota nunca`() {
        val b = UsageBudget().plus(500 * min)
        assertFalse(b.isActive)
        assertFalse(b.isExhausted)
        assertEquals(Long.MAX_VALUE, b.remainingMs)
        assertEquals(0L, b.usedMs)
    }

    @Test
    fun `se agota al llegar al limite y no pasa de el`() {
        var b = UsageBudget(limitMs = 30 * min)
        b = b.plus(29 * min)
        assertFalse(b.isExhausted)
        assertEquals(1 * min, b.remainingMs)
        b = b.plus(5 * min)
        assertTrue(b.isExhausted)
        assertEquals(30 * min, b.usedMs)
        assertEquals(0L, b.remainingMs)
    }

    @Test
    fun `tiempo negativo no resta uso`() {
        assertEquals(UsageBudget(30 * min, 10 * min), UsageBudget(30 * min, 10 * min).plus(-5 * min))
    }

    @Test
    fun `el video se deja terminar solo si queda poco`() {
        assertTrue(UsageBudget.letVideoFinish(5 * min))
        assertTrue(UsageBudget.letVideoFinish(15 * min))
        assertFalse(UsageBudget.letVideoFinish(16 * min))
        assertFalse(UsageBudget.letVideoFinish(Long.MAX_VALUE))
    }

    @Test
    fun `texto del menu de padres`() {
        assertEquals("Tiempo de uso: sin límite", UsageBudget.describe(UsageBudget()))
        assertEquals(
            "Tiempo de uso: quedan 25 de 60 min",
            UsageBudget.describe(UsageBudget(60 * min, 35 * min)),
        )
        // Redondea hacia arriba: con 10 s restantes aún «queda 1 min»
        assertEquals(
            "Tiempo de uso: quedan 1 de 30 min",
            UsageBudget.describe(UsageBudget(30 * min, 30 * min - 10_000)),
        )
        assertEquals("Tiempo de uso: se acabó (90 min)", UsageBudget.describe(UsageBudget(90 * min, 90 * min)))
    }
}

class ScreenOnClockTest {

    @Test
    fun `cuenta solo con el reloj en marcha`() {
        val c = ScreenOnClock(maxStepMs = 30_000)
        assertEquals(0L, c.tick(1_000)) // aún parado: pantalla apagada
        c.start(10_000)
        assertEquals(15_000L, c.tick(25_000))
        assertEquals(5_000L, c.stop(30_000))
        assertFalse(c.isRunning)
        assertEquals(0L, c.tick(90_000)) // con la pantalla apagada no cuenta
        c.start(100_000)
        assertEquals(10_000L, c.tick(110_000))
    }

    @Test
    fun `un salto largo se limita al paso maximo`() {
        val c = ScreenOnClock(maxStepMs = 30_000)
        c.start(0)
        assertEquals(30_000L, c.tick(3_600_000)) // proceso congelado una hora: no cuenta todo
    }

    @Test
    fun `arrancar dos veces no reinicia el intervalo`() {
        val c = ScreenOnClock(maxStepMs = 30_000)
        c.start(0)
        c.start(10_000)
        assertEquals(20_000L, c.tick(20_000))
    }
}
