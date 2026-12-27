package com.leaf.installer.ui.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import com.leaf.installer.data.files.FileCategory
import com.leaf.installer.data.files.FileEntry
import com.leaf.installer.data.files.FileTypes
import java.io.File

/**
 * Iconos de archivo:
 *  - Propio (si el archivo lo trae): icono real de un APK, miniatura de imagen / vídeo /
 *    carátula de audio.
 *  - Genérico por tipo en cualquier otro caso (o si falla la lectura).
 *
 * Las miniaturas se piden bajo demanda y se guardan en una caché LRU pequeña (48) para no
 * gastar RAM al recorrer carpetas con miles de archivos.
 */
object FileIconLoader {

    private const val THUMB_PX = 128
    private const val MAX_THUMB_SOURCE_BYTES = 200L * 1024 * 1024
    private val thumbs = LruCache<String, Drawable.ConstantState>(48)

    fun generic(entry: FileEntry): Drawable =
        ExtIconDrawable(
            FileTypes.categoryOf(entry.name, entry.isDir),
            FileTypes.labelOf(entry.name, entry.isDir)
        )

    /** ¿Este archivo puede tener un icono propio? (evita lanzar trabajo para el resto) */
    fun mayHaveOwnIcon(entry: FileEntry): Boolean {
        if (entry.isDir || entry.viaAdb) return false
        return when (FileTypes.categoryOf(entry.name, false)) {
            FileCategory.APK, FileCategory.IMAGE, FileCategory.VIDEO, FileCategory.AUDIO -> true
            else -> false
        }
    }

    /** Devuelve el icono propio, o null si no lo hay (el llamador deja el genérico). */
    fun loadOwn(context: Context, entry: FileEntry): Drawable? {
        if (!mayHaveOwnIcon(entry)) return null
        val key = "${entry.path}|${entry.modified}"
        thumbs.get(key)?.let { return it.newDrawable(context.resources) }

        val drawable: Drawable? = try {
            val file = File(entry.path)
            if (!file.isFile) null else when (FileTypes.categoryOf(entry.name, false)) {
                FileCategory.APK -> apkIcon(context, file)
                FileCategory.IMAGE ->
                    if (entry.size in 0..MAX_THUMB_SOURCE_BYTES) bitmap(context, thumbImage(file)) else null
                FileCategory.VIDEO -> bitmap(context, thumbVideo(file))
                FileCategory.AUDIO -> bitmap(context, thumbAudio(file))
                else -> null
            }
        } catch (e: Throwable) {
            null
        }
        drawable?.constantState?.let { thumbs.put(key, it) }
        return drawable
    }

    private fun bitmap(context: Context, bmp: Bitmap?): Drawable? =
        bmp?.let { BitmapDrawable(context.resources, it) }

    private fun apkIcon(context: Context, file: File): Drawable? {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val info = pm.getPackageArchiveInfo(file.absolutePath, 0) ?: return null
        val ai = info.applicationInfo ?: return null
        ai.sourceDir = file.absolutePath
        ai.publicSourceDir = file.absolutePath
        return ai.loadIcon(pm)
    }

    private fun thumbImage(file: File): Bitmap? =
        if (Build.VERSION.SDK_INT >= 29) {
            ThumbnailUtils.createImageThumbnail(file, Size(THUMB_PX, THUMB_PX), null)
        } else null

    private fun thumbVideo(file: File): Bitmap? =
        if (Build.VERSION.SDK_INT >= 29) {
            ThumbnailUtils.createVideoThumbnail(file, Size(THUMB_PX, THUMB_PX), null)
        } else null

    private fun thumbAudio(file: File): Bitmap? =
        if (Build.VERSION.SDK_INT >= 29) {
            ThumbnailUtils.createAudioThumbnail(file, Size(THUMB_PX, THUMB_PX), null)
        } else null
}
