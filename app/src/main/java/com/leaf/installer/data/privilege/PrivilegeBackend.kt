package com.leaf.installer.data.privilege

import com.leaf.installer.util.tr

/**
 * Backend de privilegios elevado.
 * Toda operación sensible pasa por aquí. Nunca se expone el canal crudo a la UI.
 */
interface PrivilegeBackend {
    val name: String
    fun isReady(): Boolean
    suspend fun executeShell(command: String): Result<String>
    /** [onProgress]: 0..1 = bytes ya enviados; -1 = Android verificando e instalando. */
    suspend fun installApk(localPath: String, onProgress: ((Float) -> Unit)? = null): Result<Unit>
    suspend fun disconnect()
}

/**
 * El comando SÍ llegó al sistema y terminó con error (código de salida distinto de 0).
 * Reintentarlo o probar otro backend daría el mismo resultado, así que no se reintenta.
 * [output] trae lo que imprimió el comando (stdout + stderr mezclados).
 */
class ShellException(
    val exitCode: Int,
    val output: String,
    val command: String
) : Exception(output.trim().ifEmpty { tr("El comando terminó con código {0}", exitCode) })

/**
 * El canal con el sistema murió o no respondió (socket cerrado, timeout, sin conexión).
 * Aquí SÍ tiene sentido reconectar y reintentar, o usar otro backend.
 */
class ConnectionLostException(message: String, cause: Throwable? = null) : Exception(message, cause)
