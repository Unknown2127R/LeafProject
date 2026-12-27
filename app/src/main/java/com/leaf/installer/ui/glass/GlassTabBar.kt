package com.leaf.installer.ui.glass

import com.leaf.installer.util.Anim
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.leaf.installer.ui.theme.LeafThemeConfig
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Barra de pestañas flotante de vidrio líquido.
 *
 * Una lente de vidrio se desliza bajo el dedo con un muelle (rebota un poco y se estira con la
 * velocidad); se puede tocar una pestaña o arrastrar la lente. Mientras se toca, la lente se
 * hincha y refracta más.
 */
class GlassTabBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private var cfg: LeafThemeConfig = LeafThemeConfig()

    private var labels: List<String> = emptyList()
    private var icons: List<Drawable?> = emptyList()

    var selectedIndex = 0
        private set

    var onTabSelected: ((Int) -> Unit)? = null

    /** true = barra lateral (horizontal del teléfono): las pestañas se reparten en vertical. */
    var vertical: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            snapToSelected()
            invalidate()
        }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 11f * resources.displayMetrics.scaledDensity
    }

    private var lens: Drawable? = null
    private var pill: Drawable? = null

    /** Margen entre el borde de la vista y la píldora: ahí cabe la lente al estirarse o rebotar. */
    private val insetX = 16f * resources.displayMetrics.density
    private val insetY = 8f * resources.displayMetrics.density

    // Muelle del centro de la lente
    private var x = 0f
    private var v = 0f
    private var target = 0f
    private var dragging = false
    private var animating = false
    private var lastNanos = 0L
    private var pressAnim: ValueAnimator? = null
    private var pressLevel = 0f

    /** Alto de la vista en dp (la píldora mide 16 dp menos). */
    var barHeightDp: Float = 84f
        set(value) {
            field = value
            requestLayout()
        }

    /** false = no deja ver el contenido de debajo (p. ej. dentro de un menú a pantalla completa). */
    var samplesContent: Boolean = true

    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 15f * resources.displayMetrics.scaledDensity
    }

    init {
        isClickable = true
        isFocusable = true
        applyTheme(cfg)
    }

    /** [icons] puede llevar null: esa pestaña se dibuja solo con texto (selector de idioma). */
    fun setTabs(labels: List<String>, icons: List<Drawable?>) {
        require(labels.size == icons.size)
        this.labels = labels
        this.icons = icons.map { it?.mutate() }
        snapToSelected()
        invalidate()
    }

    fun applyTheme(c: LeafThemeConfig) {
        cfg = c
        labelPaint.color = c.textSecondary
        background = null
        if (Build.VERSION.SDK_INT >= 31) {
            pill = LiquidGlassDrawable(c, density, fixedRadiusPx = 1000f, sampleContent = samplesContent)
            lens = LiquidGlassDrawable(c, density, fixedRadiusPx = 1000f, strength = 1.35f, sampleContent = samplesContent)
        } else {
            pill = GradientDrawable().apply {
                cornerRadius = 1000f
                setColor(c.cardSurfaceColor)
                setStroke((1.2f * density).toInt().coerceAtLeast(1), c.cardStrokeColor)
            }
            lens = GradientDrawable().apply {
                cornerRadius = 1000f
                setColor(Color.argb(60, 255, 255, 255))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(110, 255, 255, 255))
            }
        }
        pill?.callback = this
        lens?.callback = this
        pill?.setVisible(isAttachedToWindow, false)
        lens?.setVisible(isAttachedToWindow, false)
        invalidate()
    }

    fun select(index: Int, animate: Boolean = true, notify: Boolean = false) {
        if (labels.isEmpty()) return
        val i = index.coerceIn(0, labels.size - 1)
        val changed = i != selectedIndex
        selectedIndex = i
        target = centerOf(i)
        if (animate && width > 0) startSpring() else snapToSelected()
        invalidate()
        if (notify && changed) onTabSelected?.invoke(i)
    }

    private fun tabWidth(): Float = if (labels.isEmpty()) 0f else (mainAxis() - 2f * insetX) / labels.size
    private fun centerOf(i: Int): Float = insetX + tabWidth() * (i + 0.5f)

    private fun snapToSelected() {
        x = centerOf(selectedIndex)
        target = x
        v = 0f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val thickness = (barHeightDp * density).toInt()
        if (vertical) {
            setMeasuredDimension(
                resolveSize(thickness, widthMeasureSpec),
                getDefaultSize(suggestedMinimumHeight, heightMeasureSpec)
            )
        } else {
            setMeasuredDimension(
                getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
                resolveSize(thickness, heightMeasureSpec)
            )
        }
    }

    /** Longitud de la barra en la dirección en la que se reparten las pestañas. */
    private fun mainAxis(): Int = if (vertical) height else width
    private fun crossAxis(): Int = if (vertical) width else height

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!animating) snapToSelected()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pill?.setVisible(true, false)
        lens?.setVisible(true, false)
    }

    override fun onDetachedFromWindow() {
        pill?.setVisible(false, false)
        lens?.setVisible(false, false)
        Choreographer.getInstance().removeFrameCallback(springFrame)
        animating = false
        pressAnim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun verifyDrawable(who: Drawable): Boolean =
        who === lens || who === pill || super.verifyDrawable(who)

    // ── Muelle ─────────────────────────────────────────────────────────────

    private val springFrame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val dt = if (lastNanos == 0L) 0.016f else ((frameTimeNanos - lastNanos) / 1e9f).coerceIn(0.001f, 0.032f)
            lastNanos = frameTimeNanos
            // La velocidad elegida acelera el muelle (tope 3x para que la simulación siga estable)
            val k = Anim.speed.coerceIn(0.25f, 3f)
            val stiffness = (if (dragging) 900f else 260f) * k * k
            val damping = (if (dragging) 52f else 17f) * k
            val a = -stiffness * (x - target) - damping * v
            v += a * dt
            x += v * dt
            invalidate()
            val settled = abs(x - target) < 0.4f && abs(v) < 8f && !dragging
            if (settled) {
                x = target; v = 0f; animating = false; lastNanos = 0L
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    private fun startSpring() {
        if (!Anim.enabled) {
            // Sin animaciones: la lente salta directamente a su sitio
            x = target
            v = 0f
            invalidate()
            return
        }
        if (animating) return
        animating = true
        lastNanos = 0L
        Choreographer.getInstance().postFrameCallback(springFrame)
    }

    private fun animatePress(to: Float) {
        pressAnim?.cancel()
        pressAnim = ValueAnimator.ofFloat(pressLevel, to).apply {
            duration = if (to > pressLevel) Anim.ms(170L) else Anim.ms(520L)
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener {
                pressLevel = it.animatedValue as Float
                (lens as? LiquidGlassDrawable)?.forcedPress = pressLevel
                invalidate()
            }
            start()
        }
    }

    // ── Toque ──────────────────────────────────────────────────────────────

    private fun nearestTab(px: Float): Int {
        val w = tabWidth()
        if (w <= 0f) return 0
        return ((px - insetX) / w).toInt().coerceIn(0, labels.size - 1)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (labels.isEmpty()) return false
        val pos = if (vertical) e.y else e.x
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                target = pos.coerceIn(centerOf(0), centerOf(labels.size - 1))
                animatePress(1f)
                startSpring()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                target = pos.coerceIn(centerOf(0), centerOf(labels.size - 1))
                startSpring()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                val i = if (e.actionMasked == MotionEvent.ACTION_CANCEL) selectedIndex else nearestTab(pos)
                animatePress(0f)
                if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
                select(i, animate = true, notify = true)
                startSpring()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    // ── Dibujo ─────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        if (labels.isEmpty()) return
        val w = tabWidth()              // longitud por pestaña, a lo largo de la barra
        val cross = crossAxis().toFloat() // grosor de la barra (perpendicular)

        // Píldora de vidrio, con margen alrededor
        if (vertical) {
            pill?.setBounds(insetY.toInt(), insetX.toInt(), (cross - insetY).toInt(), (height - insetX).toInt())
        } else {
            pill?.setBounds(insetX.toInt(), insetY.toInt(), (width - insetX).toInt(), (height - insetY).toInt())
        }
        pill?.draw(canvas)

        val pillThickness = cross - 2f * insetY
        val pad = 6f * density
        // Un poco más compacta en vertical: hay menos sitio a lo ancho
        val shrink = if (vertical) 0.92f else 1f

        // Lente: se estira con la velocidad y se hincha al tocar. Puede salirse un poco de la
        // píldora (hay margen), así que nunca se corta en los extremos.
        val stretch = min(abs(v) / (w * 9f), 0.25f)
        val lensLen = (w - 2f * density) * (1f + stretch) * (1f + 0.07f * pressLevel) * shrink
        val lensThick = (pillThickness - 2f * pad) * (1f - stretch * 0.35f) * (1f + 0.05f * pressLevel)
        val c1 = x
        val c2 = cross / 2f
        if (vertical) {
            lens?.setBounds(
                (c2 - lensThick / 2f).toInt(), (c1 - lensLen / 2f).toInt(),
                (c2 + lensThick / 2f).toInt(), (c1 + lensLen / 2f).toInt()
            )
        } else {
            lens?.setBounds(
                (c1 - lensLen / 2f).toInt(), (c2 - lensThick / 2f).toInt(),
                (c1 + lensLen / 2f).toInt(), (c2 + lensThick / 2f).toInt()
            )
        }
        lens?.draw(canvas)

        val iconSizeBase = if (vertical) 20f else 24f
        for (i in labels.indices) {
            val tc = centerOf(i)
            val near = (1f - abs(x - tc) / w).coerceIn(0f, 1f)
            val color = blend(cfg.textSecondary, cfg.accentColor, near)
            val icon = icons[i]

            if (vertical) {
                val mx = cross / 2f
                if (icon == null) {
                    titlePaint.color = color
                    titlePaint.textSize = (13f * resources.displayMetrics.scaledDensity)
                    val fm = titlePaint.fontMetrics
                    canvas.drawText(labels[i], mx, tc - (fm.ascent + fm.descent) / 2f, titlePaint)
                    continue
                }
                val size = (iconSizeBase * density * (1f + 0.20f * near)).toInt()
                val iy = tc - 9f * density
                icon.setBounds(
                    (mx - size / 2f).toInt(), (iy - size / 2f).toInt(),
                    (mx + size / 2f).toInt(), (iy + size / 2f).toInt()
                )
                icon.setTint(color)
                icon.draw(canvas)
                labelPaint.color = color
                labelPaint.textSize = (10f * resources.displayMetrics.scaledDensity)
                canvas.drawText(labels[i], mx, tc + 15f * density, labelPaint)
            } else {
                if (icon == null) {
                    titlePaint.color = color
                    val fm = titlePaint.fontMetrics
                    canvas.drawText(labels[i], tc, cross / 2f - (fm.ascent + fm.descent) / 2f, titlePaint)
                    continue
                }
                val size = (iconSizeBase * density * (1f + 0.20f * near)).toInt()
                val iy = cross * 0.42f - 2f * density * near
                icon.setBounds(
                    (tc - size / 2f).toInt(), (iy - size / 2f).toInt(),
                    (tc + size / 2f).toInt(), (iy + size / 2f).toInt()
                )
                icon.setTint(color)
                icon.draw(canvas)
                labelPaint.color = color
                canvas.drawText(labels[i], tc, cross * 0.78f, labelPaint)
            }
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).toInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }
}
