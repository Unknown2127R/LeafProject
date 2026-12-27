package com.leaf.installer.ui.common

import com.leaf.installer.util.Anim
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import com.google.android.material.button.MaterialButton
import com.leaf.installer.ui.theme.LeafThemeConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp

/**
 * Sistema Liquid Glass — look legendario.
 *
 * Capas:
 *  1. Base translúcida (vidrio)
 *  2. Specular highlight superior (reflejo de luz)
 *  3. Borde fino luminoso
 *  4. Ripple suave al tocar
 *
 * Animaciones:
 *  - Press: scale down + brillo
 *  - Release: overshoot suave
 *  - Appear: fade + scale desde 0.96
 *  - Shimmer: barrido de reflejo ocasional
 */
object LiquidGlass {

    private val easeOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val easePress = DecelerateInterpolator(1.6f)
    private val overshoot = OvershootInterpolator(1.4f)

    // ── Drawables ──────────────────────────────────────────────

    /**
     * Drawable de tarjeta liquid glass con reflejo especular.
     * No usa blur de vista (solo el fondo del layout lo tiene).
     */
    fun buildGlassCard(
        theme: LeafThemeConfig,
        density: Float,
        pressed: Boolean = false
    ): android.graphics.drawable.Drawable {
        // Paneles oscuros: el mismo recuadro gris muy oscuro del Debloat (lectura garantizada)
        if (theme.darkPanels) {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                return com.leaf.installer.ui.glass.LiquidGlassDrawable(
                    theme, density, fixedRadiusPx = theme.cornerRadiusDp * density, flatDark = true, flatDrop = true
                )
            }
            return GradientDrawable().apply {
                cornerRadius = theme.cornerRadiusDp * density
                setColor(Color.argb(0xDD, 0x16, 0x16, 0x16))
                setStroke(density.toInt().coerceAtLeast(1), Color.argb(0x26, 255, 255, 255))
            }
        }
        // Android 12+: vidrio líquido real (blur + refracción + reflejos que siguen la luz)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            return com.leaf.installer.ui.glass.LiquidGlassDrawable(theme, density)
        }
        return buildClassicGlassCard(theme, density, pressed)
    }

    /** Vidrio clásico (Android 11): capas de color sin blur propio. */
    fun buildClassicGlassCard(
        theme: LeafThemeConfig,
        density: Float,
        pressed: Boolean = false
    ): LayerDrawable {
        val radius = theme.cornerRadiusDp * density
        val stroke = (theme.strokeWidthDp * density).toInt().coerceAtLeast(1)

        // Capa 1: cuerpo del vidrio
        val bodyColor = if (pressed) {
            lighten(theme.cardSurfaceColor, 0.12f)
        } else {
            theme.cardSurfaceColor
        }
        val body = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(bodyColor)
            setStroke(stroke, if (pressed) lighten(theme.cardStrokeColor, 0.25f) else theme.cardStrokeColor)
        }

        // Capa 2: reflejo especular (arriba → transparente)
        // El reflejo toma un toque del color primario del tema
        val tint = lighten(theme.accentColor, 0.72f)
        val highlightTop = Color.argb(
            if (pressed) 62 else 44,
            Color.red(tint), Color.green(tint), Color.blue(tint)
        )
        val specular = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(highlightTop, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
        }

        // Capa 3: brillo inferior sutil (profundidad)
        val depthBottom = Color.argb(18, 0, 0, 0)
        val depth = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(depthBottom, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
        }

        return LayerDrawable(arrayOf(body, specular, depth)).apply {
            // Specular solo en el tercio superior
            setLayerInset(1, 0, 0, 0, (theme.cornerRadiusDp * density * 1.2f).toInt())
            setLayerInset(2, 0, (theme.cornerRadiusDp * density * 1.5f).toInt(), 0, 0)
        }
    }

    /**
     * Convierte en vidrio líquido todas las vistas marcadas con android:tag="glass" que aún
     * tengan el fondo estático del XML. Las que el código ya cubrió (ripple o vidrio) no se tocan.
     */
    fun glassify(root: View, cfg: LeafThemeConfig) {
        // También en Android 11: el fondo del XML trae un radio fijo de 20dp
        if (root.tag == "glass" && root.background is LayerDrawable) {
            root.background = buildGlassCard(cfg, root.resources.displayMetrics.density)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) glassify(root.getChildAt(i), cfg)
        }
    }

    /** Fila de lista (RecyclerView) como píldora de vidrio, igual que la barra. */
    fun glassRow(view: View) {
        val cfg = com.leaf.installer.ui.theme.ThemeManager.get(view.context)
        view.background = buildGlassCard(cfg, view.resources.displayMetrics.density)
        view.isClickable = true
    }

    /** Fila de la lista de apps: rectángulo gris muy oscuro, poca transparencia y blur. */
    fun darkRow(view: View) {
        val cfg = com.leaf.installer.ui.theme.ThemeManager.get(view.context)
        val d = view.resources.displayMetrics.density
        view.background = if (android.os.Build.VERSION.SDK_INT >= 31) {
            com.leaf.installer.ui.glass.LiquidGlassDrawable(cfg, d, fixedRadiusPx = cfg.cornerRadiusDp * d, flatDark = true)
        } else {
            GradientDrawable().apply {
                cornerRadius = cfg.cornerRadiusDp * d
                setColor(Color.argb(0xDD, 0x16, 0x16, 0x16))
            }
        }
        view.isClickable = true
    }

    /** Aplica un tema nuevo a todo el vidrio que ya está en pantalla. */
    fun reglass(root: View, cfg: LeafThemeConfig) {
        val outer = root.background
        val inner = if (outer is RippleDrawable && outer.numberOfLayers > 0) outer.getDrawable(0) else outer
        if (inner is com.leaf.installer.ui.glass.LiquidGlassDrawable && root !is MaterialButton) {
            if (inner.isDarkRow) {
                inner.setTheme(cfg)
            } else {
                // Un panel puede cambiar de vidrio a oscuro (o al revés): se reconstruye con el tema nuevo
                val fresh = buildGlassCard(cfg, root.resources.displayMetrics.density)
                if (outer is RippleDrawable) outer.setDrawable(0, fresh) else root.background = fresh
            }
        }
        if (android.os.Build.VERSION.SDK_INT < 31 && root.tag == "glass" &&
            outer is LayerDrawable && outer !is RippleDrawable
        ) {
            root.background = buildGlassCard(cfg, root.resources.displayMetrics.density)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) reglass(root.getChildAt(i), cfg)
        }
    }

    /** Ripple liquid sobre el glass card */
    fun buildGlassRipple(theme: LeafThemeConfig, density: Float): RippleDrawable {
        val content = buildGlassCard(theme, density)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.WHITE)
            cornerRadius = theme.cornerRadiusDp * density
        }
        val rippleColor = ColorStateList.valueOf(Color.TRANSPARENT)
        return RippleDrawable(rippleColor, content, mask)
    }

    /** Botón accent con look glass-tinted */
    fun buildAccentGlass(theme: LeafThemeConfig, density: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = (theme.cornerRadiusDp * 0.65f) * density
            colors = intArrayOf(
                lighten(theme.accentColor, 0.08f),
                theme.accentColor,
                darken(theme.accentColor, 0.06f)
            )
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            setStroke(
                (1f * density).toInt().coerceAtLeast(1),
                Color.argb(60, 255, 255, 255)
            )
        }
    }

    // ── Gelatina: botones y toque ──────────────────────────────

    private val jellies = java.util.WeakHashMap<View, JellyDrawable>()

    /**
     * Convierte un botón en gelatina: fondo translúcido teñido con un tono tenue del tema,
     * texto legible y ondas de agua al tocarlo. [fixed] = no cambia al cambiar de tema.
     */
    fun jellify(button: MaterialButton, cfg: LeafThemeConfig, fixed: Boolean = false) {
        val density = button.resources.displayMetrics.density
        val jelly = JellyDrawable(cfg, density).also { it.fixed = fixed }
        button.stateListAnimator = null
        // Botones sin marco: solo texto. Quien reacciona al toque es el panel (gota de líquido).
        // Los "chips" fijos (vista previa de presets) conservan su cuerpo para mostrar su color.
        jelly.glassBody = !fixed
        button.background = InsetDrawable(jelly, 0, button.insetTop, 0, button.insetBottom)
        jellies[button] = jelly
        if (!fixed) applyButtonText(button, cfg)
        attachJelly(button, 1f)
    }

    private fun applyButtonText(button: MaterialButton, cfg: LeafThemeConfig) {
        val states = arrayOf(
            intArrayOf(-android.R.attr.state_enabled),
            intArrayOf(android.R.attr.state_pressed),
            intArrayOf()
        )
        val r = Color.red(cfg.textPrimary)
        val g = Color.green(cfg.textPrimary)
        val b = Color.blue(cfg.textPrimary)
        val tint = ColorStateList(
            states,
            intArrayOf(Color.argb(110, r, g, b), Color.argb(170, r, g, b), cfg.textPrimary)
        )
        button.setTextColor(tint)
        if (button.icon != null) button.iconTint = tint
    }

    /** Aplica gelatina a todos los botones de [root]; los ya gelatinizados solo cambian de tono. */
    fun retintButtons(root: View, cfg: LeafThemeConfig) {
        if (root is MaterialButton) {
            val existing = jellies[root]
            if (existing == null) {
                jellify(root, cfg)
            } else if (!existing.fixed) {
                existing.setTheme(cfg)
                applyButtonText(root, cfg)
            }
            return
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) retintButtons(root.getChildAt(i), cfg)
        }
    }

    /** Resalta (o no) un botón gelatina, p. ej. el preset activo. */
    fun setJellyActive(view: View, active: Boolean) {
        jellies[view]?.active = active
    }

    /**
     * Antes aplastaba y hacía oscilar la vista al tocarla. Ahora la reacción es la gota de
     * líquido del panel (ver GlassDropTracker), que además es mucho más barata: no hay
     * animaciones de escala que obliguen a redibujar el vidrio fotograma a fotograma.
     */
    fun attachJelly(view: View, strength: Float = 1f) {
        // sin efecto, se conserva para no tocar a quien lo llama
    }

    /** Tarjetas grandes: mismo comportamiento pero más sutil. */
    fun attachPressAnimation(
        view: View,
        theme: LeafThemeConfig? = null,
        density: Float = view.resources.displayMetrics.density,
        scaleTo: Float = 0.97f
    ) {
        view.isClickable = true
        attachJelly(view, 0.35f)
    }

    // ── Appear / enter animation ───────────────────────────────

    /** Entrada suave tipo glass materializando */
    fun animateAppear(view: View, delayMs: Long = 0, durationMs: Long = 380) {
        if (!Anim.enabled) {
            view.alpha = 1f; view.scaleX = 1f; view.scaleY = 1f; view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.scaleX = 0.96f
        view.scaleY = 0.96f
        view.translationY = 12f * view.resources.displayMetrics.density
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setStartDelay(Anim.ms(delayMs))
            .setDuration(Anim.ms(durationMs))
            .setInterpolator(easeOut)
            .start()
    }

    /** Cascada de aparición en hijos de un contenedor */
    fun animateChildrenAppear(container: View, staggerMs: Long = 45) {
        if (container !is android.view.ViewGroup) {
            animateAppear(container)
            return
        }
        for (i in 0 until container.childCount) {
            animateAppear(container.getChildAt(i), delayMs = i * staggerMs)
        }
    }

    // ── Shimmer / reflection sweep ─────────────────────────────

    /**
     * Barrido de reflejo horizontal (shimmer liquid).
     * Ideal al aparecer una card importante o al ganar Premium.
     */
    fun shimmer(view: View, durationMs: Long = 900) {
        val density = view.resources.displayMetrics.density
        val distance = view.width.takeIf { it > 0 }?.toFloat()
            ?: (280f * density)

        val anim = ObjectAnimator.ofFloat(view, "translationX", -distance * 0.15f, 0f).apply {
            duration = durationMs
            interpolator = easeOut
        }
        val alpha = ObjectAnimator.ofFloat(view, "alpha", 0.85f, 1f).apply {
            duration = durationMs
            interpolator = easeOut
        }
        AnimatorSet().apply {
            playTogether(anim, alpha)
            start()
        }
    }

    // ── Color helpers ──────────────────────────────────────────

    fun lighten(color: Int, amount: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color) + (255 - Color.red(color)) * amount).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 - Color.green(color)) * amount).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 - Color.blue(color)) * amount).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    fun darken(color: Int, amount: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color) * (1f - amount)).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * (1f - amount)).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * (1f - amount)).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    /** Pulso sutil del accent (para estados “listo” / premium) */
    fun pulseAccent(view: View, theme: LeafThemeConfig) {
        val base = view.scaleX
        val up = ObjectAnimator.ofFloat(view, View.SCALE_X, base, base * 1.03f).apply {
            duration = 320
            interpolator = easeOut
        }
        val upY = ObjectAnimator.ofFloat(view, View.SCALE_Y, base, base * 1.03f).apply {
            duration = 320
            interpolator = easeOut
        }
        val down = ObjectAnimator.ofFloat(view, View.SCALE_X, base * 1.03f, base).apply {
            duration = 280
            interpolator = overshoot
        }
        val downY = ObjectAnimator.ofFloat(view, View.SCALE_Y, base * 1.03f, base).apply {
            duration = 280
            interpolator = overshoot
        }
        AnimatorSet().apply {
            play(up).with(upY)
            play(down).with(downY).after(up)
            start()
        }
    }
}
