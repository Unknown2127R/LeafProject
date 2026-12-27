package com.leaf.installer

import android.app.Application
import com.leaf.installer.util.CrashLogger
import com.leaf.installer.util.I18n

class LeafApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Registro de fallos propio (el IDE no siempre muestra el logcat)
        CrashLogger.install(this)
        I18n.init(this)
        com.leaf.installer.ui.theme.ThemeManager.get(this) // carga también la velocidad de animaciones
    }
}
