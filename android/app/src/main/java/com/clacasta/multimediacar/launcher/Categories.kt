package com.clacasta.multimediacar.launcher

import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import com.clacasta.multimediacar.R
import com.clacasta.multimediacar.data.VideoItem

/** Pestañas de categoría del launcher. Lógica pura (probada en la JVM) salvo los iconos. */
object Categories {

    /** Pestaña «Todos». */
    const val ALL = ""

    /** Las que ofrece el panel, en su orden; las demás van detrás, por orden alfabético. */
    private val KNOWN = listOf("Dibujos", "Música", "Aprender", "General")

    /** «Todos» y una por categoría presente; vacía si solo hay una (no se muestra el selector). */
    fun tabs(items: List<VideoItem>): List<String> {
        val present = items.map { it.category }.distinct()
        if (present.size <= 1) return emptyList()
        val order = compareBy<String>({ KNOWN.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it })
        return listOf(ALL) + present.sortedWith(order)
    }

    /** La pestaña elegida si sigue existiendo; si no (p. ej. tras sincronizar), «Todos». */
    fun keepSelection(tabs: List<String>, selected: String) = if (selected in tabs) selected else ALL

    fun filter(items: List<VideoItem>, selected: String) =
        if (selected == ALL) items else items.filter { it.category == selected }

    /** Icono grande, sin texto: los niños aún no leen. */
    @DrawableRes
    fun icon(category: String) = when (category) {
        ALL -> R.drawable.ic_cat_all
        "Dibujos" -> R.drawable.ic_cat_cartoons
        "Música" -> R.drawable.ic_cat_music
        "Aprender" -> R.drawable.ic_cat_learn
        else -> R.drawable.ic_cat_other
    }

    /** Color del icono; las categorías desconocidas reciben uno fijo según el nombre. */
    @ColorInt
    fun color(category: String): Int = when (category) {
        ALL -> 0xFFFFFFFF.toInt()
        "Dibujos" -> 0xFF4FC3F7.toInt()
        "Música" -> 0xFFF06292.toInt()
        "Aprender" -> 0xFF81C784.toInt()
        "General" -> 0xFFFFD54F.toInt()
        else -> OTHER_COLORS[Math.floorMod(category.hashCode(), OTHER_COLORS.size)]
    }

    private val OTHER_COLORS = intArrayOf(0xFFFFB74D.toInt(), 0xFFBA68C8.toInt(), 0xFF4DB6AC.toInt(), 0xFFA1887F.toInt())
}
