package com.silva.vidtube.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log

/**
 * ¿El celular está caliente o ahorrando batería? Las tareas que no hacen falta para ver el video
 * (revisar audio de otros videos, vistas previas, preparar videos de antemano) se frenan cuando:
 *  - Android avisa que el celular se está calentando (estado térmico "moderado" o más), o
 *  - está activado el ahorro de batería, o
 *  - la batería está en 15 % o menos y no está cargando.
 */
object DeviceLoad {
    private const val TAG = "VidtubeCalor"
    private var power: PowerManager? = null
    private var app: Context? = null
    @Volatile private var thermal = 0

    fun init(context: Context) {
        app = context.applicationContext
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        power = pm
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            thermal = pm.currentThermalStatus
            pm.addThermalStatusListener { status ->
                if (status != thermal) Log.i(TAG, "Estado térmico: $status")
                thermal = status
            }
        }
    }

    /** Celular caliente (Android lo informa desde la versión 10). */
    fun hot(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermal >= PowerManager.THERMAL_STATUS_MODERATE

    /** true si conviene no hacer trabajo extra ahora. */
    fun busy(): Boolean {
        if (hot()) return true
        if (power?.isPowerSaveMode == true) return true
        val battery = app?.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return !plugged && level >= 0 && scale > 0 && level * 100 / scale <= 15
    }
}
