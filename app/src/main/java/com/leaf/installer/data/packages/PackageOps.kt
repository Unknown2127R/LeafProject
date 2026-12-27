package com.leaf.installer.data.packages

import com.leaf.installer.util.tr
import com.leaf.installer.data.privilege.ConnectionLostException
import com.leaf.installer.data.privilege.PrivilegeManager
import com.leaf.installer.data.privilege.ShellException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Operaciones de paquetes vía ADB/Shizuku.
 *
 * Android 17:
 * - Google bloqueó `pm uninstall --user 0` para apps de sistema ("only root can delete...").
 * - En algunos OEM también bloquean `pm disable-user`.
 * - Estrategia: intentar uninstall → si falla por Android 17, fallback a disable-user → hide.
 * - Congelar tiene fallbacks por nivel (disable→suspend, hide→disable, suspend→force-stop+appops).
 *
 * - ensureReady(): exige Shizuku listo.
 * - shellWithRetry(): reintenta SOLO si el canal murió.
 * - runChecked(): detecta fallos con exit 0 y traduce errores (incl. Android 17).
 * - verificación post-acción con coincidencia EXACTA de paquete.
 */
class PackageOps(private val privilege: PrivilegeManager) {

    companion object {
        private val PKG_REGEX = Regex("^[A-Za-z0-9_.]+$")
        private const val MAX_ATTEMPTS = 3
    }

    enum class ListType { SYSTEM, THIRD_PARTY, ALL }

    private fun isValidPackage(pkg: String): Boolean =
        pkg.isNotBlank() && PKG_REGEX.matches(pkg)

    /** "package:com.x\npackage:com.y" → [com.x, com.y] */
    private fun parsePackages(output: String?): List<String> =
        output.orEmpty()
            .lines()
            .map { it.trim().removePrefix("package:").trim() }
            .filter { it.isNotEmpty() && PKG_REGEX.matches(it) }

    /** Coincidencia exacta (evita que com.foo coincida con com.foo.bar). */
    private fun containsExact(output: String?, pkg: String): Boolean =
        parsePackages(output).contains(pkg)

    /** Si no hay backend listo, informa que hace falta Shizuku. */
    suspend fun ensureReady(): Result<Unit> {
        if (privilege.isReady()) return Result.success(Unit)
        return Result.failure(
            IllegalStateException(tr("Shizuku no está listo. Actívalo desde Inicio."))
        )
    }

    private suspend fun shellWithRetry(command: String): Result<String> {
        var last: Throwable? = null
        for (attempt in 0 until MAX_ATTEMPTS) {
            val ready: Result<Unit> = ensureReady()
            if (ready.isFailure) {
                // Sin conexión posible: reintentar solo repetiría la espera
                return Result.failure<String>(
                    ready.exceptionOrNull() ?: IllegalStateException(tr("Sin privilegios"))
                )
            }
            val r: Result<String> = privilege.executeShell(command)
            if (r.isSuccess) return r
            val e: Throwable? = r.exceptionOrNull()
            if (e !is ConnectionLostException) return r // el comando falló de verdad
            last = e
            if (attempt < MAX_ATTEMPTS - 1) delay(400L * (attempt + 1))
        }
        return Result.failure<String>(
            last ?: Exception(tr("Fallo de conexión ADB tras {0} intentos", MAX_ATTEMPTS))
        )
    }

    // ------------------------------------------------------------------ errores

    /** Fallos que `pm`/`cmd` imprimen aunque salgan con código 0. */
    private fun looksLikeFailure(out: String): Boolean {
        val t = out.trimStart()
        return t.startsWith("Failure") ||
            t.startsWith("Error:") ||
            t.startsWith("Exception occurred") ||
            t.startsWith("Unknown package") ||
            t.contains("java.lang.SecurityException")
    }

