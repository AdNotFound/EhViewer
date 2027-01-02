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
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.hippo.easyrecyclerview.LinearDividerItemDecoration
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.client.TagSuggestionResult
import com.hippo.ehviewer.client.data.ListUrlBuilder
import com.hippo.ehviewer.dao.QuickSearch
import com.hippo.ehviewer.store.QuickSearchStore
import com.hippo.ehviewer.widget.SearchBar
import com.hippo.ehviewer.widget.SearchSyntaxHelper
import com.hippo.util.launchIO
import com.hippo.util.withUIContext
import com.hippo.yorozuya.LayoutUtils
import com.hippo.yorozuya.ViewUtils
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import rikka.core.res.resolveColor

class QuickSearchDrawerHolder(
    itemView: View,
    private val itemTouchHelperProvider: () -> ItemTouchHelper?,
) : RecyclerView.ViewHolder(itemView) {
    val key: TextView = ViewUtils.`$$`(itemView, R.id.tv_key) as TextView
    val option: ImageView = ViewUtils.`$$`(itemView, R.id.iv_option) as ImageView

    init {
        option.setOnLongClickListener {
            val helper = itemTouchHelperProvider() ?: return@setOnLongClickListener false
            if (bindingAdapterPosition == RecyclerView.NO_POSITION) return@setOnLongClickListener false
            helper.startDrag(this)
            true
        }
    }
}

class QuickSearchItemTouchHelperCallback(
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
        if (fromPosition !in list.indices || toPosition !in list.indices) {
            return false
        }
        val item = list.removeAt(fromPosition)
        list.add(toPosition, item)
        adapter.notifyItemMoved(fromPosition, toPosition)
        QuickSearchStore.move(fromPosition, toPosition)
        return true
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}
}

object QuickSearchDrawerHelper {
    private const val MAX_TAG_SUGGESTIONS = 20
    private const val MAX_SUGGESTION_LIST_HEIGHT_DP = 180f

