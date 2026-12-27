package com.leaf.installer.ui.debloat

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.graphics.Typeface
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.leaf.installer.ui.common.GlassDialogBuilder
import com.leaf.installer.data.debloat.FrozenStore
import com.leaf.installer.util.tr
import com.google.android.material.tabs.TabLayout
import com.leaf.installer.data.debloat.DebloatApp
import com.leaf.installer.data.debloat.DebloatRepository
import com.leaf.installer.data.debloat.RiskLevel
import com.leaf.installer.data.packages.DebloatAction
import com.leaf.installer.data.packages.FreezeLevel
import com.leaf.installer.databinding.FragmentDebloatBinding
import com.leaf.installer.data.packages.PackageOps
import com.leaf.installer.data.privilege.PrivilegeHolder
import com.leaf.installer.ui.main.MainActivity
import com.leaf.installer.ui.theme.ThemeManager
import kotlinx.coroutines.launch

class DebloatFragment : Fragment() {

    private var _binding: FragmentDebloatBinding? = null
    private val binding get() = _binding!!

    private var all: List<DebloatApp> = emptyList()
    private var query: String = ""
    private lateinit var adapter: DebloatAdapter

    private companion object {
        const val TAB_ACTIVE = 0
        const val TAB_FROZEN = 1
        const val TAB_REMOVED = 2
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDebloatBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val theme = ThemeManager.get(requireContext())
        val density = resources.displayMetrics.density
        binding.headerCard.background = theme.buildCardDrawable(density)
        binding.etSearch.background = theme.buildCardDrawable(density)

        adapter = DebloatAdapter(viewLifecycleOwner.lifecycleScope) { showAppMenu(it) }
        binding.rvApps.layoutManager = LinearLayoutManager(requireContext())
        binding.rvApps.adapter = adapter
        binding.rvApps.setHasFixedSize(true)

        for (title in listOf(tr("Activas"), tr("Congeladas"), tr("Eliminadas"))) {
            binding.tabLayout.addTab(binding.tabLayout.newTab().setText(title))
        }
        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) = applyFilter()
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty().trim()
                applyFilter()
            }
        })

        load()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val pm = PrivilegeHolder.get(requireContext())
        _binding?.tvStatus?.text = if (pm.isReady()) {
            tr("Shizuku listo · {0}. Toca una app para ver opciones.", pm.statusLabel())
        } else {
            tr("Shizuku no listo: puedes explorar, pero para actuar actívalo desde Inicio.")
        }
    }

    private fun load() {
        val b = _binding ?: return
        b.progress.visibility = View.VISIBLE
        b.tvEmpty.visibility = View.VISIBLE
        b.tvEmpty.text = tr("Cargando apps…")
        updateStatus()
        viewLifecycleOwner.lifecycleScope.launch {
            all = DebloatRepository.loadAll(requireContext())
            val bb = _binding ?: return@launch
            bb.progress.visibility = View.GONE
            applyFilter()
        }
    }

    private fun inTab(app: DebloatApp, tab: Int): Boolean = when (tab) {
        TAB_ACTIVE -> app.installed && app.enabled && !app.frozen
        TAB_FROZEN -> app.installed && (!app.enabled || app.frozen)
        else -> !app.installed
    }

    private fun applyFilter() {
        val b = _binding ?: return
        val tab = b.tabLayout.selectedTabPosition.coerceAtLeast(0)

        // Contadores en las pestañas
        b.tabLayout.getTabAt(TAB_ACTIVE)?.text = tr("Activas ({0})", all.count { inTab(it, TAB_ACTIVE) })
        b.tabLayout.getTabAt(TAB_FROZEN)?.text = tr("Congeladas ({0})", all.count { inTab(it, TAB_FROZEN) })
        b.tabLayout.getTabAt(TAB_REMOVED)?.text = tr("Eliminadas ({0})", all.count { inTab(it, TAB_REMOVED) })

        val filtered = all.filter { app ->
            inTab(app, tab) && (query.isEmpty() ||
                app.label.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true))
        }
        adapter.submitList(filtered)
        b.tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        b.tvEmpty.text = when {
            all.isEmpty() -> tr("No se encontraron apps.")
            tab == TAB_REMOVED -> tr("No hay apps eliminadas para el usuario 0.")
            tab == TAB_FROZEN -> tr("No hay apps congeladas.")
            else -> tr("Sin resultados.")
        }
    }

    // ------------------------------------------------------------------ menú de una app

    private fun showAppMenu(app: DebloatApp) {
        val entries = mutableListOf<Pair<String, () -> Unit>>()
        val isFrozen = app.installed && (!app.enabled || app.frozen)
        when {
            !app.installed -> {
                entries += tr("Reinstalar (usuario 0)") to { runDebloat(app, DebloatAction.REINSTALL) }
                entries += tr("Ver información") to { showInfo(app) }
            }
            isFrozen -> {
                entries += tr("Restaurar (descongelar)") to { runRestore(app) }
                entries += tr("Quitar (automático)") to { confirmRemove(app) }
                entries += tr("Ver información") to { showInfo(app) }
            }
            else -> {
                entries += tr("Quitar (automático)") to { confirmRemove(app) }
                entries += tr("Congelar…") to { showFreezeDialog(app) }
                entries += tr("Ver información") to { showInfo(app) }
            }
        }
        GlassDialogBuilder(requireContext())
            .setTitle("${app.label}\n" + tr("Riesgo: {0}", tr(app.risk.level.label)))
            .setItems(entries.map { it.first }.toTypedArray()) { _, which -> entries[which].second() }
            .setNegativeButton(tr("Cerrar"), null)
            .show()
    }

    private fun riskText(app: DebloatApp): String =
        tr("Riesgo: {0}", tr(app.risk.level.label)) + "\n" + tr(app.risk.reason)

    private fun confirmRemove(app: DebloatApp) {
        val extra = when (app.risk.level) {
            RiskLevel.UNSAFE ->
                "\n\n" + tr("PELIGRO: quitar esto puede dejar el teléfono sin funcionar (sin pantalla de inicio, sin llamadas o sin arrancar). No lo hagas salvo que sepas cómo recuperarlo.")
            RiskLevel.EXPERT ->
                "\n\n" + tr("Solo para usuarios avanzados: puede romper funciones del sistema. Considera Congelar primero, que es reversible.")
            RiskLevel.UNKNOWN ->
                "\n\n" + tr("No hay datos de esta app. Prueba primero con Congelar.")
            else -> ""
        }
        GlassDialogBuilder(requireContext())
            .setTitle(tr("Quitar {0}", app.label))
            .setMessage(
                riskText(app) + extra + "\n\n" +
                    tr("Se prueba en orden:\n1 · Desinstalar para el usuario 0\n2 · Si falla, deshabilitar\n3 · Si también falla, congelar para que no gaste RAM\n\nTodo es reversible: la encontrarás en Eliminadas o Congeladas.")
            )
            .setPositiveButton(tr("Quitar")) { _, _ ->
                if (app.risk.level == RiskLevel.UNSAFE) {
                    GlassDialogBuilder(requireContext())
                        .setTitle(tr("¿Seguro?"))
                        .setMessage(tr("{0} está marcada como PELIGROSA. Confirma que entiendes el riesgo.", app.label))
                        .setPositiveButton(tr("Sí, quitar")) { _, _ -> runRemoval(app) }
                        .setNegativeButton(tr("Cancelar"), null)
                        .show()
                } else {
                    runRemoval(app)
                }
            }
            .setNegativeButton(tr("Cancelar"), null)
            .show()
    }

    private fun runRemoval(app: DebloatApp) {
        val ctx = requireContext()
        val ops = PackageOps(PrivilegeHolder.get(ctx))
        val progress = RemovalProgress(ctx, app.label).also { it.show() }
        viewLifecycleOwner.lifecycleScope.launch {
            val r = ops.removeSmart(app.packageName) { stage, state -> progress.step(stage, state) }
            val outcome = r.getOrNull()
            if (outcome != null) {
                if (outcome.stage == PackageOps.RemoveStage.FREEZE) {
                    FrozenStore.add(ctx.applicationContext, app.packageName)
                } else {
                    FrozenStore.remove(ctx.applicationContext, app.packageName)
                }
                val how = when (outcome.stage) {
                    PackageOps.RemoveStage.UNINSTALL -> tr("Quedó desinstalada. Puedes reinstalarla desde la pestaña Eliminadas.")
                    PackageOps.RemoveStage.DISABLE -> tr("No se pudo desinstalar, así que quedó deshabilitada. Está en la pestaña Congeladas.")
                    PackageOps.RemoveStage.FREEZE -> tr("No se pudo desinstalar ni deshabilitar, así que quedó congelada: suspendida y sin gastar RAM. Está en la pestaña Congeladas.")
                }
                progress.finish(how)
            } else {
                progress.finish(tr("Fallo: {0}", r.exceptionOrNull()?.message))
            }
            if (context != null) load()
        }
    }

    private fun runRestore(app: DebloatApp) {
        val ctx = requireContext()
        val ops = PackageOps(PrivilegeHolder.get(ctx))
        Toast.makeText(ctx, tr("Restaurando {0}…", app.label), Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            val r = ops.restoreApp(app.packageName)
            if (r.isSuccess) FrozenStore.remove(ctx.applicationContext, app.packageName)
            val c = context ?: return@launch
            Toast.makeText(
                c,
                if (r.isSuccess) tr("Restaurada: {0}", app.label) else tr("Fallo: {0}", r.exceptionOrNull()?.message),
                Toast.LENGTH_LONG
            ).show()
            load()
        }
    }

    private fun runDebloat(app: DebloatApp, action: DebloatAction) {
        val ops = PackageOps(PrivilegeHolder.get(requireContext()))
        Toast.makeText(requireContext(), tr("{0}: {1}…", tr(action.title), app.label), Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            val r = ops.applyDebloat(app.packageName, action)
            val ctx = context ?: return@launch
            Toast.makeText(
                ctx,
                r.getOrNull() ?: tr("Fallo: {0}", r.exceptionOrNull()?.message),
                Toast.LENGTH_LONG
            ).show()
            load()
        }
    }

    // ------------------------------------------------------------------ congelar

    private fun showFreezeDialog(app: DebloatApp) {
        val levels = FreezeLevel.menuOrder
        val labels = levels.map { tr(it.title) + "\n" + tr(it.description) }.toTypedArray()
        GlassDialogBuilder(requireContext())
            .setTitle(tr("Congelar {0}", app.label))
            .setItems(labels) { _, which -> runFreeze(app, levels[which]) }
            .setNegativeButton(tr("Cerrar"), null)
            .show()
    }

    private fun runFreeze(app: DebloatApp, level: FreezeLevel) {
        val ops = PackageOps(PrivilegeHolder.get(requireContext()))
        viewLifecycleOwner.lifecycleScope.launch {
            val r = ops.applyFreeze(app.packageName, level)
            val ctx = context ?: return@launch
            Toast.makeText(
                ctx,
                r.getOrNull() ?: tr("Fallo: {0}", r.exceptionOrNull()?.message),
                Toast.LENGTH_LONG
            ).show()
            load()
        }
    }

    // ------------------------------------------------------------------ información

    private fun showInfo(app: DebloatApp) {
        Toast.makeText(requireContext(), tr("Calculando hash…"), Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            val ctx = context ?: return@launch
            val r = DebloatRepository.details(ctx, app.packageName)
            val d = r.getOrNull()
            val text = if (d == null) {
                tr("No se pudo leer la información: {0}", r.exceptionOrNull()?.message)
            } else {
                buildString {
                    appendLine(tr("Nombre: {0}", app.label))
                    appendLine(tr("Paquete: {0}", d.packageName))
                    appendLine(tr("Versión: {0} ({1})", d.versionName, d.versionCode))
                    appendLine(
                        tr("Peso del APK: {0}", DebloatRepository.formatSize(d.apkSizeBytes)) +
                            if (d.splitCount > 0) tr(" (base + {0} splits)", d.splitCount) else ""
                    )
                    appendLine(tr("SDK mínimo / objetivo: {0} / {1}", d.minSdk, d.targetSdk))
                    appendLine(tr("UID: {0}", d.uid))
                    appendLine(tr("Tipo: {0}{1}", if (app.isSystem) tr("sistema") else tr("usuario"), if (app.updatedSystem) tr(" (actualizada)") else ""))
                    appendLine(tr("Ruta: {0}", d.sourceDir))
                    appendLine()
                    appendLine(tr("Firma (SHA-256 del certificado):"))
                    if (d.signerSha256.isEmpty()) appendLine("—") else d.signerSha256.forEach { appendLine(it) }
                    appendLine()
                    appendLine(tr("Hash del APK (SHA-256):"))
                    appendLine(d.apkSha256)
                    appendLine()
                    append(riskText(app))
                }
            }
            val tv = TextView(ctx).apply {
                this.text = text
                setTextIsSelectable(true)
                typeface = Typeface.MONOSPACE
                textSize = 12f
                setPadding(48, 24, 48, 24)
            }
            GlassDialogBuilder(ctx)
                .setTitle(tr("Información"))
                .setView(ScrollView(ctx).apply { addView(tv) })
                .setPositiveButton(tr("Cerrar"), null)
                .show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
