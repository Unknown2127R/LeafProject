package com.leaf.installer.ui.glass

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.view.Choreographer
import android.view.View
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs

/**
 * Reloj del vidrio, pensado para gastar lo mínimo:
 *
 *  - NO hay bucle de fotogramas permanente. Solo corre mientras algo se mueve de verdad:
 *    el fondo líquido (a 30 fps), la luz inclinándose, o una gota.
 *  - Sin fondo líquido (tema Cristal) y con el teléfono quieto, el consumo es cero.
 *  - El sensor de inclinación usa una zona muerta: la mano temblando no dispara redibujos.
 *  - Con el ahorro de batería activado, el fondo líquido se queda quieto.
 *  - Se detiene del todo en onPause.
 */
object GlassScene {

    /** Dirección hacia la luz en pantalla (x derecha, y abajo). Por defecto, arriba a la izquierda. */
    @Volatile var lightX: Float = -0.5f
    @Volatile var lightY: Float = -0.8f

    private const val AMBIENT_INTERVAL_NS = 33_000_000L   // 30 fps (el agua necesita fluidez)
    private const val TILT_DEADZONE = 0.05f

    private val surfaces: MutableSet<LiquidGlassDrawable> =
        Collections.newSetFromMap(WeakHashMap<LiquidGlassDrawable, Boolean>())
    private var backdropView: WeakReference<LiquidBackdropView>? = null
    private var contentView: WeakReference<View>? = null

    private var running = false
    private var frameQueued = false
    private var contentQueued = false
    private var startNanos = 0L
    private var lastAmbientNanos = 0L
    private var appContext: Context? = null
    private var sensorManager: SensorManager? = null
    private var powerSave = false

    private var targetX = -0.5f
    private var targetY = -0.8f

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val gx = e.values[0] / 9.81f
            val gy = e.values[1] / 9.81f
            val tx = (-0.5f - gx * 0.9f).coerceIn(-1.4f, 1.4f)
            val ty = (-0.8f + (gy - 1f) * 0.6f).coerceIn(-1.4f, 0.2f)
            // Zona muerta: pequeños temblores no cuentan
            if (abs(tx - targetX) > TILT_DEADZONE || abs(ty - targetY) > TILT_DEADZONE) {
                targetX = tx
                targetY = ty
                GlassBackdrop.tiltX = (-gx).coerceIn(-1f, 1f)
                GlassBackdrop.tiltY = (gy - 1f).coerceIn(-1f, 1f)
                wake()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshPower()
            wake()
        }
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameQueued = false
            if (!running) return
            if (startNanos == 0L) startNanos = frameTimeNanos

            var needMore = false
            var redraw = false

            // Fondo líquido: solo si está activo y no hay ahorro de batería
            if (GlassBackdrop.enabled && !powerSave) {
                needMore = true
                if (frameTimeNanos - lastAmbientNanos >= AMBIENT_INTERVAL_NS) {
                    lastAmbientNanos = frameTimeNanos
                    GlassBackdrop.time = (frameTimeNanos - startNanos) / 1_000_000_000f
                    redraw = true
                }
            }

            // Luz: se acerca a su objetivo y se detiene al llegar
            val dx = targetX - lightX
            val dy = targetY - lightY
            if (abs(dx) > 0.003f || abs(dy) > 0.003f) {
                lightX += dx * 0.18f
                lightY += dy * 0.18f
                redraw = true
                needMore = true
            }

            if (redraw) drawAll()
            if (needMore) queueFrame()
        }
    }

    private val contentFrame = Choreographer.FrameCallback {
        contentQueued = false
        for (s in surfaces.toList()) if (s.samplesContent) s.tick()
    }

    private fun queueFrame() {
        if (!running || frameQueued) return
        frameQueued = true
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun drawAll() {
        backdropView?.get()?.invalidate()
        for (s in surfaces.toList()) s.tick()
    }

    private fun refreshPower() {
        val pm = appContext?.getSystemService(Context.POWER_SERVICE) as? PowerManager
        powerSave = pm?.isPowerSaveMode == true
    }

    /** Hay algo nuevo que dibujar (otro tema, la gota…): despierta el reloj. */
    fun wake() {
        queueFrame()
    }

    /** Tema o fondo cambiados: redibuja todo una vez y reevalúa si hace falta animar. */
    fun refresh() {
        drawAll()
        wake()
    }

    /** El contenido que ve la barra cambió (scroll, gota, pantalla nueva): se redibuja la barra. */
    fun contentChanged() {
        if (!running || contentQueued) return
        contentQueued = true
        Choreographer.getInstance().postFrameCallback(contentFrame)
    }

    fun register(d: LiquidGlassDrawable) { surfaces.add(d) }
    fun unregister(d: LiquidGlassDrawable) { surfaces.remove(d) }
    fun attachBackdrop(v: LiquidBackdropView) { backdropView = WeakReference(v) }

    /** Contenido que el vidrio de la barra deja ver (desenfocado y refractado) por debajo. */
    fun attachContent(v: View) {
        contentView = WeakReference(v)
        val vto = v.viewTreeObserver
        vto.addOnScrollChangedListener { contentChanged() }
        vto.addOnGlobalLayoutListener { contentChanged() }
    }

    fun content(): View? = contentView?.get()

    fun start(context: Context) {
        if (running) return
        running = true
        appContext = context.applicationContext
        refreshPower()
        appContext?.registerReceiver(powerReceiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        val sm = appContext?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sensorManager = sm
        val gravity = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm != null && gravity != null) {
            sm.registerListener(sensorListener, gravity, SensorManager.SENSOR_DELAY_UI)
        }
        wake()
    }

    fun stop() {
        running = false
        frameQueued = false
        contentQueued = false
        sensorManager?.unregisterListener(sensorListener)
        sensorManager = null
        try { appContext?.unregisterReceiver(powerReceiver) } catch (_: Exception) {}
        Choreographer.getInstance().removeFrameCallback(frame)
        Choreographer.getInstance().removeFrameCallback(contentFrame)
    }
}
