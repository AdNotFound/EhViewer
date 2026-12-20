/*
 * Copyright 2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.hippo.ehviewer.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.TypedValue
import android.view.MenuItem
import android.view.View
import androidx.annotation.StringRes
import androidx.fragment.app.FragmentTransaction
import com.google.android.material.snackbar.Snackbar
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.ui.fragment.EhFragment
import com.hippo.ehviewer.ui.fragment.MyTagsFragment
import com.hippo.ehviewer.ui.fragment.ReadFragment
import com.hippo.ehviewer.ui.fragment.SettingsFragment
import com.hippo.ehviewer.ui.scene.BaseScene
import com.hippo.ehviewer.util.WindowSizeUtils

class SettingsActivity : EhActivity() {
    val isTwoPaneLayout: Boolean
        get() = findViewById<View?>(R.id.fragment_detail) != null

    override fun onCreate(savedInstanceState: Bundle?) {
        // When layout configuration changes (single-pane vs two-pane), we need to
        // prevent FragmentManager from restoring fragments to old container IDs.
        // Save the new layout state and clear savedInstanceState if layout changed.
        val newIsTwoPane = Settings.layoutEnabled && Settings.layoutSettingsTwoPane && WindowSizeUtils.isLargeScreen(resources.configuration)
        val effectiveSavedInstanceState = if (savedInstanceState != null) {
            val oldIsTwoPane = savedInstanceState.getBoolean(KEY_IS_TWO_PANE, false)
            if (oldIsTwoPane != newIsTwoPane) null else savedInstanceState
        } else {
            null
        }
        super.onCreate(effectiveSavedInstanceState)
        setContentView(
            if (newIsTwoPane) {
                R.layout.activity_preference_large
            } else {
                R.layout.activity_preference
            },
        )
        if (isTwoPaneLayout) {
            findViewById<View>(R.id.fragment_list)?.let { fragmentList ->
                val displayMetrics = resources.displayMetrics
                val screenWidthPx = displayMetrics.widthPixels
                val maxListWidth = (screenWidthPx * 0.4f).toInt()
                val minListWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 260f, displayMetrics).toInt()
                val defaultListWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 320f, displayMetrics).toInt()
                val targetListWidth = defaultListWidth.coerceIn(minListWidth.coerceAtMost(maxListWidth), maxListWidth.coerceAtLeast(minListWidth))
                if (fragmentList.layoutParams.width != targetListWidth) {
                    fragmentList.layoutParams = fragmentList.layoutParams.apply {
                        width = targetListWidth
                    }
                }
            }
        }
        setSupportActionBar(findViewById(R.id.toolbar))
        val bar = supportActionBar
        bar?.setDisplayHomeAsUpEnabled(true)
        if (effectiveSavedInstanceState == null) {
            val initialFragmentKey = intent.getStringExtra(EXTRA_INITIAL_FRAGMENT)
            val transaction = supportFragmentManager
                .beginTransaction()
                .setTransition(FragmentTransaction.TRANSIT_FRAGMENT_MATCH_ACTIVITY_OPEN)
            if (isTwoPaneLayout) {
                val detailFragment = when (initialFragmentKey) {
                    FRAGMENT_MY_TAGS -> MyTagsFragment()
                    FRAGMENT_READ -> ReadFragment()
                    else -> EhFragment()
                }
                transaction
                    .replace(R.id.fragment_list, SettingsFragment())
                    .replace(R.id.fragment_detail, detailFragment)
            } else {
                val initialFragment = when (initialFragmentKey) {
                    FRAGMENT_MY_TAGS -> MyTagsFragment()
                    FRAGMENT_READ -> ReadFragment()
                    else -> SettingsFragment()
                }
                transaction.replace(R.id.fragment, initialFragment)
            }
            transaction.commitAllowingStateLoss()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_IS_TWO_PANE, isTwoPaneLayout)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val shouldBeTwoPane = Settings.layoutEnabled && Settings.layoutSettingsTwoPane && WindowSizeUtils.isLargeScreen(newConfig)
        if (shouldBeTwoPane != isTwoPaneLayout) {
            recreate()
        }
    }

    fun showTip(@StringRes id: Int, length: Int) {
        showTip(getString(id), length)
    }

    fun showTip(message: CharSequence?, length: Int) {
        Snackbar.make(
            findViewById(R.id.snackbar),
            message!!,
            if (length == BaseScene.LENGTH_LONG) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT,
        ).show()
    }

    @Suppress("DEPRECATION")
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        const val EXTRA_RECREATE_MAIN_ACTIVITY = "recreate_main_activity"
        const val EXTRA_SEARCH_TAG = "search_tag"
        const val EXTRA_INITIAL_FRAGMENT = "initial_fragment"
        const val FRAGMENT_MY_TAGS = "mytags"
        const val FRAGMENT_READ = "read"
        private const val KEY_IS_TWO_PANE = "is_two_pane"

        fun recreateMainActivityResult() = Intent().putExtra(EXTRA_RECREATE_MAIN_ACTIVITY, true)

        fun searchTagResult(tag: String) = Intent().putExtra(EXTRA_SEARCH_TAG, tag)

        fun createMyTagsIntent(context: Context): Intent = Intent(context, SettingsActivity::class.java)
            .putExtra(EXTRA_INITIAL_FRAGMENT, FRAGMENT_MY_TAGS)

        fun createReadIntent(context: Context): Intent = Intent(context, SettingsActivity::class.java)
            .putExtra(EXTRA_INITIAL_FRAGMENT, FRAGMENT_READ)
    }
}
