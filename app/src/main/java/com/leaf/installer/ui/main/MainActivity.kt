package com.leaf.installer.ui.main

import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.WindowInsetsCompat
import android.view.animation.DecelerateInterpolator
import androidx.lifecycle.lifecycleScope
import com.leaf.installer.data.privilege.PrivilegeHolder
import com.leaf.installer.premium.PremiumManager
import com.leaf.installer.ui.settings.ThemeSettingsFragment
import com.leaf.installer.util.Anim
import com.leaf.installer.util.I18n
import com.leaf.installer.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.leaf.installer.R
import com.leaf.installer.databinding.ActivityMainBinding
import com.leaf.installer.ui.apps.AppsHubFragment
import com.leaf.installer.ui.common.GlassStyler
import com.leaf.installer.ui.common.LiquidGlass
import com.leaf.installer.ui.debloat.DebloatFragment
import com.leaf.installer.ui.glass.GlassBackdrop
import com.leaf.installer.ui.glass.GlassDropTracker
import com.leaf.installer.ui.glass.GlassScene
import com.leaf.installer.ui.home.HomeFragment
import com.leaf.installer.ui.theme.ThemeManager
import rikka.shizuku.Shizuku

/**
 * Actividad principal v1.0.
 * Alcance: Instalador + Debloater + File manager básico + Shizuku.
 * Bóveda y ADB propio quedan fuera (v1.1).
 */
class MainActivity : AppCompatActivity() {

