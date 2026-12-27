package com.leaf.installer.ui.debloat

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.leaf.installer.data.debloat.IconCache
import com.leaf.installer.databinding.ItemDebloatAppBinding
import com.leaf.installer.ui.common.GlassStyler
import com.leaf.installer.ui.common.LiquidGlass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Apps instaladas (pestaña Apps): icono, nombre y paquete, como las filas de Debloat. */
class SimplePackageAdapter(
    private val items: List<String>,
    private val scope: CoroutineScope,
    private val onClick: (String) -> Unit
) : RecyclerView.Adapter<SimplePackageAdapter.VH>() {

    class VH(val binding: ItemDebloatAppBinding) : RecyclerView.ViewHolder(binding.root) {
        var job: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemDebloatAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        b.tvRisk.visibility = View.GONE
        LiquidGlass.darkRow(b.root)
        GlassStyler.applyTextColor(b.root)
        return VH(b)
    }

    override fun onViewRecycled(holder: VH) {
        holder.job?.cancel()
        super.onViewRecycled(holder)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val pkg = items[position]
        val b = holder.binding
        holder.job?.cancel()
        b.tvName.text = pkg.substringAfterLast('.')
        b.tvPackage.text = pkg
        b.ivIcon.setImageDrawable(null)
        val pm = b.root.context.packageManager
        holder.job = scope.launch {
            val (label, icon) = withContext(Dispatchers.IO) {
                val name = runCatching {
                    pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
                }.getOrNull()
                name to IconCache.get(pm, pkg)
            }
            if (label != null) b.tvName.text = label
            b.ivIcon.setImageDrawable(icon)
        }
        b.root.setOnClickListener { onClick(pkg) }
    }

    override fun getItemCount() = items.size
}
