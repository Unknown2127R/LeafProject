package com.leaf.installer.ui.glass

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.leaf.installer.ui.theme.LeafThemeConfig
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/**
 * Fondo de hojas: un puñado de siluetas que el viento empuja desde el lado derecho de la
 * pantalla. Lo pinta [LiquidBackdropView] a pantalla completa.
 *
 * Sustituye al antiguo fondo líquido (un RuntimeShader evaluado por píxel en toda la pantalla,
 * 30 veces por segundo): aquí solo hay una docena de formas pequeñas, con una sola Path
 * reutilizada para todas y sin degradados ni blur, así que el coste por fotograma es mucho menor.
 *
 * [draw] es una función pura de (tiempo, ancho, alto): cada tarjeta de vidrio vuelve a llamarla
 * para su propio recorte (desenfocado y refractado), así que no puede depender de un estado que
 * cambie con cada llamada o las hojas se moverían más rápido cuantas más tarjetas hubiera visibles.
 * Cada hoja recorre su vuelta (de fuera del borde derecho a fuera del izquierdo) en un tiempo fijo
 * y, pasado ese tiempo, "vuelve a nacer" con otra forma/posición/velocidad, calculada siempre a
 * partir del mismo número de vuelta: así da igual cuántas veces se invoque en el mismo instante.
 */
object GlassBackdrop {

    /** false = ventana transparente (se ve el fondo de pantalla del sistema), sin hojas. */
    @Volatile var enabled: Boolean = true

    /** Segundos de animación, los actualiza [GlassScene]. */
    @Volatile var time: Float = 0f

    /** Se conservan por compatibilidad con GlassScene; las hojas no usan la inclinación. */
    @Volatile var tiltX: Float = 0f
    @Volatile var tiltY: Float = 0f

    private var cfg: LeafThemeConfig = LeafThemeConfig()
    private val basePaint = Paint()
    private val leafPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val veinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    // Silueta de una hoja, en un cuadro -1..1: se construye una sola vez y se reutiliza para
    // todas, solo cambia la escala/rotación/posición de cada una (sin reconstruir la Path).
    private val leafShape = Path().apply {
        moveTo(0f, -1f)
        cubicTo(0.3f, -0.8f, 0.75f, -0.4f, 0.62f, 0.12f)
        cubicTo(0.52f, 0.52f, 0.2f, 0.68f, 0f, 0.72f)
        cubicTo(-0.2f, 0.68f, -0.52f, 0.52f, -0.62f, 0.12f)
        cubicTo(-0.75f, -0.4f, -0.3f, -0.8f, 0f, -1f)
        close()
    }
    // Nervio central que se prolonga en el tallo
    private val veinShape = Path().apply {
        moveTo(0f, -0.55f)
        quadTo(0.04f, 0.4f, 0f, 1.15f)
    }

    private const val COUNT = 11

    fun setTheme(c: LeafThemeConfig) {
        cfg = c
    }

    fun draw(canvas: Canvas, w: Float, h: Float) {
        if (!enabled || w <= 0f || h <= 0f) return

        // Cuerpo translúcido del tema, para que se note el color de fondo elegido
        basePaint.color = withAlpha(cfg.windowTintColor, (Color.alpha(cfg.windowTintColor) * 0.5f).toInt())
        canvas.drawRect(0f, 0f, w, h, basePaint)

        val colors = intArrayOf(cfg.accentColor, cfg.secondaryColor, cfg.tertiaryColor)
        val speedScale = cfg.liquidSpeed.coerceIn(0.4f, 2.5f)

        for (i in 0 until COUNT) {
            // Cada hoja tiene su propio periodo (lo que tarda en cruzar la pantalla) para que
            // no vayan todas a la vez ni se repita un patrón visible.
            val period = (7f + (i * 37 % 11)) / speedScale
            val phase = time / period + i * 0.6f
            val lap = floor(phase).toLong()
            val local = (phase - lap).toFloat() // 0..1 dentro de la vuelta actual

            // Todo lo que cambia de una vuelta a otra sale de esta semilla: misma vuelta,
            // mismos valores, los invoque quien los invoque.
            val r = Random(i * 104729L + lap * 7919L)
            val size = 14f + r.nextFloat() * 16f
            val startY = r.nextFloat() * h * 0.85f
            val fall = h * (0.12f + r.nextFloat() * 0.18f)
            val spin = (r.nextFloat() - 0.5f) * 70f
            val angle0 = r.nextFloat() * 360f
            val swayAmp = 16f + r.nextFloat() * 24f
            val swayFreq = 0.5f + r.nextFloat() * 0.6f
            val swayPhase = r.nextFloat() * 6.28f
            val colorIdx = r.nextInt(3)

            val margin = size * 2.2f
            val x = lerp(w + margin, -margin, local) + sin(time * swayFreq + swayPhase) * swayAmp
            val y = startY + fall * local
            val angle = angle0 + spin * (time)

            val color = colors[colorIdx]
            leafPaint.color = withAlpha(color, 110)
            veinPaint.color = withAlpha(color, 200)
            veinPaint.strokeWidth = 0.08f

            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(angle)
            canvas.scale(size, size)
            canvas.drawPath(leafShape, leafPaint)
            canvas.drawPath(veinShape, veinPaint)
            canvas.restore()
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)
}
