/*
 * Copyright 2026 AdNotFound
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

import android.annotation.SuppressLint
import android.content.Context
import android.content.DialogInterface
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.hippo.app.EditTextCheckBoxDialogBuilder
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.dao.QuickSearch
import com.hippo.util.launchIO
import com.hippo.util.withUIContext
import com.hippo.yorozuya.ViewUtils

@SuppressLint("ClickableViewAccessibility")
class QuickSearchDrawerHolder(
    itemView: View,
    private val itemTouchHelperProvider: () -> ItemTouchHelper?,
) : RecyclerView.ViewHolder(itemView),
    View.OnTouchListener {
    val key: TextView = ViewUtils.`$$`(itemView, R.id.tv_key) as TextView
    val option: ImageView = ViewUtils.`$$`(itemView, R.id.iv_option) as ImageView

    init {
        option.setOnTouchListener(this)
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            itemTouchHelperProvider()?.startDrag(this)
        }
        return false
    }
}

class QuickSearchItemTouchHelperCallback(
    private val lifecycleScope: LifecycleCoroutineScope,
    private val quickSearchList: () -> MutableList<QuickSearch>,
    private val adapter: RecyclerView.Adapter<*>,
    private val onDisabled: () -> Boolean = { false },
) : ItemTouchHelper.Callback() {
    override fun getMovementFlags(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
    ): Int {
        if (onDisabled()) {
            return makeMovementFlags(0, 0)
        }
        return makeMovementFlags(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0,
        )
    }

    override fun isLongPressDragEnabled(): Boolean = false

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder,
    ): Boolean {
        val fromPosition = viewHolder.bindingAdapterPosition
        val toPosition = target.bindingAdapterPosition
        if (fromPosition == RecyclerView.NO_POSITION ||
            toPosition == RecyclerView.NO_POSITION ||
            fromPosition == toPosition
        ) {
            return false
        }
        val list = quickSearchList()
        val item = list.removeAt(fromPosition)
        list.add(toPosition, item)
        adapter.notifyItemMoved(fromPosition, toPosition)
        lifecycleScope.launchIO {
            EhDB.moveQuickSearch(fromPosition, toPosition)
        }
        return true
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}
}

object QuickSearchDrawerHelper {
    fun showTipDialog(context: Context) {
        AlertDialog.Builder(context)
            .setTitle(R.string.readme)
            .setMessage(R.string.add_quick_search_tip)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    fun showDeleteDialog(
        context: Context,
        quickSearch: QuickSearch,
        onConfirm: () -> Unit,
    ) {
        AlertDialog.Builder(context)
            .setTitle(R.string.delete_quick_search_title)
            .setMessage(context.getString(R.string.delete_quick_search_message, quickSearch.name))
            .setPositiveButton(R.string.delete) { _: DialogInterface?, _: Int ->
                onConfirm()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun showAddDialog(
        context: Context,
        lifecycleScope: LifecycleCoroutineScope,
        quickSearchList: MutableList<QuickSearch>,
        initialName: String?,
        nextSuffix: String?,
        showSaveProgress: Boolean = true,
        createQuickSearch: (name: String) -> QuickSearch,
        onAdded: (index: Int) -> Unit,
    ) {
        val builder = EditTextCheckBoxDialogBuilder(
            context,
            initialName,
            context.getString(R.string.quick_search),
            context.getString(R.string.save_progress),
            Settings.qSSaveProgress,
            showSaveProgress,
        )
        builder.setTitle(R.string.add_quick_search_dialog_title)
        builder.setPositiveButton(android.R.string.ok, null)
        val dialog = builder.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            lifecycleScope.launchIO {
                var text = builder.text.trim { it <= ' ' }
                if (TextUtils.isEmpty(text)) {
                    withUIContext {
                        builder.setError(context.getString(R.string.name_is_empty))
                    }
                    return@launchIO
                }
                if (showSaveProgress) {
                    val checked = builder.isChecked
                    Settings.putQSSaveProgress(checked)
                    if (checked && nextSuffix != null) {
                        text += nextSuffix
                    }
                }
                for ((_, name) in quickSearchList) {
                    if (text == name) {
                        withUIContext {
                            builder.setError(context.getString(R.string.duplicate_name))
                        }
                        return@launchIO
                    }
                }
                withUIContext {
                    builder.setError(null)
                }
                dialog.dismiss()
                val quickSearch = createQuickSearch(text)
                quickSearchList.add(quickSearch)
                EhDB.insertQuickSearch(quickSearch)
                withUIContext {
                    onAdded(quickSearchList.size - 1)
                }
            }
        }
    }
}
