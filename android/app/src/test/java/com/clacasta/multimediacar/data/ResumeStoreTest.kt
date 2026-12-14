package com.clacasta.multimediacar.data

import com.clacasta.multimediacar.data.ResumeStore.Companion.restartFromBeginning
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeStoreTest {

    @Test
    fun `un video a medias se reanuda`() {
        assertFalse(restartFromBeginning(56_995, 120_000, endedAtStart = false))
        assertFalse(restartFromBeginning(56_995, null, endedAtStart = false))
    }

    @Test
    fun `un video sin posicion guardada empieza desde el principio sin saltos`() {
        assertFalse(restartFromBeginning(0, 120_000, endedAtStart = false))
        assertFalse(restartFromBeginning(0, 120_000, endedAtStart = true))
    }

    @Test
    fun `una posicion guardada en el final vuelve a empezar`() {
        assertTrue(restartFromBeginning(120_009, 120_000, endedAtStart = false))
        assertTrue(restartFromBeginning(118_000, 120_000, endedAtStart = false))
        assertTrue(restartFromBeginning(120_009, null, endedAtStart = true))
    }
}
