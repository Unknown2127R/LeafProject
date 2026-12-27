package com.leaf.installer.util

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.util.Locale

/**
 * Idiomas de la app: Español (base), English y Deutsch.
 *
 * El texto fuente está en español. Para otros idiomas, [tr] busca la frase en un diccionario
 * (assets/i18n/en.tsv y de.tsv) y, si no la encuentra, deja el español. Las frases con datos
 * variables usan huecos {0}, {1}…: tr("Quitadas {0} apps", n).
 */
object I18n {

    enum class Lang(val tag: String, val label: String) {
        ES("es", "Español"),
        EN("en", "English"),
        DE("de", "Deutsch");

        companion object {
            fun fromTag(tag: String?): Lang? = values().firstOrNull { it.tag == tag }
        }
    }

    private const val PREFS = "leaf_i18n"
    private const val KEY_LANG = "lang"

    @Volatile
    var current: Lang = Lang.ES
        private set

    private var appContext: Context? = null
    private val dicts = HashMap<Lang, Map<String, String>>()

    /** Se llama al arrancar el proceso. Sin idioma guardado, sigue el del sistema (es/en/de). */
    fun init(context: Context) {
        appContext = context.applicationContext
        val saved = Lang.fromTag(
            appContext!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANG, null)
        )
        current = saved ?: when (Locale.getDefault().language) {
            "en" -> Lang.EN
            "de" -> Lang.DE
            else -> Lang.ES
        }
    }

    fun set(lang: Lang) {
        current = lang
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY_LANG, lang.tag)?.apply()
    }

    fun tr(key: String, vararg args: Any?): String {
        val template = if (current == Lang.ES) key else (dictionary()[key] ?: key)
        if (args.isEmpty()) return template
        var out = template
        for (i in args.indices) out = out.replace("{$i}", args[i].toString())
        return out
    }

    private fun dictionary(): Map<String, String> =
        dicts.getOrPut(current) { load(current) }

    private fun load(lang: Lang): Map<String, String> {
        val ctx = appContext ?: return emptyMap()
        val map = HashMap<String, String>(800)
        try {
            ctx.assets.open("i18n/${lang.tag}.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isEmpty() || line.startsWith("#")) continue
                    val i = line.indexOf('\t')
                    if (i <= 0) continue
                    map[unescape(line.substring(0, i))] = unescape(line.substring(i + 1))
                }
            }
        } catch (_: Exception) {
        }
        return map
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    '\\' -> sb.append('\\')
                    else -> sb.append(c).append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /** Traduce los textos fijos (y hints) de una pantalla ya inflada desde el XML. */
    fun translateViews(root: View) {
        if (current == Lang.ES) return
        if (root is TextView) {
            val t = root.text?.toString().orEmpty()
            if (t.isNotEmpty()) {
                val r = tr(t)
                if (r != t) root.text = r
            }
            val h = root.hint?.toString().orEmpty()
            if (h.isNotEmpty()) {
                val r = tr(h)
                if (r != h) root.hint = r
            }
        }
        val d = root.contentDescription?.toString().orEmpty()
        if (d.isNotEmpty()) {
            val r = tr(d)
            if (r != d) root.contentDescription = r
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) translateViews(root.getChildAt(i))
        }
    }
}

/** Atajo: tr("Texto en español {0}", dato). */
fun tr(key: String, vararg args: Any?): String = I18n.tr(key, *args)
