package com.leaf.installer.data.files

data class FileEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    /** -1 = no disponible (carpetas). */
    val size: Long,
    /** Epoch en ms; 0 = desconocido. */
    val modified: Long,
    /** true si el listado salió del ADB propio (carpetas protegidas de Android). */
    val viaAdb: Boolean = false
)

/** Portapapeles de copiar/mover compartido por toda la app. */
object FileClipboard {
    enum class Mode { COPY, MOVE }

    @Volatile
    var mode: Mode = Mode.COPY
        private set

    @Volatile
    var paths: List<String> = emptyList()
        private set

    fun set(mode: Mode, paths: List<String>) {
        this.mode = mode
        this.paths = paths
    }

    fun clear() {
        paths = emptyList()
    }

    val isEmpty: Boolean get() = paths.isEmpty()
}
