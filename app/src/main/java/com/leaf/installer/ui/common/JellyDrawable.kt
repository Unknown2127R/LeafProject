package com.leaf.installer.ui.common

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.Choreographer
import com.leaf.installer.ui.theme.LeafThemeConfig
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Fondo de botón con aspecto de gelatina: translúcido, teñido con un tono TENUE de los colores
 * del tema (primario → secundario → terciario), con brillo especular arriba y resplandor
 * interior abajo.
 *
 * En reposo está QUIETO (no consume nada). Al tocarlo se comporta como agua: desde el punto
 * del toque salen ondas circulares (cresta clara + surco oscuro) que se alejan, rebotan contra
 * los bordes por recorte y se van calmando lentamente hasta desaparecer.
 *
 * Solo pinta el botón: lo de afuera (la ventana) sigue transparente.
 */
class JellyDrawable(
    private var cfg: LeafThemeConfig,
    private val density: Float
) : Drawable() {

    private companion object {
        const val RIPPLE_SECONDS = 2.8f   // duración total de las ondas (a velocidad 1)
        const val RINGS = 4
    }

    /** true = el botón no cambia con el tema (p. ej. los botones de preset muestran su propio tema). */
    var fixed: Boolean = false

    /** true = el cuerpo lo pinta un vidrio líquido debajo; esta gelatina solo pone ondas y borde activo. */
    var glassBody: Boolean = false

    /** Marca el botón como seleccionado: borde grueso. */
    var active: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidateSelf()
            }
        }

    private val rect = RectF()
    private val clip = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var bodyShader: Shader? = null
    private var glowShader: Shader? = null
    private var specShader: Shader? = null

    private var pressed = false
    private var disabled = false

    // onda en curso (coordenadas de la vista que contiene al drawable)
    private var rippling = false
    private var rippleStart = 0f
    private var rippleX = 0f
    private var rippleY = 0f

    fun setTheme(newCfg: LeafThemeConfig) {
        cfg = newCfg
        rebuild()
        invalidateSelf()
    }

    /** Suelta una "gota" en (x, y), coordenadas de la vista. Cada toque reinicia las ondas. */
    fun ripple(x: Float, y: Float) {
        if (disabled || glassBody) return
        rippleX = x
        rippleY = y
        rippleStart = JellyClock.time
        rippling = true
        JellyClock.register(this)
        invalidateSelf()
    }

    private fun stopRipple() {
        rippling = false
        JellyClock.unregister(this)
    }

    // ------------------------------------------------------------------ shaders

    private fun alpha(color: Int, a: Int): Int =
        Color.argb(a.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun rebuild() {
        val b = bounds
        if (b.isEmpty) return
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val a = cfg.accentColor
        val s = cfg.secondaryColor
        val t = cfg.tertiaryColor

        // Cuerpo: degradado diagonal con los 3 colores del tema, muy transparente
        bodyShader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(alpha(a, 74), alpha(s, 48), alpha(t, 60)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        // Resplandor interior desde abajo (la "profundidad" de la gelatina)
        glowShader = RadialGradient(
            w * 0.5f, h * 1.15f, max(w * 0.55f, h * 1.1f),
            intArrayOf(alpha(LiquidGlass.lighten(a, 0.35f), 78), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        // Brillo especular superior
        specShader = LinearGradient(
            0f, 0f, 0f, h * 0.55f,
            intArrayOf(Color.argb(92, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuild()
    }

    // ------------------------------------------------------------------ dibujo

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        if (bodyShader == null) rebuild()
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val r = if (glassBody) min(w, h) / 2f else min(cfg.cornerRadiusDp * density, min(w, h) / 2f)
        val alphaAll = if (disabled) 110 else 255

        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        paint.style = Paint.Style.FILL
        paint.alpha = alphaAll

        if (!glassBody) {
            // 1) cuerpo
            rect.set(0f, 0f, w, h)
            paint.shader = bodyShader
            canvas.drawRoundRect(rect, r, r, paint)

            // 2) mientras se mantiene presionado, la gelatina se aclara
            if (pressed) {
                paint.shader = null
                paint.color = Color.argb(46, 255, 255, 255)
                canvas.drawRoundRect(rect, r, r, paint)
                paint.alpha = alphaAll
            }

            // 3) resplandor interior
            paint.shader = glowShader
            canvas.drawRoundRect(rect, r, r, paint)

            // 4) brillo especular arriba
            rect.set(w * 0.05f, h * 0.07f, w * 0.95f, h * 0.55f)
            paint.shader = specShader
            canvas.drawRoundRect(rect, r * 0.8f, r * 0.8f, paint)
        }

        // 5) ondas de agua (solo después de un toque)
        if (rippling) drawRipples(canvas, b, w, h, r)

        // 6) borde (con vidrio debajo, solo el resaltado del botón activo)
        if (!glassBody || active) {
            val stroke = (if (active) 2.5f else 1f) * density
            rect.set(stroke / 2f, stroke / 2f, w - stroke / 2f, h - stroke / 2f)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.color = alpha(cfg.accentColor, if (active) 235 else 120)
            paint.alpha = if (disabled) 60 else Color.alpha(paint.color)
            canvas.drawRoundRect(rect, r, r, paint)

        }
        canvas.restore()
    }

    /** Ondas concéntricas con cresta clara, surco oscuro y un velo de color; se calman con el tiempo. */
    private fun drawRipples(canvas: Canvas, b: Rect, w: Float, h: Float, r: Float) {
        val t = (JellyClock.time - rippleStart) * cfg.liquidSpeed
        if (t >= RIPPLE_SECONDS) {
            stopRipple()
            return
        }
        val cx = rippleX - b.left
        val cy = rippleY - b.top
        val farX = max(cx, w - cx)
        val farY = max(cy, h - cy)
        val maxR = hypot(farX, farY)
        val speed = maxR / 1.0f          // la primera onda llega a la esquina más lejana en ~1 s

        clip.reset()
        rect.set(0f, 0f, w, h)
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)

        paint.shader = null
        val calm = exp(-1.8f * t)         // amortiguación: cada vez más suave
        val glowColor = LiquidGlass.lighten(cfg.accentColor, 0.5f)

        // "plop" inicial en el punto del toque
        if (t < 0.28f) {
            val k = 1f - t / 0.28f
            paint.style = Paint.Style.FILL
            paint.color = Color.argb((110 * k).toInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawCircle(cx, cy, (6f + t * 90f) * density, paint)
        }

        paint.style = Paint.Style.STROKE
        for (i in 0 until RINGS) {
            val ti = t - i * 0.17f
            if (ti <= 0f) continue
            val radius = ti * speed
            val amp = calm * (1f - i * 0.2f)

            // velo de color amplio (da volumen al agua)
            paint.strokeWidth = 9f * density
            paint.color = alpha(glowColor, (58 * amp).toInt())
            canvas.drawCircle(cx, cy, radius, paint)

            // surco: sombra justo dentro de la cresta
            paint.strokeWidth = 4.5f * density
            paint.color = Color.argb((75 * amp).toInt().coerceIn(0, 255), 0, 0, 0)
            canvas.drawCircle(cx, cy, max(radius - 3.5f * density, 0f), paint)

            // cresta: reflejo claro
            paint.strokeWidth = 2.4f * density
            paint.color = Color.argb((165 * amp).toInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawCircle(cx, cy, radius, paint)
        }
        canvas.restore()
    }

    // ------------------------------------------------------------------ estados

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        var p = false
        var enabled = true
        for (s in state) {
            if (s == android.R.attr.state_pressed) p = true
            if (s == -android.R.attr.state_enabled) enabled = false
        }
        val changed = p != pressed || (!enabled) != disabled
        pressed = p
        disabled = !enabled
        if (changed) invalidateSelf()
        return changed
    }

    // Si el botón deja de verse, se corta la onda y se libera el reloj
    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (!visible && rippling) stopRipple()
        return changed
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Reloj compartido. SOLO corre mientras hay alguna onda en curso: con los botones quietos
 * no hay callbacks de frame, ni redibujo, ni consumo.
 */
internal object JellyClock : Choreographer.FrameCallback {
    private val listeners = ArrayList<JellyDrawable>()
    private var running = false
    private var last = 0L

    /** Segundos acumulados mientras el reloj corre. */
    var time = 0f
        private set

    fun register(d: JellyDrawable) {
        if (!listeners.contains(d)) listeners.add(d)
        if (!running) {
            running = true
            last = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun unregister(d: JellyDrawable) {
        listeners.remove(d)
        if (listeners.isEmpty() && running) {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        if (last != 0L) {
            time += ((frameTimeNanos - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
        }
        last = frameTimeNanos
        for (i in listeners.indices.reversed()) {
            if (i < listeners.size) listeners[i].invalidateSelf()
        }
        if (running) Choreographer.getInstance().postFrameCallback(this)
    }
}
