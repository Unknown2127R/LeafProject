package com.leaf.installer.ui.glass

import com.leaf.installer.util.Anim
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.Choreographer
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.annotation.RequiresApi
import com.leaf.installer.ui.theme.LeafThemeConfig
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.max
import kotlin.math.min

/**
 * Superficie de vidrio líquido.
 *
 * Cada frame vuelve a pintar el fondo líquido recortado a la zona que ocupa la vista, lo
 * desenfoca (RenderEffect) y, en Android 13+, lo pasa por un shader AGSL que curva la imagen en
 * el borde como una lente, separa los colores (aberración cromática), sube la saturación y dibuja
 * un reborde especular que sigue la luz (inclinación del teléfono) y el dedo.
 *
 * Android 12 (31/32): blur + reflejos de Canvas. Android 11 usa el vidrio clásico (LiquidGlass).
 *
 * [fixedRadiusPx] > 0 fuerza el radio (p. ej. la barra y la lente son píldoras).
 */
@SuppressLint("NewApi")
@RequiresApi(31)
class LiquidGlassDrawable(
    private var cfg: LeafThemeConfig,
    private val density: Float,
    private val fixedRadiusPx: Float = 0f,
    /** Cuánto cuenta el vidrio como "elevado": la lente de la barra usa más. */
    private val strength: Float = 1f,
    /** true = además del fondo líquido, desenfoca y refracta el contenido que hay debajo (barra). */
    private val sampleContent: Boolean = false,
    /** true = rectángulo gris muy oscuro, casi opaco, con blur y sin refracción (filas de apps). */
    private val flatDark: Boolean = false,
    /** Con flatDark: true = también muestra la gota de líquido (paneles oscuros); false = solo filas. */
    private val flatDrop: Boolean = false
) : Drawable() {

    /** Fila de lista oscura (las de la lista de apps), no un panel. */
    val isDarkRow: Boolean get() = flatDark && !flatDrop

    val samplesContent: Boolean get() = sampleContent

    private val node = RenderNode("leaf-liquid-glass")
    private val shader: RuntimeShader? =
        if (Build.VERSION.SDK_INT >= 33) RuntimeShader(GlassShaders.GLASS) else null

    private val rect = RectF()
    private val clip = Path()
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val topPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var press = 0f
    private var pressAnim: ValueAnimator? = null
    private var touchX = -1f
    private var touchY = -1f
    private var pressedState = false

    // Gota de líquido (aparece donde se toca el panel y se disuelve al soltar)
    private var dropAmt = 0f
    private var dropX = 0f
    private var dropY = 0f

    // Física de la gota: muelles para posición y tamaño, temblor y ondas
    private var targetDropX = 0f
    private var targetDropY = 0f
    private var velX = 0f
    private var velY = 0f
    private var amtTarget = 0f
    private var amtVel = 0f
    private var wobble = 0f
    private var ripple = 1f
    private var dropTime = 0f
    private var lastNanos = 0L
    private var dropRunning = false
    private val drop = Path()

    private val dropFrame = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!dropRunning) return
            val real = if (lastNanos == 0L) 0.016f else ((now - lastNanos) / 1e9f).coerceIn(0f, 0.033f)
            lastNanos = now
            stepDrop(real * Anim.speed.coerceIn(0.1f, 10f))
            invalidateSelf()
            GlassScene.contentChanged()
            if (amtTarget == 0f && dropAmt < 0.01f && ripple >= 1f) stopDrop()
            else Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** Avanza la física en pasos pequeños para que no se descontrole con animaciones rápidas. */
    private fun stepDrop(total: Float) {
        val steps = (total * 120f).toInt().coerceIn(1, 40)
        val dt = total / steps
        repeat(steps) {
            velX += ((targetDropX - dropX) * 260f - velX * 18f) * dt
            velY += ((targetDropY - dropY) * 260f - velY * 18f) * dt
            dropX += velX * dt
            dropY += velY * dt
            val damping = if (amtTarget > 0f) 13f else 30f
            amtVel += ((amtTarget - dropAmt) * 320f - amtVel * damping) * dt
            dropAmt = (dropAmt + amtVel * dt).coerceIn(0f, 1.35f)
        }
        val motion = hypot(velX, velY) / (900f * density)
        wobble = max(wobble * exp(-3f * total), min(1f, motion)).coerceAtLeast(if (amtTarget > 0f) 0.18f else 0f)
        ripple = min(1f, ripple + total / 0.65f)
        dropTime += total
    }

    private fun startDrop() {
        if (dropRunning) return
        dropRunning = true
        lastNanos = 0L
        Choreographer.getInstance().postFrameCallback(dropFrame)
    }

    private fun stopDrop() {
        dropRunning = false
        Choreographer.getInstance().removeFrameCallback(dropFrame)
        dropAmt = 0f
        amtTarget = 0f
        amtVel = 0f
        ripple = 1f
        wobble = 0f
    }

    /** Estiramiento en la dirección del movimiento (máx. 35 %). */
    private fun stretch(v: Float): Float {
        val speed = hypot(velX, velY)
        if (speed < 1f) return 0f
        return v / speed * min(0.35f, speed / (2600f * density))
    }

    // Cachés para no recrear objetos en cada dibujo
    private val faintPaint = Paint().apply { color = 0x01000000 }
    private var cachedBlurPx = -1f
    private var cachedBlur: RenderEffect? = null
    private var strokeKey = ""
    private var dropKey = ""
    private var topKey = ""

    private var registered = false
    private val loc = IntArray(2)
    private val cloc = IntArray(2)

    /** Se puede encender a mano (la lente de la barra la usa mientras se arrastra). */
    var forcedPress: Float = 0f
        set(value) {
            field = value
            invalidateSelf()
        }

    fun setTheme(c: LeafThemeConfig) {
        cfg = c
        invalidateSelf()
    }

    private fun radiusPx(): Float {
        val h = bounds.height().toFloat()
        val w = bounds.width().toFloat()
        val r = if (fixedRadiusPx > 0f) fixedRadiusPx else cfg.cornerRadiusDp * density
        return min(r, min(w, h) / 2f)
    }

    private fun findView(): View? {
        var cb: Drawable.Callback? = callback
        var guard = 0
        while (cb is Drawable && guard++ < 8) cb = cb.callback
        return cb as? View
    }

    /** Llamado por [GlassScene] cada frame. */
    fun tick() {
        if (isVisible && findView()?.isShown == true) invalidateSelf()
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        if (!visible) stopDrop()
        if (visible && !registered) {
            GlassScene.register(this); registered = true
        } else if (!visible && registered) {
            GlassScene.unregister(this); registered = false
        }
        return changed
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val nowPressed = state.contains(android.R.attr.state_pressed)
        if (nowPressed == pressedState) return false
        pressedState = nowPressed
        pressAnim?.cancel()
        val from = press
        pressAnim = ValueAnimator.ofFloat(from, if (nowPressed) 1f else 0f).apply {
            duration = if (nowPressed) Anim.ms(180L) else Anim.ms(900L)
            interpolator = if (nowPressed) DecelerateInterpolator(1.6f) else OvershootInterpolator(1.8f)
            addUpdateListener {
                press = (it.animatedValue as Float).coerceIn(0f, 1.15f)
                if (press <= 0.001f && !pressedState) { touchX = -1f; touchY = -1f }
                invalidateSelf()
            }
            start()
        }
        return true
    }

    override fun setHotspot(x: Float, y: Float) {
        touchX = x
        touchY = y
    }


    /** El dedo toca el panel en (x, y), coordenadas de la vista: nace la gota. */
    fun dropDown(x: Float, y: Float) {
        if (isDarkRow) return
        targetDropX = x - bounds.left
        targetDropY = y - bounds.top
        dropX = targetDropX
        dropY = targetDropY
        velX = 0f
        velY = 0f
        if (!Anim.enabled) {
            dropAmt = 1f
            invalidateSelf()
            return
        }
        amtTarget = 1f
        wobble = 1f
        ripple = 0f
        startDrop()
    }

    /** La gota persigue al dedo con un poco de inercia. */
    fun dropMove(x: Float, y: Float) {
        targetDropX = x - bounds.left
        targetDropY = y - bounds.top
        if (!Anim.enabled) {
            dropX = targetDropX
            dropY = targetDropY
            invalidateSelf()
        }
    }

    /** Se suelta: la gota estalla en una onda y se disuelve. */
    fun dropUp() {
        if (!Anim.enabled) {
            stopDrop()
            invalidateSelf()
            return
        }
        if (dropAmt <= 0f && amtTarget == 0f) return
        amtTarget = 0f
        wobble = 1f
        ripple = 0f
        startDrop()
    }

    private fun dropRadiusPx(w: Int, h: Int): Float {
        val base = (min(w, h) * 0.95f).coerceIn(44f * density, 76f * density)
        return base * (0.55f + 0.45f * dropAmt)
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radiusPx())
        outline.alpha = 1f
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width()
        val h = b.height()
        if (w <= 0 || h <= 0) return
        val view = findView()
        val r = radiusPx()
        rect.set(0f, 0f, w.toFloat(), h.toFloat())

        val p = max(press, forcedPress)

        if (canvas.isHardwareAccelerated && view != null && view.isAttachedToWindow) {
            drawBackdropNode(canvas, view, w, h, r, p)
        } else {
            clip.reset()
            clip.addRoundRect(rect, r, r, Path.Direction.CW)
        }

        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        drawOverlays(canvas, w.toFloat(), h.toFloat(), r, p)
        canvas.restore()
    }

    private fun drawBackdropNode(canvas: Canvas, view: View, w: Int, h: Int, r: Float, p: Float) {
        val b = bounds
        view.getLocationInWindow(loc)
        val originX = (loc[0] + b.left).toFloat()
        val originY = (loc[1] + b.top).toFloat()
        val root = view.rootView
        val winW = root.width.toFloat()
        val winH = root.height.toFloat()

        node.setPosition(0, 0, w, h)
        val rc = node.beginRecording(w, h)
        rc.save()
        rc.translate(-originX, -originY)
        GlassBackdrop.draw(rc, winW, winH)
        rc.restore()
        // Sin fondo ni contenido (tema Cristal) el nodo quedaría vacío y el efecto no correría
        if (!GlassBackdrop.enabled && !sampleContent) {
            rc.drawRect(0f, 0f, w.toFloat(), h.toFloat(), faintPaint)
        }
        if (sampleContent) {
            val content = GlassScene.content()
            if (content != null && content.isAttachedToWindow) {
                try {
                    content.getLocationInWindow(cloc)
                    rc.save()
                    rc.translate(cloc[0] - originX, cloc[1] - originY)
                    rc.clipRect(0f, 0f, content.width.toFloat(), content.height.toFloat())
                    content.draw(rc)
                    rc.restore()
                } catch (_: Throwable) {
                    // Si el sistema no deja dibujar el contenido aquí, la barra queda solo con el fondo
                }
            }
        }
        node.endRecording()

        val blurPx = (cfg.blurRadiusPx.coerceIn(8, 80) * 0.6f * density / 2f).coerceAtLeast(6f)
        var blur = cachedBlur
        if (blur == null || cachedBlurPx != blurPx) {
            blur = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
            cachedBlur = blur
            cachedBlurPx = blurPx
        }
        val s = if (flatDark) null else shader
        if (s != null) {
            val bevel = min(min(w, h) * 0.5f, 26f * density * strength.coerceAtLeast(0.6f))
            s.setFloatUniform("size", w.toFloat(), h.toFloat())
            s.setFloatUniform("radius", r)
            s.setFloatUniform("bevel", bevel)
            s.setFloatUniform("light", GlassScene.lightX, GlassScene.lightY)
            s.setFloatUniform("press", p)
            s.setFloatUniform("touch", -1f, -1f)
            s.setFloatUniform("opacity", 0.96f)
            s.setFloatUniform("drop", dropAmt.coerceIn(0f, 1f))
            s.setFloatUniform("dropPos", dropX, dropY)
            s.setFloatUniform("dropR", dropRadiusPx(w, h))
            s.setFloatUniform("dropStretch", stretch(velX), stretch(velY))
            s.setFloatUniform("dropTime", dropTime)
            s.setFloatUniform("wobble", wobble)
            s.setFloatUniform("ripple", ripple)
            s.setFloatUniform(
                "dropTint", Color.red(cfg.accentColor) / 255f,
                Color.green(cfg.accentColor) / 255f, Color.blue(cfg.accentColor) / 255f
            )
            node.setRenderEffect(
                RenderEffect.createChainEffect(
                    RenderEffect.createRuntimeShaderEffect(s, "content"), blur
                )
            )
        } else {
            node.setRenderEffect(blur)
        }

        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        if (s == null) {
            clip.reset()
            clip.addRoundRect(rect, r, r, Path.Direction.CW)
            canvas.clipPath(clip)
        }
        canvas.drawRenderNode(node)
        canvas.restore()
    }

    private fun clipPath(w: Float, h: Float, r: Float): Path {
        clip.reset()
        rect.set(0f, 0f, w, h)
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
        return clip
    }

    private fun drawOverlays(canvas: Canvas, w: Float, h: Float, r: Float, p: Float) {
        if (flatDark) {
            // Gris muy oscuro con poca transparencia; al presionar se aclara un poco
            val c = 0x16 + (p * 0x1C).toInt()
            tintPaint.color = Color.argb(0xDD, c, c, c)
            canvas.drawRoundRect(0f, 0f, w, h, r, r, tintPaint)
            strokePaint.shader = null
            strokeKey = ""
            strokePaint.strokeWidth = density
            strokePaint.color = Color.argb(0x26, 255, 255, 255)
            canvas.drawRoundRect(density / 2f, density / 2f, w - density / 2f, h - density / 2f, r, r, strokePaint)
            if (flatDrop) drawFallbackDrop(canvas, w, h, r)
            return
        }
        // Tinte del vidrio (color de superficie del tema)
        val tint = cfg.cardSurfaceColor
        val extra = (p * 26).toInt()
        tintPaint.color = Color.argb(
            min(255, Color.alpha(tint) + extra), Color.red(tint), Color.green(tint), Color.blue(tint)
        )
        canvas.drawRoundRect(0f, 0f, w, h, r, r, tintPaint)

        // Reflejo suave del tercio superior (sigue la luz en vertical)
        val ly = GlassScene.lightY
        val topAlpha = (34 + 22 * p).toInt().coerceIn(0, 255)
        val tk = "${w.toInt()}x${h.toInt()}:${ly > 0f}:$topAlpha"
        if (tk != topKey) {
            topKey = tk
            topPaint.shader = if (ly <= 0f) {
                LinearGradient(0f, 0f, 0f, h * 0.55f, Color.argb(topAlpha, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            } else {
                LinearGradient(0f, h, 0f, h * 0.45f, Color.argb(topAlpha, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
        }
        canvas.drawRoundRect(0f, 0f, w, h, r, r, topPaint)

        // Reborde: brillante del lado de la luz, tenue del opuesto
        val sw = max(1f, cfg.strokeWidthDp * density * 1.2f)
        strokePaint.strokeWidth = sw
        val lx = GlassScene.lightX
        val len = hypot(lx, ly).coerceAtLeast(0.001f)
        val dx = lx / len
        val dy = ly / len
        val cx = w / 2f
        val cy = h / 2f
        val reach = max(w, h) / 2f
        val hiA = (190 + 40 * p).toInt().coerceAtMost(255)
        val sk = "${w.toInt()}x${h.toInt()}:${(dx * 100).toInt()}:${(dy * 100).toInt()}:$hiA:$sw"
        if (sk != strokeKey) {
            strokeKey = sk
            val hi = Color.argb(hiA, 255, 255, 255)
            val mid = Color.argb(34, 255, 255, 255)
            val lo = Color.argb(96, 255, 255, 255)
            strokePaint.shader = LinearGradient(
                cx + dx * reach, cy + dy * reach, cx - dx * reach, cy - dy * reach,
                intArrayOf(hi, mid, mid, lo), floatArrayOf(0f, 0.38f, 0.62f, 1f), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(sw / 2f, sw / 2f, w - sw / 2f, h - sw / 2f, r, r, strokePaint)

        if (shader == null) drawFallbackDrop(canvas, w, h, r)
    }

    /** Gota dibujada con Canvas: paneles oscuros y Android 12 o anterior. */
    private fun drawFallbackDrop(canvas: Canvas, w: Float, h: Float, r: Float) {
        if (dropAmt <= 0.01f && ripple >= 1f) return
        val rr = dropRadiusPx(w.toInt(), h.toInt())
        val a = dropAmt.coerceIn(0f, 1f)
        val tint = cfg.accentColor and 0x00FFFFFF
        canvas.save()
        canvas.clipPath(clipPath(w, h, r))
        strokePaint.shader = null
        strokeKey = ""
        dropKey = ""
        if (ripple < 1f) {
            strokePaint.color = Color.argb((140 * (1f - ripple)).toInt(), 255, 255, 255)
            strokePaint.strokeWidth = 2.5f * density
            canvas.drawCircle(dropX, dropY, rr * (0.4f + 2.6f * ripple), strokePaint)
        }
        if (a > 0.01f) {
            canvas.save()
            canvas.translate(dropX, dropY)
            drop.rewind()
            for (i in 0..40) {
                val an = i / 40f * 6.2832f
                val rad = rr * (1f + wobble * (0.10f * sin(3f * an + dropTime * 9f) + 0.06f * sin(5f * an - dropTime * 13f)))
                val x = cos(an) * rad
                val y = sin(an) * rad
                if (i == 0) drop.moveTo(x, y) else drop.lineTo(x, y)
            }
            drop.close()
            // El gradiente solo se reconstruye si el radio o la opacidad cambian de verdad,
            // no en cada fotograma: así no se asigna memoria nueva mientras la gota vive.
            val dk = "${rr.toInt()}:${(a * 40).toInt()}"
            if (dk != dropKey) {
                dropKey = dk
                tintPaint.shader = android.graphics.RadialGradient(
                    0f, 0f, rr.coerceAtLeast(1f),
                    intArrayOf(tint or ((80 * a).toInt() shl 24), tint or ((45 * a).toInt() shl 24), Color.argb((60 * a).toInt(), 255, 255, 255)),
                    floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP
                )
            }
            canvas.drawPath(drop, tintPaint)
            tintPaint.shader = null
            strokePaint.color = Color.argb((170 * a).toInt(), 255, 255, 255)
            strokePaint.strokeWidth = 1.5f * density
            canvas.drawPath(drop, strokePaint)
            tintPaint.color = Color.argb((190 * a).toInt(), 255, 255, 255)
            canvas.drawCircle(-rr * 0.32f, -rr * 0.38f, rr * 0.11f, tintPaint)
            for (i in 0..2) {
                val an = dropTime * 2.1f + i * 2.0944f
                canvas.drawCircle(cos(an) * rr * 1.22f, sin(an) * rr * 1.22f, rr * (0.06f + 0.02f * i), tintPaint)
            }
            canvas.restore()
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