    /** Traduce la salida cruda de pm a algo que el usuario pueda entender y usar. */
    private fun explain(raw: String): String {
        val t = raw.trim()
        return when {
            // Android 17+: Google bloqueó pm uninstall de apps de sistema sin root
            t.contains("only root can delete system app", ignoreCase = true) ||
                t.contains("only root can delete system app for a particular user", ignoreCase = true) ->
                tr("Android 17 bloqueó pm uninstall para apps de sistema (solo root). ") +
                    tr("Se intentará deshabilitar (pm disable-user) como alternativa de debloat.")
            t.contains("Cannot disable system packages", ignoreCase = true) ||
                t.contains("cannot disable", ignoreCase = true) && t.contains("system", ignoreCase = true) ->
                tr("Este fabricante/Android 17 no permite deshabilitar apps de sistema vía pm. ") +
                    tr("Prueba Suspender, Ocultar o Force-stop.")
            t.contains("Shell cannot change component state", ignoreCase = true) ->
                tr("Android no deja que el shell deshabilite esta app (la protege el sistema). ") +
                    tr("Prueba Suspender, Ocultar o Force-stop.")
            t.contains("DELETE_FAILED_DEVICE_POLICY_MANAGER", ignoreCase = true) ->
                tr("La protege una política del dispositivo (administrador). No se puede quitar.")
            t.contains("DELETE_FAILED_USER_RESTRICTED", ignoreCase = true) ->
                tr("Hay una restricción de usuario que impide desinstalarla.")
            t.contains("DELETE_FAILED_INTERNAL_ERROR", ignoreCase = true) ->
                tr("El sistema rechazó la desinstalación. Prueba Congelar (Suspender/Ocultar) en vez de desinstalar.")
            t.contains("not installed for", ignoreCase = true) ->
                tr("La app ya no está instalada para el usuario 0.")
            t.contains("Unknown package", ignoreCase = true) ->
                tr("El sistema no reconoce ese paquete.")
            else -> {
                val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val pick = if (lines.size > 1 && lines[0].startsWith("Exception occurred")) lines[1] else lines.firstOrNull()
                (pick ?: tr("Error desconocido")).take(240)
            }
        }
    }

    /** shellWithRetry + detección de fallos con exit 0 + mensajes traducidos. */
    private suspend fun runChecked(command: String): Result<String> {
        val r: Result<String> = shellWithRetry(command)
        val err: Throwable? = r.exceptionOrNull()
        if (err != null) {
            return if (err is ShellException) {
                Result.failure<String>(Exception(tr("{0} (código {1})", explain(err.output.ifBlank { err.message.orEmpty() }), err.exitCode)))
            } else {
                Result.failure<String>(Exception(err.message?.ifBlank { null } ?: tr("Fallo de conexión ADB")))
            }
        }
        val out: String = r.getOrNull().orEmpty()
        if (looksLikeFailure(out)) return Result.failure<String>(Exception(explain(out)))
        return Result.success(out)
    }

    // ------------------------------------------------------------------ listado

    /**
     * Lista paquetes. Estado enabled/disabled cruzando con pm list packages -d / -e.
     * isSystem es real también en ALL (se cruza con pm list packages -s).
     */
    suspend fun listPackages(type: ListType): Result<List<AppPackage>> =
        withContext<Result<List<AppPackage>>>(Dispatchers.IO) {
            val ready: Result<Unit> = ensureReady()
            if (ready.isFailure) {
                return@withContext Result.failure<List<AppPackage>>(
                    ready.exceptionOrNull() ?: IllegalStateException(tr("Sin privilegios"))
                )
            }

            val listCmd: String = when (type) {
                ListType.SYSTEM -> "pm list packages -s"
                ListType.THIRD_PARTY -> "pm list packages -3"
                ListType.ALL -> "pm list packages"
            }
            val listed: Result<String> = shellWithRetry(listCmd)
            if (listed.isFailure) {
                return@withContext Result.failure<List<AppPackage>>(
                    listed.exceptionOrNull() ?: Exception(tr("No se pudo listar paquetes"))
                )
            }
            val packages: List<String> = parsePackages(listed.getOrNull()).distinct().sorted()

            // Estados (best-effort; si fallan, enabled = null)
            val disabled: Set<String> =
                parsePackages(shellWithRetry("pm list packages -d").getOrNull()).toSet()
            val enabledSet: Set<String>? =
                shellWithRetry("pm list packages -e").getOrNull()?.let { parsePackages(it).toSet() }

            val systemSet: Set<String> = when (type) {
                ListType.SYSTEM -> packages.toSet()
                ListType.THIRD_PARTY -> emptySet()
                ListType.ALL ->
                    parsePackages(shellWithRetry("pm list packages -s").getOrNull()).toSet()
            }

            val list: List<AppPackage> = packages.map { pkg ->
                val en: Boolean? = when {
                    pkg in disabled -> false
                    enabledSet != null && pkg in enabledSet -> true
                    enabledSet != null -> false
                    else -> null
                }
                AppPackage(packageName = pkg, isSystem = pkg in systemSet, enabled = en)
            }
            Result.success(list)
        }

