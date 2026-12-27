package com.leaf.installer.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Debug
import java.io.File
import java.security.MessageDigest

/**
 * Controles de endurecimiento. Ninguno es infalible; elevan el coste de ataque.
 */
object SecurityGuard {

    /** Debugger activo (Frida / JDWP típico en análisis dinámico). */
    fun isDebuggerAttached(): Boolean {
        return Debug.isDebuggerConnected() || Debug.waitingForDebugger()
    }

    /** Build debuggable (firma de desarrollo / repack sin strip). */
    fun isDebuggable(context: Context): Boolean {
        return (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    /** Emulador básico (heurística). */
    fun isEmulator(): Boolean {
        val fp = Build.FINGERPRINT
        return fp.startsWith("generic")
            || fp.contains("emulator")
            || Build.MODEL.contains("Emulator")
            || Build.MODEL.contains("Android SDK")
            || Build.MANUFACTURER.contains("Genymotion")
            || Build.PRODUCT.contains("sdk")
            || Build.HARDWARE.contains("goldfish")
            || Build.HARDWARE.contains("ranchu")
    }

    /**
     * Firma del APK (SHA-256 del certificado).
     * Comparar en release contra valor esperado embebido ofuscado.
     */
    fun apkCertSha256(context: Context): String? {
        return try {
            val packageInfo = if (Build.VERSION.SDK_INT >= 28) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.GET_SIGNATURES
                )
            }
            val signatures = if (Build.VERSION.SDK_INT >= 28) {
                packageInfo.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                packageInfo.signatures
            }
            val sig = signatures?.firstOrNull() ?: return null
            val md = MessageDigest.getInstance("SHA-256")
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    /** Limpia un CharArray en memoria (códigos de emparejamiento, etc.). */
    fun wipe(chars: CharArray?) {
        if (chars == null) return
        for (i in chars.indices) chars[i] = '\u0000'
    }

    /** Borrado best-effort de archivo sensible. */
    fun secureDelete(file: File) {
        if (!file.exists()) return
        try {
            val len = file.length()
            if (len > 0 && file.canWrite()) {
                file.outputStream().use { out ->
                    val zeros = ByteArray(minOf(len, 4096L).toInt())
                    var left = len
                    while (left > 0) {
                        val n = minOf(left, zeros.size.toLong()).toInt()
                        out.write(zeros, 0, n)
                        left -= n
                    }
                    out.fd.sync()
                }
            }
        } catch (_: Exception) {
        }
        file.delete()
    }
}
