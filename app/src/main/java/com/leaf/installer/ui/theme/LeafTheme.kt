package com.leaf.installer.ui.theme

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import androidx.core.content.edit

/**
 * Fully customizable glassmorphism theme.
 * User controls: colors (primary/secondary/tertiary), corner radii, stroke, blur.
 * Persisted in SharedPreferences so every UI element can adapt.
 *
 * primary   → accentColor (botones, highlights)
 * secondary → secondaryColor (bordes, chips)
 * tertiary  → tertiaryColor (acentos suaves, iconos secundarios)
 */
data class LeafThemeConfig(
    val windowTintColor: Int = Color.parseColor("#00000000"),
    val cardSurfaceColor: Int = Color.parseColor("#14FFFFFF"),
    val cardStrokeColor: Int = Color.parseColor("#59FFFFFF"),
    val accentColor: Int = Color.parseColor("#FFFFFF"),          // primary
    val secondaryColor: Int = Color.parseColor("#E6E6E6"),       // secondary
    val tertiaryColor: Int = Color.parseColor("#CCCCCC"),        // tertiary
    val textPrimary: Int = Color.parseColor("#FFFFFF"),
    val textSecondary: Int = Color.parseColor("#D0D0D0"),
    val cornerRadiusDp: Float = 26f,
    val strokeWidthDp: Float = 1f,
    val blurRadiusPx: Int = 15,
    val cardElevationDp: Float = 0f,
    val useRoundedIcons: Boolean = true,
    val animationDurationMs: Long = 280L,
    /** Velocidad del brillo líquido de los botones (1 = normal). Cada preset trae la suya; no se edita a mano. */
    val liquidSpeed: Float = 1f,
    /** true = fondo líquido animado detrás del vidrio; false = ventana transparente (se ve el fondo del sistema, como cristal). */
    val liquidBackdrop: Boolean = false,
    /** Color del texto, independiente del preset: 0 = el del tema, 1 = blanco, 2 = negro, 3 = personalizado. */
    val textMode: Int = 0,
    val textCustomColor: Int = -1,
    /** true = los paneles usan el recuadro gris muy oscuro del Debloat (mejor lectura sobre cualquier fondo). */
    val darkPanels: Boolean = false,
    /** Velocidad de las animaciones: 0 = sin animaciones, 1 = normal, 2 = el doble de rápido. */
    val animSpeed: Float = 1f
) {
    /** Liquid glass con reflejo especular (capa base + highlight + profundidad). */
    fun buildCardDrawable(density: Float): android.graphics.drawable.Drawable {
        return com.leaf.installer.ui.common.LiquidGlass.buildGlassCard(this, density)
    }

    fun buildRippleCard(density: Float): RippleDrawable {
        return com.leaf.installer.ui.common.LiquidGlass.buildGlassRipple(this, density)
    }

    fun buildAccentButtonDrawable(density: Float): GradientDrawable {
        return com.leaf.installer.ui.common.LiquidGlass.buildAccentGlass(this, density)
    }

    fun buildColorSwatch(color: Int, density: Float, sizeDp: Float = 36f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setSize((sizeDp * density).toInt(), (sizeDp * density).toInt())
            setStroke((1.5f * density).toInt(), Color.argb(80, 255, 255, 255))
        }
    }
}

object ThemeManager {
    private const val PREFS = "leaf_theme"
    private const val KEY_WINDOW_TINT = "window_tint"
    private const val KEY_CARD_SURFACE = "card_surface"
    private const val KEY_CARD_STROKE = "card_stroke"
    private const val KEY_ACCENT = "accent"
    private const val KEY_SECONDARY = "secondary"
    private const val KEY_TERTIARY = "tertiary"
    private const val KEY_TEXT_PRIMARY = "text_primary"
    private const val KEY_TEXT_SECONDARY = "text_secondary"
    private const val KEY_RADIUS = "corner_radius"
    private const val KEY_STROKE = "stroke_width"
    private const val KEY_BLUR = "blur_radius"
    private const val KEY_ROUNDED_ICONS = "rounded_icons"
    private const val KEY_ANIM_MS = "anim_ms"
    private const val KEY_LIQUID_SPEED = "liquid_speed"
    private const val KEY_LIQUID_BACKDROP = "liquid_backdrop"
    private const val KEY_TEXT_MODE = "text_mode"
    private const val KEY_TEXT_CUSTOM = "text_custom_color"
    private const val KEY_DARK_PANELS = "dark_panels"
    private const val KEY_ANIM_SPEED = "anim_speed"

