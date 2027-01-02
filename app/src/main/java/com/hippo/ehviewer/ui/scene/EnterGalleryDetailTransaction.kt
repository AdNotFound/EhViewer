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
package com.hippo.ehviewer.ui.scene

import android.content.Context
import android.os.Build
import android.view.View
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentTransaction
import androidx.transition.Transition
import androidx.transition.TransitionInflater
import androidx.transition.TransitionListenerAdapter
import com.hippo.ehviewer.R
import com.hippo.scene.TransitionHelper
import java.lang.ref.WeakReference

class EnterGalleryDetailTransaction(
    private val mThumb: View?,
) : TransitionHelper {
    override fun onTransition(
        context: Context,
        transaction: FragmentTransaction,
        exit: Fragment,
        enter: Fragment,
    ): Boolean {
        if (mThumb == null || !mThumb.isAttachedToWindow || enter !is GalleryDetailScene) {
            return false
        }
        val transitionName = ViewCompat.getTransitionName(mThumb) ?: return false
        exit.sharedElementReturnTransition =
            TransitionInflater.from(context).inflateTransition(R.transition.trans_move)
        exit.exitTransition =
            TransitionInflater.from(context).inflateTransition(R.transition.trans_fade)
        val sharedEnterTransition =
            TransitionInflater.from(context).inflateTransition(R.transition.trans_move)
        // ChangeTransform.createGhostView() sets startValues.view.transitionAlpha = 0f and
        // never restores it on end/cancel. Under hide/show keep-alive (or interrupted back),
        // the source RecyclerView thumbnail stays alive and turns permanently blank.
        val thumbRef = WeakReference(mThumb)
        sharedEnterTransition?.addListener(object : TransitionListenerAdapter() {
            private fun restore(transition: Transition) {
                transition.removeListener(this)
                thumbRef.get()?.let { thumb ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        thumb.transitionAlpha = 1f
                    } else {
                        thumb.alpha = 1f
                    }
                }
            }

            override fun onTransitionEnd(transition: Transition) {
                restore(transition)
            }

            override fun onTransitionCancel(transition: Transition) {
                restore(transition)
            }
        })
        enter.sharedElementEnterTransition = sharedEnterTransition
        enter.enterTransition =
            TransitionInflater.from(context).inflateTransition(R.transition.trans_fade)
        transaction.addSharedElement(mThumb, transitionName)
        return true
    }
}