    // ------------------------------------------------------------------ debloat

    suspend fun applyDebloat(pkg: String, action: DebloatAction): Result<String> =
        withContext<Result<String>>(Dispatchers.IO) {
            if (!isValidPackage(pkg)) {
                return@withContext Result.failure<String>(
                    IllegalArgumentException(tr("Nombre de paquete inválido"))
                )
            }
            val ready: Result<Unit> = ensureReady()
            if (ready.isFailure) {
                return@withContext Result.failure<String>(
                    ready.exceptionOrNull() ?: IllegalStateException(tr("Sin privilegios"))
                )
            }
            when (action) {
                DebloatAction.DISABLE -> disablePackage(pkg)
                DebloatAction.ENABLE -> enablePackage(pkg)
                DebloatAction.UNINSTALL_USER -> uninstallForUser(pkg)
                DebloatAction.REINSTALL -> reinstallForUser(pkg)
            }
        }

    private suspend fun disablePackage(pkg: String): Result<String> {
        val r: Result<String> = runChecked("pm disable-user --user 0 ${pkg}")
        if (r.isFailure) {
            val err = r.exceptionOrNull()?.message.orEmpty()
            // En algunos OEM Android 17 el disable-user también está bloqueado
            if (err.contains("Cannot disable", ignoreCase = true) ||
                err.contains("Shell cannot change", ignoreCase = true)
            ) {
                return Result.failure(
                    Exception(
                        "pm disable-user bloqueado en este dispositivo (Android 17/OEM). " +
                            tr("Usa Congelar → Suspender u Ocultar.")
                    )
                )
            }
            return Result.failure(r.exceptionOrNull() ?: Exception(tr("Fallo disable-user")))
        }
        val raw: String = r.getOrNull().orEmpty()
        val d: String? = shellWithRetry("pm list packages -d ${pkg}").getOrNull()
        return if (containsExact(d, pkg) || raw.contains("disabled", ignoreCase = true) || raw.isBlank()) {
            Result.success(tr("Deshabilitado: {0}", pkg))
        } else {
            Result.failure(Exception(tr("El sistema no aplicó el cambio. {0}", raw.ifBlank { tr("Sin respuesta de pm.") })))
        }
    }

    private suspend fun enablePackage(pkg: String): Result<String> {
        val r: Result<String> = runChecked("pm enable --user 0 ${pkg}")
        val raw: String = r.getOrElse { return Result.failure<String>(it) }
        val e: String? = shellWithRetry("pm list packages -e ${pkg}").getOrNull()
        return if (containsExact(e, pkg) || raw.contains("enabled", ignoreCase = true)) {
            Result.success(tr("Habilitado: {0}", pkg))
        } else {
            Result.failure<String>(Exception(tr("El sistema no aplicó el cambio. {0}", raw.ifBlank { tr("Sin respuesta de pm.") })))
        }
    }