    fun showOptionMenu(
        context: Context,
        anchor: View,
        quickSearchList: List<QuickSearch>,
        quickSearch: QuickSearch,
    ) {
        val popupMenu = PopupMenu(context, anchor)
        popupMenu.inflate(R.menu.quicksearch_option)
        popupMenu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menu_qs_edit -> {
                    showEditDialog(context, quickSearchList, quickSearch)
                    true
                }

                R.id.menu_qs_remove -> {
                    showDeleteDialog(context, quickSearch) {
                        QuickSearchStore.delete(quickSearch)
                    }
                    true
                }

                else -> false
            }
        }
        popupMenu.show()
    }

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
        quickSearchList: List<QuickSearch>,
        initialName: String?,
        initialKeyword: String?,
        mode: Int = ListUrlBuilder.MODE_NORMAL,
        nextSuffix: String?,
        showSaveProgress: Boolean = true,
        createQuickSearch: (name: String, keyword: String?) -> QuickSearch,
    ) {
        showEditorDialog(
            context = context,
            titleRes = R.string.add_quick_search_dialog_title,
            quickSearchList = quickSearchList,
            editingItem = null,
            initialName = initialName,
            initialKeyword = initialKeyword,
            mode = mode,
            nextSuffix = nextSuffix,
            showSaveProgress = showSaveProgress,
        ) { name, keyword ->
            QuickSearchStore.add(createQuickSearch(name, keyword))
        }
    }

    fun showEditDialog(
        context: Context,
        quickSearchList: List<QuickSearch>,
        quickSearch: QuickSearch,
    ) {
        showEditorDialog(
            context = context,
            titleRes = R.string.edit_quick_search_dialog_title,
            quickSearchList = quickSearchList,
            editingItem = quickSearch,
            initialName = quickSearch.name,
            initialKeyword = quickSearch.keyword,
            mode = quickSearch.mode,
            nextSuffix = null,
            showSaveProgress = false,
        ) { name, keyword ->
            QuickSearchStore.update(quickSearch.copy(name = name, keyword = keyword))
        }
    }

    @SuppressLint("InflateParams")
    @OptIn(DelicateCoroutinesApi::class)
    private fun showEditorDialog(
        context: Context,
        titleRes: Int,
        quickSearchList: List<QuickSearch>,
        editingItem: QuickSearch?,
        initialName: String?,
        initialKeyword: String?,
        mode: Int,
        nextSuffix: String?,
        showSaveProgress: Boolean,
        onConfirm: (name: String, keyword: String?) -> Unit,
    ) {
        val inflater = LayoutInflater.from(context)
        val view = inflater.inflate(R.layout.dialog_quick_search_editor, null)
        val nameInputLayout = view.findViewById<TextInputLayout>(R.id.name_input_layout)
        val nameEditText = view.findViewById<TextInputEditText>(R.id.name_edit_text)
        val keywordInputLayout = view.findViewById<TextInputLayout>(R.id.keyword_input_layout)
        val keywordEditText = view.findViewById<TextInputEditText>(R.id.keyword_edit_text)
        val suggestionList = view.findViewById<RecyclerView>(R.id.tag_suggestion_list)
        val saveProgressContainer = view.findViewById<View>(R.id.save_progress_container)
        val checkBox = view.findViewById<CheckBox>(R.id.checkbox)

        val showKeyword = supportsKeyword(mode)
        val enableTagSuggestions = supportsTagSuggestions(mode)

        nameEditText.setText(initialName.orEmpty())
        nameEditText.setSelection(nameEditText.text?.length ?: 0)

        if (showKeyword) {
            keywordEditText.setHorizontallyScrolling(false)
            keywordEditText.maxLines = 3
            keywordEditText.setText(initialKeyword.orEmpty())
            keywordEditText.setSelection(keywordEditText.text?.length ?: 0)
        } else {
            keywordInputLayout.visibility = View.GONE
            nameEditText.imeOptions = EditorInfo.IME_ACTION_DONE
        }

        if (showSaveProgress) {
            checkBox.setText(R.string.save_progress)
            checkBox.isChecked = Settings.qSSaveProgress
            saveProgressContainer.setOnClickListener { checkBox.toggle() }
        } else {
            saveProgressContainer.visibility = View.GONE
        }

        var suggestionJob: Job? = null
        var suppressNextSuggestion = false
        val maxSuggestionHeight = LayoutUtils.dp2pix(context, MAX_SUGGESTION_LIST_HEIGHT_DP)

        val dialog = AlertDialog.Builder(context)
            .setTitle(titleRes)
            .setView(view)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        if (showKeyword && enableTagSuggestions) {
            val adapter = TagSuggestionAdapter(context, inflater) { item ->
                val fullText = keywordEditText.text?.toString().orEmpty()
                val cursor = keywordEditText.selectionStart.takeIf { it >= 0 } ?: fullText.length
                val prefix = fullText.substring(0, cursor.coerceIn(0, fullText.length))
                val suffix = fullText.substring(cursor.coerceIn(0, fullText.length))

                val (newText, newCursor) = if (mode == ListUrlBuilder.MODE_TAG) {
                    val inserted = item.result.fullKeyword
                    if (!item.result.isNamespace) {
                        suppressNextSuggestion = true
                    }
                    inserted to inserted.length
                } else {
                    val inserted = SearchSyntaxHelper.wrapTagKeyword("${item.operatorPrefix}${item.result.fullKeyword}")
                    val safeStart = item.replaceStart.coerceIn(0, prefix.length)
                    val trailingSuffix = if (inserted.endsWith(' ')) suffix.trimStart() else suffix
                    val combined = prefix.substring(0, safeStart) + inserted + trailingSuffix
                    combined to (safeStart + inserted.length)
                }

                keywordEditText.setText(newText)
                keywordEditText.setSelection(newCursor.coerceIn(0, newText.length))
            }

            suggestionList.layoutManager = LinearLayoutManager(context)
            suggestionList.adapter = adapter
            suggestionList.addItemDecoration(
                LinearDividerItemDecoration(
                    LinearDividerItemDecoration.VERTICAL,
                    context.theme.resolveColor(R.attr.dividerColor),
                    LayoutUtils.dp2pix(context, 1f),
                ),
            )

            fun clearSuggestions() {
                suggestionJob?.cancel()
                adapter.submit(emptyList())
                suggestionList.visibility = View.GONE
            }

            keywordEditText.addTextChangedListener(
                object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        if (suppressNextSuggestion) {
                            suppressNextSuggestion = false
                            clearSuggestions()
                            return
                        }
                        val fullText = s?.toString().orEmpty()
                        val cursor = keywordEditText.selectionStart.takeIf { it >= 0 } ?: fullText.length
                        val prefix = fullText.substring(0, cursor.coerceIn(0, fullText.length))
                        if (prefix.isEmpty() || !EhTagDatabase.isInitialized()) {
                            clearSuggestions()
                            return
                        }
                        val translate = Settings.showTagTranslations && EhTagDatabase.isTranslatable(context)
                        suggestionJob?.cancel()
                        suggestionJob = launchIO {
                            val match = SearchSyntaxHelper.queryTagSuggestions(prefix, translate, MAX_TAG_SUGGESTIONS)
                            val items = match?.results?.map { result ->
                                TagSuggestionItem(result, match.operatorPrefix, translate, match.replaceStart)
                            }.orEmpty()
                            withUIContext {
                                if (!dialog.isShowing || keywordEditText.text?.toString().orEmpty() != fullText) {
                                    return@withUIContext
                                }
                                adapter.submit(items)
                                if (items.isEmpty()) {
                                    suggestionList.visibility = View.GONE
                                } else {
                                    val lp = suggestionList.layoutParams
                                    val desiredHeight = if (items.size > 3) {
                                        maxSuggestionHeight
                                    } else {
                                        ViewGroup.LayoutParams.WRAP_CONTENT
                                    }
                                    if (lp.height != desiredHeight) {
                                        lp.height = desiredHeight
                                        suggestionList.layoutParams = lp
                                    }
                                    suggestionList.visibility = View.VISIBLE
                                    suggestionList.scrollToPosition(0)
                                }
                            }
                        }
                    }
                },
            )
        }

        dialog.setOnDismissListener {
            suggestionJob?.cancel()
        }

        val submit = {
            var name = nameEditText.text?.toString()?.trim { it <= ' ' }.orEmpty()
            if (TextUtils.isEmpty(name)) {
                nameInputLayout.error = context.getString(R.string.name_is_empty)
            } else {
                if (showSaveProgress) {
                    val checked = checkBox.isChecked
                    Settings.putQSSaveProgress(checked)
                    if (checked && nextSuffix != null) {
                        name += nextSuffix
                    }
                }
                val isDuplicate = quickSearchList.any { existing ->
                    val isSame = editingItem != null &&
                        (if (editingItem.id != null) existing.id == editingItem.id else existing === editingItem)
                    !isSame && existing.name == name
                }
                if (isDuplicate) {
                    nameInputLayout.error = context.getString(R.string.duplicate_name)
                } else {
                    nameInputLayout.error = null
                    val keyword = if (showKeyword) {
                        keywordEditText.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    } else {
                        initialKeyword
                    }
                    dialog.dismiss()
                    onConfirm(name, keyword)
                }
            }
        }

        nameEditText.setOnEditorActionListener { _, actionId, _ ->
            if (!showKeyword && (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_NULL)) {
                submit()
                true
            } else {
                false
            }
        }
        keywordEditText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }

        dialog.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { submit() }
    }

    private fun supportsKeyword(mode: Int): Boolean = mode == ListUrlBuilder.MODE_NORMAL ||
        mode == ListUrlBuilder.MODE_SUBSCRIPTION ||
        mode == ListUrlBuilder.MODE_TAG ||
        mode == ListUrlBuilder.MODE_UPLOADER

    private fun supportsTagSuggestions(mode: Int): Boolean = mode == ListUrlBuilder.MODE_NORMAL ||
        mode == ListUrlBuilder.MODE_SUBSCRIPTION ||
        mode == ListUrlBuilder.MODE_TAG

    private data class TagSuggestionItem(
        val result: TagSuggestionResult,
        val operatorPrefix: String,
        val translate: Boolean,
        val replaceStart: Int,
    )

    private class TagSuggestionHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val badge: TextView = itemView.findViewById(R.id.suggestion_badge)
        val text1: TextView = itemView.findViewById(android.R.id.text1)
        val text2: TextView = itemView.findViewById(android.R.id.text2)
    }

    private class TagSuggestionAdapter(
        private val context: Context,
        private val inflater: LayoutInflater,
        private val onSelect: (TagSuggestionItem) -> Unit,
    ) : RecyclerView.Adapter<TagSuggestionHolder>() {
        private var items: List<TagSuggestionItem> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<TagSuggestionItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TagSuggestionHolder =
            TagSuggestionHolder(inflater.inflate(R.layout.item_search_suggestion, parent, false))

        override fun onBindViewHolder(holder: TagSuggestionHolder, position: Int) {
            val item = items[position]
            val result = item.result
            val badgeText = EhTagDatabase.getNamespaceLabel(result.prefix, item.translate) ?: result.prefix
            val badgeColor = SearchBar.NAMESPACE_BADGE_COLORS[result.prefix] ?: SearchBar.DEFAULT_BADGE_COLOR
            holder.badge.text = badgeText
            holder.badge.backgroundTintList = ColorStateList.valueOf(badgeColor)
            holder.badge.visibility = View.VISIBLE

            holder.text1.text = when {
                result.isNamespace -> result.fullKeyword
                result.translation != null -> result.translation
                else -> "${item.operatorPrefix}${result.fullKeyword}"
            }

            val opLabel = SearchSyntaxHelper.formatOperatorLabel(context, item.operatorPrefix)
            val secondary = when {
                result.isNamespace -> context.getString(R.string.search_syntax_namespace_desc, result.fullKeyword)
                result.translation != null -> {
                    val syntax = "${item.operatorPrefix}${result.fullKeyword}"
                    if (opLabel != null) "$syntax · $opLabel" else syntax
                }
                else -> opLabel
            }
            if (secondary == null) {
                holder.text2.visibility = View.GONE
            } else {
                holder.text2.visibility = View.VISIBLE
                holder.text2.text = secondary
            }

            holder.itemView.setOnClickListener { onSelect(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}
