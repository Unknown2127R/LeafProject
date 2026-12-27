package com.leaf.installer.ui.settings

import com.leaf.installer.ui.common.GlassDialogBuilder
import com.leaf.installer.ui.common.ColorPickerView
import com.leaf.installer.util.tr
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.leaf.installer.databinding.FragmentThemeSettingsBinding
import com.leaf.installer.premium.PremiumManager
import com.leaf.installer.ui.common.LiquidGlass
import com.leaf.installer.ui.main.MainActivity
import com.leaf.installer.ui.theme.LeafThemeConfig
import com.leaf.installer.ui.theme.ThemeManager
import com.google.android.material.slider.Slider
import java.util.Locale

class ThemeSettingsFragment : Fragment() {

    private var _binding: FragmentThemeSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var current: LeafThemeConfig

    /**
     * Un Slider de Material lanza IllegalStateException si el valor se sale del rango o no
     * cae en un múltiplo del paso. Se ajusta antes de asignarlo.
     */
    private fun com.google.android.material.slider.Slider.setSafe(v: Float) {
        val clamped = v.coerceIn(valueFrom, valueTo)
        value = if (stepSize > 0f) {
            val snapped = valueFrom + Math.round((clamped - valueFrom) / stepSize) * stepSize
            snapped.coerceIn(valueFrom, valueTo)
        } else {
            clamped
        }
    }

    private val backdropListener = android.widget.CompoundButton.OnCheckedChangeListener { _, on ->
        current = current.copy(liquidBackdrop = on)
        ThemeManager.save(requireContext(), current)
        (activity as? MainActivity)?.applyThemeToChrome()
    }

    /** Guarda el tema actual y lo aplica a toda la app al momento (ya no hace falta un botón Aplicar). */
    private fun persist() {
        ThemeManager.save(requireContext(), current)
        (activity as? MainActivity)?.applyThemeToChrome()
    }

    private val textChips = ArrayList<MaterialButton>()

