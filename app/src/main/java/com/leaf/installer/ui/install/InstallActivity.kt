package com.leaf.installer.ui.install

import android.content.Intent
import android.content.pm.PackageInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.leaf.installer.data.privilege.BundleInstaller
import com.leaf.installer.data.privilege.PrivilegeHolder
import com.leaf.installer.data.privilege.ShizukuStatus
import com.leaf.installer.ui.theme.ThemeManager
import com.leaf.installer.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File
import java.util.zip.ZipFile

/** Pantalla propia "¿Instalar esta app?" con progreso real. */
open class InstallActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_PATHS = "paths"
    }

    /** Solo las llamadas internas pueden pasar una ruta (y ofrecer borrarla). */
    protected open val allowPath = true

    private var file: File? = null
    private var temporary = false
    private var packageId: String? = null
    private var stopQueue = false

    private val d by lazy { resources.displayMetrics.density }
    private lateinit var icon: ImageView
    private lateinit var heading: TextView
    private lateinit var details: TextView
    private lateinit var detailsScroll: ScrollView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var primary: TextView
    private lateinit var secondary: TextView

    // Durante la instalación no se puede cerrar con "atrás"
    private val block = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = Unit
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        onBackPressedDispatcher.addCallback(this, block)
        val queue = if (allowPath) intent.getStringArrayListExtra(EXTRA_PATHS) else null
        if (queue.isNullOrEmpty()) prepare() else prepareQueue(queue.map { File(it) })
    }

    private fun dp(v: Int) = (v * d).toInt()

    private fun text(sp: Float, color: Int = Color.WHITE) = TextView(this).apply {
        textSize = sp
        setTextColor(color)
        gravity = Gravity.CENTER
    }

    private fun pill(color: Int) = text(16f).apply {
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(12), dp(14), dp(12), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = 1000f
            setColor(color)
            setStroke(dp(1), 0x55FFFFFF)
        }
    }

    private fun buildUi() {
        val cfg = ThemeManager.get(this)
        val root = FrameLayout(this).apply {
            setBackgroundColor(0x66000000)
            fitsSystemWindows = true
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(18))
            background = GradientDrawable().apply {
                cornerRadius = cfg.cornerRadiusDp * d
                setColor(0xF0121217.toInt())
                setStroke(dp(1), 0x44FFFFFF)
            }
        }
        fun add(v: View, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Int = 0) {
            card.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height)
                .apply { topMargin = dp(top) })
        }
        icon = ImageView(this)
        heading = text(20f).apply { typeface = Typeface.DEFAULT_BOLD }
        details = text(13f, 0xFFB4B4BC.toInt())
        status = text(14f)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
        }
        primary = pill((cfg.accentColor and 0x00FFFFFF) or 0x55000000)
        secondary = pill(0x22FFFFFF)
        add(icon, dp(64))
        add(heading, top = 10)
        detailsScroll = ScrollView(this).apply { addView(details) }
        add(detailsScroll, top = 4)
        add(status, top = 14)
        add(progress, top = 8)
        val buttons = LinearLayout(this)
        buttons.addView(secondary, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        buttons.addView(primary, LinearLayout.LayoutParams(0, -2, 1f))
        add(buttons, top = 16)
        root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(12), dp(12), dp(12), dp(12))
        })
        setContentView(root)
    }

    private fun buttons(main: String?, onMain: () -> Unit, other: String = tr("Cerrar"), onOther: () -> Unit = { finish() }) {
        primary.visibility = if (main == null) View.GONE else View.VISIBLE
        primary.text = main
        primary.setOnClickListener { onMain() }
        secondary.visibility = View.VISIBLE
        secondary.text = other
        secondary.setOnClickListener { onOther() }
    }

    private class Info(val pkg: PackageInfo, val label: String, val icon: Drawable)

    private fun prepare() {
        heading.text = tr("Preparando archivo…")
        progress.isIndeterminate = true
        primary.visibility = View.GONE
        secondary.visibility = View.GONE
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) { runCatching { load() }.getOrNull() }
            progress.visibility = View.GONE
            if (info == null) {
                heading.text = tr("No se pudo abrir el archivo")
                buttons(null, {})
            } else {
                show(info)
            }
        }
    }

    /** Obtiene el archivo (copiándolo si llega desde otra app) y lee sus datos. */
    private fun load(): Info {
        val path = if (allowPath) intent.getStringExtra(EXTRA_PATH) else null
        val source = if (path != null) {
            File(path)
        } else {
            val uri = intent.data ?: error("sin datos")
            val copy = File(cacheDir, "incoming_${System.nanoTime()}.pkg")
            file = copy
            temporary = true
            val input = contentResolver.openInputStream(uri) ?: error("sin acceso")
            input.use { i -> copy.outputStream().use { o -> i.copyTo(o, 128 * 1024) } }
            copy
        }
        file = source
        return describe(source)
    }

    private fun describe(source: File): Info {
        var apk = source
        val extracted = File(cacheDir, "info_${System.nanoTime()}.apk")
        try {
            if (BundleInstaller.isBundle(source.path)) {
                ZipFile(source).use { zip ->
                    val entry = BundleInstaller.mainApk(zip) ?: error("sin APK base")
                    zip.getInputStream(entry).use { i -> extracted.outputStream().use { i.copyTo(it) } }
                }
                apk = extracted
            }
            val pm = packageManager
            val pkg = pm.getPackageArchiveInfo(apk.path, 0) ?: error("paquete no válido")
            val app = pkg.applicationInfo ?: error("paquete no válido")
            app.sourceDir = apk.path
            app.publicSourceDir = apk.path
            return Info(pkg, app.loadLabel(pm).toString(), app.loadIcon(pm))
        } finally {
            extracted.delete()
        }
    }

    private fun show(info: Info) {
        val pkg = info.pkg
        packageId = pkg.packageName
        val old = runCatching { packageManager.getPackageInfo(pkg.packageName, 0) }.getOrNull()
        icon.setImageDrawable(info.icon)
        heading.text = info.label
        val size = android.text.format.Formatter.formatShortFileSize(this, file?.length() ?: 0L)
        val version = if (old == null) "${pkg.versionName}" else "${old.versionName} → ${pkg.versionName}"
        details.text = "${pkg.packageName}\n$version · $size"
        val action: String
        status.text = when {
            old == null -> {
                action = tr("Instalar")
                tr("¿Quieres instalar esta app?")
            }
            pkg.longVersionCode < old.longVersionCode -> {
                action = tr("Instalar")
                tr("Cuidado: es una versión anterior a la instalada.")
            }
            else -> {
                action = tr("Actualizar")
                tr("¿Quieres actualizar esta app?")
            }
        }
        buttons(action, { install() }, tr("Cancelar"))
    }

    /** Comprueba Shizuku y deja la pantalla en modo "instalando". */
    private fun begin(): Boolean {
        val privilege = PrivilegeHolder.get(this)
        if (!privilege.isReady()) {
            if (privilege.shizukuStatus() == ShizukuStatus.NO_PERMISSION) {
                runCatching { Shizuku.requestPermission(1001) }
            }
            status.text = tr("Shizuku no está listo. Actívalo desde Inicio.")
            return false
        }
        block.isEnabled = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        primary.visibility = View.GONE
        secondary.visibility = View.GONE
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        status.text = tr("Instalando…")
        return true
    }

    private fun end() {
        block.isEnabled = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        progress.visibility = View.GONE
    }

    private fun report(fraction: Float) = runOnUiThread {
        progress.isIndeterminate = fraction < 0f
        if (fraction < 0f) {
            status.text = tr("Android está verificando e instalando…")
        } else {
            progress.progress = (fraction * 100).toInt()
            status.text = tr("Copiando… {0} %", (fraction * 100).toInt())
        }
    }

    private fun install() {
        val source = file ?: return
        if (!begin()) return
        val privilege = PrivilegeHolder.get(this)
        lifecycleScope.launch {
            val result = privilege.installApk(source.absolutePath) { report(it) }
            end()
            result.fold(onSuccess = { done() }, onFailure = { e ->
                status.text = tr("No se pudo instalar: {0}", e.message)
                buttons(tr("Reintentar"), { install() })
            })
        }
    }

    // ---------- Varias apps en fila ----------

    private fun prepareQueue(files: List<File>) {
        heading.text = tr("Preparando archivo…")
        icon.visibility = View.GONE
        progress.isIndeterminate = true
        primary.visibility = View.GONE
        secondary.visibility = View.GONE
        lifecycleScope.launch {
            val all = withContext(Dispatchers.IO) {
                files.map { it to runCatching { describe(it) }.getOrNull() }
            }
            progress.visibility = View.GONE
            val ready = all.mapNotNull { (f, info) -> info?.let { f to it } }
            heading.text = tr("{0} apps en la fila", ready.size)
            details.text = all.joinToString("\n") { (f, info) ->
                if (info == null) "⚠ ${f.name}: " + tr("No se pudo abrir el archivo")
                else "• ${info.label} ${info.pkg.versionName.orEmpty()}" +
                    if (isOlder(info.pkg)) "  ⚠ " + tr("versión anterior") else ""
            }
            details.gravity = Gravity.START
            if (all.size > 6) {
                detailsScroll.layoutParams = detailsScroll.layoutParams.apply { height = dp(200) }
            }
            status.text = tr("Se instalarán una detrás de otra.")
            buttons(
                if (ready.isEmpty()) null else tr("Instalar todo"),
                { installQueue(ready) },
                tr("Cancelar")
            )
        }
    }

    private fun isOlder(pkg: PackageInfo): Boolean {
        val old = runCatching { packageManager.getPackageInfo(pkg.packageName, 0) }.getOrNull()
        return old != null && pkg.longVersionCode < old.longVersionCode
    }

    private fun installQueue(items: List<Pair<File, Info>>) {
        if (!begin()) return
        val privilege = PrivilegeHolder.get(this)
        stopQueue = false
        icon.visibility = View.VISIBLE
        detailsScroll.visibility = View.GONE
        secondary.visibility = View.VISIBLE
        secondary.text = tr("Parar al terminar esta")
        secondary.setOnClickListener {
            stopQueue = true
            secondary.visibility = View.GONE
        }
        lifecycleScope.launch {
            val installed = mutableListOf<File>()
            val failed = mutableListOf<String>()
            for ((index, item) in items.withIndex()) {
                if (stopQueue) break
                val (source, info) = item
                icon.setImageDrawable(info.icon)
                heading.text = "${index + 1}/${items.size} · ${info.label}"
                progress.isIndeterminate = true
                privilege.installApk(source.absolutePath) { report(it) }.fold(
                    onSuccess = { installed.add(source) },
                    onFailure = { failed.add("${info.label}: ${it.message}") }
                )
            }
            end()
            icon.visibility = View.GONE
            heading.text = tr("Instaladas {0} de {1}", installed.size, items.size)
            details.text = failed.joinToString("\n")
            detailsScroll.visibility = if (failed.isEmpty()) View.GONE else View.VISIBLE
            status.text = ""
            if (installed.isEmpty()) {
                buttons(null, {})
            } else {
                buttons(tr("Borrar instaladores"), {
                    installed.forEach { it.delete() }
                    finish()
                })
            }
        }
    }

    private fun done() {
        status.text = tr("Instalado correctamente")
        val launch: Intent? = packageId?.let { packageManager.getLaunchIntentForPackage(it) }
        val source = file
        if (source != null && !temporary && source.exists()) {
            // Se conserva la opción de borrar el instalador
            details.text = source.name
            buttons(launch?.let { tr("Abrir") }, { launch?.let { startActivity(it) }; finish() },
                tr("Borrar instalador"), { source.delete(); finish() })
            status.append("\n" + tr("Pulsa atrás para conservar el instalador."))
        } else {
            buttons(launch?.let { tr("Abrir") }, { launch?.let { startActivity(it) }; finish() })
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (temporary && isFinishing) file?.delete()
    }
}

/** La misma pantalla para "Abrir con…" desde otras apps: nunca acepta rutas directas. */
class OpenPackageActivity : InstallActivity() {
    override val allowPath = false
}
