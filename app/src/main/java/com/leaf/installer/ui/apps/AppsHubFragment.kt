package com.leaf.installer.ui.apps

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.leaf.installer.R
import com.leaf.installer.ui.files.FilesFragment
import com.leaf.installer.ui.theme.ThemeManager

/** Un solo apartado: apps instaladas y explorador de instaladores. */
class AppsHubFragment : Fragment() {

    private var showFiles = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_apps_hub, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        showFiles = savedInstanceState?.getBoolean("files") ?: showFiles
        view.findViewById<View>(R.id.chipInstalled).setOnClickListener { select(false) }
        view.findViewById<View>(R.id.chipFiles).setOnClickListener { select(true) }
        paintChips(view)
        if (childFragmentManager.findFragmentById(R.id.appsContainer) == null) openChild()
    }

    fun select(files: Boolean) {
        if (files == showFiles) return
        showFiles = files
        view?.let { paintChips(it) }
        openChild()
    }

    private fun openChild() {
        childFragmentManager.beginTransaction()
            .replace(R.id.appsContainer, if (showFiles) FilesFragment() else AppsFragment())
            .commit()
    }

    private fun paintChips(root: View) {
        val cfg = ThemeManager.get(requireContext())
        val d = resources.displayMetrics.density
        listOf(R.id.chipInstalled to !showFiles, R.id.chipFiles to showFiles).forEach { (id, on) ->
            root.findViewById<View>(id).background = if (on) {
                GradientDrawable().apply {
                    cornerRadius = cfg.cornerRadiusDp * d
                    setColor((cfg.accentColor and 0x00FFFFFF) or 0x44000000)
                }
            } else {
                null
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("files", showFiles)
    }
}
