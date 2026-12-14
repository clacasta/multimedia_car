package com.clacasta.multimediacar.launcher

import com.clacasta.multimediacar.data.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShuffleTest {

    private fun items(n: Int) = (1..n).map { VideoItem("v$it", "v$it", "Dibujos", "v$it.mp4", "v$it.jpg", 1) }

    @Test
    fun `mezcla los videos de la categoria sin repetir ni perder ninguno`() {
        val list = items(10)
        val shuffled = Shuffle.playlist(list, Random(42))
        assertEquals(list.toSet(), shuffled.toSet())
        assertEquals(10, shuffled.size)
        assertNotEquals(list, shuffled)
    }

    @Test
    fun `la lista tiene un tope`() {
        assertEquals(Shuffle.MAX_ITEMS, Shuffle.playlist(items(100), Random(1)).size)
        assertEquals(Shuffle.MAX_ITEMS, Shuffle.playlist(items(100), Random(1)).toSet().size)
    }

    @Test
    fun `con menos de dos videos no hay boton`() {
        assertFalse(Shuffle.available(items(0)))
        assertFalse(Shuffle.available(items(1)))
        assertTrue(Shuffle.available(items(2)))
    }
}