    private var rawCached: LeafThemeConfig? = null
    private var effectiveCached: LeafThemeConfig? = null

    /** Lo guardado tal cual (colores de texto del preset incluidos). Lo usa la pantalla de personalizar. */
    fun getRaw(context: Context): LeafThemeConfig {
        rawCached?.let { return it }
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val d = LeafThemeConfig() // los valores por defecto viven en un solo sitio
        val cfg = LeafThemeConfig(
            windowTintColor = p.getInt(KEY_WINDOW_TINT, d.windowTintColor),
            cardSurfaceColor = p.getInt(KEY_CARD_SURFACE, d.cardSurfaceColor),
            cardStrokeColor = p.getInt(KEY_CARD_STROKE, d.cardStrokeColor),
            accentColor = p.getInt(KEY_ACCENT, d.accentColor),
            secondaryColor = p.getInt(KEY_SECONDARY, d.secondaryColor),
            tertiaryColor = p.getInt(KEY_TERTIARY, d.tertiaryColor),
            textPrimary = p.getInt(KEY_TEXT_PRIMARY, d.textPrimary),
            textSecondary = p.getInt(KEY_TEXT_SECONDARY, d.textSecondary),
            cornerRadiusDp = p.getFloat(KEY_RADIUS, d.cornerRadiusDp),
            strokeWidthDp = p.getFloat(KEY_STROKE, d.strokeWidthDp),
            blurRadiusPx = p.getInt(KEY_BLUR, d.blurRadiusPx),
            useRoundedIcons = p.getBoolean(KEY_ROUNDED_ICONS, d.useRoundedIcons),
            animationDurationMs = p.getLong(KEY_ANIM_MS, d.animationDurationMs),
            liquidSpeed = p.getFloat(KEY_LIQUID_SPEED, d.liquidSpeed),
            liquidBackdrop = p.getBoolean(KEY_LIQUID_BACKDROP, d.liquidBackdrop),
            textMode = p.getInt(KEY_TEXT_MODE, d.textMode),
            textCustomColor = p.getInt(KEY_TEXT_CUSTOM, d.textCustomColor),
            darkPanels = p.getBoolean(KEY_DARK_PANELS, d.darkPanels),
            animSpeed = p.getFloat(KEY_ANIM_SPEED, d.animSpeed).coerceIn(0f, 2f)
        )
        rawCached = cfg
        return cfg
    }

    /**
     * El tema que se pinta en pantalla: igual que el guardado, pero con el color de texto
     * elegido aparte (blanco o negro) si el usuario no quiere el del preset. Así el texto
     * deja de depender de los colores del preset.
     */
    fun get(context: Context): LeafThemeConfig {
        effectiveCached?.let { return it }
        val raw = getRaw(context)
        val eff = when (raw.textMode) {
            1 -> raw.copy(textPrimary = Color.WHITE, textSecondary = Color.parseColor("#D0D0D0"))
            2 -> raw.copy(textPrimary = Color.BLACK, textSecondary = Color.parseColor("#2B2B2B"))
            3 -> raw.copy(
                textPrimary = raw.textCustomColor,
                textSecondary = (raw.textCustomColor and 0x00FFFFFF) or 0xD0000000.toInt()
            )
            else -> raw
        }
        effectiveCached = eff
        com.leaf.installer.util.Anim.speed = raw.animSpeed
        return eff
    }

