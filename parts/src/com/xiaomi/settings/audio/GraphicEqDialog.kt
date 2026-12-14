/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.audio

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.DialogFragment
import com.xiaomi.settings.R
import java.util.Locale
import kotlin.math.roundToInt

object GraphicEqPresets {
    val FREQS_HZ = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    const val BAND_COUNT = 10
    const val MIN_DB = -12f
    const val MAX_DB = 12f
    const val PRESET_CUSTOM = 8

    val PRESETS: Array<FloatArray> = arrayOf(
        // 0: Flat
        floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        // 1: Bass Boost
        floatArrayOf(4.5f, 4.0f, 3.0f, 1.5f, 0f, 0f, 0f, 0.5f, 1.0f, 1.0f),
        // 2: Deep Sub
        floatArrayOf(6.0f, 5.5f, 4.0f, 1.5f, -0.5f, 0f, 0.5f, 1.0f, 1.5f, 1.5f),
        // 3: Rock
        floatArrayOf(3.5f, 2.5f, 1.5f, -1.0f, -1.5f, 0.5f, 2.0f, 3.0f, 3.5f, 3.0f),
        // 4: Pop
        floatArrayOf(-1.0f, 1.5f, 3.0f, 2.5f, 1.0f, -0.5f, -1.0f, 0.5f, 2.0f, 2.5f),
        // 5: Jazz
        floatArrayOf(2.5f, 1.5f, 0.5f, 1.5f, -1.0f, -1.0f, 0f, 1.5f, 2.5f, 3.0f),
        // 6: Vocal
        floatArrayOf(-2.5f, -1.5f, 0f, 1.5f, 3.5f, 4.0f, 3.0f, 1.5f, 0f, -1.0f),
        // 7: Treble Boost
        floatArrayOf(0f, 0f, 0f, 0f, 0f, 1.0f, 2.5f, 4.0f, 5.0f, 5.5f),
    )

    fun parse(raw: String?): FloatArray {
        val out = FloatArray(BAND_COUNT)
        if (raw.isNullOrBlank()) return out
        val parts = raw.split(",")
        for (i in 0 until minOf(parts.size, BAND_COUNT)) {
            out[i] = parts[i].trim().toFloatOrNull()?.coerceIn(MIN_DB, MAX_DB) ?: 0f
        }
        return out
    }

    fun format(gains: FloatArray): String =
        (0 until BAND_COUNT).joinToString(",") { i ->
            val v = if (i < gains.size) gains[i].coerceIn(MIN_DB, MAX_DB) else 0f
            String.format(Locale.US, "%.1f", v)
        }
}

/**
 * Live-preview 10-band native Graphic Equalizer editor dialog.
 * Drives Dolby's 20-band HW GEQ (Bose Classic) or MiSound's 10-band EQ (Bose Balanced).
 */
class GraphicEqDialog : DialogFragment() {

    interface Listener {
        fun onGraphicEqLiveUpdate(gains: FloatArray)
        fun onGraphicEqCommitted(gains: FloatArray)
        fun onGraphicEqCancelled(original: FloatArray)
    }

    companion object {
        private const val ARG_GAINS = "gains"

        fun newInstance(gains: FloatArray): GraphicEqDialog {
            val args = Bundle().apply {
                putFloatArray(ARG_GAINS, gains.copyOf())
            }
            return GraphicEqDialog().apply { arguments = args }
        }
    }

    private var listener: Listener? = null
    private lateinit var originalGains: FloatArray
    private var committed = false

    override fun onAttach(context: Context) {
        super.onAttach(context)
        listener = (targetFragment as? Listener) ?: context as? Listener
    }

    override fun onDetach() {
        listener = null
        super.onDetach()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val raw = requireArguments().getFloatArray(ARG_GAINS)
            ?: FloatArray(GraphicEqPresets.BAND_COUNT)
        originalGains = FloatArray(GraphicEqPresets.BAND_COUNT) {
            if (it < raw.size) raw[it].coerceIn(GraphicEqPresets.MIN_DB, GraphicEqPresets.MAX_DB)
            else 0f
        }
        val gainsOut = originalGains.copyOf()
        val context = requireContext()
        val pad = dp(16)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, 0)
        }

        val labels = ArrayList<TextView>(GraphicEqPresets.BAND_COUNT)
        val bars = ArrayList<SeekBar>(GraphicEqPresets.BAND_COUNT)

        for (i in 0 until GraphicEqPresets.BAND_COUNT) {
            val freqTitle = freqLabel(GraphicEqPresets.FREQS_HZ[i])
            val label = TextView(context).apply {
                text = formatRow(freqTitle, gainsOut[i])
                setPadding(0, dp(8), 0, dp(2))
            }
            val bar = SeekBar(context).apply {
                max = ((GraphicEqPresets.MAX_DB - GraphicEqPresets.MIN_DB) * 2f).roundToInt()
                progress = ((gainsOut[i] - GraphicEqPresets.MIN_DB) * 2f).roundToInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, value: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val db = value / 2f + GraphicEqPresets.MIN_DB
                        gainsOut[i] = db
                        label.text = formatRow(freqTitle, db)
                        listener?.onGraphicEqLiveUpdate(gainsOut.copyOf())
                    }

                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) {}
                })
            }
            labels.add(label)
            bars.add(bar)
            container.addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label)
                    addView(
                        bar,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ),
                    )
                },
            )
        }

        val scroll = NestedScrollView(context).apply { addView(container) }

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.misound_geq_custom_title)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                committed = true
                listener?.onGraphicEqCommitted(gainsOut.copyOf())
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                committed = true
                listener?.onGraphicEqCancelled(originalGains.copyOf())
            }
            .setNeutralButton(R.string.eq_reset_ok, null)
            .create()

        // Keep dialog open when Reset is tapped so user can hear flat & keep tweaking.
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                val zeroProgress = ((0f - GraphicEqPresets.MIN_DB) * 2f).roundToInt()
                for (i in 0 until GraphicEqPresets.BAND_COUNT) {
                    gainsOut[i] = 0f
                    bars[i].progress = zeroProgress
                    labels[i].text = formatRow(freqLabel(GraphicEqPresets.FREQS_HZ[i]), 0f)
                }
                listener?.onGraphicEqLiveUpdate(gainsOut.copyOf())
            }
        }
        return dialog
    }

    override fun onCancel(dialog: DialogInterface) {
        super.onCancel(dialog)
        if (!committed) {
            committed = true
            listener?.onGraphicEqCancelled(originalGains.copyOf())
        }
    }

    private fun formatRow(title: String, db: Float): String = getString(
        R.string.eq_gain_seekbar_label,
        title,
        getString(R.string.eq_gain_value, String.format(Locale.US, "%+.1f", db)),
    )

    private fun freqLabel(hz: Int): String =
        if (hz >= 1000) {
            getString(R.string.eq_band_freq_khz, String.format(Locale.US, "%.0f", hz / 1000f))
        } else {
            getString(R.string.eq_band_freq_hz, hz)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
