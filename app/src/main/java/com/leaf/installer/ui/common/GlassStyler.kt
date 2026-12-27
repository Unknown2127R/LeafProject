package com.leaf.installer.ui.common

import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.tabs.TabLayout
import com.leaf.installer.R
import com.leaf.installer.ui.theme.LeafThemeConfig

/**
 * Pasada de estilo sobre una pantalla ya inflada:
 *  - los textos que traen el color fijo del XML pasan a usar los colores del tema
 *    (se recuerda su "rol" para poder cambiarlos de nuevo al cambiar de tema);
 *  - pestañas e interruptores toman el color primario;
 *  - el vidrio que ya está en pantalla recibe el tema nuevo;
 *  - las listas y scrolls dejan espacio abajo para la barra flotante, sin cortarse.
 */
object GlassStyler {

    private const val OLD_PRIMARY = 0xFFE8F5EC.toInt()
    private const val OLD_ROW_PRIMARY = 0xFFE8ECF2.toInt()
    private const val OLD_SECONDARY = 0xFF9DB5A5.toInt()
    private const val OLD_ACCENT = 0xFF4ADE80.toInt()

    private const val ROLE_PRIMARY = 1
    private const val ROLE_SECONDARY = 2
    private const val ROLE_ACCENT = 3

    fun restyle(root: View, cfg: LeafThemeConfig) {
        when (root) {
            is TabLayout -> {
                root.setSelectedTabIndicatorColor(cfg.accentColor)
                root.setTabTextColors(cfg.textSecondary, cfg.accentColor)
            }
            is MaterialSwitch -> {
                recolor(root, cfg)
                val checked = intArrayOf(android.R.attr.state_checked)
                val none = intArrayOf()
                root.thumbTintList = ColorStateList(arrayOf(checked, none), intArrayOf(cfg.accentColor, cfg.textSecondary))
                root.trackTintList = ColorStateList(
                    arrayOf(checked, none),
                    intArrayOf((cfg.accentColor and 0x00FFFFFF) or 0x55000000, 0x33FFFFFF)
                )
            }
            is CompoundButton -> recolor(root, cfg)
            is Button -> {}
            is TextView -> {
                recolor(root, cfg)
                val hint = root.currentHintTextColor
                if (hint == OLD_SECONDARY) root.setHintTextColor(cfg.textSecondary)
            }
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) restyle(root.getChildAt(i), cfg)
        }
    }

    /** Para filas creadas después del restyle de la pantalla (listas). */
    fun applyTextColor(row: View) {
        val cfg = com.leaf.installer.ui.theme.ThemeManager.get(row.context)
        if (cfg.textMode != 0) restyle(row, cfg)
    }

    private fun recolor(tv: TextView, cfg: LeafThemeConfig) {
        var role = tv.getTag(R.id.glass_text_role) as? Int
        if (role == null) {
            role = when (tv.currentTextColor) {
                OLD_PRIMARY, OLD_ROW_PRIMARY -> ROLE_PRIMARY
                OLD_SECONDARY -> ROLE_SECONDARY
                OLD_ACCENT -> ROLE_ACCENT
                else -> return
            }
            tv.setTag(R.id.glass_text_role, role)
        }
        tv.setTextColor(
            when (role) {
                ROLE_PRIMARY -> cfg.textPrimary
                ROLE_SECONDARY -> cfg.textSecondary
                else -> cfg.accentColor
            }
        )
    }

    /**
     * Deja [extraPx] libres al final de cada scroll/lista para que la barra flotante no tape
     * nada. Recuerda cuánto aplicó, así que se puede llamar de nuevo con otro valor (por
     * ejemplo cuando cambia el alto de la barra de navegación del sistema) y solo ajusta la diferencia.
     */
    /** Solo al contenedor raíz de la pantalla (no se repite por cada lista interior,
     * a diferencia de [padForBar]): el hueco de la cámara es un problema del techo
     * de la pantalla, no de cada tarjeta que haya dentro. */
    fun padForTop(root: View, insetPx: Int) {
        val base = (32 * root.resources.displayMetrics.density).toInt()
        val wanted = (insetPx - base).coerceAtLeast(0)
        val applied = root.getTag(R.id.glass_top_padded) as? Int ?: 0
        if (wanted != applied) {
            root.setPadding(root.paddingLeft, root.paddingTop + (wanted - applied), root.paddingRight, root.paddingBottom)
            root.setTag(R.id.glass_top_padded, wanted)
        }
    }

    /** En horizontal la barra pasa a un lateral: [side] dice a cuál (Gravity.BOTTOM, LEFT o
     * RIGHT). Cambiar de lado limpia el relleno que había quedado del lado anterior, para que
     * al girar el teléfono no se quede un hueco donde ya no hace falta. */
    fun padForBar(root: View, extraPx: Int, side: Int = android.view.Gravity.BOTTOM) {
        val scrollable = root is android.widget.ScrollView || root is NestedScrollView || root is RecyclerView
        if (scrollable) {
            val tags = mapOf(
                android.view.Gravity.BOTTOM to R.id.glass_bar_padded_bottom,
                android.view.Gravity.LEFT to R.id.glass_bar_padded_left,
                android.view.Gravity.RIGHT to R.id.glass_bar_padded_right
            )
            var (l, t, r, b) = listOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
            for ((g, tag) in tags) {
                val applied = root.getTag(tag) as? Int ?: 0
                val want = if (g == side) extraPx else 0
                val diff = want - applied
                if (diff != 0) {
                    when (g) {
                        android.view.Gravity.BOTTOM -> b += diff
                        android.view.Gravity.LEFT -> l += diff
                        else -> r += diff
                    }
                    root.setTag(tag, want)
                }
            }
            root.setPadding(l, t, r, b)
            (root as ViewGroup).clipToPadding = false
        }
        if (root is ViewGroup && !scrollable) {
            for (i in 0 until root.childCount) padForBar(root.getChildAt(i), extraPx, side)
        }
    }
}
