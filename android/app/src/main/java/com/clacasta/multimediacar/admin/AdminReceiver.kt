package com.clacasta.multimediacar.admin

import android.app.admin.DeviceAdminReceiver

/**
 * Receptor de administración del dispositivo. Hace falta para que la app pueda ser
 * *device owner* (`adb shell dpm set-device-owner com.clacasta.multimediacar/.admin.AdminReceiver`)
 * y así fijar la pantalla sin el diálogo de confirmación. Ver [Kiosk].
 */
class AdminReceiver : DeviceAdminReceiver()
