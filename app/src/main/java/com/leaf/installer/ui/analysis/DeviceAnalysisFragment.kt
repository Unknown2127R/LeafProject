package com.leaf.installer.ui.analysis

import com.leaf.installer.util.tr
import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.leaf.installer.premium.PremiumManager
import com.leaf.installer.ui.theme.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Página de análisis local de cuellos de botella de software.
 * Solo accesible con Premium.
 *
 * Analiza:
 * - Uso de RAM por aplicaciones
 * - Almacenamiento
 * - Apps que podrían estar drenando recursos (running services, etc.)
 * - Recomendaciones: congelar, dormir, desinstalar, debloat
 */
class DeviceAnalysisFragment : Fragment() {

    private lateinit var container: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var resultsContainer: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val theme = ThemeManager.get(ctx)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).toInt(), (32 * density).toInt(), (16 * density).toInt(), (16 * density).toInt())
        }

        // Header card
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = theme.buildCardDrawable(density)
            setPadding((20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.bottomMargin = (12 * density).toInt() }
        }
        header.addView(TextView(ctx).apply {
            text = tr("Análisis de dispositivo")
            setTextColor(theme.textPrimary)
            textSize = 20f
            gravity = android.view.Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        header.addView(TextView(ctx).apply {
            text = tr("Detecta cuellos de botella de software y ofrece recomendaciones locales.")
            setTextColor(theme.textSecondary)
            textSize = 13f
            gravity = android.view.Gravity.CENTER
            setPadding(0, (4 * density).toInt(), 0, 0)
        })
        root.addView(header)

        statusText = TextView(ctx).apply {
            text = tr("Estado: comprobando Premium...")
            setTextColor(theme.accentColor)
            textSize = 14f
            gravity = android.view.Gravity.CENTER
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }
        root.addView(statusText)

        val btnAnalyze = MaterialButton(ctx).apply {
            text = tr("Ejecutar análisis local")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(btnAnalyze)

        resultsContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.topMargin = (16 * density).toInt() }
        }
        root.addView(resultsContainer)

        // Scroll wrapper
        val scroll = android.widget.ScrollView(ctx).apply {
            addView(root)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        btnAnalyze.setOnClickListener {
            if (!PremiumManager.verify(ctx)) {
                Toast.makeText(ctx, tr("Esta función requiere Premium. Instala la llave com.leaf.installer.key"), Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            runAnalysis()
        }

        return scroll
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        updatePremiumStatus()
    }

    override fun onResume() {
        super.onResume()
        PremiumManager.invalidate()
        updatePremiumStatus()
    }

    private fun updatePremiumStatus() {
        val ctx = requireContext()
        if (PremiumManager.isPremium(ctx)) {
            statusText.text = tr("Premium activo ✓ — Análisis disponible")
        } else {
            statusText.text = tr("🔒 Requiere Premium — Instala la APK llave para desbloquear")
        }
    }

    private fun runAnalysis() {
        statusText.text = tr("Analizando dispositivo...")
        resultsContainer.removeAllViews()

        lifecycleScope.launch {
            val report = withContext(Dispatchers.Default) {
                buildReport(requireContext())
            }
            statusText.text = tr("Análisis completado")
            displayReport(report)
        }
    }

    private data class Report(
        val totalRamMb: Long,
        val availableRamMb: Long,
        val storageTotalGb: Double,
        val storageFreeGb: Double,
        val heavyApps: List<Pair<String, Long>>, // name to approx size or importance
        val recommendations: List<String>
    )

    private fun buildReport(ctx: Context): Report {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / (1024 * 1024)
        val availableRamMb = memInfo.availMem / (1024 * 1024)

        // Storage
        val stat = StatFs(Environment.getDataDirectory().path)
        val totalStorage = stat.totalBytes.toDouble() / (1024 * 1024 * 1024)
        val freeStorage = stat.availableBytes.toDouble() / (1024 * 1024 * 1024)

        // Apps instaladas (aproximación de "pesadas")
        val pm = ctx.packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 } // solo de usuario
            .mapNotNull { appInfo ->
                try {
                    val label = pm.getApplicationLabel(appInfo).toString()
                    val apkSize = File(appInfo.sourceDir).length() / (1024 * 1024) // MB
                    label to apkSize
                } catch (_: Exception) {
                    null
                }
            }
            .sortedByDescending { it.second }
            .take(8)

        val recommendations = mutableListOf<String>()

        if (availableRamMb < totalRamMb * 0.25) {
            recommendations.add(tr("RAM baja ({0} MB libres). Considera congelar o forzar el cierre de apps en segundo plano.", availableRamMb))
        }
        if (freeStorage < 3.0) {
            recommendations.add(tr("Almacenamiento crítico ({0} GB libres). Desinstala apps grandes o limpia caché.", "%.1f".format(freeStorage)))
        }
        if (apps.isNotEmpty()) {
            recommendations.add(tr("Apps grandes detectadas. Revisa las de mayor tamaño y desinstala las que no uses."))
        }
        recommendations.add(tr("Usa la sección Debloat para desactivar bloatware del sistema de forma segura."))
        recommendations.add(tr("Congelar apps (pm disable-user) reduce consumo de batería y RAM sin desinstalar."))
        recommendations.add(tr("Dormir apps agresivamente con 'app standby' o force-stop ayuda en dispositivos con poca RAM."))

        return Report(
            totalRamMb = totalRamMb,
            availableRamMb = availableRamMb,
            storageTotalGb = totalStorage,
            storageFreeGb = freeStorage,
            heavyApps = apps,
            recommendations = recommendations
        )
    }

    private fun displayReport(report: Report) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val theme = ThemeManager.get(ctx)

        fun addCard(title: String, body: String) {
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = theme.buildCardDrawable(density)
                setPadding((16 * density).toInt(), (14 * density).toInt(), (16 * density).toInt(), (14 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).also { it.bottomMargin = (10 * density).toInt() }
            }
            card.addView(TextView(ctx).apply {
                text = title
                setTextColor(theme.textPrimary)
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            card.addView(TextView(ctx).apply {
                text = body
                setTextColor(theme.textSecondary)
                textSize = 13f
                setPadding(0, (6 * density).toInt(), 0, 0)
            })
            resultsContainer.addView(card)
        }

        val ramUsedPct = if (report.totalRamMb > 0) {
            ((report.totalRamMb - report.availableRamMb) * 100 / report.totalRamMb)
        } else 0

        addCard(
            tr("Memoria RAM"),
            tr("Total: {0} MB\nDisponible: {1} MB\nUso aproximado: {2}%", report.totalRamMb, report.availableRamMb, ramUsedPct)
        )

        addCard(
            tr("Almacenamiento interno"),
            tr("Total: {0} GB\nLibre: {1} GB", "%.1f".format(report.storageTotalGb), "%.1f".format(report.storageFreeGb))
        )

        if (report.heavyApps.isNotEmpty()) {
            val list = report.heavyApps.joinToString("\n") { tr("• {0} (~{1} MB)", it.first, it.second) }
            addCard(tr("Apps de usuario más pesadas (APK)"), list)
        }

        val recs = report.recommendations.joinToString("\n\n") { "→ ${it}" }
        addCard(tr("Recomendaciones"), recs)
    }
}
