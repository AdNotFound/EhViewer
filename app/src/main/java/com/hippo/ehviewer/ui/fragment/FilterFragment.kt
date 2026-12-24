/*
 * Copyright 2022 Moedog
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

import android.annotation.SuppressLint
import android.content.DialogInterface
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.AutoCompleteTextView
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.textfield.TextInputLayout
import com.hippo.easyrecyclerview.EasyRecyclerView
import com.hippo.easyrecyclerview.LinearDividerItemDecoration
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhFilter
import com.hippo.ehviewer.client.FilterSnapshot
import com.hippo.ehviewer.dao.Filter
import com.hippo.ehviewer.widget.TagSuggestionAdapter
import com.hippo.view.ViewTransition
import com.hippo.yorozuya.LayoutUtils
import com.hippo.yorozuya.ViewUtils
import kotlinx.coroutines.launch
import rikka.core.res.resolveColor

class FilterFragment : BaseFragment() {
    private var mRecyclerView: RecyclerView? = null
    private var mViewTransition: ViewTransition? = null
    private var mAdapter: FilterAdapter = FilterAdapter()
    private var mFilterList: FilterList = FilterList()
    private val mMenuProvider: MenuProvider = FilterMenuProvider()

    inner class FilterMenuProvider : MenuProvider {
        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            menuInflater.inflate(R.menu.activity_filter, menu)
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
            val itemId = menuItem.itemId
            if (itemId == R.id.action_tip) {
                showTipDialog()
                return true
            }
            return false
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        val view = inflater.inflate(R.layout.activity_filter, container, false)
        val recyclerView: RecyclerView =
            ViewUtils.`$$`(view, R.id.recycler_view) as EasyRecyclerView
        mRecyclerView = recyclerView
        val tip = ViewUtils.`$$`(view, R.id.tip) as TextView
        mViewTransition = ViewTransition(recyclerView, tip)
        val fab = view.findViewById<FloatingActionButton>(R.id.fab)
        val drawable = ContextCompat.getDrawable(requireActivity(), R.drawable.big_filter)
        drawable!!.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)
        tip.setCompoundDrawables(null, drawable, null, null)
        mAdapter.setHasStableIds(true)
        recyclerView.adapter = mAdapter
        recyclerView.clipToPadding = false
        recyclerView.clipChildren = false
        val decoration = LinearDividerItemDecoration(
            LinearDividerItemDecoration.VERTICAL,
            requireActivity().theme.resolveColor(R.attr.dividerColor),
            LayoutUtils.dp2pix(requireActivity(), 1f),
        )
        decoration.setShowLastDivider(true)
        recyclerView.addItemDecoration(decoration)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.setHasFixedSize(true)
        val defaultItemAnimator = recyclerView.itemAnimator as DefaultItemAnimator?
        defaultItemAnimator?.supportsChangeAnimations = false
        fab.setOnClickListener { showAddFilterDialog() }
        return view
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EhFilter.warmAsync()
        mFilterList.applySnapshot(EhFilter.currentSnapshot())
        updateView(false)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                EhFilter.snapshotFlow.collect { snapshot ->
                    if (mFilterList.applySnapshot(snapshot)) {
                        mAdapter.notifyDataSetChanged()
                        updateView(true)
                    }
                }
            }
        }
        requireActivity().addMenuProvider(mMenuProvider)
    }

    private fun updateView(animation: Boolean) {
        if (null == mViewTransition) {
            return
        }
        if (0 == mFilterList.size()) {
            mViewTransition!!.showView(1, animation)
        } else {
            mViewTransition!!.showView(0, animation)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mRecyclerView?.adapter = null
        mRecyclerView = null
        mViewTransition = null
        requireActivity().removeMenuProvider(mMenuProvider)
    }

    private fun showTipDialog() {
        AlertDialog.Builder(requireActivity())
            .setTitle(R.string.filter)
            .setMessage(R.string.filter_tip)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showAddFilterDialog() {
        val dialog = AlertDialog.Builder(requireActivity())
            .setTitle(R.string.add_filter)
            .setView(R.layout.dialog_add_filter)
            .setPositiveButton(R.string.add, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        AddFilterDialogHelper(dialog)
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun showDeleteFilterDialog(filter: Filter) {
        val message = getString(R.string.delete_filter, filter.text)
        AlertDialog.Builder(requireActivity())
            .setMessage(message)
            .setPositiveButton(R.string.delete) { _: DialogInterface?, which: Int ->
                if (DialogInterface.BUTTON_POSITIVE != which) {
                    return@setPositiveButton
                }
                mFilterList.delete(filter)
                mAdapter.notifyDataSetChanged()
                updateView(true)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun getFragmentTitle(): Int = R.string.filter

    private class FilterHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val checkbox: MaterialCheckBox? = itemView.findViewById(R.id.checkbox)
        val text: TextView? = itemView.findViewById(R.id.text)
        val delete: ImageView? = itemView.findViewById(R.id.delete)
    }

    private inner class AddFilterDialogHelper(dialog: AlertDialog) : View.OnClickListener {
        private var mDialog: AlertDialog = dialog
        private var mSpinner: Spinner = ViewUtils.`$$`(dialog, R.id.spinner) as Spinner
        private var mInputLayout: TextInputLayout = ViewUtils.`$$`(dialog, R.id.text_input_layout) as TextInputLayout
        private var mEditText: AutoCompleteTextView = ViewUtils.`$$`(dialog, R.id.edit_text) as AutoCompleteTextView
        private val suggestionAdapter = TagSuggestionAdapter(
            dialog.context,
            initialMode = suggestionModeForFilter(mSpinner.selectedItemPosition),
        )

        init {
            mEditText.setAdapter(suggestionAdapter)
            mEditText.setOnItemClickListener { _, _, position, _ ->
                val chosen = suggestionAdapter.getItem(position) ?: return@setOnItemClickListener
                mEditText.setText(chosen.rawTag, false)
                mEditText.setSelection(chosen.rawTag.length)
                mInputLayout.error = null
            }
            mSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    suggestionAdapter.mode = suggestionModeForFilter(position)
                    mEditText.dismissDropDown()
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {
                    suggestionAdapter.mode = TagSuggestionAdapter.Mode.DISABLED
                    mEditText.dismissDropDown()
                }
            }
            val button: View? = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            button?.setOnClickListener(this)
        }

        private fun suggestionModeForFilter(mode: Int): TagSuggestionAdapter.Mode = when (mode) {
            EhFilter.MODE_TAG -> TagSuggestionAdapter.Mode.TAGS
            EhFilter.MODE_TAG_NAMESPACE -> TagSuggestionAdapter.Mode.NAMESPACES
            else -> TagSuggestionAdapter.Mode.DISABLED
        }

        @SuppressLint("NotifyDataSetChanged")
        override fun onClick(v: View) {
            val text = mEditText.text.toString().trim { it <= ' ' }
            if (TextUtils.isEmpty(text)) {
                mInputLayout.error = getString(R.string.text_is_empty)
                return
            } else {
                mInputLayout.error = null
            }
            val mode = mSpinner.selectedItemPosition
            val filter = Filter()
            filter.mode = mode
            filter.text = text
            if (!mFilterList.add(filter)) {
                mInputLayout.error = getString(R.string.label_text_exist)
                return
            } else {
                mInputLayout.error = null
            }
            mAdapter.notifyDataSetChanged()
            updateView(true)
            mDialog.dismiss()
        }
    }

    private inner class FilterAdapter : RecyclerView.Adapter<FilterHolder>() {
        override fun getItemViewType(position: Int): Int = if (mFilterList[position].mode == MODE_HEADER) {
            TYPE_HEADER
        } else {
            TYPE_ITEM
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FilterHolder {
            val layoutId: Int = when (viewType) {
                TYPE_ITEM -> R.layout.item_filter
                TYPE_HEADER -> R.layout.item_filter_header
                else -> R.layout.item_filter
            }
            return FilterHolder(layoutInflater.inflate(layoutId, parent, false))
        }

        override fun onBindViewHolder(holder: FilterHolder, position: Int) {
            val filter = mFilterList[position]
            if (MODE_HEADER == filter.mode) {
                holder.text?.text = filter.text
            } else {
                holder.checkbox?.text = if (Settings.showTagTranslations) EhFilter.applyTranslation(filter) else filter.text
                holder.checkbox?.isChecked = filter.enable == true
                holder.itemView.setOnClickListener {
                    val adapterPos = holder.bindingAdapterPosition
                    if (adapterPos != RecyclerView.NO_POSITION) {
                        mFilterList.trigger(filter)
                        mAdapter.notifyItemChanged(adapterPos)
                    }
                }
                holder.delete?.setOnClickListener { showDeleteFilterDialog(filter) }
            }
        }

        override fun getItemCount(): Int = mFilterList.size()

        override fun getItemId(position: Int): Long {
            val filter = mFilterList[position]
            return (filter.text.hashCode().toLong() shl 4) xor filter.mode.toLong()
        }
    }

    private inner class FilterList {
        private var mSnapshot: FilterSnapshot = FilterSnapshot.EMPTY
        private var mTitleHeader: Filter? = null
        private var mUploaderHeader: Filter? = null
        private var mTagHeader: Filter? = null
        private var mTagNamespaceHeader: Filter? = null
        private var mCommenterHeader: Filter? = null
        private var mCommentHeader: Filter? = null

        fun applySnapshot(snapshot: FilterSnapshot): Boolean {
            if (mSnapshot === snapshot) return false
            mSnapshot = snapshot
            return true
        }

        fun size(): Int {
            var count = 0
            fun addSection(list: List<Filter>) {
                if (list.isNotEmpty()) count += list.size + 1
            }
            addSection(mSnapshot.titleFilters)
            addSection(mSnapshot.uploaderFilters)
            addSection(mSnapshot.tagFilters)
            addSection(mSnapshot.tagNamespaceFilters)
            addSection(mSnapshot.commenterFilters)
            addSection(mSnapshot.commentFilters)
            return count
        }

        private fun header(current: Filter?, resId: Int, store: (Filter) -> Unit): Filter = current ?: Filter(
            mode = MODE_HEADER,
            text = getString(resId),
        ).also(store)

        private val titleHeader: Filter
            get() = header(mTitleHeader, R.string.filter_title) { mTitleHeader = it }
        private val uploaderHeader: Filter
            get() = header(mUploaderHeader, R.string.filter_uploader) { mUploaderHeader = it }
        private val tagHeader: Filter
            get() = header(mTagHeader, R.string.filter_tag) { mTagHeader = it }
        private val tagNamespaceHeader: Filter
            get() = header(mTagNamespaceHeader, R.string.filter_tag_namespace) { mTagNamespaceHeader = it }
        private val commenterHeader: Filter
            get() = header(mCommenterHeader, R.string.filter_commenter) { mCommenterHeader = it }
        private val commentHeader: Filter
            get() = header(mCommentHeader, R.string.filter_comment) { mCommentHeader = it }

        operator fun get(index: Int): Filter {
            var remaining = index
            val sections = listOf(
                mSnapshot.titleFilters to { titleHeader },
                mSnapshot.uploaderFilters to { uploaderHeader },
                mSnapshot.tagFilters to { tagHeader },
                mSnapshot.tagNamespaceFilters to { tagNamespaceHeader },
                mSnapshot.commenterFilters to { commenterHeader },
                mSnapshot.commentFilters to { commentHeader },
            )
            for ((list, headerProvider) in sections) {
                val size = list.size
                if (size != 0) {
                    if (remaining == 0) return headerProvider()
                    if (remaining <= size) return list[remaining - 1]
                    remaining -= size + 1
                }
            }
            throw IndexOutOfBoundsException()
        }

        fun add(filter: Filter): Boolean {
            if (!EhFilter.addFilter(filter)) return false
            mSnapshot = EhFilter.currentSnapshot()
            return true
        }

        fun delete(filter: Filter) {
            EhFilter.deleteFilter(filter)
            mSnapshot = EhFilter.currentSnapshot()
        }

        fun trigger(filter: Filter) {
            EhFilter.triggerFilter(filter)
            mSnapshot = EhFilter.currentSnapshot()
        }
    }

    companion object {
        private const val MODE_HEADER = -1
        private const val TYPE_ITEM = 0
        private const val TYPE_HEADER = 1
    }
}
