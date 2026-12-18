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
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.xiaomi.settings.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Editor dialog for one speaker profile: a horizontal preamp seekbar plus
 * vertical dB sliders for every EQ band with live preview.
 */
class EqBandEditDialog : DialogFragment() {

    interface Listener {
        fun onEqProfileLiveUpdate(speaker: Int, preamp: Float, gains: FloatArray)
        fun onEqProfileCommitted(speaker: Int, preamp: Float, gains: FloatArray)
        fun onEqProfileCancelled(speaker: Int, originalPreamp: Float, originalGains: FloatArray)
    }

    companion object {
        private const val ARG_SPEAKER = "speaker"
        private const val ARG_PREAMP = "preamp"
        private const val ARG_GAINS = "gains"

        fun newInstance(speaker: Int, preamp: Float, gains: FloatArray): EqBandEditDialog {
            val args = Bundle().apply {
                putInt(ARG_SPEAKER, speaker)
                putFloat(ARG_PREAMP, preamp)
                putFloatArray(ARG_GAINS, gains)
            }
            return EqBandEditDialog().apply { arguments = args }
        }
    }

    private var listener: Listener? = null
    private var speaker: Int = 0
    private var originalPreamp: Float = 0f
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
        val args = requireArguments()
        speaker = args.getInt(ARG_SPEAKER)
        originalPreamp = args.getFloat(ARG_PREAMP).coerceIn(EqBands.PRE_MIN_DB, EqBands.PRE_MAX_DB)
        val rawGains = requireNotNull(args.getFloatArray(ARG_GAINS))
        originalGains = FloatArray(rawGains.size) {
            rawGains[it].coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
        }
        val freqs = EqBands.freqs(originalGains.size)
        val context = requireContext()
        val pad = dp(16)
        val sliderHeight = dp(180)
        val colMinWidth = dp(40)

        var preampOut = originalPreamp
        val gainsOut = originalGains.copyOf()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, dp(8))
        }

        // Preamp row at top (horizontal seekbar)
        val preampTitle = context.getString(R.string.eq_preamp_title)
        val preampLabel = TextView(context).apply {
            text = formatPreamp(preampTitle, preampOut)
            setPadding(0, 0, 0, dp(4))
        }
        val preampBar = SeekBar(context).apply {
            max = ((EqBands.PRE_MAX_DB - EqBands.PRE_MIN_DB) * 2f).roundToInt()
            progress = ((preampOut - EqBands.PRE_MIN_DB) * 2f).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    preampOut = value / 2f + EqBands.PRE_MIN_DB
                    preampLabel.text = formatPreamp(preampTitle, preampOut)
                    listener?.onEqProfileLiveUpdate(speaker, preampOut, gainsOut.copyOf())
                }

                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        container.addView(preampLabel)
        container.addView(
            preampBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) },
        )

        // Vertical EQ bank
        val eqRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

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
        eqRow.addView(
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

        val gainLabels = ArrayList<TextView>(gainsOut.size)
        val sliders = ArrayList<VerticalEqSliderView>(gainsOut.size)

        for (i in gainsOut.indices) {
            val gainLabel = TextView(context).apply {
                text = formatDb(gainsOut[i])
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                gravity = Gravity.CENTER
                isSingleLine = true
            }
            val slider = VerticalEqSliderView(context).apply {
                minDb = EqBands.MIN_DB
                maxDb = EqBands.MAX_DB
                stepDb = 0.5f
                valueDb = gainsOut[i]
                onValueChanged = { db, fromUser ->
                    if (fromUser) {
                        gainsOut[i] = db
                        gainLabel.text = formatDb(db)
                        listener?.onEqProfileLiveUpdate(speaker, preampOut, gainsOut.copyOf())
                    }
                }
            }
            val freqText = TextView(context).apply {
                text = compactFreqLabel(freqs[i])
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
        eqRow.addView(
            hScroll,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        container.addView(eqRow)

        val dialog = AlertDialog.Builder(context)
            .setTitle(
                context.getString(
                    when (speaker) {
                        0 -> R.string.eq_edit_earpiece
                        1 -> R.string.eq_edit_bottom
                        else -> R.string.eq_edit_back
                    },
                ),
            )
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                committed = true
                listener?.onEqProfileCommitted(
                    speaker,
                    preampOut.coerceIn(EqBands.PRE_MIN_DB, EqBands.PRE_MAX_DB),
                    FloatArray(gainsOut.size) {
                        gainsOut[it].coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
                    },
                )
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                committed = true
                listener?.onEqProfileCancelled(speaker, originalPreamp, originalGains.copyOf())
            }
            .setNeutralButton(R.string.eq_reset_ok, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                preampOut = 0f
                preampBar.progress = ((0f - EqBands.PRE_MIN_DB) * 2f).roundToInt()
                preampLabel.text = formatPreamp(preampTitle, 0f)
                for (i in gainsOut.indices) {
                    gainsOut[i] = 0f
                    sliders[i].valueDb = 0f
                    gainLabels[i].text = formatDb(0f)
                }
                listener?.onEqProfileLiveUpdate(speaker, 0f, gainsOut.copyOf())
            }
        }
        return dialog
    }

    override fun onCancel(dialog: DialogInterface) {
        super.onCancel(dialog)
        if (!committed) {
            committed = true
            listener?.onEqProfileCancelled(speaker, originalPreamp, originalGains.copyOf())
        }
    }

    private fun formatPreamp(title: String, v: Float): String = getString(
        R.string.eq_gain_seekbar_label, title,
        getString(R.string.eq_gain_value, String.format(Locale.US, "%+.1f", v)),
    )

    private fun formatDb(db: Float): String =
        String.format(Locale.US, "%+.1f", db)

    private fun compactFreqLabel(f: Float): String {
        val hz = f.roundToInt()
        return if (hz >= 1000) {
            val k = f / 1000f
            if (k >= 10f || (k * 10f).roundToInt() % 10 == 0) {
                "${k.roundToInt()}k"
            } else {
                String.format(Locale.US, "%.1fk", k)
            }
        } else {
            hz.toString()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
