package com.leaf.installer.data.privilege

import android.os.Build
import com.leaf.installer.util.tr
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * XAPK / APKS / APKM: son un ZIP con varios APK (y a veces datos OBB).
 * Todo se hace por ADB (Shizuku): sesión de `pm` a la que la app envía los bytes.
 * Los APK sueltos usan el mismo camino.
 */
object BundleInstaller {

    private val ABI = Regex("(?:config\\.|base-)(arm64_v8a|armeabi_v7a|armeabi|x86_64|x86|riscv64|mips64|mips)(?:_\\d+)?\\.apk$")
    private val OBB = Regex("^Android/obb/[A-Za-z0-9_.]+/[^/]+\\.obb$")
    private val SESSION = Regex("\\[(\\d+)]")

    /** Es un paquete múltiple si trae APKs dentro y no es un APK en sí (se mira el contenido, no el nombre). */
    fun isBundle(path: String): Boolean = try {
        ZipFile(path).use { zip ->
            zip.getEntry("AndroidManifest.xml") == null &&
                zip.entries().asSequence().any { it.name.endsWith(".apk", true) }
        }
    } catch (_: Exception) {
        false
    }

    /** Comillas simples: ningún nombre se interpreta como comando. */
    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun selectApks(all: List<ZipEntry>): List<ZipEntry> {
        all.firstOrNull { it.name.substringAfterLast('/') == "universal.apk" }?.let { return listOf(it) }
        // .apks de bundletool: solo "splits/" y, si hay varias variantes, la más nueva
        var apks = all.filter { it.name.startsWith("splits/") }
            .groupBy { it.name.removeSuffix(".apk").replace(Regex("_\\d+$"), "") }
            .values.map { group ->
                group.maxByOrNull { Regex("_(\\d+)\\.apk$").find(it.name)?.groupValues?.get(1)?.toInt() ?: 1 }!!
            }
        if (apks.isEmpty()) apks = all.filter { !it.name.startsWith("standalones/") }
        // Solo la arquitectura que mejor le va a este teléfono
        val found = apks.mapNotNull { ABI.find(it.name)?.groupValues?.get(1) }.toSet()
        if (found.isEmpty()) return apks
        val best = Build.SUPPORTED_ABIS.map { it.replace('-', '_') }.firstOrNull { it in found }
            ?: error(tr("El paquete no es compatible con la arquitectura de este teléfono"))
        return apks.filter { e -> ABI.find(e.name)?.groupValues?.get(1).let { it == null || it == best } }
    }

    private class Part(val size: Long, val open: () -> InputStream)

    suspend fun install(
        path: String,
        onProgress: ((Float) -> Unit)?,
        shell: suspend (String) -> Result<String>,
        pipe: (String, (OutputStream) -> Unit) -> Result<String>
    ): Result<Unit> = runCatching {
        val zip = if (isBundle(path)) ZipFile(path) else null
        try {
            val entries = zip?.entries()?.asSequence()?.filter { !it.isDirectory }?.toList().orEmpty()
            val apks: List<Part> = if (zip == null) {
                val file = File(path)
                listOf(Part(file.length()) { file.inputStream() })
            } else {
                selectApks(entries.filter { it.name.endsWith(".apk", true) })
                    .map { e -> Part(e.size) { zip.getInputStream(e) } }
            }
            val obbs = entries.filter { OBB.matches(it.name) && ".." !in it.name }
            check(apks.isNotEmpty() && apks.all { it.size > 0 }) { tr("No se encontraron APK válidos en el paquete") }

            // Progreso real: bytes entregados al instalador sobre el total
            val total = apks.sumOf { it.size } + obbs.sumOf { it.size }
            var done = 0L
            var shown = -1
            fun send(input: InputStream, out: OutputStream) {
                val buffer = ByteArray(128 * 1024)
                input.use {
                    while (true) {
                        val n = it.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        val percent = (done * 100 / total).toInt()
                        if (percent != shown) {
                            shown = percent
                            onProgress?.invoke(percent / 100f)
                        }
                    }
                }
            }

            val created = shell("pm install-create -r -d --user 0 -S ${apks.sumOf { it.size }}").getOrThrow()
            val session = SESSION.find(created)?.groupValues?.get(1) ?: error(created)
            var committed = false
            try {
                apks.forEachIndexed { i, part ->
                    val out = pipe("pm install-write -S ${part.size} $session split$i.apk -") {
                        send(part.open(), it)
                    }.getOrThrow()
                    check(out.contains("Success")) { out }
                }
                onProgress?.invoke(-1f)
                val out = shell("pm install-commit $session").getOrThrow()
                check(out.contains("Success")) { out }
                committed = true
            } finally {
                if (!committed) shell("pm install-abandon $session")
            }

            // Datos de juegos (OBB), solo si la app ya quedó instalada
            obbs.forEach { e ->
                val dest = "/storage/emulated/0/${e.name}"
                shell("mkdir -p ${quote(dest.substringBeforeLast('/'))}").getOrThrow()
                pipe("cat > ${quote(dest)}") { send(zip!!.getInputStream(e), it) }
                    .getOrElse { error(tr("App instalada, pero falló la copia de los datos OBB")) }
            }
        } finally {
            zip?.close()
        }
    }

    /** APK con el que se puede leer nombre, icono y versión del paquete. */
    fun mainApk(zip: ZipFile): ZipEntry? {
        val apks = zip.entries().asSequence().filter { it.name.endsWith(".apk", true) }.toList()
        val names = setOf("base.apk", "base-master.apk", "universal.apk")
        return apks.firstOrNull { it.name.substringAfterLast('/') in names }
            ?: apks.filterNot {
                val n = it.name.substringAfterLast('/')
                n.startsWith("config.") || n.startsWith("split_")
            }.maxByOrNull { it.size }
    }
}
