package com.leaf.installer.premium

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Debug
import com.leaf.installer.BuildConfig
import java.security.MessageDigest

/**
 * Comprobaciones de la llave Premium. Hay dos caminos escritos de forma distinta
 * para que anular uno no baste. Ninguno detiene a quien recompile la app.
 */
internal object Seal {

    private fun pin(): ByteArray? = BuildConfig.CERT_SHA256
        .takeIf { it.length == 64 }
        ?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray()

    /** Ni depurador ni APK reempaquetado como depurable. */
    private fun clean(c: Context): Boolean =
        !Debug.isDebuggerConnected() && !Debug.waitingForDebugger() &&
            (c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0

    /** La llave y el propio Leaf deben llevar el certificado del desarrollador. */
    fun primary(c: Context): Boolean = runCatching {
        val expected = pin() ?: return@runCatching false
        val pm = c.packageManager
        clean(c) &&
            pm.hasSigningCertificate(c.packageName, expected, PackageManager.CERT_INPUT_SHA256) &&
            pm.hasSigningCertificate(PremiumManager.KEY_PACKAGE, expected, PackageManager.CERT_INPUT_SHA256)
    }.getOrDefault(false)

    /** Segunda vía: lee los firmantes y calcula la huella por su cuenta. */
    fun secondary(c: Context): Boolean = runCatching {
        val expected = pin() ?: return@runCatching false
        clean(c) && listOf(PremiumManager.KEY_PACKAGE, c.packageName).all { name ->
            val info = c.packageManager.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES)
            val signers = info.signingInfo?.apkContentsSigners.orEmpty()
            signers.size == 1 && MessageDigest.isEqual(
                MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray()), expected
            )
        }
    }.getOrDefault(false)
}