    private companion object {
        const val KEY_TAB = "tab"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var dropTracker: GlassDropTracker
    private lateinit var menu: SettingsMenu
    private var lastContentTab = 0
    private var navInset = 0
    private var topInset = 0
    private var landscape = false
    private var navOnRight = true

    // Cierra primero el menú de ajustes (y su README) con el botón atrás
    private val menuBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (::menu.isInitialized) menu.handleBack()
        }
    }

    private val pickPremiumKey = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) installPremiumKey(uri)
    }

    // Observa los toques (sin consumirlos) para soltar la gota de líquido en el panel tocado
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (::dropTracker.isInitialized) dropTracker.onTouch(window.decorView, ev)
        return super.dispatchTouchEvent(ev)
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            refreshHome()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setupTranslucentGlassWindow()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Cada pantalla que se abre: sus botones se vuelven gelatina con los colores del tema
        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(
                    fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?
                ) {
                    val cfg = ThemeManager.get(this@MainActivity)
                    I18n.translateViews(v)
                    LiquidGlass.glassify(v, cfg)
                    LiquidGlass.retintButtons(v, cfg)
                    GlassStyler.restyle(v, cfg)
                    GlassStyler.padForBar(v, barPadding(), barSide())
                    GlassStyler.padForTop(v, topInset)
                    enterAnimation(v)
                }
            },
            true
        )
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)

        binding.root.viewTreeObserver.addOnGlobalLayoutListener { applyInsets() }
        binding.root.post { applyInsets(); applyOrientationLayout() }
        dropTracker = GlassDropTracker(android.view.ViewConfiguration.get(this).scaledTouchSlop)
        binding.root.post { com.leaf.installer.util.CrashLogger.showPendingReport(this) }
        GlassScene.attachContent(binding.fragmentContainer)
        binding.bottomNav.setTabs(
            listOf(tr("Inicio"), tr("Debloat"), tr("Apps"), tr("Ajustes")),
            listOf(
                androidx.core.content.ContextCompat.getDrawable(this, R.drawable.ic_tab_home),
                androidx.core.content.ContextCompat.getDrawable(this, R.drawable.ic_tab_debloat),
                androidx.core.content.ContextCompat.getDrawable(this, R.drawable.ic_tab_apps),
                androidx.core.content.ContextCompat.getDrawable(this, R.drawable.ic_tab_settings)
            )
        )
        menu = SettingsMenu(
            activity = this,
            blurTargets = { listOf(binding.liquidBackdrop, binding.fragmentContainer, binding.bottomNav) },
            onPickPremiumKey = { pickPremiumKey.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")) },
            onOpenTheme = {
                supportFragmentManager.beginTransaction()
                    .replace(R.id.fragmentContainer, ThemeSettingsFragment())
                    .addToBackStack(null)
                    .commit()
            },
            onClosed = {
                menuBack.isEnabled = false
                binding.bottomNav.select(lastContentTab, animate = true)
                applyBackgroundBlurOnly()
            }
        )
        // Atrás: cierra la subpantalla; si no hay, vuelve a Inicio; y desde Inicio sale.
        // Se registra antes que menuBack para que el menú de ajustes tenga prioridad.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    supportFragmentManager.backStackEntryCount > 0 ->
                        supportFragmentManager.popBackStack()
                    lastContentTab != 0 -> {
                        lastContentTab = 0
                        openFragment(HomeFragment())
                        binding.bottomNav.select(0, animate = true)
                    }
                    else -> finish()
                }
            }
        })
        onBackPressedDispatcher.addCallback(this, menuBack)
        applyThemeToChrome()

        if (savedInstanceState == null) openFragment(HomeFragment())
        lastContentTab = (savedInstanceState?.getInt(KEY_TAB) ?: 0).takeIf { it in 0..2 } ?: 0
        binding.bottomNav.select(lastContentTab, animate = false)

        binding.bottomNav.onTabSelected = { index ->
            if (index == 3) {
                openSettings()
            } else {
                lastContentTab = index
                val frag: Fragment = when (index) {
                    0 -> HomeFragment()
                    1 -> DebloatFragment()
                    else -> AppsHubFragment()
                }
                openFragment(frag)
            }
        }

        // Primer arranque: idioma y README (después de colocar los insets)
        if (!com.leaf.installer.util.AppPrefs.firstRunDone(this)) {
            binding.root.post { FirstRunOverlay(this).show() }
        }

        // Tras cambiar de idioma la pantalla se recrea y el menú vuelve a abrirse solo
        if (SettingsMenu.reopenAfterRecreate) {
            SettingsMenu.reopenAfterRecreate = false
            binding.root.post {
                binding.bottomNav.select(3, animate = false)
                openSettings(animated = false)
            }
        }
    }

    /** Espacio que deben dejar libre las listas al final: la barra flotante + la barra del sistema.
     * En horizontal la barra está a un lado, así que el hueco se mide en ancho, no en alto. */
    private fun barPadding(): Int =
        ((if (landscape) 96 else 104) * resources.displayMetrics.density).toInt() + navInset

    private fun barSide(): Int = when {
        !landscape -> android.view.Gravity.BOTTOM
        navOnRight -> android.view.Gravity.RIGHT
        else -> android.view.Gravity.LEFT
    }

    /**
     * La barra flotante sigue a la barra de navegación REAL del sistema (3 botones, gestos…):
     * se lee de los insets de la ventana en vez de usar un margen fijo.
     */
    private fun applyInsets() {
        val raw = window.decorView.rootWindowInsets ?: return
        val sys = WindowInsetsCompat.toWindowInsetsCompat(raw)
            .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val bottom = sys.bottom
        topInset = sys.top
        val lp = binding.bottomNav.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val wanted = (12 * resources.displayMetrics.density).toInt() + bottom
        // En horizontal, el fondo llega a los bordes pero la barra y el contenido esquivan
        // la cámara y la navegación del sistema
        val side = (8 * resources.displayMetrics.density).toInt()
        val wantedLeft = if (landscape && !navOnRight) side + sys.left else 0
        val wantedRight = if (landscape && navOnRight) side + sys.right else 0
        val padLeft = if (landscape && navOnRight) sys.left else 0
        val padRight = if (landscape && !navOnRight) sys.right else 0
        val c = binding.fragmentContainer
        if (c.paddingLeft != padLeft || c.paddingRight != padRight) c.setPadding(padLeft, 0, padRight, 0)
        if (lp.bottomMargin != wanted || lp.leftMargin != wantedLeft || lp.rightMargin != wantedRight) {
            lp.bottomMargin = wanted
            lp.leftMargin = wantedLeft
            lp.rightMargin = wantedRight
            binding.bottomNav.layoutParams = lp
        }
        if (bottom != navInset) {
            navInset = bottom
            GlassStyler.padForBar(binding.fragmentContainer, barPadding(), barSide())
        }
        // La pantalla visible también se reajusta si la cámara o la barra de estado cambian
        // de tamaño (p. ej. al girar el teléfono)
        supportFragmentManager.findFragmentById(R.id.fragmentContainer)?.view?.let {
            GlassStyler.padForTop(it, topInset)
            GlassStyler.padForBar(it, barPadding(), barSide())
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.root.post { applyOrientationLayout(); applyInsets() }
    }

    /**
     * Horizontal: la barra de pestañas pasa a un lateral, en el lado contrario al de la
     * cámara frontal (si el teléfono informa dónde está); sin esa información, a la derecha.
     * Se vuelve a calcular en cada giro, porque la cámara puede quedar a un lado u otro
     * según hacia dónde se gire el teléfono.
     */
    private fun applyOrientationLayout() {
        val wasLandscape = landscape
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        navOnRight = if (!landscape) true else cutoutOnLeftSide() ?: true
        binding.bottomNav.vertical = landscape
        val density = resources.displayMetrics.density
        val cs = androidx.constraintlayout.widget.ConstraintSet()
        cs.clone(binding.rootContainer)
        cs.clear(R.id.bottomNav)
        cs.clear(R.id.fragmentContainer)
        if (landscape) {
            val thickness = (76 * density).toInt()
            cs.constrainWidth(R.id.bottomNav, thickness)
            cs.constrainHeight(R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.MATCH_CONSTRAINT)
            cs.connect(R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.TOP, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.TOP)
            cs.connect(R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.BOTTOM)
            cs.constrainWidth(R.id.fragmentContainer, 0)
            cs.constrainHeight(R.id.fragmentContainer, 0)
            cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.TOP, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.TOP)
            cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.BOTTOM)
            if (navOnRight) {
                cs.connect(R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.RIGHT, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.RIGHT, (8 * density).toInt())
                cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.LEFT, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.LEFT)
                cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.RIGHT, R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.LEFT)
            } else {
                cs.connect(R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.LEFT, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.LEFT, (8 * density).toInt())
                cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.RIGHT, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.RIGHT)
                cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.LEFT, R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.RIGHT)
            }
        } else {
            cs.constrainWidth(R.id.bottomNav, 0)
            cs.constrainHeight(R.id.bottomNav, (84 * density).toInt())
            cs.connect(R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, (12 * density).toInt())
            cs.connect(R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.LEFT, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.LEFT)
            cs.connect(R.id.bottomNav, androidx.constraintlayout.widget.ConstraintSet.RIGHT, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.RIGHT)
            cs.constrainWidth(R.id.fragmentContainer, 0)
            cs.constrainHeight(R.id.fragmentContainer, 0)
            cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.TOP, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.TOP)
            cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.BOTTOM, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.BOTTOM)
            cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.LEFT, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.LEFT)
            cs.connect(R.id.fragmentContainer, androidx.constraintlayout.widget.ConstraintSet.RIGHT, R.id.rootContainer, androidx.constraintlayout.widget.ConstraintSet.RIGHT)
        }
        cs.applyTo(binding.rootContainer)
        if (wasLandscape != landscape) {
            // El relleno lateral/inferior de la pantalla actual se recalcula para el nuevo modo
            supportFragmentManager.findFragmentById(R.id.fragmentContainer)?.view?.let {
                GlassStyler.padForBar(it, barPadding(), barSide())
            }
        }
    }

    /** Lado físico de la cámara frontal en la orientación actual; null si el teléfono no informa. */
    private fun cutoutOnLeftSide(): Boolean? {
        if (Build.VERSION.SDK_INT < 28) return null
        val cutout = window.decorView.rootWindowInsets?.displayCutout ?: return null
        val rects = cutout.boundingRects
        if (rects.isEmpty()) return null
        val screenW = window.decorView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val cx = rects[0].centerX()
        return cx < screenW / 2
    }

    /** Entrada de cada pantalla, con la velocidad elegida (0 = sin animación). */
    private fun enterAnimation(v: View) {
        if (!Anim.enabled) return
        v.alpha = 0f
        v.translationY = 18f * resources.displayMetrics.density
        v.animate()
            .alpha(1f).translationY(0f)
            .setDuration(Anim.ms(300))
            .setInterpolator(DecelerateInterpolator(1.5f))
            .setUpdateListener { GlassScene.contentChanged() }
            .start()
    }

    private fun openSettings(animated: Boolean = true) {
        val bar = binding.bottomNav
        menuBack.isEnabled = true
        menu.open(bar.left + bar.width * 0.9f, bar.top + bar.height / 2f, animated)
    }

    private fun installPremiumKey(uri: Uri) {
        Toast.makeText(this, tr("Preparando la llave Premium…"), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val dir = externalCacheDir ?: cacheDir
            val tmp = File(dir, "leaf_key.apk")
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    val input = contentResolver.openInputStream(uri) ?: error("sin acceso")
                    input.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
                }
            }
            if (copied.isFailure) {
                Toast.makeText(this@MainActivity, tr("No se pudo leer el archivo."), Toast.LENGTH_LONG).show()
                return@launch
            }
            val privilege = PrivilegeHolder.get(this@MainActivity)
            if (privilege.isReady()) {
                val r = withContext(Dispatchers.IO) { privilege.installApk(tmp.absolutePath) }
                withContext(Dispatchers.IO) { tmp.delete() }
                PremiumManager.invalidate()
                menu.refreshPremium()
                Toast.makeText(
                    this@MainActivity,
                    if (r.isSuccess && PremiumManager.isPremium(this@MainActivity)) {
                        tr("Llave instalada. Premium activado.")
                    } else if (r.isSuccess) {
                        tr("La llave no es válida para esta copia de Leaf.")
                    } else tr("No se pudo instalar: {0}", r.exceptionOrNull()?.message),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                withContext(Dispatchers.IO) { tmp.delete() }
                Toast.makeText(
                    this@MainActivity,
                    tr("Shizuku no está listo. Actívalo desde Inicio."),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, lastContentTab)
    }

    override fun onResume() {
        super.onResume()
        GlassScene.start(this)
        if (::menu.isInitialized && menu.isOpen) menu.refreshPremium()
    }

    override fun onPause() {
        GlassScene.stop()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        refreshHome()
    }

    fun refreshHome() {
        supportFragmentManager.fragments.filterIsInstance<HomeFragment>().forEach { it.refreshStatus() }
    }

    private fun openFragment(fragment: Fragment) {
        // Al cambiar de pestaña se descartan las subpantallas apiladas (tema, análisis).
        // Si no, "atrás" las deshacía después y Inicio aparecía encima de la pestaña actual.
        supportFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }

    private fun setupTranslucentGlassWindow() {
        window.setFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        )
        // Pantalla completa de verdad: también bajo la cámara y las barras del sistema
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        applyBackgroundBlurOnly()
    }

    private fun applyBackgroundBlurOnly() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val theme = ThemeManager.get(this)
        val radius = theme.blurRadiusPx.coerceIn(0, 80)
        try {
            window.setBackgroundBlurRadius(radius)
            window.attributes = window.attributes.apply {
                blurBehindRadius = 0
            }
        } catch (_: Exception) {
            // Algunos OEM no implementan background blur
        }
    }

    fun applyThemeToChrome() {
        val theme = ThemeManager.get(this)
        GlassBackdrop.enabled = theme.liquidBackdrop
        GlassBackdrop.setTheme(theme)
        // Con fondo líquido, el tinte lo pinta el propio fondo; sin él (Cristal) la ventana usa el
        // tinte del tema, que en Cristal es totalmente transparente.
        binding.rootContainer.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(
                if (theme.liquidBackdrop) android.graphics.Color.TRANSPARENT else theme.windowTintColor
            )
        )
        binding.bottomNav.applyTheme(theme)
        binding.liquidBackdrop.invalidate()
        LiquidGlass.reglass(binding.fragmentContainer, theme)
        LiquidGlass.retintButtons(binding.fragmentContainer, theme)
        GlassStyler.restyle(binding.fragmentContainer, theme)
        applyBackgroundBlurOnly()
        GlassScene.refresh()
    }

    fun requestShizukuIfNeeded() {
        try {
            if (Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
            ) {
                Shizuku.requestPermission(1001)
            }
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        if (::menu.isInitialized) menu.dismissNow()
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
    }
}