    fun save(context: Context, config: LeafThemeConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putInt(KEY_WINDOW_TINT, config.windowTintColor)
            putInt(KEY_CARD_SURFACE, config.cardSurfaceColor)
            putInt(KEY_CARD_STROKE, config.cardStrokeColor)
            putInt(KEY_ACCENT, config.accentColor)
            putInt(KEY_SECONDARY, config.secondaryColor)
            putInt(KEY_TERTIARY, config.tertiaryColor)
            putInt(KEY_TEXT_PRIMARY, config.textPrimary)
            putInt(KEY_TEXT_SECONDARY, config.textSecondary)
            putFloat(KEY_RADIUS, config.cornerRadiusDp)
            putFloat(KEY_STROKE, config.strokeWidthDp)
            putInt(KEY_BLUR, config.blurRadiusPx)
            putBoolean(KEY_ROUNDED_ICONS, config.useRoundedIcons)
            putLong(KEY_ANIM_MS, config.animationDurationMs)
            putFloat(KEY_LIQUID_SPEED, config.liquidSpeed)
            putBoolean(KEY_LIQUID_BACKDROP, config.liquidBackdrop)
            putInt(KEY_TEXT_MODE, config.textMode)
            putInt(KEY_TEXT_CUSTOM, config.textCustomColor)
            putBoolean(KEY_DARK_PANELS, config.darkPanels)
            putFloat(KEY_ANIM_SPEED, config.animSpeed)
        }
        rawCached = config
        effectiveCached = null
        com.leaf.installer.util.Anim.speed = config.animSpeed
    }

    fun invalidate() {
        rawCached = null
        effectiveCached = null
    }

    /** Paleta rápida para el color picker */
    fun palette(): IntArray = intArrayOf(
        Color.parseColor("#4ADE80"), // leaf green
        Color.parseColor("#22C55E"),
        Color.parseColor("#60A5FA"), // blue
        Color.parseColor("#3B82F6"),
        Color.parseColor("#A78BFA"), // violet
        Color.parseColor("#8B5CF6"),
        Color.parseColor("#FB7185"), // rose
        Color.parseColor("#F472B6"),
        Color.parseColor("#FBBF24"), // amber
        Color.parseColor("#F59E0B"),
        Color.parseColor("#2DD4BF"), // teal
        Color.parseColor("#14B8A6"),
        Color.parseColor("#F87171"), // red
        Color.parseColor("#EF4444"),
        Color.parseColor("#E8ECF2"), // light
        Color.parseColor("#9BA3B0"),
        Color.parseColor("#64748B"),
        Color.parseColor("#1E293B")
    )

    /**
     * Presets gratis. Leaf es el único tono "intermedio" (verde, el de siempre); el resto se
     * reparte entre FRÍOS (azules / violetas) y CÁLIDOS (naranjas / rojos / dorados) para que
     * se distingan a primera vista: cada uno cambia el tinte del fondo, del vidrio, de los
     * bordes, del texto y la velocidad/carácter del líquido.
     */
    fun presets(): List<Pair<String, LeafThemeConfig>> = rawPresets().map { (name, cfg) ->
        // Cristal es transparente (sin fondo líquido); el resto lleva el fondo líquido de color
        name to if (name == "Cristal") cfg else cfg.copy(liquidBackdrop = true)
    }

    private fun rawPresets(): List<Pair<String, LeafThemeConfig>> = listOf(
        // ── Default ─────────────────────────────────────────────
        "Cristal" to LeafThemeConfig(),

        "Leaf" to LeafThemeConfig(
            windowTintColor = Color.parseColor("#B30C1A12"),
            cardSurfaceColor = Color.parseColor("#26EFFFF4"),
            cardStrokeColor = Color.parseColor("#40BBF7D0"),
            accentColor = Color.parseColor("#4ADE80"),
            secondaryColor = Color.parseColor("#2DD4BF"),
            tertiaryColor = Color.parseColor("#A3E635"),
            textPrimary = Color.parseColor("#E8F5EC"),
            textSecondary = Color.parseColor("#D3EBDD"),
            cornerRadiusDp = 20f,
            blurRadiusPx = 40,
            liquidSpeed = 1f
        ),

        // ── Fríos ───────────────────────────────────────────────
        "Océano" to LeafThemeConfig(
            windowTintColor = Color.parseColor("#B3061426"),
            cardSurfaceColor = Color.parseColor("#2A7DD3FC"),
            cardStrokeColor = Color.parseColor("#4D7DD3FC"),
            accentColor = Color.parseColor("#38BDF8"),
            secondaryColor = Color.parseColor("#3B82F6"),
            tertiaryColor = Color.parseColor("#22D3EE"),
            textPrimary = Color.parseColor("#E6F3FF"),
            textSecondary = Color.parseColor("#8FB0CC"),
            cornerRadiusDp = 22f,
            blurRadiusPx = 45,
            liquidSpeed = 0.9f
        ),
        "Ártico" to LeafThemeConfig(
            windowTintColor = Color.parseColor("#B3101C26"),
            cardSurfaceColor = Color.parseColor("#33E0F7FF"),
            cardStrokeColor = Color.parseColor("#66E0F7FF"),
            accentColor = Color.parseColor("#A5F3FC"),
            secondaryColor = Color.parseColor("#93C5FD"),
            tertiaryColor = Color.parseColor("#C7D2FE"),
            textPrimary = Color.parseColor("#F0FBFF"),
            textSecondary = Color.parseColor("#9FB8C4"),
            cornerRadiusDp = 26f,
            blurRadiusPx = 55,
            liquidSpeed = 0.65f
        ),
        "Nebulosa" to LeafThemeConfig(
            windowTintColor = Color.parseColor("#B30F0B26"),
            cardSurfaceColor = Color.parseColor("#2AA5B4FC"),
            cardStrokeColor = Color.parseColor("#4D818CF8"),
            accentColor = Color.parseColor("#818CF8"),
            secondaryColor = Color.parseColor("#A78BFA"),
            tertiaryColor = Color.parseColor("#38BDF8"),
            textPrimary = Color.parseColor("#EDEBFF"),
            textSecondary = Color.parseColor("#A39FC9"),
            cornerRadiusDp = 18f,
            blurRadiusPx = 50,
            liquidSpeed = 1.15f
        ),

        // ── Cálidos ─────────────────────────────────────────────
        "Atardecer" to LeafThemeConfig(
            windowTintColor = Color.parseColor("#B3200E08"),
            cardSurfaceColor = Color.parseColor("#2AFFB38A"),
            cardStrokeColor = Color.parseColor("#4DFDBA74"),
            accentColor = Color.parseColor("#FB923C"),
            secondaryColor = Color.parseColor("#F43F5E"),
            tertiaryColor = Color.parseColor("#FBBF24"),
            textPrimary = Color.parseColor("#FFF1E6"),
            textSecondary = Color.parseColor("#CDA98F"),
            cornerRadiusDp = 24f,
            blurRadiusPx = 45,
            liquidSpeed = 0.85f
        ),
        "Lava" to LeafThemeConfig(
            windowTintColor = Color.parseColor("#B3210707"),
            cardSurfaceColor = Color.parseColor("#26FF8A80"),
            cardStrokeColor = Color.parseColor("#4DF87171"),
            accentColor = Color.parseColor("#EF4444"),
            secondaryColor = Color.parseColor("#F97316"),
            tertiaryColor = Color.parseColor("#FACC15"),
            textPrimary = Color.parseColor("#FFECEA"),
            textSecondary = Color.parseColor("#C99894"),
            cornerRadiusDp = 14f,
            blurRadiusPx = 35,
            liquidSpeed = 1.4f
        ),
        "Miel" to LeafThemeConfig(
            windowTintColor = Color.parseColor("#B3221A06"),
            cardSurfaceColor = Color.parseColor("#2AFDE68A"),
            cardStrokeColor = Color.parseColor("#4DFCD34D"),
            accentColor = Color.parseColor("#FBBF24"),
            secondaryColor = Color.parseColor("#F59E0B"),
            tertiaryColor = Color.parseColor("#FB7185"),
            textPrimary = Color.parseColor("#FFF8E1"),
            textSecondary = Color.parseColor("#CDBE8E"),
            cornerRadiusDp = 28f,
            blurRadiusPx = 50,
            liquidSpeed = 0.75f
        )
    )
}
