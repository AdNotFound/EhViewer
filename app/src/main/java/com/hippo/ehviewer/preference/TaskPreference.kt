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
package com.hippo.ehviewer.preference

import android.content.Context
import android.content.DialogInterface
import android.util.AttributeSet
import androidx.appcompat.app.AlertDialog
import com.google.android.material.snackbar.Snackbar
import com.hippo.ehviewer.R
import com.hippo.ehviewer.ui.SettingsActivity
import com.hippo.preference.DialogPreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlin.coroutines.CoroutineContext

abstract class TaskPreference(
    context: Context,
    attrs: AttributeSet? = null,
) : DialogPreference(context, attrs),
    CoroutineScope {
    protected var mTaskDialog: AlertDialog? = null
    private val job = SupervisorJob()
    private val completionHandles = mutableListOf<DisposableHandle>()

    override val coroutineContext: CoroutineContext
        get() = Dispatchers.IO + job

    override fun onPrepareDialogBuilder(builder: AlertDialog.Builder) {
        builder.setTitle(jobTitle)
            .setMessage(R.string.settings_download_task_confirm)
            .setPositiveButton(android.R.string.ok) { _: DialogInterface, _: Int ->
                mTaskDialog = AlertDialog.Builder(context)
                    .setTitle(null)
                    .setView(R.layout.preference_dialog_task)
                    .setCancelable(false)
                    .show()
                launchJob()
            }
            .setNegativeButton(android.R.string.cancel, null)
    }

    override fun onDetached() {
        super.onDetached()
        synchronized(completionHandles) {
            completionHandles.forEach { it.dispose() }
            completionHandles.clear()
        }
        job.cancelChildren()
        dismissTaskDialog()
    }

    protected fun trackCompletion(target: Job, onComplete: (Throwable?) -> Unit) {
        val ref = arrayOfNulls<DisposableHandle>(1)
        val handle = target.invokeOnCompletion { cause ->
            synchronized(completionHandles) {
                ref[0]?.let(completionHandles::remove)
            }
            onComplete(cause)
        }
        synchronized(completionHandles) {
            ref[0] = handle
            if (!target.isCompleted) {
                completionHandles.add(handle)
            }
        }
    }

    protected fun dismissTaskDialog() {
        mTaskDialog?.dismiss()
        mTaskDialog = null
    }

    abstract val jobTitle: String?

    abstract fun launchJob()

    protected fun showTip(msg: String) = (context as SettingsActivity).showTip(msg, Snackbar.LENGTH_SHORT)
}
