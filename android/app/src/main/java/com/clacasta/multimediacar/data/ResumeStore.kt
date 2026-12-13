package com.clacasta.multimediacar.data

import android.content.Context

/** Guarda por qué segundo iba cada vídeo para reanudarlo después. */
class ResumeStore(context: Context) {
    private val prefs = context.getSharedPreferences("resume", Context.MODE_PRIVATE)

    fun get(id: String): Long = prefs.getLong(id, 0L)

    fun set(id: String, positionMs: Long) = prefs.edit().putLong(id, positionMs).apply()

    fun clear(id: String) = prefs.edit().remove(id).apply()
}
