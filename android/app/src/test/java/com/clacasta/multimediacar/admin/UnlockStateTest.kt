package com.clacasta.multimediacar.admin

import org.junit.Assert.assertEquals
import org.junit.Test

class UnlockStateTest {

    private val boot = 1_700_000_000_000L
    private val min = 60_000L

    @Test fun `sin desbloqueo guardado esta bloqueado`() =
        assertEquals(0L, UnlockState.remainingMs(0L, 0L, 1000L, boot))

    @Test fun `dentro del plazo queda tiempo`() =
        assertEquals(10 * min, UnlockState.remainingMs(15 * min, boot, 5 * min, boot))

    @Test fun `al caducar vuelve a bloquearse`() =
        assertEquals(0L, UnlockState.remainingMs(15 * min, boot, 15 * min, boot))

    @Test fun `tras reiniciar vuelve a bloquearse`() =
        assertEquals(0L, UnlockState.remainingMs(15 * min, boot, 1 * min, boot + 30 * min))

    @Test fun `un ajuste pequeno del reloj no bloquea`() =
        assertEquals(10 * min, UnlockState.remainingMs(15 * min, boot, 5 * min, boot + 5_000L))

    @Test fun `un plazo mayor que el maximo no se acepta`() =
        assertEquals(0L, UnlockState.remainingMs(60 * min, boot, 0L, boot))
}
