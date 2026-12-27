package com.leaf.installer.data.privilege

import com.leaf.installer.util.tr
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.OutputStream
import java.lang.reflect.Method

/**
 * Backend principal v1.0: Shizuku.
 * Detecta estado (no instalado / no corriendo / sin permiso / listo)
 * y guía al usuario con mensajes claros.
 */
class ShizukuBackend(private val context: Context) : PrivilegeBackend {

    override val name: String = tr("Shizuku")

    @Volatile
    private var newProcessMethod: Method? = null

    private fun resolveNewProcess(): Method? {
        val cached: Method? = newProcessMethod
        if (cached != null) return cached
        return try {
            val m: Method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            m.isAccessible = true
            newProcessMethod = m
            m
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Estado detallado para la UI.
     */
    fun detailedStatus(): ShizukuStatus {
        return try {
            // ¿Está el paquete Shizuku instalado?
            try {
                context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            } catch (_: PackageManager.NameNotFoundException) {
                return ShizukuStatus.NOT_INSTALLED
            }
            if (!Shizuku.pingBinder()) {
                return ShizukuStatus.NOT_RUNNING
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return ShizukuStatus.NO_PERMISSION
            }
            ShizukuStatus.READY
        } catch (e: Exception) {
            // Si el binder no responde o hay error, tratamos como no corriendo
            ShizukuStatus.NOT_RUNNING
        }
    }

    override fun isReady(): Boolean {
        return detailedStatus() == ShizukuStatus.READY
    }

    override suspend fun executeShell(command: String): Result<String> =
        withContext(Dispatchers.IO) {
            runShell(command)
        }

    private fun runShell(command: String): Result<String> {
        if (!isReady()) {
            return Result.failure(ConnectionLostException(tr("Shizuku no listo: {0}", detailedStatus())))
        }
        val method: Method = resolveNewProcess()
            ?: return Result.failure(ConnectionLostException(tr("newProcess inaccesible")))

        val candidates: List<Array<String>> = listOf(
            arrayOf("sh", "-c", command),
            arrayOf("/system/bin/sh", "-c", command)
        )
        var last: Exception? = null
        for (cmd in candidates) {
            try {
                val args: Array<Any?> = arrayOf(cmd, null, null)
                val process: Process = method.invoke(null, *args) as? Process ?: continue
                try {
                    var err = ""
                    val errThread = Thread {
                        err = try {
                            process.errorStream.bufferedReader().use { it.readText() }
                        } catch (e: Exception) {
                            ""
                        }
                    }
                    errThread.start()
                    val out: String = process.inputStream.bufferedReader().use { it.readText() }
                    errThread.join()
                    val code: Int = process.waitFor()
                    return if (code == 0) {
                        Result.success(out.trim())
                    } else {
                        val merged = (out.trim() + "\n" + err.trim()).trim()
                        Result.failure(ShellException(code, merged, command))
                    }
                } finally {
                    process.destroy()
                }
            } catch (e: Exception) {
                last = e
            }
        }
        return Result.failure(
            ConnectionLostException(last?.message ?: tr("Fallo Shizuku"), last)
        )
    }

    override suspend fun installApk(localPath: String, onProgress: ((Float) -> Unit)?): Result<Unit> =
        withContext(Dispatchers.IO) {
            BundleInstaller.install(localPath, onProgress, { executeShell(it) }, ::pipe)
        }

    /** Ejecuta un comando y le envía datos por su entrada estándar. */
    private fun pipe(command: String, write: (OutputStream) -> Unit): Result<String> = runCatching {
        val method = resolveNewProcess() ?: throw ConnectionLostException(tr("newProcess inaccesible"))
        val args: Array<Any?> = arrayOf(arrayOf("sh", "-c", command), null, null)
        val process = method.invoke(null, *args) as Process
        try {
            var out = ""
            var err = ""
            val outThread = Thread {
                out = runCatching { process.inputStream.bufferedReader().readText() }.getOrDefault("")
            }.apply { start() }
            val errThread = Thread {
                err = runCatching { process.errorStream.bufferedReader().readText() }.getOrDefault("")
            }.apply { start() }
            val sent = runCatching { process.outputStream.use(write) }
            val code = process.waitFor()
            outThread.join()
            errThread.join()
            if (code != 0) throw ShellException(code, (out.trim() + "\n" + err.trim()).trim(), command)
            sent.getOrThrow()
            out.trim()
        } finally {
            process.destroy()
        }
    }

    override suspend fun disconnect() {
        // Shizuku no mantiene socket propio de la app
    }
}
