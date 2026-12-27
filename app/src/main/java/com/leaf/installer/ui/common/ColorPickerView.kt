package com.leaf.installer.ui.common

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Color picker HSV: cuadro de saturación/brillo, barra de tono y vista previa. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class ColorPickerView(context: Context, initial: Int) : LinearLayout(context) {

    private val hsv = FloatArray(3).also { Color.colorToHSV(initial, it) }
    private val d = resources.displayMetrics.density
    private val preview = TextView(context)
    private val square = Area(true)
    private val hueBar = Area(false)

    val color: Int get() = Color.HSVToColor(hsv)

    init {
        orientation = VERTICAL
        val pad = (20 * d).toInt()
        setPadding(pad, pad / 2, pad, 0)
        addView(square, LayoutParams(LayoutParams.MATCH_PARENT, (200 * d).toInt()))
        addView(hueBar, LayoutParams(LayoutParams.MATCH_PARENT, (32 * d).toInt()).apply { topMargin = pad })
        preview.textSize = 18f
        preview.gravity = Gravity.CENTER
        preview.setPadding(0, pad / 2, 0, pad / 2)
        preview.setBackgroundColor(0xFF121217.toInt())
        addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = pad })
        update()
    }

    private fun update() {
        preview.text = "Leaf Installer  #%06X".format(color and 0xFFFFFF)
        preview.setTextColor(color)
        square.invalidate()
        hueBar.invalidate()
    }

    private inner class Area(private val isSquare: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val x: Float
            val y: Float
            if (isSquare) {
                val pure = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
                paint.shader = LinearGradient(0f, 0f, w, 0f, Color.WHITE, pure, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.shader = LinearGradient(0f, 0f, 0f, h, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, w, h, paint)
                x = hsv[1] * w
                y = (1f - hsv[2]) * h
            } else {
                val colors = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
                paint.shader = LinearGradient(0f, 0f, w, 0f, colors, null, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, w, h, paint)
                x = hsv[0] / 360f * w
                y = h / 2f
            }
            ring.strokeWidth = 4 * d
            ring.color = Color.BLACK
            canvas.drawCircle(x, y, 9 * d, ring)
            ring.strokeWidth = 2 * d
            ring.color = Color.WHITE
            canvas.drawCircle(x, y, 9 * d, ring)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width == 0 || height == 0) return false
            parent.requestDisallowInterceptTouchEvent(true)
            val fx = (event.x / width).coerceIn(0f, 1f)
            val fy = (event.y / height).coerceIn(0f, 1f)
            if (isSquare) {
                hsv[1] = fx
                hsv[2] = 1f - fy
            } else {
                hsv[0] = fx * 359.9f
            }
            update()
            return true
        }
    }
}
