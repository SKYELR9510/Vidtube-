package com.silva.vidtube.data

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * ¿El celular está caliente o ahorrando batería? Las tareas que no hacen falta para ver el video
 * (revisar audio de otros videos, vistas previas, preparar videos de antemano) se frenan cuando:
 *  - Android avisa que el celular empieza a calentarse (estado térmico "leve" o más), o
 *  - el margen térmico de Android dice que se acerca al límite, o
 *  - la batería pasa de 39 °C (en varios celulares, como los Xiaomi, Android avisa tarde y la
 *    temperatura de la batería es la señal más fiable), o
 *  - está activado el ahorro de batería, o la batería está en 15 % o menos y no está cargando.
 *
 * [hot] es un paso más (video como mucho a 720p y 30 cuadros por segundo).
 */
object DeviceLoad {
    private const val TAG = "VidtubeCalor"
    private var power: PowerManager? = null
    private var app: Context? = null
    @Volatile private var thermal = 0

    /** Umbrales (décimas de grado, como los entrega Android). */
    internal const val BUSY_TEMP = 390
    internal const val HOT_TEMP = 420
    /** Margen térmico de Android: 1,0 = ya está frenando fuerte el procesador. */
    internal const val BUSY_HEADROOM = 0.75f
    internal const val HOT_HEADROOM = 0.9f

    @Volatile private var readAt = 0L
    @Volatile private var batteryTemp = 0
    @Volatile private var batteryLevel = 100
    @Volatile private var plugged = false
    @Volatile private var headroom = 0f

    /** Actividades de Vidtube visibles (0 = la app está en segundo plano o con la pantalla apagada). */
    @Volatile private var started = 0

    fun init(context: Context) {
        app = context.applicationContext
        (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++ }
            override fun onActivityStopped(a: Activity) { started = (started - 1).coerceAtLeast(0) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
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

    /** true si la app se está viendo (no en segundo plano ni con la pantalla apagada). */
    fun appVisible(): Boolean = started > 0

    /** Lee batería y margen térmico como mucho cada 10 s (leerlos seguido también gasta). */
    @Synchronized
    private fun refresh() {
        val now = SystemClock.elapsedRealtime()
        if (readAt != 0L && now - readAt < 10_000) return
        readAt = now
        app?.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { b ->
            batteryTemp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
            val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            batteryLevel = if (level >= 0 && scale > 0) level * 100 / scale else 100
            plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Pronóstico a 10 s; devuelve NaN si el celular no lo informa
            val h = runCatching { power?.getThermalHeadroom(10) }.getOrNull() ?: Float.NaN
            headroom = if (h.isNaN()) 0f else h
        }
        val wasHot = lastHot
        lastHot = isHot(thermalStatus(), batteryTemp, headroom)
        if (lastHot != wasHot) Log.i(TAG, "Caliente: $lastHot (batería ${batteryTemp / 10.0} °C, margen $headroom, estado $thermal)")
    }
    @Volatile private var lastHot = false

    /** Celular caliente: se baja a 720p / 30 cuadros por segundo. */
    fun hot(): Boolean {
        refresh()
        return isHot(thermalStatus(), batteryTemp, headroom)
    }

    /** true si conviene no hacer trabajo extra ahora. */
    fun busy(): Boolean {
        refresh()
        if (power?.isPowerSaveMode == true) return true
        return isBusy(thermalStatus(), batteryTemp, headroom, batteryLevel, plugged)
    }

    private fun thermalStatus(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) thermal else 0

    // Reglas puras (con pruebas). Estado térmico de PowerManager: 1 = leve, 2 = moderado
    internal fun isHot(thermal: Int, tempTenths: Int, headroom: Float): Boolean =
        thermal >= 2 || tempTenths >= HOT_TEMP || headroom >= HOT_HEADROOM

    internal fun isBusy(thermal: Int, tempTenths: Int, headroom: Float, level: Int, plugged: Boolean): Boolean =
        thermal >= 1 || tempTenths >= BUSY_TEMP || headroom >= BUSY_HEADROOM || (!plugged && level <= 15)
}
