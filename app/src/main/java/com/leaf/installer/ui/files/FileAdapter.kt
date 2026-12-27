package com.leaf.installer.ui.files

import com.leaf.installer.util.tr
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.leaf.installer.data.files.FileEntry
import com.leaf.installer.databinding.ItemFileBinding
import com.leaf.installer.ui.common.LiquidGlass
import com.leaf.installer.ui.glass.LiquidGlassDrawable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class FileAdapter(
    private val scope: CoroutineScope,
    private val onClick: (FileEntry) -> Unit,
    private val onLongClick: (FileEntry) -> Unit
) : ListAdapter<FileEntry, FileAdapter.VH>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<FileEntry>() {
            override fun areItemsTheSame(a: FileEntry, b: FileEntry) = a.path == b.path
            override fun areContentsTheSame(a: FileEntry, b: FileEntry) = a == b
        }

        // 3 hilos para miniaturas: suficiente para scroll fluido sin disparar la RAM ni la CPU
        private val iconDispatcher = Executors.newFixedThreadPool(3).asCoroutineDispatcher()
    }

    class VH(val binding: ItemFileBinding) : RecyclerView.ViewHolder(binding.root) {
        var job: Job? = null
    }

    var selected: Set<String> = emptySet()
        set(value) {
            val old = field
            field = value
            // Solo se refrescan las filas cuya selección cambió, no toda la lista
            currentList.forEachIndexed { i, e ->
                if ((e.path in old) != (e.path in value)) notifyItemChanged(i)
            }
        }

    private val dateFormat = SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemFileBinding.inflate(LayoutInflater.from(parent.context), parent, false)).also {
            LiquidGlass.darkRow(it.binding.root)
            com.leaf.installer.ui.common.GlassStyler.applyTextColor(it.binding.root)
        }

    override fun onViewRecycled(holder: VH) {
        holder.job?.cancel()
        holder.job = null
        super.onViewRecycled(holder)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val e = getItem(position)
        val b = holder.binding
        holder.job?.cancel()

        b.tvName.text = e.name
        val date = if (e.modified > 0) dateFormat.format(Date(e.modified)) else ""
        b.tvMeta.text = if (e.isDir) {
            listOf(tr("Carpeta"), date).filter { it.isNotEmpty() }.joinToString(" · ")
        } else {
            listOf(formatSize(e.size), date).filter { it.isNotEmpty() }.joinToString(" · ")
        }

        // 1) icono genérico por tipo, al instante
        b.ivIcon.setImageDrawable(FileIconLoader.generic(e))
        b.ivIcon.tag = e.path

        // 2) icono propio (APK, miniatura de imagen/vídeo, carátula) bajo demanda
        if (FileIconLoader.mayHaveOwnIcon(e)) {
            val ctx = b.root.context.applicationContext
            holder.job = scope.launch {
                val own = withContext(iconDispatcher) { FileIconLoader.loadOwn(ctx, e) }
                if (own != null && b.ivIcon.tag == e.path) b.ivIcon.setImageDrawable(own)
            }
        }

        val isSel = e.path in selected
        b.tvCheck.visibility = if (isSel) View.VISIBLE else View.GONE
        // Seleccionado = el vidrio se queda "presionado" (más brillo y refracción)
        val bg = b.root.background
        if (bg is LiquidGlassDrawable) {
            bg.forcedPress = if (isSel) 0.9f else 0f
        } else {
            b.root.setBackgroundColor(if (isSel) Color.argb(48, 255, 255, 255) else Color.TRANSPARENT)
        }
        b.root.setOnClickListener { onClick(e) }
        b.root.setOnLongClickListener {
            onLongClick(e)
            true
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 0) return ""
        if (bytes < 1024) return tr("{0} B", bytes)
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        return "%.2f GB".format(mb / 1024.0)
    }
}
