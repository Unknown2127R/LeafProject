package com.leaf.installer.data.debloat

enum class RiskLevel(val label: String, val color: Int) {
    SAFE("Seguro", 0xFF4ADE80.toInt()),
    CAUTION("Precaución", 0xFFFACC15.toInt()),
    EXPERT("Experto", 0xFFFB923C.toInt()),
    UNSAFE("Peligroso", 0xFFF87171.toInt()),
    UNKNOWN("Sin datos", 0xFF9BA3B0.toInt())
}

data class Risk(val level: RiskLevel, val reason: String)

data class DebloatApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    /** false = ya desinstalada para el usuario 0 (se puede reinstalar). */
    val installed: Boolean,
    val enabled: Boolean,
    val updatedSystem: Boolean,
    val risk: Risk,
    /** true = congelada "en suave" (suspendida / sin segundo plano), aunque siga habilitada. */
    val frozen: Boolean = false
)

data class AppDetails(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val apkSizeBytes: Long,
    val splitCount: Int,
    val signerSha256: List<String>,
    val apkSha256: String,
    val minSdk: Int,
    val targetSdk: Int,
    val uid: Int,
    val sourceDir: String
)
