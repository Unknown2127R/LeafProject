package com.leaf.installer.ui.common

import com.leaf.installer.util.tr
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.leaf.installer.data.packages.AppPackage
import com.leaf.installer.databinding.ItemPackageBinding

class PackageListAdapter(
    private val onClick: (AppPackage) -> Unit
) : ListAdapter<AppPackage, PackageListAdapter.VH>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<AppPackage>() {
            override fun areItemsTheSame(a: AppPackage, b: AppPackage) =
                a.packageName == b.packageName

            override fun areContentsTheSame(a: AppPackage, b: AppPackage) = a == b
        }
    }

    class VH(val binding: ItemPackageBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemPackageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        LiquidGlass.darkRow(binding.root)
        com.leaf.installer.ui.common.GlassStyler.applyTextColor(binding.root)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position)
        holder.binding.tvName.text = item.displayName
        val kind = if (item.isSystem) "sistema" else "usuario"
        holder.binding.tvMeta.text = "${item.packageName} · ${kind} · ${item.stateLabel}"
        holder.binding.root.setOnClickListener { onClick(item) }
    }
}