    private suspend fun uninstallForUser(pkg: String): Result<String> {
        // 1) Intento clásico (funciona pre-Android 17 y en apps de usuario)
        val r: Result<String> = runChecked("pm uninstall -k --user 0 ${pkg}")
        if (r.isSuccess) {
            val raw: String = r.getOrNull().orEmpty()
            if (raw.contains("Success", ignoreCase = true) || raw.isBlank()) {
                val still: String? = shellWithRetry("pm list packages --user 0 ${pkg}").getOrNull()
                return if (!containsExact(still, pkg)) {
                    Result.success(tr("Desinstalado para usuario 0: {0}", pkg))
                } else {
                    Result.success(
                        tr("Se ejecutó, pero {0} sigue instalada (posible update de app de sistema): ", pkg) +
                            tr("vuelve a desinstalar para quitar la versión base.")
                    )
                }
            }
        }

        val errMsg: String = r.exceptionOrNull()?.message.orEmpty()
        val isAndroid17Block: Boolean =
            errMsg.contains("only root can delete system app", ignoreCase = true) ||
                errMsg.contains("only root can delete", ignoreCase = true)

        // 2) Android 17+: pm uninstall bloqueado para system apps.
        //    Fallback = disable-user (mismo efecto práctico de debloat, reversible).
        //    Esto imita el resultado de Canta cuando el shell pm falla.
        if (isAndroid17Block) {
            val disableResult: Result<String> = disablePackage(pkg)
            return if (disableResult.isSuccess) {
                Result.success(
                    tr("Android 17 bloqueó uninstall; deshabilitada como debloat: {0} ", pkg) +
                        tr("(usa Habilitar o Reinstalar para revertir)")
                )
            } else {
                // Último recurso: hide (también reversible con unhide)
                val hideR: Result<String> = runChecked("pm hide --user 0 ${pkg}")
                if (hideR.isSuccess) {
                    Result.success(
                        tr("Android 17 bloqueó uninstall y disable; ocultada (hide): {0}. ", pkg) +
                            tr("Usa «Mostrar» (unhide) para revertir.")
                    )
                } else {
                    Result.failure(
                        Exception(
                            tr("Android 17 bloqueó uninstall de system apps. ") +
                                tr("Disable y Hide también fallaron. ") +
                                tr("Prueba Congelar → Suspender o Force-stop. ") +
                                tr("Detalle: {0}", disableResult.exceptionOrNull()?.message ?: errMsg)
                        )
                    )
                }
            }
        }

        // Otros errores: devolver el explicado
        return Result.failure(Exception(explain(errMsg.ifBlank { r.exceptionOrNull()?.message.orEmpty() })))
    }

    /**
     * Restaura una app quitada. Primero `pm unhide` (por si la escondió "Ocultar", que la hace
     * aparecer como eliminada) y después `pm install-existing`; vale cualquiera de las dos.
     */
    private suspend fun reinstallForUser(pkg: String): Result<String> {
        shellWithRetry("pm unhide --user 0 ${pkg}")
        val r: Result<String> = runChecked("pm install-existing --user 0 ${pkg}")
        val still: String? = shellWithRetry("pm list packages --user 0 ${pkg}").getOrNull()
        if (containsExact(still, pkg)) return Result.success(tr("Reinstalado: {0}", pkg))
        return if (r.isFailure) {
            Result.failure<String>(r.exceptionOrNull() ?: Exception(tr("No se pudo reinstalar {0}", pkg)))
        } else {
            Result.failure<String>(Exception(tr("El sistema dijo OK pero {0} no aparece instalada.", pkg)))
        }
    }

    // ------------------------------------------------------------------ quitar (secuencia)

    enum class RemoveStage { UNINSTALL, DISABLE, FREEZE }
    enum class StepState { RUNNING, OK, FAILED }
    data class RemoveOutcome(val stage: RemoveStage, val message: String)

