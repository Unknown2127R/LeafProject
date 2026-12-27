package com.leaf.installer.util

import android.content.Context
import androidx.core.content.edit

/** Ajustes sencillos de la app (no del tema). */
object AppPrefs {
    const val PREFS = "leaf_app_prefs"
    const val KEY_SHOW_OWN_ADB = "show_own_adb"

    private const val KEY_FIRST_RUN_DONE = "first_run_done"

    fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Muestra la tarjeta de "ADB propio" en Inicio. Apagado por defecto: aún no se puede usar. */
    fun showOwnAdb(context: Context): Boolean = prefs(context).getBoolean(KEY_SHOW_OWN_ADB, false)

    fun setShowOwnAdb(context: Context, value: Boolean) {
        prefs(context).edit { putBoolean(KEY_SHOW_OWN_ADB, value) }
    }

    fun firstRunDone(context: Context): Boolean = prefs(context).getBoolean(KEY_FIRST_RUN_DONE, false)

    fun setFirstRunDone(context: Context) {
        prefs(context).edit { putBoolean(KEY_FIRST_RUN_DONE, true) }
    }
}
