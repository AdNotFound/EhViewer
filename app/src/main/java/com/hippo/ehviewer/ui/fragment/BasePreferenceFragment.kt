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
        val fragmentManager = requireActivity().supportFragmentManager
        val transaction = fragmentManager
            .beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                R.animator.fragment_enter,
                R.animator.fragment_exit,
                R.animator.fragment_pop_enter,
                R.animator.fragment_pop_exit,
            )
        if (activity.isTwoPaneLayout) {
            if (this is SettingsFragment) {
                if (fragmentManager.backStackEntryCount > 0) {
                    fragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
                }
            } else {
                transaction.addToBackStack(null)
            }
            transaction.replace(R.id.fragment_detail, fragment)
        } else {
            transaction
                .replace(R.id.fragment, fragment)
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