    /**
     * Quita una app con la secuencia que funciona en Android 16+ sin root:
     *  1) pm uninstall -k --user 0  (si la app es de sistema, suele estar bloqueado)
     *  2) si falla: pm disable-user
     *  3) si también falla: congelar en suave para que no gaste RAM
     *     (restringir segundo plano + standby restringido + suspender + force-stop)
     * [onStep] avisa de cada paso para poder mostrarlo en pantalla.
     */
    suspend fun removeSmart(
        pkg: String,
        onStep: (RemoveStage, StepState) -> Unit = { _, _ -> }
    ): Result<RemoveOutcome> = withContext<Result<RemoveOutcome>>(Dispatchers.IO) {
        if (!isValidPackage(pkg)) {
            return@withContext Result.failure<RemoveOutcome>(IllegalArgumentException(tr("Nombre de paquete inválido")))
        }
        val ready: Result<Unit> = ensureReady()
        if (ready.isFailure) {
            return@withContext Result.failure<RemoveOutcome>(
                ready.exceptionOrNull() ?: IllegalStateException(tr("Sin privilegios"))
            )
        }

        // 1) Desinstalar para el usuario 0 (hasta dos pasadas: una app de sistema actualizada
        //    primero pierde la actualización y en la segunda pierde la versión base)
        onStep(RemoveStage.UNINSTALL, StepState.RUNNING)
        var uninstallError = ""
        for (pass in 0 until 2) {
            val r: Result<String> = runChecked("pm uninstall -k --user 0 ${pkg}")
            if (r.isFailure) {
                uninstallError = r.exceptionOrNull()?.message.orEmpty()
                break
            }
            val still: String? = shellWithRetry("pm list packages --user 0 ${pkg}").getOrNull()
            if (!containsExact(still, pkg)) {
                onStep(RemoveStage.UNINSTALL, StepState.OK)
                return@withContext Result.success(
                    RemoveOutcome(RemoveStage.UNINSTALL, tr("Desinstalada para el usuario 0: {0}", pkg))
                )
            }
        }
        onStep(RemoveStage.UNINSTALL, StepState.FAILED)

        // 2) Deshabilitar
        onStep(RemoveStage.DISABLE, StepState.RUNNING)
        val disabled: Result<String> = disablePackage(pkg)
        if (disabled.isSuccess) {
            onStep(RemoveStage.DISABLE, StepState.OK)
            return@withContext Result.success(RemoveOutcome(RemoveStage.DISABLE, tr("Deshabilitada: {0}", pkg)))
        }
        onStep(RemoveStage.DISABLE, StepState.FAILED)

        // 3) Congelar en suave
        onStep(RemoveStage.FREEZE, StepState.RUNNING)
        val frozen: Result<String> = softFreeze(pkg)
        if (frozen.isSuccess) {
            onStep(RemoveStage.FREEZE, StepState.OK)
            return@withContext Result.success(RemoveOutcome(RemoveStage.FREEZE, frozen.getOrNull().orEmpty()))
        }
        onStep(RemoveStage.FREEZE, StepState.FAILED)

        Result.failure<RemoveOutcome>(
            Exception(
                tr("Ningún método funcionó. ") +
                    tr("Desinstalar: {0}. ", uninstallError.ifBlank { tr("falló") }) +
                    tr("Deshabilitar: {0}. ", disabled.exceptionOrNull()?.message.orEmpty()) +
                    tr("Congelar: {0}", frozen.exceptionOrNull()?.message.orEmpty())
            )
        )
    }

    /** Congela sin tocar la instalación: la app deja de arrancar y de gastar RAM. */
    suspend fun softFreeze(pkg: String): Result<String> {
        val applied = mutableListOf<String>()
        val bg1 = runChecked("cmd appops set ${pkg} RUN_IN_BACKGROUND ignore").isSuccess
        val bg2 = runChecked("cmd appops set ${pkg} RUN_ANY_IN_BACKGROUND ignore").isSuccess
        if (bg1 || bg2) applied += tr("segundo plano restringido")
        if (runChecked("am set-standby-bucket ${pkg} restricted").isSuccess) applied += tr("standby restringido")
        if (runChecked("pm suspend --user 0 ${pkg}").isSuccess) applied += "suspendida"
        if (runChecked("am force-stop ${pkg}").isSuccess) applied += tr("proceso detenido")
        return if (applied.isNotEmpty()) {
            Result.success(tr("Congelada: {0} ({1})", pkg, applied.joinToString(", ")))
        } else {
            Result.failure(Exception(tr("el sistema rechazó suspender, restringir y detener la app")))
        }
    }

