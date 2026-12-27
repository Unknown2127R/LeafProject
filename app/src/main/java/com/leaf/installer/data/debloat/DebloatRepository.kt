package com.leaf.installer.data.debloat

import com.leaf.installer.util.tr
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Lee las apps con PackageManager (no necesita ADB). Con MATCH_UNINSTALLED_PACKAGES salen
 * también las apps ya desinstaladas para el usuario 0, que es lo que permite la pestaña
 * "Eliminadas" para reinstalarlas, las haya borrado Leaf u otra herramienta.
 */
object DebloatRepository {

    suspend fun loadAll(context: Context): List<DebloatApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val critical = RiskAdvisor.collectCritical(context)
        val capabilities = RiskAdvisor.collectCapabilities(context)
        val frozenSet = FrozenStore.all(context)
        val flags = PackageManager.MATCH_UNINSTALLED_PACKAGES or
            PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS

        val infos: List<ApplicationInfo> = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(flags)
        }

        val result = ArrayList<DebloatApp>(infos.size)
        for (ai in infos) {
            if (ai.packageName == context.packageName) continue
            val installed = (ai.flags and ApplicationInfo.FLAG_INSTALLED) != 0
            val updatedSystem = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 || updatedSystem
            // Debloat trabaja con apps de sistema y con cualquier app ya quitada del usuario 0
            if (installed && !isSystem) continue

            val label = try {
                pm.getApplicationLabel(ai).toString()
            } catch (e: Exception) {
                ai.packageName
            }
            result.add(
                DebloatApp(
                    packageName = ai.packageName,
                    label = label.ifBlank { ai.packageName },
                    isSystem = isSystem,
                    installed = installed,
                    enabled = ai.enabled,
                    updatedSystem = updatedSystem,
                    risk = RiskAdvisor.assess(ai, isSystem, critical, capabilities),
                    frozen = installed && ai.packageName in frozenSet
                )
            )
        }
        result.sortedBy { it.label.lowercase() }
    }

    suspend fun details(context: Context, packageName: String): Result<AppDetails> =
        withContext(Dispatchers.IO) {
            try {
                val pm = context.packageManager
                val flags = PackageManager.GET_SIGNING_CERTIFICATES or
                    PackageManager.MATCH_UNINSTALLED_PACKAGES
                val pi: PackageInfo = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(packageName, flags)
                }
                val ai = pi.applicationInfo
                    ?: return@withContext Result.failure<AppDetails>(IllegalStateException(tr("Sin ApplicationInfo")))

                val base = ai.sourceDir.orEmpty()
                val splits = ai.splitSourceDirs ?: emptyArray()
                var size = 0L
                (listOf(base) + splits).forEach { path ->
                    if (path.isNotEmpty()) size += File(path).length()
                }

                val signers = pi.signingInfo?.let { si ->
                    if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                }?.map { sha256(it.toByteArray()).toColonHex() } ?: emptyList()

                val versionCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
                else @Suppress("DEPRECATION") pi.versionCode.toLong()

                Result.success(
                    AppDetails(
                        packageName = packageName,
                        versionName = pi.versionName ?: "—",
                        versionCode = versionCode,
                        apkSizeBytes = size,
                        splitCount = splits.size,
                        signerSha256 = signers,
                        apkSha256 = if (base.isNotEmpty() && File(base).isFile) {
                            fileSha256(File(base)).toColonHex()
                        } else "—",
                        minSdk = if (Build.VERSION.SDK_INT >= 24) ai.minSdkVersion else 0,
                        targetSdk = ai.targetSdkVersion,
                        uid = ai.uid,
                        sourceDir = base
                    )
                )
            } catch (e: Exception) {
                Result.failure<AppDetails>(e)
            }
        }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun fileSha256(file: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest()
    }

    private fun ByteArray.toColonHex(): String =
        joinToString(":") { "%02X".format(it) }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return tr("{0} B", bytes)
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        return "%.2f GB".format(mb / 1024.0)
    }
}

/** Caché pequeña de iconos: se cargan bajo demanda para no gastar RAM con cientos de apps. */
object IconCache {
    // 6 MB de iconos en vez de "96 iconos" a secas: un launcher con adaptive icons
    // grandes ya no puede disparar la memoria por mucho que tenga apps instaladas.
    private val cache = object : LruCache<String, Drawable>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Drawable): Int =
            (value.intrinsicWidth.coerceAtLeast(1) * value.intrinsicHeight.coerceAtLeast(1) * 4)
                .coerceAtLeast(1)
    }

    fun get(pm: PackageManager, packageName: String): Drawable? {
        cache.get(packageName)?.let { return it }
        val icon: Drawable? = try {
            pm.getApplicationIcon(packageName)
        } catch (e: Exception) {
            try {
                val ai = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getApplicationInfo(
                        packageName,
                        PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES)
                }
                pm.getApplicationIcon(ai)
            } catch (e2: Exception) {
                null
            }
        }
        if (icon != null) cache.put(packageName, icon)
        return icon
    }
}
