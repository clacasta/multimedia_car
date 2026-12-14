package com.clacasta.multimediacar.launcher

import com.clacasta.multimediacar.launcher.ThumbnailLoader.Companion.sampleSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbnailLoaderTest {

    @Test
    fun `una miniatura 1280x720 en una celda de 426x270 se lee a la mitad`() {
        assertEquals(2, sampleSize(1280, 720, 426, 270))
    }

    @Test
    fun `una imagen grande se reduce sin quedar por debajo de la celda`() {
        // 3840x2160 / 8 = 480x270: cubre 426x270; /16 ya no
        assertEquals(8, sampleSize(3840, 2160, 426, 270))
    }

    @Test
    fun `una imagen pequena o un tamano desconocido no se reduce`() {
        assertEquals(1, sampleSize(320, 180, 426, 270))
        assertEquals(1, sampleSize(1280, 720, 0, 0))
    }
}
