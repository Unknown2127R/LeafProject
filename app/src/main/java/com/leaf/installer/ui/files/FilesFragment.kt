package com.leaf.installer.ui.files

import com.leaf.installer.ui.common.GlassDialogBuilder
import com.leaf.installer.util.tr
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.os.Environment
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.leaf.installer.data.files.FileEntry
import com.leaf.installer.data.files.FileTypes
import com.leaf.installer.ui.install.InstallActivity
import com.leaf.installer.databinding.FragmentFilesBinding
import com.leaf.installer.ui.theme.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * File manager BÁSICO v1.0 — solo lo necesario para el instalador:
 * - Navegar carpetas y listar archivos
 * - Filtro por APK / XAPK / APKS / APKM
 * - Instalar desde la lista (Shizuku)
 * - Ofrecer borrar el instalador tras instalarlo
 * - Icono real o genérico por tipo
 *
 * Fuera de v1.0: compresión, cifrado, editor, mover/copiar avanzado.
 */
class FilesFragment : Fragment() {

    companion object {
        private val INSTALLER_EXTS = setOf("apk", "xapk", "apks", "apkm")
        private var lastPath: String? = null
    }

    private var _binding: FragmentFilesBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: FileAdapter
    private val extRoot: String = Environment.getExternalStorageDirectory().absolutePath
    private var currentPath: String = lastPath ?: "${extRoot}/Download"
    private var filterInstallersOnly = true
    /** Instaladores marcados, en el orden en que se instalarán. */
    private val picked = LinkedHashSet<String>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFilesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyTheme()

        adapter = FileAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            onClick = { entry ->
                if (entry.isDir) {
                    navigateTo(entry.path)
                } else if (FileTypes.extensionOf(entry.name) in INSTALLER_EXTS) {
                    if (picked.isEmpty()) confirmInstall(entry) else toggle(entry.path)
                } else {
                    Toast.makeText(requireContext(), entry.name, Toast.LENGTH_SHORT).show()
                }
            },
            onLongClick = { entry ->
                if (!entry.isDir && FileTypes.extensionOf(entry.name) in INSTALLER_EXTS) {
                    toggle(entry.path)
                }
            }
        )
        binding.rvFiles.layoutManager = LinearLayoutManager(requireContext())
        binding.rvFiles.adapter = adapter

        binding.btnUp.setOnClickListener {
            val parent = File(currentPath).parentFile
            if (parent != null && parent.canRead()) {
                navigateTo(parent.absolutePath)
            }
        }

        binding.tvInfo.text = tr("Mantén pulsado para elegir varios")
        binding.btnClearSel.setOnClickListener { clearSelection() }
        binding.btnInstallSel.setOnClickListener {
            val paths = ArrayList(picked)
            clearSelection()
            startActivity(
                Intent(requireContext(), InstallActivity::class.java)
                    .putStringArrayListExtra(InstallActivity.EXTRA_PATHS, paths)
            )
        }
        showSelection()

        binding.btnGrant.setOnClickListener { requestAllFiles() }

        // Ocultar controles de funciones fuera de v1.0 si existen en el layout
        hideOutOfScopeControls()

        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val parent = File(currentPath).parentFile
                    if (picked.isNotEmpty()) {
                        clearSelection()
                    } else if (parent != null && parent.canRead() && currentPath != extRoot) {
                        navigateTo(parent.absolutePath)
                    } else {
                        isEnabled = false
                        requireActivity().onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )

        loadDir()
    }

    /** Sin "Acceso a todos los archivos" Android no deja ver los APK de Descargas. */
    private fun requestAllFiles() {
        val app = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:" + requireContext().packageName)
        )
        try {
            startActivity(app)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    override fun onResume() {
        super.onResume()
        // Al volver de Ajustes se refresca la lista
        binding.permCard.visibility =
            if (Environment.isExternalStorageManager()) View.GONE else View.VISIBLE
        loadDir()
    }

    private fun hideOutOfScopeControls() {
        // Botones de selección avanzada / compresión / cifrado del layout antiguo
        val goneIds = listOf(
            "btnRoots", "btnNew", "btnPaste", "btnSort", "btnHidden",
            "selectionBar", "btnSelAll", "btnSelCompress", "btnSelExtract",
            "btnSelEncrypt", "btnSelDecrypt", "btnSelCopy", "btnSelMove",
            "btnSelRename", "btnSelInfo", "btnSelDelete",
            "progressRow", "btnCancelOp"
        )
        for (name in goneIds) {
            try {
                val id = resources.getIdentifier(name, "id", requireContext().packageName)
                if (id != 0) view?.findViewById<View>(id)?.visibility = View.GONE
            } catch (_: Exception) {
            }
        }
    }

    private fun toggle(path: String) {
        if (!picked.remove(path)) picked.add(path)
        showSelection()
    }

    private fun clearSelection() {
        picked.clear()
        showSelection()
    }

    private fun showSelection() {
        adapter.selected = picked.toSet()
        binding.installBar.visibility = if (picked.isEmpty()) View.GONE else View.VISIBLE
        binding.btnInstallSel.text = tr("Instalar ({0})", picked.size)
    }

    private fun navigateTo(path: String) {
        clearSelection()
        currentPath = path
        lastPath = path
        loadDir()
    }

    private fun loadDir() {
        binding.tvPath.text = currentPath
        viewLifecycleOwner.lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) {
                val dir = File(currentPath)
                if (!dir.isDirectory || !dir.canRead()) return@withContext emptyList()
                val children = dir.listFiles() ?: return@withContext emptyList()
                children.map { f ->
                    FileEntry(
                        path = f.absolutePath,
                        name = f.name,
                        isDir = f.isDirectory,
                        size = if (f.isFile) f.length() else -1L,
                        modified = f.lastModified()
                    )
                }.filter { e ->
                    if (e.isDir) true
                    else if (!filterInstallersOnly) true
                    else FileTypes.extensionOf(e.name) in INSTALLER_EXTS
                }.sortedWith(
                    compareBy<FileEntry> { !it.isDir }.thenBy { it.name.lowercase() }
                )
            }
            adapter.submitList(list)
            binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            binding.tvEmpty.text = if (filterInstallersOnly) {
                tr("No hay APK / XAPK / APKS / APKM en esta carpeta")
            } else {
                tr("Carpeta vacía")
            }
        }
    }

    private fun confirmInstall(entry: FileEntry) {
        startActivity(
            Intent(requireContext(), InstallActivity::class.java)
                .putExtra(InstallActivity.EXTRA_PATH, entry.path)
        )
    }

    private fun applyTheme() {
        val theme = ThemeManager.get(requireContext())
        binding.tvPath.setTextColor(theme.textSecondary)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}