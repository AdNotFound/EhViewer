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

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.MenuItem
import android.view.View
import android.view.animation.PathInterpolator
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.core.animation.doOnEnd
import androidx.fragment.app.Fragment
import kotlin.math.abs
import kotlin.math.roundToLong
import com.google.android.material.snackbar.Snackbar
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.ui.fragment.AboutFragment
import com.hippo.ehviewer.ui.fragment.AdvancedFragment
import com.hippo.ehviewer.ui.fragment.DownloadFragment
import com.hippo.ehviewer.ui.fragment.EhFragment
import com.hippo.ehviewer.ui.fragment.FilterFragment
import com.hippo.ehviewer.ui.fragment.HostsFragment
import com.hippo.ehviewer.ui.fragment.LayoutFragment
import com.hippo.ehviewer.ui.fragment.MyTagsFragment
import com.hippo.ehviewer.ui.fragment.PrivacyFragment
import com.hippo.ehviewer.ui.fragment.ReadFragment
import com.hippo.ehviewer.ui.fragment.SetSecurityFragment
import com.hippo.ehviewer.ui.fragment.SettingsFragment
import com.hippo.ehviewer.ui.fragment.UConfigFragment
import com.hippo.ehviewer.ui.scene.BaseScene
import com.hippo.ehviewer.util.WindowSizeUtils

class SettingsActivity : EhActivity() {
    val isTwoPaneLayout: Boolean
        get() = findViewById<View?>(R.id.fragment_detail) != null

