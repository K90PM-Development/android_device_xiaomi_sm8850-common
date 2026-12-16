/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.xiaomi.visdisplay

import android.os.Bundle
import android.util.TypedValue
import android.view.View
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.recyclerview.widget.RecyclerView

/** Expressive Material preference base without SettingsLib's rounded card containers. */
abstract class VisDisplayPreferenceFragment : PreferenceFragmentCompat() {
    override fun onCreateAdapter(screen: PreferenceScreen): RecyclerView.Adapter<*> =
        object : PreferenceGroupAdapter(screen) {
            override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                val view = holder.itemView
                val padding = view.resources.getDimensionPixelSize(R.dimen.visdisplay_content_padding)
                view.setPaddingRelative(padding, view.paddingTop, padding, view.paddingBottom)
                val background = TypedValue()
                if (getItem(position)?.isSelectable == true &&
                    view.context.theme.resolveAttribute(
                        android.R.attr.selectableItemBackground, background, true)) {
                    holder.itemView.setBackgroundResource(background.resourceId)
                } else {
                    holder.itemView.background = null
                }
            }
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setDivider(null)
        removeEmptyIconSpace(preferenceScreen)
    }

    private fun removeEmptyIconSpace(group: PreferenceGroup) {
        for (index in 0 until group.preferenceCount) {
            val preference = group.getPreference(index)
            if (preference.icon == null) {
                preference.isIconSpaceReserved = false
            }
            if (preference is PreferenceGroup) removeEmptyIconSpace(preference)
        }
    }
}
