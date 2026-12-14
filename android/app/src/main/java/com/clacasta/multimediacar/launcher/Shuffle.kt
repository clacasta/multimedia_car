package com.clacasta.multimediacar.launcher

import com.clacasta.multimediacar.data.VideoItem
import kotlin.random.Random

/** Lista aleatoria para reproducir en cadena (T-054). Lógica pura, probada en la JVM. */
object Shuffle {

    /** Tope de la lista: suficiente para un viaje largo sin pasar una lista enorme al reproductor. */
    const val MAX_ITEMS = 30

    /** Botón visible solo si hay al menos dos vídeos que mezclar. */
    fun available(items: List<VideoItem>) = items.size >= 2

    fun playlist(items: List<VideoItem>, random: Random = Random.Default, max: Int = MAX_ITEMS) =
        items.shuffled(random).take(max)
}
