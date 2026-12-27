package com.leaf.installer.util

/**
 * Velocidad global de las animaciones, ajustable en Personalizar interfaz.
 *   0  = sin animaciones (todo ocurre al instante)
 *   1  = velocidad normal
 *   10 = diez veces más rápido
 */
object Anim {
    @Volatile
    var speed: Float = 1f

    val enabled: Boolean get() = speed > 0.001f

    /** Duración en ms ya ajustada a la velocidad elegida (0 si las animaciones están apagadas). */
    fun ms(base: Long): Long =
        if (!enabled) 0L else (base / speed).toLong().coerceAtLeast(1L)

    fun ms(base: Int): Long = ms(base.toLong())
}
