package com.leaf.installer.ui.main

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Html
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import com.leaf.installer.util.AppPrefs
import com.leaf.installer.util.I18n
import com.leaf.installer.util.tr

/** Primer arranque: 1) elegir idioma, 2) leer el README. Solo se muestra una vez. */
class FirstRunOverlay(private val activity: MainActivity) {

    private val d = activity.resources.displayMetrics.density
    private val initialLang = I18n.current
    private val root = FrameLayout(activity)

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showLanguages()
    }

    private fun dp(v: Int) = (v * d).toInt()

    fun show() {
        root.isClickable = true // bloquea los toques hacia la app
        root.setBackgroundColor(Color.parseColor("#FF0A0A0D"))
        activity.findViewById<ViewGroup>(android.R.id.content).addView(
            root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        activity.onBackPressedDispatcher.addCallback(activity, back)
        showLanguages()
    }

    private fun label(s: CharSequence, sp: Float, color: Int = Color.WHITE) = TextView(activity).apply {
        text = s
        textSize = sp
        setTextColor(color)
    }

    private fun button(s: String, onClick: () -> Unit) = label(s, 18f).apply {
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(16), dp(20), dp(16))
        background = GradientDrawable().apply {
            cornerRadius = 1000f
            setColor(Color.parseColor("#22FFFFFF"))
            setStroke(dp(1), Color.parseColor("#66FFFFFF"))
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /** Columna a pantalla completa que respeta las barras del sistema. */
    private fun column(): LinearLayout {
        val insets = activity.window.decorView.rootWindowInsets
            ?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        root.removeAllViews()
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), (insets?.top ?: dp(28)) + dp(16), dp(24), (insets?.bottom ?: dp(24)) + dp(16))
            root.addView(this, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
    }

    private fun LinearLayout.addRow(v: View, top: Int = 0) {
        addView(v, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top) })
    }

    private fun showLanguages() {
        back.isEnabled = false
        val col = column()
        col.gravity = Gravity.CENTER_VERTICAL
        col.addRow(label("Leaf Installer", 34f).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        col.addRow(label("Elige tu idioma\nChoose your language\nWähle deine Sprache", 15f, Color.parseColor("#B4B4BC")).apply {
            gravity = Gravity.CENTER
        }, 16)
        I18n.Lang.values().forEachIndexed { i, lang ->
            col.addRow(button(lang.label) {
                I18n.set(lang)
                showReadme()
            }, if (i == 0) 32 else 12)
        }
    }

    private fun showReadme() {
        back.isEnabled = true
        val col = column()
        val html = try {
            activity.assets.open("readme/readme_${I18n.current.tag}.html")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            "<p>README</p>"
        }
        val body = label(Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT), 15f, Color.parseColor("#E4E4EA")).apply {
            setLineSpacing(0f, 1.22f)
        }
        val scroll = ScrollView(activity).apply { addView(body) }
        col.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addRow(button(tr("Empezar")) { finish() }, 12)
    }

    private fun finish() {
        AppPrefs.setFirstRunDone(activity)
        back.remove()
        (root.parent as? ViewGroup)?.removeView(root)
        // La interfaz de detrás se construyó en el idioma anterior
        if (I18n.current != initialLang) activity.recreate()
    }
}
