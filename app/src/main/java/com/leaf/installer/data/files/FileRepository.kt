package com.leaf.installer.data.files

import com.leaf.installer.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Acceso a archivos en dos modos, transparente para la UI:
 *
 * - Local: java.io.File (con "Acceso a todos los archivos").
 * - Protegido: Android/data y Android/obb están bloqueados para cualquier app desde Android 11,
 *   incluso con ese permiso. Ahí se opera por shell con el ADB propio (usuario shell), que sí
 *   tiene acceso.
 *
 * [shell] debe devolver Result.failure si no hay ADB listo.
 */
class FileRepository(
    private val shell: suspend (String) -> Result<String>,
    private val externalRoot: String
) {

    // ------------------------------------------------------------------ utilidades

    private fun normalize(path: String): String {
        var p = path.trimEnd('/').ifEmpty { "/" }
        if (p == "/sdcard" || p.startsWith("/sdcard/")) p = externalRoot + p.removePrefix("/sdcard")
        return p
    }

    fun isRestricted(path: String): Boolean {
        val p = normalize(path)
        val data = "${externalRoot}/Android/data"
        val obb = "${externalRoot}/Android/obb"
        return p == data || p.startsWith("${data}/") || p == obb || p.startsWith("${obb}/")
    }

    private fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun validName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && !name.contains('/') && !name.contains('\u0000')

    private fun uniqueLocal(dir: File, name: String): File {
        var target = File(dir, name)
        if (!target.exists()) return target
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (target.exists() && i < 10_000) {
            target = File(dir, "${base} (${i})${ext}")
            i++
        }
        return target
    }

    private suspend fun existsAdb(path: String): Boolean =
        shell("[ -e ${q(path)} ] && echo yes || echo no").getOrNull()?.trim() == "yes"

    private suspend fun uniqueAdb(dir: String, name: String): String {
        val first = "${dir}/${name}"
        if (!existsAdb(first)) return first
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1..99) {
            val candidate = "${dir}/${base} (${i})${ext}"
            if (!existsAdb(candidate)) return candidate
        }
        return tr("{0}/{1} (copia){2}", dir, base, ext)
    }

    // ------------------------------------------------------------------ listado

    suspend fun list(path: String, showHidden: Boolean): Result<List<FileEntry>> =
        withContext(Dispatchers.IO) {
            val p = normalize(path)
            val result = if (isRestricted(p)) listViaAdb(p) else listLocal(p)
            result.map { list -> if (showHidden) list else list.filterNot { it.name.startsWith(".") } }
        }

    private fun listLocal(path: String): Result<List<FileEntry>> {
        val dir = File(path)
        if (!dir.exists()) return Result.failure(IllegalStateException(tr("La carpeta no existe")))
        if (!dir.isDirectory) return Result.failure(IllegalStateException(tr("No es una carpeta")))
        val kids = dir.listFiles()
            ?: return Result.failure(SecurityException(tr("Sin acceso a esta carpeta")))
        return Result.success(
            kids.map {
                val isDir = it.isDirectory
                FileEntry(
                    path = it.absolutePath,
                    name = it.name,
                    isDir = isDir,
                    size = if (isDir) -1L else it.length(),
                    modified = it.lastModified()
                )
            }
        )
    }

    private val lsLine = Regex(
        "^([\\-dlcbps])[rwxsStT\\-]{9}[.+]?\\s+\\d+\\s+\\S+\\s+\\S+\\s+(\\d+)\\s+" +
            "(\\d{4}-\\d{2}-\\d{2})\\s+(\\d{2}:\\d{2})\\s+(.+)$"
    )

    private suspend fun listViaAdb(path: String): Result<List<FileEntry>> {
        val r = shell("ls -lA ${q(path)}")
        if (r.isFailure) {
            return Result.failure(r.exceptionOrNull() ?: IllegalStateException(tr("ADB no disponible")))
        }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val entries = ArrayList<FileEntry>()
        for (line in r.getOrNull().orEmpty().lines()) {
            val m = lsLine.matchEntire(line.trim()) ?: continue
            val kind = m.groupValues[1]
            var name = m.groupValues[5]
            if (kind == "l") name = name.substringBefore(" -> ")
            val isDir = kind == "d"
            val modified = runCatching { fmt.parse("${m.groupValues[3]} ${m.groupValues[4]}")?.time ?: 0L }
                .getOrDefault(0L)
            entries.add(
                FileEntry(
                    path = "${path}/${name}",
                    name = name,
                    isDir = isDir,
                    size = if (isDir) -1L else m.groupValues[2].toLongOrNull() ?: -1L,
                    modified = modified,
                    viaAdb = true
                )
            )
        }
        return Result.success(entries)
    }

    // ------------------------------------------------------------------ crear / renombrar

    suspend fun createFolder(parent: String, name: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!validName(name)) return@withContext Result.failure(IllegalArgumentException(tr("Nombre no válido")))
        val p = normalize(parent)
        if (isRestricted(p)) {
            return@withContext shell("mkdir ${q("${p}/${name}")}").map { }
        }
        val dir = File(p, name)
        when {
            dir.exists() -> Result.failure(IllegalStateException(tr("Ya existe")))
            dir.mkdirs() -> Result.success(Unit)
            else -> Result.failure(IllegalStateException(tr("No se pudo crear la carpeta")))
        }
    }

    suspend fun createFile(parent: String, name: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!validName(name)) return@withContext Result.failure(IllegalArgumentException(tr("Nombre no válido")))
        val p = normalize(parent)
        if (isRestricted(p)) {
            return@withContext shell("touch ${q("${p}/${name}")}").map { }
        }
        val f = File(p, name)
        try {
            if (f.exists()) Result.failure(IllegalStateException(tr("Ya existe")))
            else if (f.createNewFile()) Result.success(Unit)
            else Result.failure(IllegalStateException(tr("No se pudo crear el archivo")))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rename(path: String, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!validName(newName)) return@withContext Result.failure(IllegalArgumentException(tr("Nombre no válido")))
        val p = normalize(path)
        val parent = p.substringBeforeLast('/', "")
        val target = "${parent}/${newName}"
        if (isRestricted(p)) {
            return@withContext shell("mv ${q(p)} ${q(target)}").map { }
        }
        val dst = File(target)
        if (dst.exists()) return@withContext Result.failure(IllegalStateException(tr("Ya existe un elemento con ese nombre")))
        if (File(p).renameTo(dst)) Result.success(Unit)
        else Result.failure(IllegalStateException(tr("No se pudo renombrar")))
    }

    // ------------------------------------------------------------------ borrar

    suspend fun delete(
        paths: List<String>,
        cancel: () -> Boolean,
        onProgress: (String) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        var done = 0
        var failed = 0
        for (raw in paths) {
            if (cancel()) break
            val p = normalize(raw)
            onProgress(p.substringAfterLast('/'))
            val ok = if (isRestricted(p)) {
                shell("rm -rf ${q(p)}").isSuccess
            } else {
                File(p).deleteRecursively()
            }
            if (ok) done++ else failed++
        }
        if (failed > 0) Result.failure(IllegalStateException(tr("No se pudieron borrar {0} elemento(s)", failed)))
        else Result.success(done)
    }

    // ------------------------------------------------------------------ copiar / mover

    suspend fun transfer(
        paths: List<String>,
        destDir: String,
        move: Boolean,
        cancel: () -> Boolean,
        onProgress: (String) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        val dest = normalize(destDir)
        var done = 0
        var failed = 0
        var lastError: Throwable? = null

        for (raw in paths) {
            if (cancel()) break
            val src = normalize(raw)
            val name = src.substringAfterLast('/')
            onProgress(name)
            try {
                if (isRestricted(src) || isRestricted(dest)) {
                    val target = uniqueAdb(dest, name)
                    val cmd = if (move) "mv ${q(src)} ${q(target)}" else "cp -r ${q(src)} ${q(target)}"
                    val r = shell(cmd)
                    if (r.isSuccess) done++ else {
                        failed++
                        lastError = r.exceptionOrNull()
                    }
                } else {
                    val from = File(src)
                    val toDir = File(dest)
                    if (from.isDirectory) {
                        val a = from.canonicalPath
                        val b = toDir.canonicalPath
                        if (b == a || b.startsWith(a + File.separator)) {
                            throw IllegalStateException(tr("No se puede copiar una carpeta dentro de sí misma"))
                        }
                    }
                    val target = uniqueLocal(toDir, name)
                    if (move) {
                        if (!from.renameTo(target)) {
                            copyRecursive(from, target, cancel)
                            if (!cancel()) from.deleteRecursively()
                        }
                    } else {
                        copyRecursive(from, target, cancel)
                    }
                    done++
                }
            } catch (e: Exception) {
                failed++
                lastError = e
            }
        }
        if (failed > 0) {
            Result.failure(IllegalStateException(tr("Fallaron {0} elemento(s): {1}", failed, lastError?.message ?: "error")))
        } else {
            Result.success(done)
        }
    }

    private fun copyRecursive(src: File, dst: File, cancel: () -> Boolean) {
        if (cancel()) return
        if (src.isDirectory) {
            if (!dst.exists() && !dst.mkdirs()) throw IllegalStateException(tr("No se pudo crear {0}", dst.name))
            src.listFiles()?.forEach { copyRecursive(it, File(dst, it.name), cancel) }
        } else {
            src.inputStream().buffered(64 * 1024).use { ins ->
                dst.outputStream().buffered(64 * 1024).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancel()) return
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            dst.setLastModified(src.lastModified())
        }
    }

    // ------------------------------------------------------------------ tamaño

    suspend fun sizeOf(path: String): Long = withContext(Dispatchers.IO) {
        val p = normalize(path)
        if (isRestricted(p)) {
            val out = shell("du -sk ${q(p)}").getOrNull().orEmpty()
            val kb = out.trim().substringBefore('\t').substringBefore(' ').toLongOrNull()
            return@withContext if (kb != null) kb * 1024 else -1L
        }
        val f = File(p)
        if (f.isFile) return@withContext f.length()
        var total = 0L
        f.walkTopDown().forEach { if (it.isFile) total += it.length() }
        total
    }
}
