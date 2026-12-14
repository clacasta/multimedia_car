package com.clacasta.multimediacar.admin

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.UserManager
import android.util.Log
import com.clacasta.multimediacar.HomeActivity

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
        val dpm = dpm(context)
        val packages = arrayOf(context.packageName, NETFLIX_PACKAGE)
        // Solo si hace falta: en la bq Aquaris M8 actualizar la lista justo antes de
        // startLockTask() hace que el sistema salga del bloqueo nada más entrar.
        if (packages.all { dpm.isLockTaskPermitted(it) }) return true
        return runCatching { dpm.setLockTaskPackages(admin(context), packages) }
            .onFailure { Log.w(TAG, "setLockTaskPackages falló", it) }.isSuccess
    }

    /** Permisos peligrosos que la app necesita y no pide en pantalla. */
    private val RUNTIME_PERMISSIONS = arrayOf(
        // Leer el nombre de la Wi-Fi (SyncWorker.onHomeWifi) en Android 6
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    /**
     * Como device owner, se concede a sí misma los permisos de [RUNTIME_PERMISSIONS]
     * (sin `adb shell pm grant` ni diálogos). Sin device owner no hace nada.
     */
    fun grantOwnPermissions(context: Context) {
        if (!isDeviceOwner(context)) return
        for (permission in RUNTIME_PERMISSIONS) {
            if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) continue
            runCatching {
                dpm(context).setPermissionGrantState(
                    admin(context), context.packageName, permission,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
                )
            }.onFailure { Log.w(TAG, "No se pudo conceder $permission", it) }
                .onSuccess { Log.i(TAG, "Concedido $permission: $it") }
        }
    }

    /**
     * Como device owner, fija [HomeActivity] como pantalla de inicio por política: Android no
     * vuelve a mostrar el selector «Selecciona una aplicación de inicio», ni siquiera si hay
     * otro launcher instalado o tras actualizar la app. Sin device owner no hace nada.
     */
    fun setPersistentHome(context: Context) {
        if (!isDeviceOwner(context)) return
        val filter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        runCatching {
            dpm(context).addPersistentPreferredActivity(
                admin(context), filter, ComponentName(context, HomeActivity::class.java)
            )
        }.onFailure { Log.w(TAG, "No se pudo fijar la pantalla de inicio", it) }
    }

    /**
     * Como device owner, cierra las salidas de la pantalla de bloqueo del sistema: sin ella
     * (`setKeyguardDisabled`, salvo que haya un PIN/patrón de pantalla configurado) y sin
     * poder añadir usuarios ni invitados (`DISALLOW_ADD_USER`), que no tendrían el bloqueo.
     */
    fun restrictSystemEscapes(context: Context) {
        if (!isDeviceOwner(context)) return
        val dpm = dpm(context)
        val admin = admin(context)
        runCatching { dpm.addUserRestriction(admin, UserManager.DISALLOW_ADD_USER) }
            .onFailure { Log.w(TAG, "No se pudo impedir añadir usuarios", it) }
        runCatching { dpm.setKeyguardDisabled(admin, true) }
            .onSuccess { if (!it) Log.w(TAG, "Pantalla de bloqueo segura: no se puede desactivar") }
            .onFailure { Log.w(TAG, "No se pudo desactivar la pantalla de bloqueo", it) }
    }

    /** Entra en lock task (sin diálogo si es device owner). Nunca lanza excepción. */
    fun lock(activity: Activity) {
        val allowed = allowLockTaskPackages(activity)
        val before = lockTaskState(activity)
        runCatching { activity.startLockTask() }
            .onFailure { Log.w(TAG, "startLockTask falló", it) }
        Log.i(TAG, "lock: deviceOwner=$allowed estado antes=$before después=${lockTaskState(activity)}")
    }

    fun isLocked(context: Context) = lockTaskState(context) != 0

    /** 0 = ninguno, 1 = bloqueo de device owner, 2 = anclaje de pantalla. */
    private fun lockTaskState(context: Context): Int =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).lockTaskModeState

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
            // Devuelve la tablet a la normalidad: pantalla de bloqueo, usuarios y HOME
            runCatching { dpm(activity).setKeyguardDisabled(admin(activity), false) }
            dpm(activity).clearUserRestriction(admin(activity), UserManager.DISALLOW_ADD_USER)
            dpm(activity).clearPackagePersistentPreferredActivities(admin(activity), activity.packageName)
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
