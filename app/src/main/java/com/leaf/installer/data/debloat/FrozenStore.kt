package com.leaf.installer.data.debloat

import android.content.Context
import androidx.core.content.edit

/**
 * Apps congeladas "en suave" (suspendidas y sin segundo plano). Android no tiene un listado
 * fiable de eso, así que Leaf recuerda cuáles congeló para mostrarlas en la pestaña
 * Congeladas y poder restaurarlas.
 */
object FrozenStore {
    private const val PREFS = "leaf_frozen"
    private const val KEY = "packages"

    fun all(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty().toSet()

    fun add(context: Context, pkg: String) = update(context) { it + pkg }
    fun remove(context: Context, pkg: String) = update(context) { it - pkg }

    private fun update(context: Context, change: (Set<String>) -> Set<String>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = change(prefs.getStringSet(KEY, emptySet()).orEmpty().toSet())
        prefs.edit { putStringSet(KEY, next) }
    }
}
