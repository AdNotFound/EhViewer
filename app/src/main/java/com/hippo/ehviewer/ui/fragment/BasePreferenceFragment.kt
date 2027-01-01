/*
 * Copyright 2022 Tarsin Norbin
 *
 * This file is part of EhViewer
 *
 * EhViewer is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * EhViewer is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with EhViewer.
 * If not, see <https://www.gnu.org/licenses/>.
 */
package com.hippo.ehviewer.ui.fragment

import android.os.Bundle
import android.util.TypedValue
import android.view.View
import androidx.annotation.StringRes
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.hippo.ehviewer.R
import com.hippo.ehviewer.ui.SettingsActivity

open class BasePreferenceFragment :
    PreferenceFragmentCompat(),
    Preference.OnPreferenceClickListener,
    Preference.OnPreferenceChangeListener {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (view.background == null) {
            val tv = TypedValue()
            if (requireContext().theme.resolveAttribute(android.R.attr.colorBackground, tv, true)) {
                view.setBackgroundColor(tv.data)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setTitle(fragmentTitle)
    }

    @get:StringRes
    open val fragmentTitle: Int
        get() = -1

    override fun onPreferenceChange(preference: Preference, newValue: Any): Boolean = false

    override fun onPreferenceClick(preference: Preference): Boolean = false

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {}

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        val fragment = when (preference.key) {
            "eh" -> EhFragment()
            "read" -> ReadFragment()
            "layout" -> LayoutFragment()
            "download" -> DownloadFragment()
            "privacy" -> PrivacyFragment()
            "advanced" -> AdvancedFragment()
            "about" -> AboutFragment()
            "uconfig" -> UConfigFragment()
            "mytags" -> MyTagsFragment()
            "filter" -> FilterFragment()
            "security" -> SetSecurityFragment()
            "hosts" -> HostsFragment()
            else -> return super.onPreferenceTreeClick(preference)
        }
        val activity = requireActivity() as SettingsActivity
        activity.finishBackPreview()
        val fragmentManager = requireActivity().supportFragmentManager
        val transaction = fragmentManager
            .beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                R.animator.fragment_enter,
                R.animator.fragment_exit,
                0,
                0,
            )
        if (activity.isTwoPaneLayout && this is SettingsFragment) {
            if (fragmentManager.backStackEntryCount > 0) {
                fragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
            }
            transaction.replace(R.id.fragment_detail, fragment)
        } else {
            val containerId = if (activity.isTwoPaneLayout) R.id.fragment_detail else R.id.fragment
            val existing = fragmentManager.fragments.lastOrNull { it.id == containerId && it.isAdded && !it.isHidden }
                ?: takeIf { id == containerId && isAdded && !isHidden }
            if (existing != null) {
                transaction.hide(existing).setMaxLifecycle(existing, Lifecycle.State.STARTED)
            }
            transaction
                .add(containerId, fragment)
                .addToBackStack(null)
        }
        transaction.commitAllowingStateLoss()
        return true
    }

    private fun setTitle(@StringRes string: Int) {
        requireActivity().setTitle(string)
    }

    fun showTip(@StringRes id: Int, length: Int) {
        (requireActivity() as SettingsActivity).showTip(getString(id), length)
    }

    fun showTip(message: CharSequence?, length: Int) {
        (requireActivity() as SettingsActivity).showTip(message, length)
    }
}
