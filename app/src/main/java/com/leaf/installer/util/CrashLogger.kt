package com.leaf.installer.util

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de fallos propio, porque el IDE no siempre muestra el logcat.
 *
 *  - Fallos de Java/Kotlin: se guarda la traza completa en un archivo justo antes de morir.
 *  - Fallos nativos, ANR o cierres del sistema (no dejan traza de Java): se consultan al
 *    arrancar con ApplicationExitInfo (Android 11+).
 *
 * Al abrir la app de nuevo, [showPendingReport] muestra lo ocurrido con un botón para copiarlo.
 */
object CrashLogger {

    private const val FILE = "last_crash.txt"
    private const val PREFS = "crash_logger"
    private const val KEY_LAST_EXIT_TS = "last_exit_ts"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                File(app.filesDir, FILE).writeText(
                    "FALLO DE JAVA/KOTLIN  $stamp\nHilo: ${thread.name}\n" +
                        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MODEL}\n\n$sw"
                )
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Si el sistema mató la app por un fallo nativo, ANR, etc., lo añade al informe. */
    private fun collectExitInfo(context: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val last = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
                ?: return null
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (last.timestamp <= prefs.getLong(KEY_LAST_EXIT_TS, 0L)) return null
            prefs.edit().putLong(KEY_LAST_EXIT_TS, last.timestamp).apply()

            val name = when (last.reason) {
                ApplicationExitInfo.REASON_CRASH -> "CRASH (Java)"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH NATIVO (señal del sistema)"
                ApplicationExitInfo.REASON_ANR -> "ANR (la app dejó de responder)"
                ApplicationExitInfo.REASON_SIGNALED -> "MATADA POR SEÑAL"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "MEMORIA INSUFICIENTE"
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "FALLO AL INICIAR"
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "USO EXCESIVO DE RECURSOS"
                else -> return null // salidas normales (usuario, cambio de permisos, etc.)
            }
            val sb = StringBuilder("CIERRE DEL SISTEMA: $name\n")
            sb.append("Descripción: ${last.description}\nEstado: ${last.status}\n")
            // En fallos nativos y ANR el sistema guarda una traza
            try {
                last.traceInputStream?.bufferedReader()?.use { r ->
                    val text = r.readText()
                    sb.append("\nTraza:\n").append(text.take(6000))
                }
            } catch (_: Throwable) {
            }
            sb.toString()
        } catch (_: Throwable) {
            null
        }
    }

    /** Muestra el informe del último fallo (si lo hay) y lo borra. */
    fun showPendingReport(activity: Activity) {
        val file = File(activity.filesDir, FILE)
        val java = if (file.exists()) file.readText().also { file.delete() } else null
        val system = collectExitInfo(activity)
        val report = listOfNotNull(java, if (java == null) system else null).joinToString("\n\n")
        if (report.isBlank()) return

        val d = activity.resources.displayMetrics.density
        val tv = TextView(activity).apply {
            text = report
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
        }
        val scroll = ScrollView(activity).apply { addView(tv) }
        AlertDialog.Builder(activity)
            .setTitle("La app se cerró la última vez")
            .setView(scroll)
            .setPositiveButton("Copiar") { _, _ ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("crash", report))
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }
}
