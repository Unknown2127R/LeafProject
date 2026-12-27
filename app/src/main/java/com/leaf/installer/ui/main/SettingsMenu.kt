package com.leaf.installer.ui.main

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.doOnLayout
import com.leaf.installer.premium.PremiumManager
import com.leaf.installer.ui.common.LiquidGlass
import com.leaf.installer.ui.glass.GlassTabBar
import com.leaf.installer.ui.glass.LiquidGlassDrawable
import com.leaf.installer.ui.theme.LeafThemeConfig
import com.leaf.installer.ui.theme.ThemeManager
import com.leaf.installer.util.Anim
import com.leaf.installer.util.AppPrefs
import android.content.res.ColorStateList
import com.google.android.material.materialswitch.MaterialSwitch
import com.leaf.installer.util.I18n
import com.leaf.installer.util.tr
import kotlin.math.hypot

/**
 * Menú de ajustes a pantalla completa: idioma, personalizar interfaz, README y Premium.
 *
 * Fondo oscuro con algo de transparencia; lo que hay detrás (la app y el fondo de pantalla) se
 * desenfoca de verdad mientras el menú está abierto. Se abre con un círculo de cristal que crece
 * desde la pestaña pulsada y sus paneles entran en cascada con rebote.
 */
class SettingsMenu(
    private val activity: MainActivity,
    private val blurTargets: () -> List<View>,
    private val onPickPremiumKey: () -> Unit,
    private val onOpenTheme: () -> Unit,
    private val onClosed: () -> Unit
) {

    companion object {
        /** Tras cambiar de idioma la actividad se recrea y el menú vuelve a abrirse solo. */
        @JvmStatic
        var reopenAfterRecreate = false

        private const val WHITE = Color.WHITE
        private val SECONDARY = Color.parseColor("#B4B4BC")
    }

    private val d = activity.resources.displayMetrics.density
    private val ui = Handler(Looper.getMainLooper())
    private val emphasized = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)

    private var overlay: FrameLayout? = null
    private var content: LinearLayout? = null
    private var readmePane: FrameLayout? = null
    private var premiumStatus: TextView? = null
    private var premiumButton: TextView? = null
    private var pulse: ObjectAnimator? = null
    private var blurAnim: ValueAnimator? = null
    private var originX = 0f
    private var originY = 0f

    var isOpen = false
        private set
    private var readmeOpen = false

    private fun dp(v: Float) = (v * d).toInt()

    // ── Abrir / cerrar ─────────────────────────────────────────────────────

    fun open(originX: Float, originY: Float, animated: Boolean = true) {
        if (isOpen) return
        isOpen = true
        this.originX = originX
        this.originY = originY
        val parent = activity.findViewById<ViewGroup>(android.R.id.content)
        val ov = build()
        overlay = ov
        parent.addView(ov, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        ov.doOnLayout {
            if (!animated || !Anim.enabled) {
                setBlur(1f)
                return@doOnLayout
            }
            // 1) círculo que crece desde la pestaña
            val maxR = hypot(ov.width.toFloat(), ov.height.toFloat())
            ViewAnimationUtils.createCircularReveal(ov, originX.toInt(), originY.toInt(), 0f, maxR).apply {
                duration = Anim.ms(620)
                interpolator = emphasized
                start()
            }
            // 2) desenfoque progresivo del contenido de detrás
            animateBlur(0f, 1f, 620)
            // 3) paneles en cascada con rebote
            val box = content ?: return@doOnLayout
            for (i in 0 until box.childCount) {
                val c = box.getChildAt(i)
                c.alpha = 0f
                c.translationY = 56f * d
                c.scaleX = 0.92f
                c.scaleY = 0.92f
                c.animate()
                    .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                    .setStartDelay(Anim.ms(160L + 75L * i))
                    .setDuration(Anim.ms(600))
                    .setInterpolator(OvershootInterpolator(1.25f))
                    .start()
            }
        }
        startPulse()
    }

    fun close(then: (() -> Unit)? = null) {
        val ov = overlay
        if (!isOpen || ov == null) return
        if (readmeOpen) {
            closeReadme()
            return
        }
        isOpen = false
        pulse?.cancel()
        val box = content
        if (box != null) {
            for (i in 0 until box.childCount) {
                box.getChildAt(i).animate().alpha(0f).translationY(24f * d)
                    .setStartDelay(0).setDuration(Anim.ms(200)).setInterpolator(DecelerateInterpolator()).start()
            }
        }
        animateBlur(1f, 0f, 420)
        val maxR = hypot(ov.width.toFloat(), ov.height.toFloat())
        val reveal = ViewAnimationUtils.createCircularReveal(ov, originX.toInt(), originY.toInt(), maxR, 0f)
        reveal.duration = Anim.ms(440)
        reveal.interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
        reveal.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                (ov.parent as? ViewGroup)?.removeView(ov)
                overlay = null
                content = null
                readmePane = null
                setBlur(0f)
                onClosed()
                then?.invoke()
            }
        })
        reveal.start()
    }

    /** Cierre inmediato (p. ej. si la actividad se destruye). */
    fun dismissNow() {
        ui.removeCallbacksAndMessages(null)
        pulse?.cancel()
        blurAnim?.cancel()
        (overlay?.parent as? ViewGroup)?.removeView(overlay)
        overlay = null
        setBlur(0f)
        isOpen = false
    }

    fun handleBack(): Boolean {
        if (!isOpen) return false
        close()
        return true
    }

    // ── Desenfoque del contenido de detrás ─────────────────────────────────

    private fun animateBlur(from: Float, to: Float, ms: Long) {
        blurAnim?.cancel()
        blurAnim = ValueAnimator.ofFloat(from, to).apply {
            duration = Anim.ms(ms)
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { setBlur(it.animatedValue as Float) }
            start()
        }
    }

    private fun setBlur(amount: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        val radius = amount * 22f * d
        for (v in blurTargets()) {
            v.setRenderEffect(
                if (radius < 0.5f) null
                else RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            )
        }
        try {
            activity.window.setBackgroundBlurRadius((amount * 70f).toInt())
        } catch (_: Exception) {
        }
    }

    // ── Construcción de la interfaz ────────────────────────────────────────

    private fun cfg(): LeafThemeConfig = ThemeManager.get(activity)

    private fun text(
        s: String, sp: Float, color: Int, bold: Boolean = false, spacing: Float = 0f
    ): TextView = TextView(activity).apply {
        text = s
        textSize = sp
        setTextColor(
            when (color) {
                WHITE -> customText(WHITE)
                SECONDARY -> customText(SECONDARY)
                else -> color
            }
        )
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        if (spacing != 0f) letterSpacing = spacing
    }

    /** Color de texto propio, salvo que sea tan oscuro que no se lea sobre el menú. */
    private fun customText(fallback: Int): Int {
        val c = cfg()
        val readable = c.textMode == 3 &&
            androidx.core.graphics.ColorUtils.calculateLuminance(c.textPrimary) > 0.12
        return if (readable) c.textPrimary else fallback
    }

    private fun glassBg(c: LeafThemeConfig, radiusDp: Float = 0f, pill: Boolean = false): android.graphics.drawable.Drawable {
        // Sobre el fondo oscuro del menú el vidrio necesita un poco más de cuerpo
        val tinted = c.copy(cardSurfaceColor = Color.argb(34, 255, 255, 255))
        return if (Build.VERSION.SDK_INT >= 31) {
            LiquidGlassDrawable(tinted, d, fixedRadiusPx = if (pill) 1000f else radiusDp * d)
        } else {
            GradientDrawable().apply {
                cornerRadius = if (pill) 1000f else radiusDp * d
                setColor(Color.argb(40, 255, 255, 255))
                setStroke(dp(1f), Color.argb(80, 255, 255, 255))
            }
        }
    }

    private fun panel(
        title: String, subtitle: String?, chevron: Boolean, onClick: (() -> Unit)?
    ): LinearLayout {
        val c = cfg()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // El relleno tiene que ser igual o mayor que el radio de la esquina (22dp):
            // si es menor, el propio molde redondeado corta el texto cuando el panel
            // crece (p. ej. un subtítulo que pasa a dos líneas).
            setPadding(dp(24f), dp(24f), dp(24f), dp(24f))
            background = glassBg(c, 22f)
        }
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(title, 17f, WHITE, bold = true))
        if (subtitle != null) {
            texts.addView(text(subtitle, 13f, SECONDARY).apply { setPadding(0, dp(3f), 0, 0) })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (chevron) row.addView(text("›", 28f, SECONDARY))
        if (onClick != null) {
            row.isClickable = true
            row.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }
        return row
    }

    /** Fila con interruptor: título, explicación y un switch a la derecha. */
    private fun toggleRow(
        title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit
    ): LinearLayout {
        val row = panel(title, subtitle, chevron = false, onClick = null)
        val accent = cfg().accentColor
        val sw = MaterialSwitch(activity).apply {
            isChecked = checked
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent, Color.parseColor("#B4B4BC"))
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf((accent and 0x00FFFFFF) or 0x66000000, Color.parseColor("#33FFFFFF"))
            )
            setOnCheckedChangeListener { v, on ->
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onChange(on)
            }
        }
        row.addView(sw)
        row.isClickable = true
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun build(): FrameLayout {
        val c = cfg()
        val ov = FrameLayout(activity).apply {
            isClickable = true // no deja pasar toques al contenido de detrás
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#E00A0A0D"), Color.parseColor("#D2121217"))
            )
        }

        val statusTop = activity.window.decorView.rootWindowInsets
            ?.getInsets(android.view.WindowInsets.Type.statusBars())?.top ?: dp(28f)

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), statusTop + dp(20f), dp(20f), dp(48f))
        }
        content = box
        scroll.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        ov.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        fun gap(h: Float) = View(activity).also { box.addView(it, LinearLayout.LayoutParams(1, dp(h))) }

        // ── Cabecera ──
        val header = FrameLayout(activity)
        val titles = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(text(tr("Ajustes"), 34f, WHITE, bold = true))
        titles.addView(text("Leaf Installer · v${versionName()}", 13f, SECONDARY).apply { setPadding(0, dp(2f), 0, 0) })
        header.addView(titles, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL))
        val closeBtn = text("✕", 18f, WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = glassBg(c, pill = true)
            isClickable = true
            contentDescription = tr("Cerrar")
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                close()
            }
        }
        header.addView(closeBtn, FrameLayout.LayoutParams(dp(46f), dp(46f), Gravity.END or Gravity.CENTER_VERTICAL))
        box.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        gap(26f)

        // ── Idioma ──
        val langBlock = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        langBlock.addView(text(tr("IDIOMA"), 12f, SECONDARY, bold = true, spacing = 0.14f).apply { setPadding(dp(6f), 0, 0, dp(8f)) })
        val seg = GlassTabBar(activity).apply {
            barHeightDp = 64f
            samplesContent = false
            applyTheme(c)
            setTabs(I18n.Lang.values().map { it.label }, I18n.Lang.values().map { null })
            select(I18n.current.ordinal, animate = false)
            onTabSelected = { i -> changeLanguage(I18n.Lang.values()[i]) }
        }
        langBlock.addView(seg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        langBlock.addView(text(tr("Cambia el idioma de toda la app al instante."), 12f, SECONDARY).apply { setPadding(dp(6f), dp(6f), 0, 0) })
        box.addView(langBlock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        gap(22f)

        // ── Accesos ──
        box.addView(
            panel(tr("Personalizar interfaz"), tr("Tema, colores, radios y blur"), true) {
                close { onOpenTheme() }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        gap(12f)
        box.addView(
            panel("README", tr("Guía rápida de Leaf Installer"), true) { openReadme() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        gap(12f)
        box.addView(
            toggleRow(
                tr("ADB propio (experimental)"),
                tr("Muestra su tarjeta en Inicio. Todavía está en desarrollo."),
                AppPrefs.showOwnAdb(activity)
            ) { on -> AppPrefs.setShowOwnAdb(activity, on) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        gap(22f)

        // ── Premium ──
        val prem = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // Mismo motivo que en panel(): el relleno no puede ser menor que el radio (26dp),
            // o el texto de Premium se recorta en las esquinas al crecer su descripción.
            setPadding(dp(28f), dp(26f), dp(28f), dp(26f))
            background = glassBg(c, 26f)
        }
        prem.addView(text("Premium", 22f, WHITE, bold = true))
        premiumStatus = text("", 14f, SECONDARY).apply { setPadding(0, dp(4f), 0, dp(10f)) }
        prem.addView(premiumStatus)
        prem.addView(
            text(
                tr("Colores de acento y control de blur."),
                14f, Color.parseColor("#D6D6DC")
            ).apply { setLineSpacing(0f, 1.15f) }
        )
        premiumButton = text("", 17f, WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(20f), dp(16f), dp(20f), dp(16f))
            background = glassBg(c.copy(cardSurfaceColor = Color.argb(70, Color.red(c.accentColor), Color.green(c.accentColor), Color.blue(c.accentColor))), pill = true)
            isClickable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                if (PremiumManager.isPremium(activity)) {
                    Toast.makeText(activity, tr("Premium ya está activo."), Toast.LENGTH_SHORT).show()
                } else {
                    onPickPremiumKey()
                }
            }
        }
        prem.addView(
            premiumButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18f) }
        )
        box.addView(prem, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        refreshPremium()
        return ov
    }

    private fun versionName(): String = try {
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "1.0"
    } catch (_: Exception) {
        "1.0"
    }

    // ── Premium ────────────────────────────────────────────────────────────

    fun refreshPremium() {
        val status = premiumStatus ?: return
        val btn = premiumButton ?: return
        PremiumManager.invalidate()
        status.text = PremiumManager.statusLabel(activity)
        if (PremiumManager.isPremium(activity)) {
            btn.text = tr("Premium activo ✓")
            btn.alpha = 0.85f
            pulse?.cancel()
            btn.scaleX = 1f
            btn.scaleY = 1f
        } else {
            btn.text = tr("Activar Premium")
            btn.alpha = 1f
            if (isOpen) startPulse()
        }
    }

    private fun startPulse() {
        val btn = premiumButton ?: return
        if (PremiumManager.isPremium(activity) || !Anim.enabled) return
        pulse?.cancel()
        pulse = ObjectAnimator.ofPropertyValuesHolder(
            btn,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.035f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.035f)
        ).apply {
            duration = Anim.ms(1100)
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    // ── Idioma ─────────────────────────────────────────────────────────────

    private fun changeLanguage(lang: I18n.Lang) {
        if (lang == I18n.current) return
        I18n.set(lang)
        reopenAfterRecreate = true
        // Se deja ver cómo la lente llega a su sitio antes de recrear la pantalla
        ui.postDelayed({ activity.recreate() }, Anim.ms(420))
    }

    // ── README ─────────────────────────────────────────────────────────────

    private fun readmeHtml(): String = try {
        activity.assets.open("readme/readme_${I18n.current.tag}.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (_: Exception) {
        "<p>README</p>"
    }

    private fun openReadme() {
        val ov = overlay ?: return
        if (readmeOpen) return
        readmeOpen = true
        val c = cfg()
        val pane = FrameLayout(activity).apply {
            isClickable = true
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#F00A0A0D"), Color.parseColor("#F0121217"))
            )
        }
        readmePane = pane
        val statusTop = activity.window.decorView.rootWindowInsets
            ?.getInsets(android.view.WindowInsets.Type.statusBars())?.top ?: dp(28f)

        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), statusTop + dp(12f), dp(20f), 0)
        }
        val back = text("‹  " + tr("Atrás"), 17f, WHITE, bold = true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), 0, dp(22f), 0)
            background = glassBg(c, pill = true)
            isClickable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                closeReadme()
            }
        }
        col.addView(back, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46f)))

        val body = TextView(activity).apply {
            text = Html.fromHtml(readmeHtml(), Html.FROM_HTML_MODE_COMPACT)
            textSize = 15f
            setTextColor(customText(Color.parseColor("#E4E4EA")))
            setLinkTextColor(c.accentColor)
            setLineSpacing(0f, 1.22f)
            movementMethod = LinkMovementMethod.getInstance()
            setTextIsSelectable(true)
            setPadding(dp(4f), dp(20f), dp(4f), dp(60f))
        }
        val sv = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(body, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        col.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        pane.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ov.addView(pane, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        pane.doOnLayout {
            pane.translationX = pane.width.toFloat()
            pane.animate().translationX(0f).setDuration(Anim.ms(460)).setInterpolator(emphasized).start()
            content?.animate()?.translationX(-0.25f * pane.width)?.alpha(0.2f)?.setDuration(Anim.ms(460))?.setInterpolator(emphasized)?.start()
        }
    }

    private fun closeReadme() {
        val pane = readmePane ?: return
        readmeOpen = false
        pane.animate().translationX(pane.width.toFloat()).setDuration(Anim.ms(360))
            .setInterpolator(PathInterpolator(0.4f, 0f, 0.2f, 1f))
            .withEndAction {
                (pane.parent as? ViewGroup)?.removeView(pane)
                readmePane = null
            }.start()
        content?.animate()?.translationX(0f)?.alpha(1f)?.setDuration(Anim.ms(360))?.setInterpolator(emphasized)?.start()
    }

    /** Para reabrir sin animación tras recrear la actividad. */
    fun openInstant(originX: Float, originY: Float) = open(originX, originY, animated = false)
}
