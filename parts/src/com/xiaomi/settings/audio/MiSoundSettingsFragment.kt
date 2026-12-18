/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.audio

import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SeekBarPreference
import androidx.preference.SwitchPreferenceCompat
import com.xiaomi.settings.R
import java.util.Locale

class MiSoundSettingsFragment :
    PreferenceFragmentCompat(),
    Preference.OnPreferenceChangeListener,
    EqBandEditDialog.Listener,
    GraphicEqDialog.Listener {

    companion object {
        private const val TAG = "MiSoundSettingsFragment"

        // Master / Bose 2.1 keys
        private const val SETTING_KEY = "misound_enabled"
        private const val ENGINE_SETTING_KEY = "misound_engine"
        private const val MODE_SETTING_KEY = "misound_mode"

        private const val DEFAULT_ENABLED = 1
        private const val DEFAULT_ENGINE = 0 // Bose Classic (Dolby 2.1)
        private const val DEFAULT_MODE = 1 // Bass Boost

        // Category keys for engine-aware visibility
        private const val CAT_BOSE_AUDIO = "cat_bose_audio"
        private const val CAT_GRAPHIC_EQ = "cat_graphic_eq"
        private const val CAT_DOLBY_TUNING = "cat_dolby_tuning"
        private const val CAT_MISOUND_TUNING = "cat_misound_tuning"

        // Native 10-band Graphic Equalizer
        private const val GEQ_ENABLED_KEY = "misound_geq_enabled"
        private const val GEQ_PRESET_KEY = "misound_geq_preset"
        private const val GEQ_CUSTOM_KEY = "misound_geq_custom"
        private const val GEQ_BANDS_KEY = "misound_geq_bands"

        // Dolby DAP (Bose Classic)
        private const val DOLBY_IEQ_KEY = "misound_dolby_ieq"
        private const val DOLBY_DIALOG_ENABLE_KEY = "misound_dolby_dialog_enable"
        private const val DOLBY_DIALOG_AMOUNT_KEY = "misound_dolby_dialog_amount"
        private const val DOLBY_LEVELER_ENABLE_KEY = "misound_dolby_volume_leveler"
        private const val DOLBY_LEVELER_AMOUNT_KEY = "misound_dolby_volume_leveler_amount"
        private const val DOLBY_VIRTUAL_BASS_KEY = "misound_dolby_virtual_bass"
        private const val DOLBY_VIRTUALIZER_KEY = "misound_dolby_surround_virtualizer"

        // MiSound (Bose Balanced)
        private const val MISOUND_3D_SURROUND_KEY = "misound_3d_surround"

        // Per-speaker EarpieceEQ keys
        private const val EQ_ENABLED_KEY = "misound_eq_enabled"
        private const val EQ_APPLY_EAR_KEY = "misound_eq_apply_ear"
        private const val EQ_APPLY_BOTTOM_KEY = "misound_eq_apply_bottom"
        private const val EQ_APPLY_BACK_KEY = "misound_eq_apply_back"
        private const val EQ_AUTO_ROTATE_KEY = "misound_eq_auto_rotate"
        private const val EQ_AUTO_SUSPEND_KEY = "misound_eq_auto_suspend"
        private const val EQ_EDIT_EARPIECE_KEY = "misound_eq_edit_earpiece"
        private const val EQ_EDIT_BOTTOM_KEY = "misound_eq_edit_bottom"
        private const val EQ_EDIT_BACK_KEY = "misound_eq_edit_back"
        private const val EQ_RESET_EARPIECE_KEY = "misound_eq_reset_earpiece"
        private const val EQ_RESET_BOTTOM_KEY = "misound_eq_reset_bottom"
        private const val EQ_RESET_BACK_KEY = "misound_eq_reset_back"
        private const val EQ_OUTPUT_KEY = "misound_eq_output"
        private const val EQ_FORGET_OUTPUT_KEY = "misound_eq_forget_output"
    }

    private val eqSettings get() = EqSettings.active(requireContext().contentResolver)
    private var preEditPreset: Int = 0

    private val routeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshOutputState()
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        Log.d(TAG, "onCreatePreferences")
        setPreferencesFromResource(R.xml.settings_misound, rootKey)

        // Master & Bose 2.1
        bindSwitch(SETTING_KEY, DEFAULT_ENABLED)
        bindList(ENGINE_SETTING_KEY, DEFAULT_ENGINE)
        bindList(MODE_SETTING_KEY, DEFAULT_MODE)

        // Native 10-band Graphic Equalizer
        bindSwitch(GEQ_ENABLED_KEY, 0)
        bindList(GEQ_PRESET_KEY, 0)
        findPreference<Preference>(GEQ_CUSTOM_KEY)?.apply {
            summary = geqSummary()
            onPreferenceClickListener = Preference.OnPreferenceClickListener {
                showGraphicEqEditor()
                true
            }
        }

        // Dolby DAP (Bose Classic)
        bindList(DOLBY_IEQ_KEY, 2)
        bindSwitch(DOLBY_DIALOG_ENABLE_KEY, 1)
        bindSeekBar(DOLBY_DIALOG_AMOUNT_KEY, 3)
        bindSwitch(DOLBY_LEVELER_ENABLE_KEY, 0)
        bindSeekBar(DOLBY_LEVELER_AMOUNT_KEY, 4)
        bindSwitch(DOLBY_VIRTUAL_BASS_KEY, 1)
        bindSwitch(DOLBY_VIRTUALIZER_KEY, 0)

        // MiSound (Bose Balanced)
        bindSwitch(MISOUND_3D_SURROUND_KEY, 0)

        // Per-speaker EarpieceEQ
        bindEqToggle(EQ_ENABLED_KEY)
        bindEqToggle(EQ_APPLY_EAR_KEY)
        bindEqToggle(EQ_APPLY_BOTTOM_KEY)
        bindEqToggle(EQ_APPLY_BACK_KEY)
        bindEqToggle(EQ_AUTO_ROTATE_KEY)
        bindEqToggle(EQ_AUTO_SUSPEND_KEY)

        findPreference<Preference>(EQ_EDIT_EARPIECE_KEY)?.apply {
            summary = eqSummary(0)
            onPreferenceClickListener = Preference.OnPreferenceClickListener {
                showEqEditor(0)
                true
            }
        }
        findPreference<Preference>(EQ_EDIT_BOTTOM_KEY)?.apply {
            summary = eqSummary(1)
            onPreferenceClickListener = Preference.OnPreferenceClickListener {
                showEqEditor(1)
                true
            }
        }
        findPreference<Preference>(EQ_EDIT_BACK_KEY)?.apply {
            summary = eqSummary(2)
            onPreferenceClickListener = Preference.OnPreferenceClickListener {
                showEqEditor(2)
                true
            }
        }
        findPreference<Preference>(EQ_RESET_EARPIECE_KEY)?.apply {
            onPreferenceClickListener = Preference.OnPreferenceClickListener {
                confirmEqReset(0)
                true
            }
        }
        findPreference<Preference>(EQ_RESET_BOTTOM_KEY)?.apply {
            onPreferenceClickListener = Preference.OnPreferenceClickListener {
                confirmEqReset(1)
                true
            }
        }
        findPreference<Preference>(EQ_RESET_BACK_KEY)?.apply {
            onPreferenceClickListener = Preference.OnPreferenceClickListener {
                confirmEqReset(2)
                true
            }
        }
        findPreference<Preference>(EQ_FORGET_OUTPUT_KEY)?.apply {
            onPreferenceClickListener = Preference.OnPreferenceClickListener {
                confirmForgetOutput()
                true
            }
        }

        refreshEngineVisibility()
    }

    override fun onStart() {
        super.onStart()
        requireContext().contentResolver.registerContentObserver(
            Settings.System.getUriFor(RouteProfilesUi.KEY_ROUTE_ACTIVE),
            false,
            routeObserver,
            UserHandle.USER_CURRENT,
        )
    }

    override fun onResume() {
        super.onResume()
        refreshEngineVisibility()
        refreshOutputState()
    }

    override fun onStop() {
        requireContext().contentResolver.unregisterContentObserver(routeObserver)
        super.onStop()
    }

    private fun refreshEngineVisibility(
        enabledOverride: Boolean? = null,
        engineOverride: Int? = null,
    ) {
        val resolver = requireContext().contentResolver
        val masterEnabled = enabledOverride ?: (getSystemInt(SETTING_KEY, DEFAULT_ENABLED) == 1)
        val engine = engineOverride ?: getSystemInt(ENGINE_SETTING_KEY, DEFAULT_ENGINE)

        findPreference<PreferenceCategory>(CAT_BOSE_AUDIO)?.isEnabled = masterEnabled
        findPreference<PreferenceCategory>(CAT_GRAPHIC_EQ)?.isEnabled = masterEnabled
        findPreference<PreferenceCategory>(CAT_DOLBY_TUNING)?.apply {
            isVisible = engine == 0
            isEnabled = masterEnabled
        }
        findPreference<PreferenceCategory>(CAT_MISOUND_TUNING)?.apply {
            isVisible = engine == 1
            isEnabled = masterEnabled
        }
        findPreference<Preference>(GEQ_CUSTOM_KEY)?.summary = geqSummary()
        refreshBackSpeakerState(masterEnabled, engine)
    }

    private fun refreshBackSpeakerState(
        masterEnabled: Boolean = getSystemInt(SETTING_KEY, DEFAULT_ENABLED) == 1,
        engine: Int = getSystemInt(ENGINE_SETTING_KEY, DEFAULT_ENGINE),
    ) {
        val resolver = requireContext().contentResolver
        val known = RouteProfilesUi.isKnown(resolver)
        val external = RouteProfilesUi.isExternal(resolver)
        val eqEnabled = eqSettings.enabled
        val backVisible = eqEnabled && !external
        val dolbyActive = masterEnabled && engine == 0
        val backEnabled = known && eqEnabled && dolbyActive

        findPreference<SwitchPreferenceCompat>(EQ_APPLY_BACK_KEY)?.apply {
            isVisible = backVisible
            isEnabled = backEnabled
            setSummary(if (dolbyActive) R.string.eq_apply_back_summary else R.string.eq_apply_back_requires_dolby)
        }
        findPreference<Preference>(EQ_EDIT_BACK_KEY)?.apply {
            isVisible = backVisible
            isEnabled = backEnabled
        }
        findPreference<Preference>(EQ_RESET_BACK_KEY)?.apply {
            isVisible = backVisible
            isEnabled = backEnabled
        }
    }

    private fun refreshOutputState() {
        val resolver = requireContext().contentResolver
        val known = RouteProfilesUi.isKnown(resolver)
        val external = RouteProfilesUi.isExternal(resolver)
        val name = RouteProfilesUi.activeName(resolver)
        val weak = RouteProfilesUi.isWeak(resolver)

        findPreference<Preference>(EQ_OUTPUT_KEY)?.apply {
            val label = when {
                !known -> getString(R.string.eq_route_unknown)
                !external -> getString(R.string.eq_route_builtin)
                else -> name.ifEmpty { getString(R.string.eq_route_external) }
            }
            val hint = when {
                !known -> getString(R.string.eq_route_unknown_hint)
                external && EqSettings(resolver).autoSuspend() ->
                    getString(R.string.eq_route_paused_hint)
                external -> getString(R.string.eq_route_active_hint) +
                    if (weak) "\n" + getString(R.string.eq_route_weak_hint) else ""
                else -> ""
            }
            summary = if (hint.isEmpty()) label else "$label\n$hint"
        }

        bindEqToggle(EQ_ENABLED_KEY)
        bindEqToggle(EQ_APPLY_EAR_KEY)
        bindEqToggle(EQ_APPLY_BOTTOM_KEY)
        bindEqToggle(EQ_APPLY_BACK_KEY)
        bindEqToggle(EQ_AUTO_ROTATE_KEY)
        bindEqToggle(EQ_AUTO_SUSPEND_KEY)

        val eqEnabled = eqSettings.enabled
        val childrenEnabled = known && eqEnabled
        findPreference<Preference>(EQ_ENABLED_KEY)?.isEnabled = known
        findPreference<SwitchPreferenceCompat>(EQ_AUTO_ROTATE_KEY)?.apply {
            isVisible = eqEnabled
            isEnabled = !external && childrenEnabled
        }
        for (key in listOf(
            EQ_OUTPUT_KEY,
            EQ_APPLY_EAR_KEY, EQ_APPLY_BOTTOM_KEY,
            EQ_EDIT_EARPIECE_KEY, EQ_EDIT_BOTTOM_KEY,
            EQ_AUTO_SUSPEND_KEY,
            EQ_RESET_EARPIECE_KEY, EQ_RESET_BOTTOM_KEY,
        )) {
            findPreference<Preference>(key)?.apply {
                isVisible = eqEnabled
                isEnabled = if (key == EQ_OUTPUT_KEY || key == EQ_AUTO_SUSPEND_KEY) known else childrenEnabled
            }
        }
        findPreference<Preference>(EQ_FORGET_OUTPUT_KEY)?.isVisible = eqEnabled && external && known

        findPreference<Preference>(EQ_EDIT_EARPIECE_KEY)?.summary = eqSummary(0)
        findPreference<Preference>(EQ_EDIT_BOTTOM_KEY)?.summary = eqSummary(1)
        findPreference<Preference>(EQ_EDIT_BACK_KEY)?.summary = eqSummary(2)
        refreshBackSpeakerState()
    }

    private fun getSystemInt(key: String, default: Int): Int =
        Settings.System.getIntForUser(
            requireContext().contentResolver,
            key,
            default,
            UserHandle.USER_CURRENT,
        )

    private fun putSystemInt(key: String, value: Int) {
        Settings.System.putIntForUser(
            requireContext().contentResolver,
            key,
            value,
            UserHandle.USER_CURRENT,
        )
    }

    private fun bindSwitch(key: String, default: Int) {
        findPreference<SwitchPreferenceCompat>(key)?.apply {
            isChecked = getSystemInt(key, default) == 1
            onPreferenceChangeListener = this@MiSoundSettingsFragment
        }
    }

    private fun bindList(key: String, default: Int) {
        findPreference<ListPreference>(key)?.apply {
            value = getSystemInt(key, default).toString()
            summary = entry
            onPreferenceChangeListener = this@MiSoundSettingsFragment
        }
    }

    private fun bindSeekBar(key: String, default: Int) {
        findPreference<SeekBarPreference>(key)?.apply {
            min = 0
            showSeekBarValue = true
            updatesContinuously = false
            value = getSystemInt(key, default).coerceIn(0, max)
            onPreferenceChangeListener = this@MiSoundSettingsFragment
        }
    }

    private fun bindEqToggle(key: String) {
        val s = eqSettings
        val checked = when (key) {
            EQ_ENABLED_KEY -> s.enabled
            EQ_APPLY_EAR_KEY -> s.applyEarpiece
            EQ_APPLY_BOTTOM_KEY -> s.applyBottom
            EQ_APPLY_BACK_KEY -> s.applyBack
            EQ_AUTO_ROTATE_KEY -> s.autoRotate()
            EQ_AUTO_SUSPEND_KEY -> s.autoSuspend()
            else -> return
        }
        findPreference<SwitchPreferenceCompat>(key)?.apply {
            isChecked = checked
            onPreferenceChangeListener = this@MiSoundSettingsFragment
        }
    }

    private fun currentGeqBands(): FloatArray {
        val raw = Settings.System.getStringForUser(
            requireContext().contentResolver,
            GEQ_BANDS_KEY,
            UserHandle.USER_CURRENT,
        )
        return GraphicEqPresets.parse(raw)
    }

    private fun writeGeqBands(gains: FloatArray) {
        Settings.System.putStringForUser(
            requireContext().contentResolver,
            GEQ_BANDS_KEY,
            GraphicEqPresets.format(gains),
            UserHandle.USER_CURRENT,
        )
    }

    private fun geqSummary(): String {
        val gains = currentGeqBands()
        val active = gains.count { it != 0f }
        return if (active == 0) {
            getString(R.string.misound_geq_summary_flat)
        } else {
            getString(R.string.misound_geq_summary_active, active)
        }
    }

    private fun showGraphicEqEditor(previousPreset: Int = getSystemInt(GEQ_PRESET_KEY, 0)) {
        preEditPreset = previousPreset
        val dialog = GraphicEqDialog.newInstance(currentGeqBands())
        dialog.setTargetFragment(this, 0)
        dialog.show(parentFragmentManager, "graphic_eq_edit")
    }

    override fun onGraphicEqLiveUpdate(gains: FloatArray) {
        writeGeqBands(gains)
    }

    override fun onGraphicEqCommitted(gains: FloatArray) {
        writeGeqBands(gains)
        val matchingPreset = GraphicEqPresets.PRESETS.indexOfFirst { preset ->
            preset.indices.all { kotlin.math.abs(preset[it] - gains[it]) < 0.05f }
        }
        val newPreset = if (matchingPreset >= 0) matchingPreset else GraphicEqPresets.PRESET_CUSTOM
        putSystemInt(GEQ_PRESET_KEY, newPreset)
        findPreference<ListPreference>(GEQ_PRESET_KEY)?.apply {
            value = newPreset.toString()
            summary = entry
        }
        findPreference<Preference>(GEQ_CUSTOM_KEY)?.summary = geqSummary()
    }

    override fun onGraphicEqCancelled(original: FloatArray) {
        writeGeqBands(original)
        putSystemInt(GEQ_PRESET_KEY, preEditPreset)
        findPreference<ListPreference>(GEQ_PRESET_KEY)?.apply {
            value = preEditPreset.toString()
            summary = entry
        }
        findPreference<Preference>(GEQ_CUSTOM_KEY)?.summary = geqSummary()
    }

    private fun eqSummary(spk: Int): String {
        val s = eqSettings
        val gains = s.gainsOf(spk)
        val active = gains.count { it != 0f }
        return getString(
            R.string.eq_bands_message,
            String.format(Locale.US, "%+.1f", s.preampOf(spk)),
            active,
        )
    }

    private fun confirmForgetOutput() {
        val resolver = requireContext().contentResolver
        val id = RouteProfilesUi.currentId(resolver)
        if (id.isEmpty()) return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.eq_output_clear_title)
            .setMessage(R.string.eq_output_clear_message)
            .setPositiveButton(R.string.eq_output_clear_ok) { _, _ ->
                RouteProfilesUi.forget(resolver, id)
                Toast.makeText(requireContext(), R.string.eq_output_cleared, Toast.LENGTH_SHORT).show()
                refreshOutputState()
            }
            .setNegativeButton(R.string.eq_reset_cancel, null)
            .show()
    }

    private fun showEqEditor(spk: Int) {
        val s = eqSettings
        val dialog = EqBandEditDialog.newInstance(spk, s.preampOf(spk), s.gainsOf(spk))
        dialog.setTargetFragment(this, 0)
        dialog.show(parentFragmentManager, "eq_edit_$spk")
    }

    private fun confirmEqReset(spk: Int) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.eq_reset_title)
            .setMessage(R.string.eq_reset_message)
            .setPositiveButton(R.string.eq_reset_ok) { _, _ ->
                onEqProfileCommitted(spk, 0f, FloatArray(eqSettings.bandCountOf(spk)))
            }
            .setNegativeButton(R.string.eq_reset_cancel, null)
            .show()
    }

    override fun onEqProfileLiveUpdate(speaker: Int, preamp: Float, gains: FloatArray) {
        eqSettings.setProfile(speaker, preamp, gains)
    }

    override fun onEqProfileCommitted(speaker: Int, preamp: Float, gains: FloatArray) {
        eqSettings.setProfile(speaker, preamp, gains)
        refreshOutputState()
    }

    override fun onEqProfileCancelled(speaker: Int, originalPreamp: Float, originalGains: FloatArray) {
        eqSettings.setProfile(speaker, originalPreamp, originalGains)
        refreshOutputState()
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any?): Boolean {
        when (preference.key) {
            SETTING_KEY -> {
                val isChecked = newValue as Boolean
                Log.d(TAG, "$SETTING_KEY -> $isChecked")
                putSystemInt(SETTING_KEY, if (isChecked) 1 else 0)
                refreshEngineVisibility(enabledOverride = isChecked)
            }
            ENGINE_SETTING_KEY -> {
                val engine = (newValue as String).toInt()
                Log.d(TAG, "$ENGINE_SETTING_KEY -> $engine")
                putSystemInt(ENGINE_SETTING_KEY, engine)
                updateListSummary(preference, newValue)
                refreshEngineVisibility(engineOverride = engine)
            }
            MODE_SETTING_KEY, DOLBY_IEQ_KEY -> {
                val intVal = (newValue as String).toInt()
                Log.d(TAG, "${preference.key} -> $intVal")
                putSystemInt(preference.key, intVal)
                updateListSummary(preference, newValue)
            }
            GEQ_PRESET_KEY -> {
                val previousPreset = getSystemInt(GEQ_PRESET_KEY, 0)
                val preset = (newValue as String).toInt()
                Log.d(TAG, "$GEQ_PRESET_KEY -> $preset")
                putSystemInt(GEQ_PRESET_KEY, preset)
                updateListSummary(preference, newValue)
                if (preset in GraphicEqPresets.PRESETS.indices) {
                    writeGeqBands(GraphicEqPresets.PRESETS[preset])
                    findPreference<Preference>(GEQ_CUSTOM_KEY)?.summary = geqSummary()
                } else if (preset == GraphicEqPresets.PRESET_CUSTOM) {
                    showGraphicEqEditor(previousPreset)
                }
            }
            GEQ_ENABLED_KEY,
            DOLBY_DIALOG_ENABLE_KEY,
            DOLBY_LEVELER_ENABLE_KEY,
            DOLBY_VIRTUAL_BASS_KEY,
            DOLBY_VIRTUALIZER_KEY,
            MISOUND_3D_SURROUND_KEY -> {
                val isChecked = newValue as Boolean
                Log.d(TAG, "${preference.key} -> $isChecked")
                putSystemInt(preference.key, if (isChecked) 1 else 0)
            }
            DOLBY_DIALOG_AMOUNT_KEY, DOLBY_LEVELER_AMOUNT_KEY -> {
                val amount = newValue as Int
                Log.d(TAG, "${preference.key} -> $amount")
                putSystemInt(preference.key, amount)
            }
            EQ_ENABLED_KEY -> {
                val s = eqSettings
                s.enabled = newValue as Boolean
                Log.d(TAG, "$EQ_ENABLED_KEY -> $newValue (profile=${s.profileId})")
                refreshOutputState()
            }
            EQ_APPLY_EAR_KEY -> {
                val s = eqSettings
                s.applyEarpiece = newValue as Boolean
            }
            EQ_APPLY_BOTTOM_KEY -> {
                val s = eqSettings
                s.applyBottom = newValue as Boolean
            }
            EQ_APPLY_BACK_KEY -> {
                val s = eqSettings
                s.applyBack = newValue as Boolean
            }
            EQ_AUTO_ROTATE_KEY, EQ_AUTO_SUSPEND_KEY -> {
                putSystemInt(preference.key, if (newValue as Boolean) 1 else 0)
                if (preference.key == EQ_AUTO_SUSPEND_KEY) {
                    refreshOutputState()
                }
            }
        }
        return true
    }

    private fun updateListSummary(preference: Preference, newValue: String) {
        val listPref = preference as? ListPreference ?: return
        val idx = listPref.findIndexOfValue(newValue)
        if (idx >= 0) {
            listPref.summary = listPref.entries[idx]
        }
    }
}