    private fun buildTextModeChips(density: Float) {
        val ctx = requireContext()
        binding.textModeContainer.removeAllViews()
        textChips.clear()
        listOf(tr("Del tema"), tr("Blanco"), tr("Negro"), tr("Propio")).forEachIndexed { i, label ->
            val preview = when (i) {
                1 -> current.copy(textPrimary = Color.WHITE)
                2 -> current.copy(textPrimary = Color.BLACK)
                3 -> current.copy(textPrimary = current.textCustomColor)
                else -> current
            }
            val btn = MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .also { if (i < 3) it.marginEnd = (4 * density).toInt() }
                minWidth = 0
                minimumWidth = 0
                setPadding(0, paddingTop, 0, paddingBottom)
                textSize = 12f
                setOnClickListener {
                    if (i == 3) {
                        showTextColorPicker(density)
                    } else {
                        current = current.copy(textMode = i)
                        persist()
                        refreshTextChips()
                    }
                }
            }
            LiquidGlass.jellify(btn, preview, fixed = true)
            textChips += btn
            binding.textModeContainer.addView(btn)
        }
        refreshTextChips()
    }

    /** Selector libre (gratis) para el color del texto. */
    private fun showTextColorPicker(density: Float) {
        val ctx = requireContext()
        val start = if (current.textMode == 3) current.textCustomColor
            else ThemeManager.get(ctx).textPrimary
        val picker = ColorPickerView(ctx, start)
        GlassDialogBuilder(ctx)
            .setTitle(tr("Color del texto"))
            .setView(ScrollView(ctx).apply { addView(picker) })
            .setNegativeButton(tr("Cancelar"), null)
            .setPositiveButton(tr("Aceptar")) { _, _ ->
                current = current.copy(textMode = 3, textCustomColor = picker.color)
                persist()
                buildTextModeChips(density)
            }
            .show()
    }

    private fun refreshTextChips() {
        textChips.forEachIndexed { i, b ->
            val active = current.textMode == i
            LiquidGlass.setJellyActive(b, active)
            b.alpha = if (active) 1f else 0.85f
        }
    }

    private fun animLabel(v: Float) =
        tr("Velocidad de animaciones: {0}×", String.format(Locale.US, "%.1f", v))

    /** Botones de preset por nombre, para marcar cuál está activo. */
    private val presetButtons = LinkedHashMap<String, MaterialButton>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentThemeSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        presetButtons.clear()
        current = ThemeManager.getRaw(requireContext())
        val density = resources.displayMetrics.density
        binding.headerCard.background = current.buildRippleCard(density)
        LiquidGlass.attachPressAnimation(binding.headerCard, current, density)
        LiquidGlass.animateAppear(binding.headerCard, 0)
        LiquidGlass.animateAppear(binding.colorsRow, 40)

        binding.sliderRadius.setSafe(current.cornerRadiusDp)
        binding.sliderBlur.setSafe(current.blurRadiusPx.toFloat())

        binding.switchBackdrop.isChecked = current.liquidBackdrop
        binding.switchBackdrop.setOnCheckedChangeListener(backdropListener)

        // Texto y paneles (gratis) + velocidad de animaciones
        buildTextModeChips(density)
        binding.switchDarkPanels.isChecked = current.darkPanels
        binding.switchDarkPanels.setOnCheckedChangeListener { _, on ->
            current = current.copy(darkPanels = on)
            persist()
        }
        binding.sliderAnim.setSafe(current.animSpeed)
        binding.tvAnimLabel.text = animLabel(binding.sliderAnim.value)
        binding.sliderAnim.addOnChangeListener { _, value, _ ->
            binding.tvAnimLabel.text = animLabel(value)
        }
        binding.sliderAnim.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                current = current.copy(animSpeed = slider.value)
                persist()
            }
        })

        // Radio y blur se aplican al soltar el control (sin botón de "Aplicar")
        val applyOnRelease = object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                current = if (slider.id == binding.sliderRadius.id) {
                    current.copy(cornerRadiusDp = slider.value)
                } else if (PremiumManager.verify(requireContext())) {
                    current.copy(blurRadiusPx = slider.value.toInt())
                } else {
                    current
                }
                persist()
            }
        }
        binding.sliderRadius.addOnSliderTouchListener(applyOnRelease)
        // Se guarda en cuanto cambia, aunque el gesto se corte antes de soltar
        binding.sliderRadius.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                current = current.copy(cornerRadiusDp = value)
                ThemeManager.save(requireContext(), current)
            }
        }
        binding.sliderBlur.addOnSliderTouchListener(applyOnRelease)

        val isPremium = PremiumManager.isPremium(requireContext())
        applyPremiumLocks(isPremium)
        refreshSwatches(density)

        ThemeManager.presets().forEach { (name, cfg) ->
            val btn = MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = name
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).also { it.bottomMargin = (8 * density).toInt() }

                // Muestra los 3 colores del preset como una gota degradada
                val size = (26 * density).toInt()
                icon = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(cfg.accentColor, cfg.secondaryColor, cfg.tertiaryColor)
                ).apply {
                    shape = GradientDrawable.OVAL
                    setSize(size, size)
                    setStroke((1.5f * density).toInt(), Color.argb(110, 255, 255, 255))
                }
                iconTint = null
                iconSize = size
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                iconPadding = (14 * density).toInt()
                cornerRadius = (cfg.cornerRadiusDp * density).toInt()
                setTextColor(cfg.textPrimary)

                setOnClickListener {
                    // El preset cambia colores y estilo, pero NO el color de texto, el tipo de panel
                    // ni la velocidad de animaciones que el usuario ya eligió aparte
                    current = cfg.copy(
                        textMode = current.textMode,
                        liquidBackdrop = current.liquidBackdrop,
                        cornerRadiusDp = current.cornerRadiusDp,
                        textCustomColor = current.textCustomColor,
                        darkPanels = current.darkPanels,
                        animSpeed = current.animSpeed
                    )
                    ThemeManager.save(requireContext(), current)
                    binding.switchBackdrop.setOnCheckedChangeListener(null)
                    binding.switchBackdrop.isChecked = current.liquidBackdrop
                    binding.switchBackdrop.setOnCheckedChangeListener(backdropListener)
                    (activity as? MainActivity)?.applyThemeToChrome()
                    binding.headerCard.background = current.buildCardDrawable(density)
                    binding.sliderRadius.setSafe(current.cornerRadiusDp)
                    binding.sliderBlur.setSafe(current.blurRadiusPx.toFloat())
                    refreshSwatches(density)
                    refreshPresetSelection(density)
                    LiquidGlass.retintButtons(binding.root, ThemeManager.get(requireContext()))
                    buildTextModeChips(density)
                }
                // Cada botón de preset se ve con SU propio tema (gelatina de sus colores)
                LiquidGlass.jellify(this, cfg, fixed = true)
            }
            presetButtons[name] = btn
            binding.presetsContainer.addView(btn)
        }
        refreshPresetSelection(density)

        binding.swatchPrimary.setOnClickListener {
            if (!guardPremium()) return@setOnClickListener
            showColorPicker(tr("Color primario")) { c ->
                current = current.copy(accentColor = c)
                refreshSwatches(density)
                persist()
            }
        }
        binding.swatchSecondary.setOnClickListener {
            if (!guardPremium()) return@setOnClickListener
            showColorPicker(tr("Color secundario")) { c ->
                current = current.copy(secondaryColor = c)
                refreshSwatches(density)
                persist()
            }
        }
        binding.swatchTertiary.setOnClickListener {
            if (!guardPremium()) return@setOnClickListener
            showColorPicker(tr("Color terciario")) { c ->
                current = current.copy(tertiaryColor = c)
                refreshSwatches(density)
                persist()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PremiumManager.invalidate()
        applyPremiumLocks(PremiumManager.isPremium(requireContext()))
    }

    private fun applyPremiumLocks(isPremium: Boolean) {
        binding.sliderBlur.isEnabled = isPremium
        binding.swatchPrimary.isEnabled = isPremium
        binding.swatchSecondary.isEnabled = isPremium
        binding.swatchTertiary.isEnabled = isPremium
        val alpha = if (isPremium) 1f else 0.45f
        binding.colorsRow.alpha = alpha
        binding.sliderBlur.alpha = alpha
        binding.tvColorsLabel.text = if (isPremium) tr("Colores") else tr("Colores (Premium 🔒)")
        binding.tvBlurLabel.text = if (isPremium) tr("Blur (px, Android 12+)") else tr("Blur (px) · Premium 🔒")
    }

    private fun guardPremium(): Boolean {
        if (PremiumManager.verify(requireContext())) return true
        Toast.makeText(
            requireContext(),
            tr("Los colores de acento y el blur requieren Premium.\nInstala la APK llave (com.leaf.installer.key)."),
            Toast.LENGTH_LONG
        ).show()
        return false
    }

    /** Resalta el preset activo con borde del color del propio preset. */
    private fun refreshPresetSelection(density: Float) {
        ThemeManager.presets().forEach { (name, cfg) ->
            val btn = presetButtons[name] ?: return@forEach
            val active = cfg.windowTintColor == current.windowTintColor &&
                cfg.accentColor == current.accentColor
            LiquidGlass.setJellyActive(btn, active)
            btn.alpha = if (active) 1f else 0.85f
        }
    }

    private fun refreshSwatches(density: Float) {
        binding.swatchPrimary.background = current.buildColorSwatch(current.accentColor, density)
        binding.swatchSecondary.background = current.buildColorSwatch(current.secondaryColor, density)
        binding.swatchTertiary.background = current.buildColorSwatch(current.tertiaryColor, density)
    }

    private fun showColorPicker(title: String, onPick: (Int) -> Unit) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val pad = (12 * density).toInt()

        val grid = GridLayout(ctx).apply {
            columnCount = 6
            setPadding(pad, pad, pad, pad)
        }

        ThemeManager.palette().forEach { color ->
            val size = (40 * density).toInt()
            val swatch = View(ctx).apply {
                layoutParams = GridLayout.LayoutParams().apply {
                    width = size
                    height = size
                    setMargins((4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt())
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke((1.5f * density).toInt(), Color.argb(100, 255, 255, 255))
                }
                setOnClickListener {
                    onPick(color)
                    (it.tag as? AlertDialog)?.dismiss()
                }
            }
            grid.addView(swatch)
        }

        val scroll = ScrollView(ctx).apply { addView(grid) }
        val dialog = GlassDialogBuilder(ctx)
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton(tr("Cancelar"), null)
            .create()

        for (i in 0 until grid.childCount) {
            grid.getChildAt(i).tag = dialog
        }
        dialog.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
