package com.leaf.installer.ui.common

import com.leaf.installer.util.Anim
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.leaf.installer.R

/**
 * Diálogos con el mismo lenguaje visual que la app: rectángulo gris oscuro con algo de
 * transparencia, esquinas suavizadas, un marco unos tonos más claro que el fondo y blur propio
 * (desenfoca lo que hay detrás de la ventana del diálogo, Android 12+).
 */
object GlassDialogs {

    private const val FILL = 0xD11C1C1F.toInt()      // gris muy oscuro, ~82 % opaco
    private const val FRAME = 0xFF3C3C42.toInt()     // unos tonos más claro que el fondo
    private const val RADIUS_DP = 12f

    fun background(context: Context): GradientDrawable {
        val d = context.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = RADIUS_DP * d
            setColor(FILL)
            setStroke((1.2f * d).toInt().coerceAtLeast(1), FRAME)
        }
    }

    fun style(dialog: AlertDialog) {
        val w = dialog.window ?: return
        w.setWindowAnimations(if (Anim.enabled) R.style.LeafGlassDialogAnim else 0)
        w.setDimAmount(0.30f)
        if (Build.VERSION.SDK_INT >= 31) {
            w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            val lp = w.attributes
            lp.blurBehindRadius = 16
            w.attributes = lp
            w.setBackgroundBlurRadius(80)
        }
    }
}

/** Constructor de diálogos con el estilo de cristal. Sustituye a MaterialAlertDialogBuilder. */
class GlassDialogBuilder(context: Context) : MaterialAlertDialogBuilder(context) {

    init {
        setBackground(GlassDialogs.background(context))
    }

    override fun create(): AlertDialog {
        val dialog = super.create()
        GlassDialogs.style(dialog)
        return dialog
    }
}
