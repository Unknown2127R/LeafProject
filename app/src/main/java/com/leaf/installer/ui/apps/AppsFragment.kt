package com.leaf.installer.ui.apps

import com.leaf.installer.ui.common.GlassDialogBuilder
import com.leaf.installer.util.tr
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.leaf.installer.data.privilege.PrivilegeHolder
import com.leaf.installer.databinding.FragmentAppsBinding
import com.leaf.installer.ui.debloat.SimplePackageAdapter
import com.leaf.installer.ui.theme.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Instalador v1.0: selección SAF + instalación vía Shizuku.
 * Soporta APK (y el file manager básico cubre XAPK/APKS/APKM).
 */
class AppsFragment : Fragment() {

    private var _binding: FragmentAppsBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAppsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val theme = ThemeManager.get(requireContext())
        binding.headerCard.background =
            theme.buildCardDrawable(resources.displayMetrics.density)
        binding.rvApps.layoutManager = LinearLayoutManager(requireContext())

        // Se usa el explorador propio (pestaña Archivos), no el del sistema
        binding.btnInstallApk.setOnClickListener {
            (parentFragment as? AppsHubFragment)?.select(true)
        }

        binding.btnListUserApps.setOnClickListener { listUserApps() }
    }

    private fun listUserApps() {
        val privilege = PrivilegeHolder.get(requireContext())
        if (!privilege.isReady()) {
            Toast.makeText(requireContext(), tr("Necesitas Shizuku activo"), Toast.LENGTH_SHORT).show()
            return
        }
        binding.tvHint.text = tr("Cargando…")
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                privilege.executeShell("pm list packages -3")
            }
            val b = _binding ?: return@launch
            result.fold(
                onSuccess = { out ->
                    val pkgs = out.lines()
                        .map { it.trim().removePrefix("package:").trim() }
                        .filter { it.isNotEmpty() }
                        .sorted()
                    b.tvHint.text = tr("{0} apps de usuario", pkgs.size)
                    b.rvApps.adapter = SimplePackageAdapter(pkgs, viewLifecycleOwner.lifecycleScope) { pkg ->
                        showPackageMenu(pkg)
                    }
                },
                onFailure = { e ->
                    b.tvHint.text = "Error: ${e.message}"
                }
            )
        }
    }

    private fun showPackageMenu(pkg: String) {
        // Deshabilitar/Ocultar (y sus reversos) son lo mismo que Congelar en Debloat,
        // con sus niveles, explicaciones y alternativas si uno falla. Para no duplicarlo
        // con un comando "en seco" aquí, esa acción solo vive en Debloat.
        val options = arrayOf(tr("Desinstalar (user 0)"))
        GlassDialogBuilder(requireContext())
            .setTitle(pkg)
            .setItems(options) { _, which ->
                val cmd = when (which) {
                    0 -> "pm uninstall --user 0 ${pkg}"
                    else -> return@setItems
                }
                runCmd(cmd)
            }
            .show()
    }

    private fun runCmd(cmd: String) {
        val privilege = PrivilegeHolder.get(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { privilege.executeShell(cmd) }
            Toast.makeText(
                requireContext(),
                if (r.isSuccess) tr("OK: {0}", cmd) else tr("Fallo: {0}", r.exceptionOrNull()?.message),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
