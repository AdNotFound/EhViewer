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
import androidx.fragment.app.Fragment
import com.hippo.ehviewer.ui.SettingsActivity

abstract class BaseFragment : Fragment() {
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
        setTitle(getFragmentTitle())
    }

    abstract fun getFragmentTitle(): Int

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
