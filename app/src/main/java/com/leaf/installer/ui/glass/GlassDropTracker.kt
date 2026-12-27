package com.leaf.installer.ui.glass

import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.hypot

/**
 * Gota de líquido por panel. Solo OBSERVA los toques (no los consume): al tocar cualquier punto
 * de un panel de vidrio —aunque caiga sobre un botón sin marco— nace una gota ahí, sigue al dedo
 * y, al soltar, se disuelve en 0,4 s.
 *
 * Si el panel está dentro de una lista o un scroll y el dedo empieza a desplazarse, la gota se
 * retira para no molestar al hacer scroll.
 */
class GlassDropTracker(private val touchSlop: Int) {

    private var panel: View? = null
    private var glass: LiquidGlassDrawable? = null
    private var scrolls = false
    private var downX = 0f
    private var downY = 0f
    private val loc = IntArray(2)

    fun onTouch(root: View, ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                release()
                val v = findPanel(root, ev.rawX.toInt(), ev.rawY.toInt()) ?: return
                val g = glassOf(v) ?: return
                panel = v
                glass = g
                scrolls = insideScrollable(v)
                downX = ev.rawX
                downY = ev.rawY
                v.getLocationOnScreen(loc)
                g.dropDown(ev.rawX - loc[0], ev.rawY - loc[1])
            }
            MotionEvent.ACTION_MOVE -> {
                val v = panel ?: return
                val g = glass ?: return
                if (scrolls && hypot(ev.rawX - downX, ev.rawY - downY) > touchSlop * 2f) {
                    release()
                    return
                }
                v.getLocationOnScreen(loc)
                g.dropMove(ev.rawX - loc[0], ev.rawY - loc[1])
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
    }

    private fun release() {
        glass?.dropUp()
        glass = null
        panel = null
    }

    /** Panel de vidrio más interno bajo el dedo (los hijos primero, de arriba abajo en Z). */
    private fun findPanel(v: View, x: Int, y: Int): View? {
        if (v.visibility != View.VISIBLE || v is GlassTabBar) return null
        v.getLocationOnScreen(loc)
        if (x < loc[0] || y < loc[1] || x >= loc[0] + v.width || y >= loc[1] + v.height) return null
        if (v is ViewGroup) {
            for (i in v.childCount - 1 downTo 0) {
                val r = findPanel(v.getChildAt(i), x, y)
                if (r != null) return r
            }
        }
        return if (glassOf(v) != null) v else null
    }

    private fun glassOf(v: View): LiquidGlassDrawable? {
        val bg = v.background
        if (bg is LiquidGlassDrawable) return bg
        if (bg is RippleDrawable && bg.numberOfLayers > 0) return bg.getDrawable(0) as? LiquidGlassDrawable
        return null
    }

    private fun insideScrollable(v: View): Boolean {
        var p = v.parent
        while (p is View) {
            if (p is RecyclerView || p is ScrollView || p is NestedScrollView) return true
            p = p.parent
        }
        return false
    }
}
