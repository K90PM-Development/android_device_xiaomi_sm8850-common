/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.settings.audio

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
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
 * Live-preview 10-band native Graphic Equalizer editor dialog with vertical sliders.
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
        val sliderHeight = dp(180)
        val colMinWidth = dp(40)

        val rootRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, dp(8))
        }

        // Left dB scale aligned with the vertical slider track.
        val scaleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(0, dp(22), dp(6), dp(22))
        }
        val scaleLabels = arrayOf("+12", "0", "-12")
        for (i in scaleLabels.indices) {
            val tv = TextView(context).apply {
                text = scaleLabels[i]
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                alpha = 0.65f
                gravity = when (i) {
                    0 -> Gravity.TOP or Gravity.END
                    1 -> Gravity.CENTER_VERTICAL or Gravity.END
                    else -> Gravity.BOTTOM or Gravity.END
                }
            }
            scaleCol.addView(
                tv,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    0,
                    1f,
                ),
            )
        }
        rootRow.addView(
            scaleCol,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                sliderHeight + dp(44),
            ),
        )

        val bank = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val gainLabels = ArrayList<TextView>(GraphicEqPresets.BAND_COUNT)
        val sliders = ArrayList<VerticalEqSliderView>(GraphicEqPresets.BAND_COUNT)

        for (i in 0 until GraphicEqPresets.BAND_COUNT) {
            val gainLabel = TextView(context).apply {
                text = formatDb(gainsOut[i])
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                gravity = Gravity.CENTER
                isSingleLine = true
            }
            val slider = VerticalEqSliderView(context).apply {
                minDb = GraphicEqPresets.MIN_DB
                maxDb = GraphicEqPresets.MAX_DB
                stepDb = 0.5f
                valueDb = gainsOut[i]
                onValueChanged = { db, fromUser ->
                    if (fromUser) {
                        gainsOut[i] = db
                        gainLabel.text = formatDb(db)
                        listener?.onGraphicEqLiveUpdate(gainsOut.copyOf())
                    }
                }
            }
            val freqText = TextView(context).apply {
                text = compactFreqLabel(GraphicEqPresets.FREQS_HZ[i])
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                alpha = 0.75f
                gravity = Gravity.CENTER
                isSingleLine = true
            }

            gainLabels.add(gainLabel)
            sliders.add(slider)

            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                minimumWidth = colMinWidth
                addView(
                    gainLabel,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(20),
                    ),
                )
                addView(
                    slider,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        sliderHeight,
                    ),
                )
                addView(
                    freqText,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(20),
                    ),
                )
            }
            bank.addView(
                col,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

        val hScroll = HorizontalScrollView(context).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            addView(
                bank,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        rootRow.addView(
            hScroll,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.misound_geq_custom_title)
            .setView(rootRow)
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
                for (i in 0 until GraphicEqPresets.BAND_COUNT) {
                    gainsOut[i] = 0f
                    sliders[i].valueDb = 0f
                    gainLabels[i].text = formatDb(0f)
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

    private fun formatDb(db: Float): String =
        String.format(Locale.US, "%+.1f", db)

    private fun compactFreqLabel(hz: Int): String =
        if (hz >= 1000) "${hz / 1000}k" else hz.toString()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
