package com.leaf.installer.ui.debloat

import com.leaf.installer.util.Anim
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.leaf.installer.data.packages.PackageOps.RemoveStage
import com.leaf.installer.data.packages.PackageOps.StepState
import com.leaf.installer.ui.common.GlassDialogBuilder
import com.leaf.installer.util.tr

/**
 * Diálogo que enseña la secuencia de quitar una app en tiempo real:
 * 1 · desinstalar → 2 · deshabilitar → 3 · congelar. Cada paso pasa de pendiente a girando y
 * luego a ✓ (hecho) o ✕ (falló, se pasa al siguiente).
 */
class RemovalProgress(private val ctx: Context, private val appLabel: String) {

    private val d = ctx.resources.displayMetrics.density
    private val ui = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private val glyphs = HashMap<RemoveStage, TextView>()
    private val spinners = HashMap<RemoveStage, ProgressBar>()
    private var resultView: TextView? = null

    private fun dp(v: Float) = (v * d).toInt()

    fun show() {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(8f), dp(24f), dp(4f))
        }
        val rows = listOf(
            Triple(RemoveStage.UNINSTALL, tr("1 · Desinstalar"), tr("Quitarla para el usuario 0")),
            Triple(RemoveStage.DISABLE, tr("2 · Deshabilitar"), tr("Si falla desinstalar: pm disable-user")),
            Triple(RemoveStage.FREEZE, tr("3 · Congelar"), tr("Si falla todo: suspender y detener para que no gaste RAM"))
        )
        rows.forEachIndexed { i, (stage, title, sub) ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10f), 0, dp(10f))
            }
            val iconBox = FrameLayout(ctx)
            val glyph = TextView(ctx).apply {
                text = "○"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#8A8A93"))
            }
            val spin = ProgressBar(ctx).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
                visibility = View.GONE
            }
            iconBox.addView(glyph, FrameLayout.LayoutParams(dp(30f), dp(30f), Gravity.CENTER))
            iconBox.addView(spin, FrameLayout.LayoutParams(dp(24f), dp(24f), Gravity.CENTER))
            row.addView(iconBox, LinearLayout.LayoutParams(dp(34f), dp(34f)))

            val texts = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), 0, 0, 0)
            }
            texts.addView(TextView(ctx).apply {
                text = title
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            texts.addView(TextView(ctx).apply {
                text = sub
                textSize = 12.5f
                setTextColor(Color.parseColor("#B4B4BC"))
            })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(row)

            glyphs[stage] = glyph
            spinners[stage] = spin

            row.alpha = 0f
            row.translationY = 18f * d
            row.animate().alpha(1f).translationY(0f).setStartDelay(Anim.ms(160L + 90L * i))
                .setDuration(Anim.ms(420)).setInterpolator(OvershootInterpolator(1.3f)).start()
        }
        resultView = TextView(ctx).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#E4E4EA"))
            setPadding(0, dp(12f), 0, 0)
            visibility = View.GONE
        }
        col.addView(resultView)

        val dlg = GlassDialogBuilder(ctx)
            .setTitle(tr("Quitando {0}", appLabel))
            .setView(col)
            .setCancelable(false)
            .setPositiveButton(tr("Cerrar"), null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
        dialog = dlg
    }

    /** Se puede llamar desde cualquier hilo. */
    fun step(stage: RemoveStage, state: StepState) {
        ui.post {
            val glyph = glyphs[stage] ?: return@post
            val spin = spinners[stage] ?: return@post
            when (state) {
                StepState.RUNNING -> {
                    glyph.visibility = View.INVISIBLE
                    spin.visibility = View.VISIBLE
                }
                StepState.OK -> setGlyph(glyph, spin, "✓", "#4ADE80")
                StepState.FAILED -> setGlyph(glyph, spin, "✕", "#F87171")
            }
        }
    }

    private fun setGlyph(glyph: TextView, spin: ProgressBar, symbol: String, color: String) {
        spin.visibility = View.GONE
        glyph.visibility = View.VISIBLE
        glyph.text = symbol
        glyph.setTextColor(Color.parseColor(color))
        glyph.scaleX = 0.3f
        glyph.scaleY = 0.3f
        glyph.animate().scaleX(1f).scaleY(1f).setDuration(Anim.ms(380)).setInterpolator(OvershootInterpolator(3f)).start()
    }

    /** Muestra el resultado final y activa el botón Cerrar. */
    fun finish(message: String) {
        ui.post {
            // Los pasos que no hizo falta ejecutar se marcan como saltados
            for ((stage, glyph) in glyphs) {
                if (glyph.text == "○" && spinners[stage]?.visibility != View.VISIBLE) {
                    glyph.text = "–"
                }
            }
            resultView?.apply {
                text = message
                visibility = View.VISIBLE
                alpha = 0f
                animate().alpha(1f).setDuration(Anim.ms(300)).start()
            }
            dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
        }
    }
}
