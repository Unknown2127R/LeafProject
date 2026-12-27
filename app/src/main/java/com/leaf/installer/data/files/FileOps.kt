package com.leaf.installer.data.files

import com.leaf.installer.util.tr
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object FileOps {

    data class Entry(
        val file: File,
        val name: String,
        val isDir: Boolean,
        val size: Long
    )

    fun listDir(dir: File): List<Entry> {
        if (!dir.isDirectory) return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        return children
            .map {
                Entry(
                    file = it,
                    name = it.name,
                    isDir = it.isDirectory,
                    size = if (it.isFile) it.length() else 0L
                )
            }
            .sortedWith(compareBy<Entry> { !it.isDir }.thenBy { it.name.lowercase() })
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return tr("{0} B", bytes)
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        return "%.2f GB".format(mb / 1024.0)
    }

    fun zipFile(src: File, destZip: File) {
        require(src.exists()) { tr("No existe: {0}", src.path) }
        ZipOutputStream(BufferedOutputStream(FileOutputStream(destZip))).use { zos ->
            if (src.isFile) {
                putFile(zos, src, src.name)
            } else {
                putDir(zos, src, src.name)
            }
        }
    }

    private fun putDir(zos: ZipOutputStream, dir: File, base: String) {
        val kids = dir.listFiles() ?: return
        if (kids.isEmpty()) {
            zos.putNextEntry(ZipEntry("${base}/"))
            zos.closeEntry()
            return
        }
        for (k in kids) {
            val name = "${base}/${k.name}"
            if (k.isDirectory) putDir(zos, k, name) else putFile(zos, k, name)
        }
    }

    private fun putFile(zos: ZipOutputStream, file: File, entryName: String) {
        val entry = ZipEntry(entryName)
        entry.time = file.lastModified()
        zos.putNextEntry(entry)
        FileInputStream(file).use { ins -> ins.copyTo(zos) }
        zos.closeEntry()
    }

    fun unzip(zipFile: File, destDir: File) {
        require(zipFile.isFile) { tr("ZIP inválido") }
        if (!destDir.exists()) destDir.mkdirs()
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destDir, entry.name).canonicalFile
                // path traversal guard
                if (!outFile.path.startsWith(destDir.canonicalPath + File.separator) &&
                    outFile.path != destDir.canonicalPath
                ) {
                    throw SecurityException(tr("Entrada ZIP fuera de destino: {0}", entry.name))
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { zis.copyTo(it) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    fun readTextLimited(file: File, maxBytes: Long = 512_000): String {
        require(file.isFile) { tr("No es archivo") }
        require(file.length() <= maxBytes) { tr("Archivo demasiado grande para editar (>{0} bytes)", maxBytes) }
        return file.readText(Charsets.UTF_8)
    }

    fun writeText(file: File, content: String) {
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
    }

    /** Escribe en un temporal y renombra: si la app muere a mitad, el original no se corrompe. */
    fun writeTextAtomic(file: File, content: String) {
        val parent = file.absoluteFile.parentFile
        parent?.mkdirs()
        val tmp = File(parent, file.name + ".leaftmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            // Algunos sistemas de archivos no permiten renombrar sobre un archivo existente
            file.delete()
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw java.io.IOException(tr("No se pudo guardar {0}", file.name))
            }
        }
    }

    fun isProbablyText(name: String): Boolean {
        val n = name.lowercase()
        val ext = listOf(
            ".txt", ".md", ".json", ".xml", ".html", ".htm", ".css", ".js", ".ts",
            ".kt", ".java", ".py", ".sh", ".properties", ".gradle", ".csv", ".log",
            ".yml", ".yaml", ".toml", ".ini", ".conf", ".cfg", ".leafc"
        )
        return ext.any { n.endsWith(it) }
    }
}
