package com.clacasta.multimediacar.admin

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.util.Log

/**
 * Modo quiosco con lock task.
 *
 * - Si la app es *device owner*, autoriza el lock task para sí misma y para Netflix:
 *   `startLockTask()` entra sin diálogo, Atrás/Inicio/Recientes no sacan de la app y Netflix
 *   se puede abrir sin quitar el bloqueo.
 * - Si no lo es, se usa el anclaje de pantalla normal de Android (pide confirmación y el
 *   usuario puede salir con Atrás + Recientes), y hay que soltarlo para abrir Netflix.
 */
object Kiosk {

    const val NETFLIX_PACKAGE = "com.netflix.mediaclient"
    private const val TAG = "Kiosk"

    private fun dpm(context: Context) =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    fun admin(context: Context) = ComponentName(context, AdminReceiver::class.java)

    fun isDeviceOwner(context: Context): Boolean =
        dpm(context).isDeviceOwnerApp(context.packageName)

    /** Autoriza el lock task para esta app y Netflix. Devuelve `false` si no es device owner. */
    fun allowLockTaskPackages(context: Context): Boolean {
        if (!isDeviceOwner(context)) return false
        return runCatching {
            dpm(context).setLockTaskPackages(
                admin(context), arrayOf(context.packageName, NETFLIX_PACKAGE)
            )
        }.onFailure { Log.w(TAG, "setLockTaskPackages falló", it) }.isSuccess
    }

    /** Entra en lock task (sin diálogo si es device owner). Nunca lanza excepción. */
    fun lock(activity: Activity) {
        allowLockTaskPackages(activity)
        runCatching { activity.startLockTask() }
            .onFailure { Log.w(TAG, "startLockTask falló", it) }
    }

    /**
     * Deja de ser *device owner* (en API 23 no hay otra forma salvo restablecer de fábrica).
     * Después la app se puede desinstalar y el bloqueo vuelve a ser el anclaje normal.
     */
    @Suppress("DEPRECATION") // clearDeviceOwnerApp está obsoleto desde API 26, no en API 23
    fun removeDeviceOwner(activity: Activity): Boolean {
        if (!isDeviceOwner(activity)) return false
        UnlockState.relock(activity) // limpia la alarma de desbloqueo pendiente
        runCatching { activity.stopLockTask() }
        return runCatching {
            dpm(activity).clearDeviceOwnerApp(activity.packageName)
            // En API 23 la app sigue como administrador activo y eso también impide desinstalarla
            dpm(activity).removeActiveAdmin(admin(activity))
        }.onFailure { Log.w(TAG, "No se pudo quitar el device owner", it) }
            .isSuccess && !isDeviceOwner(activity)
    }

    /**
     * Prepara la salida hacia Netflix. Como device owner, Netflix está autorizado y se queda
     * dentro del bloqueo; si no, hay que soltar el anclaje para poder abrirlo.
     */
    fun beforeOpeningNetflix(activity: Activity) {
        if (!isDeviceOwner(activity)) runCatching { activity.stopLockTask() }
    }
}