    /** Deshace cualquier congelado o deshabilitado: la app vuelve a funcionar normal. */
    suspend fun restoreApp(pkg: String): Result<String> = withContext<Result<String>>(Dispatchers.IO) {
        if (!isValidPackage(pkg)) {
            return@withContext Result.failure<String>(IllegalArgumentException(tr("Nombre de paquete inválido")))
        }
        val ready: Result<Unit> = ensureReady()
        if (ready.isFailure) {
            return@withContext Result.failure<String>(ready.exceptionOrNull() ?: IllegalStateException(tr("Sin privilegios")))
        }
        var ok = 0
        if (runChecked("pm enable --user 0 ${pkg}").isSuccess) ok++
        if (runChecked("pm unhide --user 0 ${pkg}").isSuccess) ok++
        if (runChecked("pm unsuspend --user 0 ${pkg}").isSuccess) ok++
        if (runChecked("cmd appops set ${pkg} RUN_IN_BACKGROUND allow").isSuccess) ok++
        if (runChecked("cmd appops set ${pkg} RUN_ANY_IN_BACKGROUND allow").isSuccess) ok++
        runChecked("am set-standby-bucket ${pkg} active")
        if (ok > 0) Result.success(tr("Restaurada: {0}", pkg)) else Result.failure(Exception(tr("el sistema no aceptó ninguna orden")))
    }

    // ------------------------------------------------------------------ congelar

