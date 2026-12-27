package com.leaf.installer.data.privilege

import com.leaf.installer.util.tr
import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fachada única de privilegios — v1.0.
 *
 * Backend principal: SHIZUKU.
 * ADB propio (libadb / wireless) pospuesto a v1.1 según directivas.
 */
class PrivilegeManager(context: Context) {

    private val appContext = context.applicationContext
    val shizuku = ShizukuBackend(appContext)

    private val mutex = Mutex()

    enum class Mode { SHIZUKU, NONE }

    fun activeMode(): Mode = when {
        shizuku.isReady() -> Mode.SHIZUKU
        else -> Mode.NONE
    }

    fun activeBackend(): PrivilegeBackend? = when (activeMode()) {
        Mode.SHIZUKU -> shizuku
        Mode.NONE -> null
    }

    fun isReady(): Boolean = activeBackend()?.isReady() == true

    fun statusLabel(): String = when (activeMode()) {
        Mode.SHIZUKU -> tr("Shizuku listo")
        Mode.NONE -> tr("Sin privilegios elevados")
    }

    /**
     * Estado detallado de Shizuku para la UI (no instalado / no corriendo / sin permiso / listo).
     */
    fun shizukuStatus(): ShizukuStatus = shizuku.detailedStatus()

    suspend fun executeShell(command: String): Result<String> {
        val backend = activeBackend()
            ?: return Result.failure(ConnectionLostException(tr("Shizuku no está listo")))
        return backend.executeShell(command)
    }

    suspend fun installApk(localPath: String, onProgress: ((Float) -> Unit)? = null): Result<Unit> {
        val backend = activeBackend()
            ?: return Result.failure(ConnectionLostException(tr("Shizuku no está listo")))
        return backend.installApk(localPath, onProgress)
    }

    suspend fun withBackend(block: suspend (PrivilegeBackend) -> Unit) {
        mutex.withLock {
            val backend = activeBackend()
                ?: throw ConnectionLostException(tr("Shizuku no está listo"))
            block(backend)
        }
    }
}

/**
 * Estados claros de Shizuku para guiar al usuario.
 */
enum class ShizukuStatus {
    NOT_INSTALLED,
    NOT_RUNNING,
    NO_PERMISSION,
    READY
}
