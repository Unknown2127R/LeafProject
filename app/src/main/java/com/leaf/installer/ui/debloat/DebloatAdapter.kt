package com.leaf.installer.ui.debloat

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.leaf.installer.R
import com.leaf.installer.data.debloat.DebloatApp
import com.leaf.installer.data.debloat.IconCache
import com.leaf.installer.databinding.ItemDebloatAppBinding
import com.leaf.installer.ui.common.LiquidGlass
import com.leaf.installer.util.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DebloatAdapter(
    private val scope: CoroutineScope,
    private val onClick: (DebloatApp) -> Unit
) : ListAdapter<DebloatApp, DebloatAdapter.VH>(DIFF) {

    companion object {
        // Pocos hilos: las filas que ya salieron de pantalla se cancelan antes de cargar
        @OptIn(ExperimentalCoroutinesApi::class)
        private val iconDispatcher = Dispatchers.IO.limitedParallelism(3)

        private val DIFF = object : DiffUtil.ItemCallback<DebloatApp>() {
            override fun areItemsTheSame(a: DebloatApp, b: DebloatApp) = a.packageName == b.packageName
            override fun areContentsTheSame(a: DebloatApp, b: DebloatApp) = a == b
        }
    }

    class VH(val binding: ItemDebloatAppBinding) : RecyclerView.ViewHolder(binding.root) {
        var job: Job? = null
    }

    override fun onViewRecycled(holder: VH) {
        holder.job?.cancel()
        holder.job = null
        super.onViewRecycled(holder)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemDebloatAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        LiquidGlass.darkRow(b.root)
        com.leaf.installer.ui.common.GlassStyler.applyTextColor(b.root)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = getItem(position)
        val b = holder.binding
        b.tvName.text = app.label
        val state = when {
            !app.installed -> tr("eliminada")
            !app.enabled -> tr("deshabilitada")
            app.frozen -> tr("congelada")
            else -> tr("activa")
        }
        b.tvPackage.text = "${app.packageName} · $state"

        val density = b.root.resources.displayMetrics.density
        b.tvRisk.text = tr(app.risk.level.label)
        b.tvRisk.setTextColor(app.risk.level.color)
        b.tvRisk.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * density
            setColor(Color.argb(40, Color.red(app.risk.level.color), Color.green(app.risk.level.color), Color.blue(app.risk.level.color)))
            setStroke((1 * density).toInt().coerceAtLeast(1), app.risk.level.color)
        }

        // Icono bajo demanda (caché LRU de 96): no se cargan todos a la vez
        b.ivIcon.setImageResource(R.mipmap.ic_launcher)
        b.ivIcon.tag = app.packageName
        val pm = b.root.context.packageManager
        holder.job?.cancel()
        holder.job = scope.launch {
            val icon = withContext(iconDispatcher) { IconCache.get(pm, app.packageName) }
            if (icon != null && b.ivIcon.tag == app.packageName) b.ivIcon.setImageDrawable(icon)
        }

        b.root.alpha = if (app.installed) 1f else 0.75f
        b.root.setOnClickListener { onClick(app) }
    }
}
