package com.clacasta.multimediacar.ui

import android.app.Activity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Pantalla completa inmersiva *sticky*: oculta la barra de estado y la de navegación. Al
 * deslizar desde el borde aparecen un momento, semitransparentes, y se vuelven a ocultar solas.
 * En API 23 equivale a `SYSTEM_UI_FLAG_IMMERSIVE_STICKY`.
 *
 * Hay que llamarlo en `onResume` y al recuperar el foco: un diálogo o volver de otra app
 * (Netflix) puede devolver las barras.
 */
fun Activity.enterImmersive() {
    // El contenido ocupa también el sitio de las barras: no se redimensiona al mostrarse
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }
}