    suspend fun applyFreeze(pkg: String, level: FreezeLevel): Result<String> =
        withContext<Result<String>>(Dispatchers.IO) {
            if (!isValidPackage(pkg)) {
                return@withContext Result.failure<String>(
                    IllegalArgumentException(tr("Nombre de paquete inválido"))
                )
            }
            val ready: Result<Unit> = ensureReady()
            if (ready.isFailure) {
                return@withContext Result.failure<String>(
                    ready.exceptionOrNull() ?: IllegalStateException(tr("Sin privilegios"))
                )
            }

            // Comandos por nivel. En Android 17 algunos pm pueden fallar en system apps;
            // se intenta el comando principal y, si aplica, un fallback suave.
            val primaryCmd: String = when (level) {
                FreezeLevel.FORCE_STOP -> "am force-stop ${pkg}"
                FreezeLevel.DISABLE_USER -> "pm disable-user --user 0 ${pkg}"
                FreezeLevel.HIDE -> "pm hide --user 0 ${pkg}"
                FreezeLevel.ENABLE -> "pm enable --user 0 ${pkg}"
                FreezeLevel.UNHIDE -> "pm unhide --user 0 ${pkg}"
                FreezeLevel.SUSPEND -> "pm suspend --user 0 ${pkg}"
                FreezeLevel.UNSUSPEND -> "pm unsuspend --user 0 ${pkg}"
                FreezeLevel.RESTRICT_BG ->
                    "cmd appops set ${pkg} RUN_IN_BACKGROUND ignore && cmd appops set ${pkg} RUN_ANY_IN_BACKGROUND ignore"
                FreezeLevel.ALLOW_BG ->
                    "cmd appops set ${pkg} RUN_IN_BACKGROUND allow && cmd appops set ${pkg} RUN_ANY_IN_BACKGROUND allow"
            }

            var r: Result<String> = runChecked(primaryCmd)

            // Fallbacks específicos para niveles que suelen romperse en Android 17 / OEM
            if (r.isFailure) {
                val err = r.exceptionOrNull()?.message.orEmpty()
                when (level) {
                    FreezeLevel.DISABLE_USER -> {
                        // Si disable-user está bloqueado, intentamos suspend (más suave y suele funcionar)
                        if (err.contains("Cannot disable", ignoreCase = true) ||
                            err.contains("Shell cannot change", ignoreCase = true) ||
                            err.contains("only root", ignoreCase = true)
                        ) {
                            val alt = runChecked("pm suspend --user 0 ${pkg}")
                            if (alt.isSuccess) {
                                return@withContext Result.success(
                                    tr("Disable bloqueado (Android 17/OEM); suspendido en su lugar: {0}", pkg)
                                )
                            }
                        }
                    }
                    FreezeLevel.HIDE -> {
                        // Hide a veces falla; intentamos disable-user como alternativa
                        if (err.contains("Failure", ignoreCase = true) || err.contains("SecurityException", ignoreCase = true)) {
                            val alt = runChecked("pm disable-user --user 0 ${pkg}")
                            if (alt.isSuccess) {
                                return@withContext Result.success(
                                    tr("Hide falló; deshabilitado en su lugar: {0}", pkg)
                                )
                            }
                        }
                    }
                    FreezeLevel.SUSPEND -> {
                        // Suspend puede fallar en algunos OEM; force-stop + restrict bg como fallback
                        if (err.contains("Failure", ignoreCase = true)) {
                            runChecked("am force-stop ${pkg}")
                            val alt = runChecked(
                                "cmd appops set ${pkg} RUN_IN_BACKGROUND ignore && " +
                                    "cmd appops set ${pkg} RUN_ANY_IN_BACKGROUND ignore"
                            )
                            if (alt.isSuccess) {
                                return@withContext Result.success(
                                    tr("Suspend falló; force-stop + segundo plano restringido: {0}", pkg)
                                )
                            }
                        }
                    }
                    else -> { /* sin fallback extra */ }
                }
                return@withContext Result.failure(
                    r.exceptionOrNull() ?: Exception(tr("Fallo al ejecutar {0}", primaryCmd))
                )
            }

            // Verificación post-acción (best-effort) para los niveles que se pueden comprobar
            when (level) {
                FreezeLevel.DISABLE_USER -> {
                    val d = shellWithRetry("pm list packages -d ${pkg}").getOrNull()
                    if (!containsExact(d, pkg)) {
                        // Puede que el list -d no refleje aún; no fallamos si el comando dijo OK
                    }
                }
                FreezeLevel.ENABLE -> {
                    val e = shellWithRetry("pm list packages -e ${pkg}").getOrNull()
                    // best-effort
                }
                FreezeLevel.HIDE -> {
                    // hide hace que desaparezca de pm list packages --user 0
                    val still = shellWithRetry("pm list packages --user 0 ${pkg}").getOrNull()
                    if (containsExact(still, pkg)) {
                        // Algunos firmwares reportan éxito pero no ocultan; no bloqueamos
                    }
                }
                else -> { /* force-stop / appops / suspend no tienen listado fiable inmediato */ }
            }

            val msg: String = when (level) {
                FreezeLevel.FORCE_STOP -> tr("Force-stop aplicado: {0}", pkg)
                FreezeLevel.DISABLE_USER -> tr("Deshabilitado (disable-user): {0}", pkg)
                FreezeLevel.HIDE -> tr("Oculto (hide): {0}", pkg)
                FreezeLevel.ENABLE -> tr("Habilitado: {0}", pkg)
                FreezeLevel.UNHIDE -> tr("Visible de nuevo (unhide): {0}", pkg)
                FreezeLevel.SUSPEND -> tr("Suspendido: {0}", pkg)
                FreezeLevel.UNSUSPEND -> tr("Suspensión quitada: {0}", pkg)
                FreezeLevel.RESTRICT_BG -> tr("Segundo plano restringido: {0}", pkg)
                FreezeLevel.ALLOW_BG -> tr("Segundo plano permitido: {0}", pkg)
            }
            Result.success(msg)
        }
}
