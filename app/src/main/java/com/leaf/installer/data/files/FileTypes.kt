package com.leaf.installer.data.files

import android.webkit.MimeTypeMap

enum class FileCategory(val color: Int) {
    FOLDER(0xFFFACC15.toInt()),
    ARCHIVE(0xFFFB923C.toInt()),
    TEXT(0xFF60A5FA.toInt()),
    CODE(0xFF38BDF8.toInt()),
    IMAGE(0xFF4ADE80.toInt()),
    VIDEO(0xFFA78BFA.toInt()),
    AUDIO(0xFFF472B6.toInt()),
    PDF(0xFFF87171.toInt()),
    APK(0xFF22C55E.toInt()),
    DOCUMENT(0xFF818CF8.toInt()),
    DATABASE(0xFF2DD4BF.toInt()),
    ENCRYPTED(0xFFFDE047.toInt()),
    UNKNOWN(0xFF9BA3B0.toInt())
}

object FileTypes {

    private val archive = setOf(
        "zip", "7z", "rar", "tar", "gz", "tgz", "xz", "txz", "bz2", "tbz2", "lz4", "lzma",
        "zst", "jar", "war", "aar", "cab", "iso", "z", "br"
    )
    private val text = setOf(
        "txt", "md", "log", "csv", "ini", "conf", "cfg", "properties", "rtf", "srt", "yml", "yaml",
        "toml", "env", "gitignore", "pro"
    )
    private val code = setOf(
        "kt", "kts", "java", "c", "h", "cpp", "cc", "cxx", "hpp", "hh", "cs", "py", "js", "ts",
        "json", "xml", "html", "htm", "css", "sh", "bat", "gradle", "smali", "rs", "go", "php",
        "rb", "swift", "lua", "sql", "aidl", "cmake", "mk", "bp", "dart", "pl"
    )
    private val image = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "svg", "ico", "dng")
    private val video = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "flv", "wmv", "m4v", "ts", "mpg", "mpeg")
    private val audio = setOf("mp3", "wav", "flac", "ogg", "m4a", "aac", "opus", "wma", "mid", "amr")
    private val document = setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "epub")
    private val database = setOf("db", "sqlite", "sqlite3", "kdbx", "realm")
    private val encrypted = setOf("leafc", "leafv", "enc", "gpg", "aes", "pgp")

    /** Extensiones que, además de las anteriores, se abren como imagen/vídeo/audio con miniatura. */
    val imageExt: Set<String> get() = image - setOf("svg", "ico")
    val videoExt: Set<String> get() = video - setOf("ts")
    val audioExt: Set<String> get() = audio

    fun extensionOf(name: String): String {
        val i = name.lastIndexOf('.')
        return if (i <= 0 || i == name.length - 1) "" else name.substring(i + 1).lowercase()
    }

    fun categoryOf(name: String, isDir: Boolean): FileCategory {
        if (isDir) return FileCategory.FOLDER
        return when (val e = extensionOf(name)) {
            "apk", "apks", "xapk", "apkm" -> FileCategory.APK
            "pdf" -> FileCategory.PDF
            in encrypted -> FileCategory.ENCRYPTED
            in archive -> FileCategory.ARCHIVE
            in code -> FileCategory.CODE
            in text -> FileCategory.TEXT
            in image -> FileCategory.IMAGE
            in video -> FileCategory.VIDEO
            in audio -> FileCategory.AUDIO
            in document -> FileCategory.DOCUMENT
            in database -> FileCategory.DATABASE
            else -> if (e.isEmpty() && name.startsWith(".")) FileCategory.TEXT else FileCategory.UNKNOWN
        }
    }

    /** Texto corto que se dibuja en el icono genérico. */
    fun labelOf(name: String, isDir: Boolean): String {
        if (isDir) return ""
        val e = extensionOf(name)
        return when {
            e.isEmpty() -> "?"
            e.length > 4 -> e.take(4).uppercase()
            else -> e.uppercase()
        }
    }

    fun mimeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(extensionOf(name)) ?: "*/*"
}
