package com.leaf.installer.ui.home

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.leaf.installer.data.privilege.PrivilegeHolder
import com.leaf.installer.data.privilege.ShizukuStatus
import com.leaf.installer.databinding.FragmentHomeBinding
import com.leaf.installer.ui.common.LiquidGlass
import com.leaf.installer.ui.settings.ThemeSettingsFragment
import com.leaf.installer.ui.theme.ThemeManager
import com.leaf.installer.util.AppPrefs
import com.leaf.installer.util.tr
import rikka.shizuku.Shizuku

/**
 * Inicio: estado de Shizuku y accesos rápidos.
 *
 * El botón de Shizuku hace lo que dice:
 *  - no instalado  → abre la tienda / la web para instalarlo
 *  - no activo     → ABRE la app de Shizuku (y en cuanto vuelva a estar activo, pide el permiso solo)
 *  - sin permiso   → pide el permiso de Shizuku
 */
class HomeFragment : Fragment() {

    private companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val REQUEST_CODE = 1001
    }

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    /** true tras abrir la app de Shizuku desde aquí: al volver a estar activo, se pide el permiso. */
    private var awaitingShizuku = false

    private val binderListener = Shizuku.OnBinderReceivedListener {
        activity?.runOnUiThread {
            refreshStatus()
            maybeAutoRequestPermission()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        activity?.runOnUiThread { refreshStatus() }
    }

    // El interruptor "ADB propio" de Ajustes muestra u oculta su tarjeta al momento
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppPrefs.KEY_SHOW_OWN_ADB) activity?.runOnUiThread { applyAdbVisibility() }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyTheme()
        applyAdbVisibility()
        refreshStatus()

        binding.btnRequestShizuku.setOnClickListener { onShizukuButton() }

        binding.btnOpenTheme.setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(com.leaf.installer.R.id.fragmentContainer, ThemeSettingsFragment())
                .addToBackStack(null)
                .commit()
        }

        Shizuku.addBinderReceivedListener(binderListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        AppPrefs.prefs(requireContext()).registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onResume() {
        super.onResume()
        // Al volver desde la app de Shizuku se actualiza el estado y, si hace falta, se pide el permiso
        refreshStatus()
        maybeAutoRequestPermission()
    }

    private fun onShizukuButton() {
        val ctx = requireContext()
        when (PrivilegeHolder.get(ctx).shizukuStatus()) {
            ShizukuStatus.NOT_INSTALLED -> {
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$SHIZUKU_PACKAGE"))
                    )
                } catch (_: Exception) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/")))
                }
            }
            ShizukuStatus.NOT_RUNNING -> {
                if (openShizukuApp()) {
                    awaitingShizuku = true
                    Toast.makeText(
                        ctx,
                        tr("Inicia Shizuku desde su app (ADB o root) y vuelve a Leaf."),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(ctx, tr("No se pudo abrir la app de Shizuku."), Toast.LENGTH_LONG).show()
                }
            }
            ShizukuStatus.NO_PERMISSION -> requestPermission()
            ShizukuStatus.READY -> {
                Toast.makeText(ctx, tr("Shizuku ya está listo."), Toast.LENGTH_SHORT).show()
            }
        }
        refreshStatus()
    }

    private fun openShizukuApp(): Boolean {
        val intent = requireContext().packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Pide el permiso; si Shizuku ya lo bloqueó ("no volver a preguntar"), manda a su app. */
    private fun requestPermission() {
        val ctx = context ?: return
        try {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshStatus()
                return
            }
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                Toast.makeText(
                    ctx,
                    tr("Shizuku bloqueó la petición. Concede el permiso a Leaf desde la app Shizuku."),
                    Toast.LENGTH_LONG
                ).show()
                openShizukuApp()
            } else {
                Shizuku.requestPermission(REQUEST_CODE)
            }
        } catch (_: Exception) {
            Toast.makeText(ctx, tr("No se pudo pedir el permiso de Shizuku."), Toast.LENGTH_LONG).show()
        }
    }

    private fun maybeAutoRequestPermission() {
        if (!awaitingShizuku || _binding == null) return
        if (PrivilegeHolder.get(requireContext()).shizukuStatus() == ShizukuStatus.NO_PERMISSION) {
            awaitingShizuku = false
            requestPermission()
        }
    }

    fun refreshStatus() {
        val b = _binding ?: return
        val pm = PrivilegeHolder.get(requireContext())
        val status = pm.shizukuStatus()
        b.tvStatus.text = when (status) {
            ShizukuStatus.READY -> tr("Estado: Shizuku listo")
            ShizukuStatus.NO_PERMISSION -> tr("Estado: Shizuku corriendo · falta permiso")
            ShizukuStatus.NOT_RUNNING -> tr("Estado: Shizuku instalado · no está activo")
            ShizukuStatus.NOT_INSTALLED -> tr("Estado: Shizuku no instalado")
        }
        b.btnRequestShizuku.text = when (status) {
            ShizukuStatus.READY -> tr("Shizuku OK")
            ShizukuStatus.NO_PERMISSION -> tr("Conceder permiso Shizuku")
            ShizukuStatus.NOT_RUNNING -> tr("Abrir Shizuku")
            ShizukuStatus.NOT_INSTALLED -> tr("Instalar Shizuku")
        }
    }

    private fun applyAdbVisibility() {
        val b = _binding ?: return
        b.adbCard.visibility = if (AppPrefs.showOwnAdb(requireContext())) View.VISIBLE else View.GONE
    }

    private fun applyTheme() {
        val theme = ThemeManager.get(requireContext())
        val density = resources.displayMetrics.density

        listOf(binding.headerCard, binding.adbCard, binding.quickActionsCard).forEach { card ->
            card.background = theme.buildRippleCard(density)
        }

        binding.tvTitle.setTextColor(theme.textPrimary)
        binding.tvSubtitle.setTextColor(theme.textSecondary)
        binding.tvStatus.setTextColor(theme.accentColor)

        LiquidGlass.animateAppear(binding.headerCard, delayMs = 0)
        LiquidGlass.animateAppear(binding.adbCard, delayMs = 50)
        LiquidGlass.animateAppear(binding.quickActionsCard, delayMs = 100)
    }

    override fun onDestroyView() {
        try {
            Shizuku.removeBinderReceivedListener(binderListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
        } catch (_: Exception) {
        }
        context?.let { AppPrefs.prefs(it).unregisterOnSharedPreferenceChangeListener(prefsListener) }
        super.onDestroyView()
        _binding = null
    }
}
