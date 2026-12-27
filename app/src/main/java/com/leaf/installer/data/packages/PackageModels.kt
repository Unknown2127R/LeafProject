package com.leaf.installer.data.packages

/**
 * Modelo de paquete para Debloat / Freeze.
 * enabled: null = desconocido, true/false según pm.
 */
data class AppPackage(
    val packageName: String,
    val isSystem: Boolean,
    val enabled: Boolean?,
    val label: String? = null
) {
    val displayName: String
        get() = label?.takeIf { it.isNotBlank() } ?: packageName

    val stateLabel: String
        get() = when (enabled) {
            true -> "activo"
            false -> "deshabilitado"
            null -> "—"
        }
}

/**
 * Niveles de congelado, de menos a más agresivo, más las acciones para revertirlos.
 */
enum class FreezeLevel(val title: String, val description: String) {
    FORCE_STOP(
        "Nivel 1 · Detener (force-stop)",
        "Cierra el proceso ahora. La app sigue instalada y puede volver a arrancar al abrirla o por otra app."
    ),
    RESTRICT_BG(
        "Nivel 2 · Restringir segundo plano",
        "Le prohíbe correr en segundo plano (appops). Se abre normal, pero no gasta batería ni datos cuando no la usas."
    ),
    SUSPEND(
        "Nivel 3 · Suspender",
        "pm suspend: el icono se ve gris, no se puede abrir y no manda notificaciones. Los datos se conservan."
    ),
    DISABLE_USER(
        "Nivel 4 · Deshabilitar",
        "pm disable-user: la app no arranca ni responde a otras apps. En Android 17/OEM a veces está bloqueado; se intenta Suspender como fallback."
    ),
    HIDE(
        "Nivel 5 · Ocultar (el más agresivo)",
        "pm hide: el sistema la trata como no instalada para el usuario. Si falla, se intenta disable-user."
    ),
    ALLOW_BG(
        "↩ Permitir segundo plano",
        "Quita la restricción del nivel 2."
    ),
    UNSUSPEND(
        "↩ Quitar suspensión",
        "Revierte el nivel 3."
    ),
    ENABLE(
        "↩ Habilitar",
        "Reactiva un paquete deshabilitado (revierte el nivel 4)."
    ),
    UNHIDE(
        "↩ Mostrar",
        "pm unhide: revierte el nivel 5."
    );

    companion object {
        /** Orden en que se muestran en el menú Congelar. */
        val menuOrder: List<FreezeLevel> = listOf(
            FORCE_STOP, RESTRICT_BG, SUSPEND, DISABLE_USER, HIDE,
            ALLOW_BG, UNSUSPEND, ENABLE, UNHIDE
        )
    }
}

enum class DebloatAction(val title: String, val description: String) {
    DISABLE("Deshabilitar", "pm disable-user — reversible"),
    ENABLE("Habilitar", "Reactiva el paquete"),
    UNINSTALL_USER(
        "Desinstalar (usuario 0)",
        "pm uninstall -k --user 0. En Android 17 (system) hace fallback a disable-user / hide"
    ),
    REINSTALL("Reinstalar (install-existing)", "pm install-existing — restaura tras uninstall de usuario")
}
