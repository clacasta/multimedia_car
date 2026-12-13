package com.clacasta.multimediacar

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Pantalla de inicio (HOME) invisible: abre [MainActivity] en su propia tarea y se cierra.
 *
 * En la bq Aquaris M8 el sistema sale del lock task nada más entrar si la tarea es la de la
 * pantalla de inicio. Con este trampolín la tarea que se bloquea es una tarea normal.
 */
class HomeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        )
        finish()
    }
}
