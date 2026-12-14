package com.clacasta.multimediacar.launcher

import com.clacasta.multimediacar.data.VideoItem
import com.clacasta.multimediacar.launcher.Categories.ALL
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoriesTest {

    private fun item(id: String, category: String) = VideoItem(id, id, category, "$id.mp4", "$id.jpg", 1)

    @Test
    fun `con una sola categoria no hay selector`() {
        assertEquals(emptyList<String>(), Categories.tabs(listOf(item("a", "Dibujos"), item("b", "Dibujos"))))
        assertEquals(emptyList<String>(), Categories.tabs(emptyList()))
    }

    @Test
    fun `todos primero, luego las del panel en su orden y despues el resto`() {
        val items = listOf(
            item("a", "General"), item("b", "Zoo"), item("c", "Dibujos"),
            item("d", "Animales"), item("e", "Música"), item("f", "Dibujos"),
        )
        assertEquals(listOf(ALL, "Dibujos", "Música", "General", "Animales", "Zoo"), Categories.tabs(items))
    }

    @Test
    fun `al elegir una categoria solo se ven sus videos`() {
        val items = listOf(item("a", "Dibujos"), item("b", "Música"), item("c", "Dibujos"))
        assertEquals(listOf("a", "c"), Categories.filter(items, "Dibujos").map { it.id })
        assertEquals(listOf("a", "b", "c"), Categories.filter(items, ALL).map { it.id })
    }

    @Test
    fun `si la categoria elegida desaparece se vuelve a todos`() {
        val tabs = listOf(ALL, "Dibujos", "Música")
        assertEquals("Música", Categories.keepSelection(tabs, "Música"))
        assertEquals(ALL, Categories.keepSelection(tabs, "Aprender"))
        assertEquals(ALL, Categories.keepSelection(emptyList(), "Dibujos"))
    }

    @Test
    fun `una categoria desconocida siempre tiene el mismo color`() {
        assertEquals(Categories.color("Animales"), Categories.color("Animales"))
    }
}
