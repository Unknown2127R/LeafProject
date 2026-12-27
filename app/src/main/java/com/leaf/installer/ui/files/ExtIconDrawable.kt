package com.leaf.installer.ui.files

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import com.leaf.installer.data.files.FileCategory

/**
 * Icono genérico por tipo de archivo, dibujado con Canvas (sin imágenes en memoria):
 * carpeta amarilla, o un cuadro redondeado del color de la categoría con la extensión dentro.
 */
class ExtIconDrawable(
    private val category: FileCategory,
    private val label: String
) : Drawable() {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val color = category.color

        if (category == FileCategory.FOLDER) {
            fill.color = color
            // pestaña
            rect.set(b.left + w * 0.08f, b.top + h * 0.17f, b.left + w * 0.48f, b.top + h * 0.40f)
            canvas.drawRoundRect(rect, w * 0.07f, w * 0.07f, fill)
            // cuerpo
            rect.set(b.left + w * 0.08f, b.top + h * 0.27f, b.left + w * 0.92f, b.top + h * 0.82f)
            canvas.drawRoundRect(rect, w * 0.09f, w * 0.09f, fill)
            return
        }

        val pad = w * 0.10f
        rect.set(b.left + pad, b.top + h * 0.06f, b.right - pad, b.bottom - h * 0.06f)
        val r = w * 0.18f
        fill.color = (color and 0x00FFFFFF) or 0x38000000
        canvas.drawRoundRect(rect, r, r, fill)
        stroke.color = color
        stroke.strokeWidth = (w * 0.04f).coerceAtLeast(1f)
        canvas.drawRoundRect(rect, r, r, stroke)

        if (label.isNotEmpty()) {
            text.color = color
            text.textSize = if (label.length <= 3) h * 0.30f else h * 0.23f
            val y = rect.centerY() - (text.ascent() + text.descent()) / 2f
            canvas.drawText(label, rect.centerX(), y, text)
        }
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        stroke.alpha = alpha
        text.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
        stroke.colorFilter = colorFilter
        text.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
