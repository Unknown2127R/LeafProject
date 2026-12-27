package com.leaf.installer.ui.glass

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View

/** Fondo líquido a pantalla completa. Se coloca detrás de todo en activity_main. */
class LiquidBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    init {
        GlassScene.attachBackdrop(this)
    }

    override fun onDraw(canvas: Canvas) {
        GlassBackdrop.draw(canvas, width.toFloat(), height.toFloat())
    }
}