    private var backPreview: SettingsBackPreview? = null
    private val settingsBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            if (!Settings.predictiveBackGesture) {
                finishBackPreview()
                return
            }
            val active = backPreview
            val containerId = activeContainerId()
            val currentFront = findTopVisibleFragment(containerId)
            if (active != null && active.isSettling && !active.committed && active.front === currentFront) {
                active.cancelSettle()
                active.seekGesture(backEvent.progress, backEvent.swipeEdge)
                return
            }
            finishBackPreview()
            val created = startBackPreview(backEvent.swipeEdge) ?: return
            created.seek(backEvent.progress, backEvent.swipeEdge)
        }

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            backPreview?.seekGesture(backEvent.progress, backEvent.swipeEdge)
        }

        override fun handleOnBackCancelled() {
            backPreview?.settle(false)
        }

        override fun handleOnBackPressed() {
            if (backPreview?.let { it.isSettling && it.committed } == true) {
                return
            }
            if (backPreview?.isSettling == true) {
                finishBackPreview()
            }
            val active = backPreview
            if (active != null) {
                active.settle(true)
                return
            }
            val created = startBackPreview(BackEventCompat.EDGE_LEFT)
            if (created != null) {
                created.settle(true)
            } else if (supportFragmentManager.backStackEntryCount > 0 && !supportFragmentManager.isStateSaved) {
                supportFragmentManager.popBackStack()
            }
        }
    }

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
        onBackPressedDispatcher.addCallback(this, settingsBackCallback)
        supportFragmentManager.addOnBackStackChangedListener { updateSettingsBackCallback() }
        updateSettingsBackCallback()
        if (effectiveSavedInstanceState == null) {
            val debugFragment = if (BuildConfig.DEBUG) {
                resolveDebugFragment(intent.getStringExtra(EXTRA_DEBUG_FRAGMENT))
            } else {
                null
            }
            val initialFragmentKey = intent.getStringExtra(EXTRA_INITIAL_FRAGMENT)
            val transaction = supportFragmentManager
                .beginTransaction()
                .setReorderingAllowed(true)
            val activeFragment: Fragment
            if (isTwoPaneLayout) {
                val detailFragment = debugFragment ?: when (initialFragmentKey) {
                    FRAGMENT_MY_TAGS -> MyTagsFragment()
                    FRAGMENT_READ -> ReadFragment()
                    else -> EhFragment()
                }
                activeFragment = detailFragment
                transaction
                    .replace(R.id.fragment_list, SettingsFragment())
                    .replace(R.id.fragment_detail, detailFragment)
            } else {
                val initialFragment = debugFragment ?: when (initialFragmentKey) {
                    FRAGMENT_MY_TAGS -> MyTagsFragment()
                    FRAGMENT_READ -> ReadFragment()
                    else -> SettingsFragment()
                }
                activeFragment = initialFragment
                transaction.replace(R.id.fragment, initialFragment)
            }
            transaction.commitAllowingStateLoss()
            if (BuildConfig.DEBUG) {
                Log.d("EhTest", "settings_fragment name=${activeFragment.javaClass.simpleName}")
            }
        }
    }

    override fun onPause() {
        finishBackPreview()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        finishBackPreview()
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_IS_TWO_PANE, isTwoPaneLayout)
    }

    override fun onDestroy() {
        finishBackPreview()
        super.onDestroy()
    }

    private fun activeContainerId(): Int = if (isTwoPaneLayout) R.id.fragment_detail else R.id.fragment

    private fun updateSettingsBackCallback() {
        settingsBackCallback.isEnabled = supportFragmentManager.backStackEntryCount > 0
    }

    private fun findTopVisibleFragment(containerId: Int): Fragment? =
        supportFragmentManager.fragments.lastOrNull { it.id == containerId && it.isAdded && !it.isHidden }

    private fun startBackPreview(swipeEdge: Int): SettingsBackPreview? {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved || supportFragmentManager.backStackEntryCount <= 0) {
            return null
        }
        val containerId = activeContainerId()
        val containerFragments = supportFragmentManager.fragments.filter { it.id == containerId && it.isAdded }
        val front = containerFragments.lastOrNull { !it.isHidden } ?: return null
        val frontIndex = containerFragments.indexOf(front)
        val previous = containerFragments.subList(0, frontIndex).lastOrNull { it.isHidden } ?: return null
        val frontView = front.view ?: return null
        val previousView = previous.view ?: return null
        if (!frontView.isLaidOut) return null

        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .show(previous)
            .commitNow()
        frontView.bringToFront()
        return SettingsBackPreview(front, previous, frontView, previousView, swipeEdge, ::finishBackPreview).also {
            backPreview = it
        }
    }

    fun finishBackPreview() {
        val active = backPreview ?: return
        backPreview = null
        active.dispose()
        if (supportFragmentManager.isDestroyed) return
        if (active.committed) {
            if (!supportFragmentManager.isStateSaved && supportFragmentManager.backStackEntryCount > 0) {
                supportFragmentManager.popBackStackImmediate()
            }
        } else if (active.previous.isAdded && !active.previous.isHidden) {
            supportFragmentManager.beginTransaction()
                .setReorderingAllowed(true)
                .hide(active.previous)
                .commitNowAllowingStateLoss()
        }
        updateSettingsBackCallback()
    }

    private class SettingsBackPreview(
        val front: Fragment,
        val previous: Fragment,
        private val frontView: View,
        private val previousView: View,
        private var swipeEdge: Int,
        private val finish: () -> Unit,
    ) {
        private val slide = PathInterpolator(0.1f, 0.1f, 0f, 1f)
        private var progress = 0f
        private var resumeStart = 0f
        private var animator: ValueAnimator? = null
        private var disposed = false

        var committed = false
            private set

        val isSettling: Boolean
            get() = animator != null

        fun seekGesture(value: Float, edge: Int = swipeEdge) {
            val raw = value.coerceIn(0f, 1f)
            seek(resumeStart + (1f - resumeStart) * raw, edge)
        }

        fun seek(value: Float, edge: Int = swipeEdge) {
            if (disposed) return
            progress = value.coerceIn(0f, 1f)
            swipeEdge = edge
            val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
            previousView.alpha = 1f
            frontView.translationX = direction * frontView.width * HORIZONTAL_SHIFT_FRACTION * slide.getInterpolation(progress)
            frontView.alpha = 1f - progress
        }

        fun cancelSettle() {
            animator?.removeAllListeners()
            animator?.cancel()
            animator = null
            committed = false
            resumeStart = progress
        }

        fun settle(commit: Boolean) {
            animator?.removeAllListeners()
            animator?.cancel()
            animator = null
            resumeStart = 0f
            committed = commit
            val end = if (commit) 1f else 0f
            if (end == progress) {
                finish()
                return
            }
            val animation = ValueAnimator.ofFloat(progress, end)
            animator = animation
            animation.duration = (EXIT_DURATION_MS * abs(end - progress)).roundToLong()
            animation.interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            animation.addUpdateListener { seek(it.animatedValue as Float) }
            animation.doOnEnd {
                animator = null
                finish()
            }
            animation.start()
        }

        fun dispose() {
            if (disposed) return
            disposed = true
            animator?.removeAllListeners()
            animator?.cancel()
            animator = null
            frontView.translationX = 0f
            frontView.alpha = 1f
            previousView.alpha = 1f
        }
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

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun resolveDebugFragment(key: String?): Fragment? {
        // Debug builds export this activity; never let a deep link bypass the app lock.
        if (!Settings.security.isNullOrEmpty()) return null
        return when (key) {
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
            else -> null
        }
    }

    companion object {
        const val EXTRA_RECREATE_MAIN_ACTIVITY = "recreate_main_activity"
        const val EXTRA_DEBUG_FRAGMENT = "debug_fragment"
        const val EXTRA_SEARCH_TAG = "search_tag"
        const val EXTRA_INITIAL_FRAGMENT = "initial_fragment"
        const val FRAGMENT_MY_TAGS = "mytags"
        const val FRAGMENT_READ = "read"
        private const val KEY_IS_TWO_PANE = "is_two_pane"
        private const val HORIZONTAL_SHIFT_FRACTION = 0.08f
        private const val EXIT_DURATION_MS = 250L

        fun recreateMainActivityResult() = Intent().putExtra(EXTRA_RECREATE_MAIN_ACTIVITY, true)

        fun searchTagResult(tag: String) = Intent().putExtra(EXTRA_SEARCH_TAG, tag)

        fun createMyTagsIntent(context: Context): Intent = Intent(context, SettingsActivity::class.java)
            .putExtra(EXTRA_INITIAL_FRAGMENT, FRAGMENT_MY_TAGS)

        fun createReadIntent(context: Context): Intent = Intent(context, SettingsActivity::class.java)
            .putExtra(EXTRA_INITIAL_FRAGMENT, FRAGMENT_READ)
    }
}
