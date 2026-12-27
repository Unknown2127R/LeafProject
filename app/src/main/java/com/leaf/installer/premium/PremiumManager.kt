package com.leaf.installer.premium

import android.content.Context
import com.leaf.installer.util.tr

/**
 * Premium se desbloquea instalando la APK llave firmada por el desarrollador.
 * No se guarda ningún estado: se comprueba en cada uso, así que editar
 * preferencias no sirve de nada.
 *
 * Premium: color pickers, control de blur y análisis del dispositivo.
 */
object PremiumManager {

    const val KEY_PACKAGE = "com.leaf.installer.key"

    fun isPremium(context: Context): Boolean = Seal.primary(context)

    /** Para las funciones de pago: exige además la segunda comprobación. */
    fun verify(context: Context): Boolean = Seal.primary(context) && Seal.secondary(context)

    /** Ya no hay caché; se mantiene para las pantallas que la llamaban. */
    fun invalidate() = Unit

    fun statusLabel(context: Context): String =
        if (isPremium(context)) tr("Premium activo ✓") else tr("Gratis / sin desbloquear")
}
