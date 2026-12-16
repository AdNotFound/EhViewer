/*
 * Copyright 2026 EhViewer Contributors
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

import android.app.Activity
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.Filter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.MenuProvider
import androidx.core.widget.ImageViewCompat
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputLayout
import com.hippo.easyrecyclerview.LinearDividerItemDecoration
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.MyTagDisplayRow
import com.hippo.ehviewer.client.data.MyTagFilterMode
import com.hippo.ehviewer.client.data.MyTagItem
import com.hippo.ehviewer.client.data.MyTagSet
import com.hippo.ehviewer.client.data.MyTagsPageResult
import com.hippo.ehviewer.client.data.MyTagsStateLogic
import com.hippo.ehviewer.client.parser.MyTagsParser
import com.hippo.ehviewer.ui.SettingsActivity
import com.hippo.ehviewer.ui.scene.BaseScene
import com.hippo.util.ExceptionUtils
import com.hippo.yorozuya.LayoutUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import rikka.core.res.resolveColor

class MyTagsFragment : BaseFragment() {
    private var headerContainer: View? = null
    private var filterControlsContainer: View? = null
    private var tagSetSpinner: Spinner? = null
    private var tagSetEnableSwitch: SwitchMaterial? = null
    private var searchEditText: EditText? = null
    private var filterChipGroup: ChipGroup? = null
    private var tagCountText: TextView? = null
    private var swipeRefresh: SwipeRefreshLayout? = null
    private var recyclerView: RecyclerView? = null
    private var emptyView: View? = null
    private var tipText: TextView? = null
    private var retryButton: MaterialButton? = null
    private var progress: CircularProgressIndicator? = null
    private var fab: FloatingActionButton? = null

    private var themePrimaryColor: Int = Color.parseColor("#009688")
    private var themeSecondaryTextColor: Int = Color.GRAY
    private var themeDividerColor: Int = Color.DKGRAY
    private var hideAccentColor: Int = Color.parseColor("#D32F2F")
    private var indicatorCornerRadiusPx: Float = 4f
    private var pillCornerRadiusPx: Float = 28f
    private var strokeWidthPx: Int = 2
    private var selectedStrokeWidthPx: Int = 5

    private val controller = MyTagsController(EhMyTagsGateway())
    private val adapter = MyTagsAdapter()
    private var renderedTagSets: List<MyTagSet> = emptyList()
    private var isUpdatingControls = false
    private var loadJob: Job? = null

    private val menuProvider = object : MenuProvider {
        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            menuInflater.inflate(R.menu.fragment_my_tags, menu)
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean = when (menuItem.itemId) {
            R.id.action_refresh -> {
                loadMyTags(controller.currentTagSet, fromSwipe = false)
                true
            }

            R.id.action_open_web -> {
                openWebFallback()
                true
            }

            else -> false
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        if (savedInstanceState != null) {
            val savedTagSet = savedInstanceState.getInt(STATE_TAGSET, 1)
            val savedMode = savedInstanceState.getString(STATE_FILTER_MODE)
                ?.let { runCatching { MyTagFilterMode.valueOf(it) }.getOrNull() }
                ?: MyTagFilterMode.ALL
            val savedQuery = savedInstanceState.getString(STATE_SEARCH_QUERY).orEmpty()
            controller.restoreState(savedTagSet, savedMode, savedQuery)
        }

        val view = inflater.inflate(R.layout.fragment_my_tags, container, false)
        headerContainer = view.findViewById(R.id.header_container)
        filterControlsContainer = view.findViewById(R.id.filter_controls_container)
        tagSetSpinner = view.findViewById(R.id.tagset_spinner)
        tagSetEnableSwitch = view.findViewById(R.id.tagset_enable_switch)
        searchEditText = view.findViewById(R.id.search_edit_text)
        filterChipGroup = view.findViewById(R.id.filter_chip_group)
        tagCountText = view.findViewById(R.id.tag_count_text)
        swipeRefresh = view.findViewById(R.id.swipe_refresh)
        recyclerView = view.findViewById(R.id.recycler_view)
        emptyView = view.findViewById(R.id.empty_view)
        tipText = view.findViewById(R.id.tip)
        retryButton = view.findViewById(R.id.retry_button)
        progress = view.findViewById(R.id.progress)
        fab = view.findViewById(R.id.fab)

        val ctx = requireContext()
        val theme = requireActivity().theme
        themePrimaryColor = theme.resolveColor(androidx.appcompat.R.attr.colorPrimary)
        themeSecondaryTextColor = theme.resolveColor(android.R.attr.textColorSecondary)
        themeDividerColor = theme.resolveColor(R.attr.dividerColor)
        val errorTv = TypedValue()
        hideAccentColor = if (theme.resolveAttribute(androidx.appcompat.R.attr.colorError, errorTv, true) && errorTv.data != 0) {
            errorTv.data
        } else {
            Color.parseColor("#D32F2F")
        }
        indicatorCornerRadiusPx = LayoutUtils.dp2pix(ctx, 2f).toFloat()
        pillCornerRadiusPx = LayoutUtils.dp2pix(ctx, 14f).toFloat()
        strokeWidthPx = LayoutUtils.dp2pix(ctx, 1f).coerceAtLeast(1)
        selectedStrokeWidthPx = LayoutUtils.dp2pix(ctx, 2.5f).coerceAtLeast(2)

        val drawable = ContextCompat.getDrawable(ctx, R.drawable.big_sad_pandroid)
        drawable?.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)
        tipText?.setCompoundDrawables(null, drawable, null, null)

        recyclerView?.apply {
            layoutManager = LinearLayoutManager(ctx)
            adapter = this@MyTagsFragment.adapter
            clipToPadding = false
            clipChildren = false
            setHasFixedSize(true)
            val decoration = LinearDividerItemDecoration(
                LinearDividerItemDecoration.VERTICAL,
                themeDividerColor,
                strokeWidthPx,
            )
            decoration.setShowLastDivider(true)
            addItemDecoration(decoration)
            (itemAnimator as? DefaultItemAnimator)?.supportsChangeAnimations = false
        }

        swipeRefresh?.setOnRefreshListener {
            loadMyTags(controller.currentTagSet, fromSwipe = true)
        }
        retryButton?.setOnClickListener {
            loadMyTags(controller.currentTagSet, fromSwipe = false)
        }
        fab?.setOnClickListener {
            showTagEditorDialog(existing = null)
        }

        tagSetSpinner?.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isUpdatingControls) return
                val selected = renderedTagSets.getOrNull(position) ?: return
                if (selected.number != controller.currentTagSet) {
                    loadMyTags(selected.number, fromSwipe = false)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        tagSetEnableSwitch?.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingControls) return@setOnCheckedChangeListener
            toggleTagSetEnable(isChecked)
        }

        isUpdatingControls = true
        if (controller.searchQuery.isNotEmpty()) {
            searchEditText?.setText(controller.searchQuery)
        }
        val restoredChipId = when (controller.filterMode) {
            MyTagFilterMode.ALL -> R.id.chip_all
            MyTagFilterMode.WATCHED -> R.id.chip_watched
            MyTagFilterMode.HIDDEN -> R.id.chip_hidden
        }
        filterChipGroup?.check(restoredChipId)
        isUpdatingControls = false

        searchEditText?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (isUpdatingControls) return
                renderState(controller.setSearchQuery(s?.toString().orEmpty()))
            }

            override fun afterTextChanged(s: Editable?) {}
        })

        filterChipGroup?.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isUpdatingControls) return@setOnCheckedStateChangeListener
            val mode = when (checkedIds.firstOrNull()) {
                R.id.chip_watched -> MyTagFilterMode.WATCHED
                R.id.chip_hidden -> MyTagFilterMode.HIDDEN
                else -> MyTagFilterMode.ALL
            }
            renderState(controller.setFilterMode(mode))
        }

        return view
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAGSET, controller.currentTagSet)
        outState.putString(STATE_FILTER_MODE, controller.filterMode.name)
        outState.putString(STATE_SEARCH_QUERY, controller.searchQuery)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(menuProvider, viewLifecycleOwner, Lifecycle.State.RESUMED)
        loadMyTags(controller.currentTagSet, fromSwipe = false)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        loadJob?.cancel()
        loadJob = null
        renderedTagSets = emptyList()
        headerContainer = null
        filterControlsContainer = null
        tagSetSpinner = null
        tagSetEnableSwitch = null
        searchEditText = null
        filterChipGroup = null
        tagCountText = null
        swipeRefresh = null
        recyclerView = null
        emptyView = null
        tipText = null
        retryButton = null
        progress = null
        fab = null
    }

    override fun getFragmentTitle(): Int = R.string.my_tags

    private fun openWebFallback() {
        val activity = requireActivity() as SettingsActivity
        val fragment = MyTagsWebViewFragment.newInstance(controller.currentTagSet)
        val containerId = if (activity.isTwoPaneLayout) R.id.fragment_detail else R.id.fragment
        activity.supportFragmentManager
            .beginTransaction()
            .setTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE)
            .replace(containerId, fragment)
            .addToBackStack(null)
            .commitAllowingStateLoss()
    }

    private fun loadMyTags(tagSet: Int, fromSwipe: Boolean) {
        loadJob?.cancel()
        if (!fromSwipe) {
            progress?.visibility = View.VISIBLE
            emptyView?.visibility = View.GONE
        }
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            when (val outcome = controller.load(tagSet)) {
                MyTagsActionResult.Ignored -> Unit
                MyTagsActionResult.Applied -> {
                    progress?.visibility = View.GONE
                    swipeRefresh?.isRefreshing = false
                    renderState(controller.snapshot())
                }

                is MyTagsActionResult.Failed -> {
                    progress?.visibility = View.GONE
                    swipeRefresh?.isRefreshing = false
                    if (outcome.isEmpty) {
                        showErrorState(ExceptionUtils.getReadableString(outcome.error))
                    } else {
                        showTip(ExceptionUtils.getReadableString(outcome.error), BaseScene.LENGTH_SHORT)
                    }
                }

                MyTagsActionResult.MissingCredentials -> Unit
            }
        }
    }

    private fun renderState(state: MyTagsUiState) {
        if (!state.hasLoaded) return
        isUpdatingControls = true
        val spinner = tagSetSpinner
        if (spinner != null) {
            if (renderedTagSets != state.tagSets || spinner.adapter == null) {
                renderedTagSets = state.tagSets
                val labels = if (state.tagSets.isNotEmpty()) {
                    state.tagSets.map { it.name }
                } else {
                    listOf(state.currentTagSetName.ifEmpty { "Tagset ${state.currentTagSet}" })
                }
                val spinnerAdapter = ArrayAdapter(
                    requireContext(),
                    android.R.layout.simple_spinner_item,
                    labels,
                ).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                spinner.adapter = spinnerAdapter
            }
            val selectedIndex = state.tagSets.indexOfFirst { it.number == state.currentTagSet }.coerceAtLeast(0)
            if (spinner.selectedItemPosition != selectedIndex) {
                spinner.setSelection(selectedIndex, false)
            }
            spinner.isEnabled = state.tagSets.size > 1 && !state.isMutating
        }
        tagSetEnableSwitch?.isChecked = state.currentTagSetEnabled
        tagSetEnableSwitch?.isEnabled = !state.isMutating
        isUpdatingControls = false

        headerContainer?.visibility = View.VISIBLE
        filterControlsContainer?.visibility = if (state.isEmptyTagSet) View.GONE else View.VISIBLE
        progress?.visibility = if (state.isMutating) View.VISIBLE else View.GONE
        fab?.isEnabled = !state.isMutating
        fab?.show()

        adapter.submitList(state.filteredRows)
        tagCountText?.text = getString(R.string.my_tags_count, state.filteredRows.size, state.allCount)

        if (state.filteredRows.isEmpty()) {
            recyclerView?.visibility = View.GONE
            emptyView?.visibility = View.VISIBLE
            retryButton?.visibility = View.GONE
            tipText?.text = if (state.isEmptyTagSet) {
                getString(R.string.my_tags_empty)
            } else {
                getString(R.string.my_tags_no_match)
            }
        } else {
            emptyView?.visibility = View.GONE
            recyclerView?.visibility = View.VISIBLE
        }
    }

    private fun showErrorState(message: String) {
        recyclerView?.visibility = View.GONE
        emptyView?.visibility = View.VISIBLE
        tipText?.text = message
        retryButton?.visibility = View.VISIBLE
    }

    private fun toggleTagSetEnable(enable: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            when (val outcome = controller.toggleTagSetEnable(enable, ::renderState)) {
                MyTagsActionResult.Applied -> requireActivity().setResult(Activity.RESULT_OK)
                is MyTagsActionResult.Failed ->
                    showTip(ExceptionUtils.getReadableString(outcome.error), BaseScene.LENGTH_SHORT)
                MyTagsActionResult.Ignored, MyTagsActionResult.MissingCredentials -> Unit
            }
        }
    }

    private fun updateExistingTag(updated: MyTagItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            when (val outcome = controller.updateTag(updated, ::renderState)) {
                MyTagsActionResult.Applied -> requireActivity().setResult(Activity.RESULT_OK)
                MyTagsActionResult.MissingCredentials -> {
                    showTip(R.string.my_tags_missing_api_key, BaseScene.LENGTH_SHORT)
                    loadMyTags(controller.currentTagSet, fromSwipe = false)
                }

                is MyTagsActionResult.Failed ->
                    showTip(ExceptionUtils.getReadableString(outcome.error), BaseScene.LENGTH_SHORT)

                MyTagsActionResult.Ignored -> Unit
            }
        }
    }

    private fun confirmDeleteTag(row: MyTagDisplayRow) {
        val display = row.translated ?: row.item.rawTag
        AlertDialog.Builder(requireActivity())
            .setMessage(getString(R.string.my_tags_delete_confirm, display))
            .setPositiveButton(R.string.delete) { _: DialogInterface?, _: Int ->
                deleteTag(row.item)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteTag(item: MyTagItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            when (val outcome = controller.deleteTag(item, ::renderState)) {
                MyTagsActionResult.Applied -> {
                    requireActivity().setResult(Activity.RESULT_OK)
                    val root = view
                    if (root != null) {
                        Snackbar.make(root, R.string.my_tags_deleted, Snackbar.LENGTH_LONG)
                            .setAnchorView(fab)
                            .setAction(R.string.ui_undo) {
                                restoreDeletedTag(item)
                            }
                            .show()
                    } else {
                        showTip(R.string.my_tags_deleted, BaseScene.LENGTH_SHORT)
                    }
                }

                is MyTagsActionResult.Failed ->
                    showTip(ExceptionUtils.getReadableString(outcome.error), BaseScene.LENGTH_SHORT)

                MyTagsActionResult.Ignored, MyTagsActionResult.MissingCredentials -> Unit
            }
        }
    }

    private fun restoreDeletedTag(item: MyTagItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            when (val outcome = controller.restoreDeletedTag(item, ::renderState)) {
                MyTagsActionResult.Applied -> requireActivity().setResult(Activity.RESULT_OK)
                is MyTagsActionResult.Failed ->
                    showTip(ExceptionUtils.getReadableString(outcome.error), BaseScene.LENGTH_LONG)
                MyTagsActionResult.Ignored, MyTagsActionResult.MissingCredentials -> Unit
            }
        }
    }

    private fun showTagEditorDialog(existing: MyTagDisplayRow?) {
        val ctx = requireContext()
        val dialogView = layoutInflater.inflate(R.layout.dialog_my_tag_editor, null)
        val tagInputLayout = dialogView.findViewById<TextInputLayout>(R.id.tag_input_layout)
        val tagAutoComplete = dialogView.findViewById<AutoCompleteTextView>(R.id.tag_auto_complete)
        val tagReadonlyLabel = dialogView.findViewById<TextView>(R.id.tag_readonly_label)
        val modeChipGroup = dialogView.findViewById<ChipGroup>(R.id.mode_chip_group)
        val chipWatch = dialogView.findViewById<Chip>(R.id.chip_mode_watch)
        val chipHide = dialogView.findViewById<Chip>(R.id.chip_mode_hide)
        val chipNormal = dialogView.findViewById<Chip>(R.id.chip_mode_normal)
        val weightValueText = dialogView.findViewById<TextView>(R.id.weight_value_text)
        val weightSeekBar = dialogView.findViewById<SeekBar>(R.id.weight_seekbar)
        val colorSwatchesRow = dialogView.findViewById<LinearLayout>(R.id.color_swatches_row)
        val colorInputLayout = dialogView.findViewById<TextInputLayout>(R.id.color_input_layout)
        val colorEditText = dialogView.findViewById<EditText>(R.id.color_edit_text)

        val existingItem = existing?.item
        var selectedWeight = existingItem?.weight ?: 10
        var userTouchedWeight = existingItem != null

        fun renderWeight(w: Int) {
            weightValueText.text = MyTagsStateLogic.formatWeight(w)
        }

        if (existingItem != null) {
            tagInputLayout.visibility = View.GONE
            tagReadonlyLabel.visibility = View.VISIBLE
            tagReadonlyLabel.text = if (existing.translated != null) {
                "${existing.translated} (${existingItem.rawTag})"
            } else {
                existingItem.rawTag
            }
            when {
                existingItem.watched -> chipWatch.isChecked = true
                existingItem.hidden -> chipHide.isChecked = true
                else -> chipNormal.isChecked = true
            }
            colorEditText.setText(existingItem.color)
        } else {
            tagInputLayout.visibility = View.VISIBLE
            tagReadonlyLabel.visibility = View.GONE
            chipWatch.isChecked = true
            val translate = Settings.showTagTranslations && EhTagDatabase.isTranslatable(ctx)
            val suggestionAdapter = TagSuggestionAdapter(ctx, translate)
            tagAutoComplete.setAdapter(suggestionAdapter)
            tagAutoComplete.setOnItemClickListener { _, _, position, _ ->
                val chosen = suggestionAdapter.getItem(position) ?: return@setOnItemClickListener
                tagAutoComplete.setText(chosen.rawTag, false)
                tagAutoComplete.setSelection(chosen.rawTag.length)
                tagInputLayout.error = null
            }
        }

        weightSeekBar.progress = (selectedWeight + WEIGHT_OFFSET).coerceIn(0, WEIGHT_MAX_PROGRESS)
        renderWeight(selectedWeight)
        weightSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                selectedWeight = progress - WEIGHT_OFFSET
                if (fromUser) userTouchedWeight = true
                renderWeight(selectedWeight)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        modeChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            if (!userTouchedWeight && existingItem == null) {
                val defaultWeight = when (checkedIds.firstOrNull()) {
                    R.id.chip_mode_hide -> -10
                    R.id.chip_mode_normal -> 0
                    else -> 10
                }
                selectedWeight = defaultWeight
                weightSeekBar.progress = defaultWeight + WEIGHT_OFFSET
                renderWeight(defaultWeight)
            }
        }

        val touchTargetSize = LayoutUtils.dp2pix(ctx, 48f)
        val dotSize = LayoutUtils.dp2pix(ctx, 28f)
        val iconPad = LayoutUtils.dp2pix(ctx, 6f)
        val selectableBgRes = TypedValue().apply {
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, this, true)
        }.resourceId

        val swatchDrawables = mutableListOf<Pair<String, GradientDrawable>>()
        val swatchContainers = mutableListOf<Pair<String, FrameLayout>>()

        fun updateSwatchSelection(rawColor: String) {
            val normalized = if (rawColor.isBlank()) "" else MyTagsParser.normalizeColor(rawColor)
            for ((hex, drawable) in swatchDrawables) {
                val isSelected = hex.equals(normalized, ignoreCase = true)
                val strokeWidth = if (isSelected) selectedStrokeWidthPx else strokeWidthPx
                val strokeColor = if (isSelected) themePrimaryColor else themeDividerColor
                drawable.setStroke(strokeWidth, strokeColor)
            }
            for ((hex, containerView) in swatchContainers) {
                containerView.isSelected = hex.equals(normalized, ignoreCase = true)
            }
        }

        val allSwatchValues = listOf("") + PRESET_COLORS
        for (hex in allSwatchValues) {
            val dotDrawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (hex.isEmpty()) Color.TRANSPARENT else Color.parseColor(hex))
                setStroke(strokeWidthPx, themeDividerColor)
            }
            val dotView: View = if (hex.isEmpty()) {
                ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER)
                    background = dotDrawable
                    setPadding(iconPad, iconPad, iconPad, iconPad)
                    setImageResource(R.drawable.v_close_dark_x24)
                    ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(themeSecondaryTextColor))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            } else {
                View(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER)
                    background = dotDrawable
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            }
            val touchContainer = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(touchTargetSize, touchTargetSize)
                if (selectableBgRes != 0) {
                    setBackgroundResource(selectableBgRes)
                }
                isClickable = true
                isFocusable = true
                contentDescription = if (hex.isEmpty()) {
                    getString(R.string.my_tags_color_default)
                } else {
                    hex
                }
                addView(dotView)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    colorEditText.setText(hex)
                    colorInputLayout.error = null
                    updateSwatchSelection(hex)
                }
            }
            swatchDrawables.add(hex to dotDrawable)
            swatchContainers.add(hex to touchContainer)
            colorSwatchesRow.addView(touchContainer)
        }

        updateSwatchSelection(colorEditText.text?.toString().orEmpty())
        colorEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateSwatchSelection(s?.toString().orEmpty())
            }

            override fun afterTextChanged(s: Editable?) {}
        })

        val builder = AlertDialog.Builder(requireActivity())
            .setTitle(if (existingItem == null) R.string.my_tags_add else R.string.my_tags_edit)
            .setView(dialogView)
            .setPositiveButton(if (existingItem == null) R.string.add else android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)

        if (existing != null) {
            builder.setNeutralButton(R.string.delete) { _, _ ->
                confirmDeleteTag(existing)
            }
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val rawColor = colorEditText.text?.toString()?.trim().orEmpty()
                val normalizedColor = if (rawColor.isEmpty()) {
                    ""
                } else {
                    MyTagsParser.normalizeColor(rawColor).ifEmpty {
                        colorInputLayout.error = getString(R.string.my_tags_invalid_color)
                        return@setOnClickListener
                    }
                }
                colorInputLayout.error = null

                val watch = chipWatch.isChecked
                val hide = !watch && chipHide.isChecked

                if (existingItem == null) {
                    val tagText = tagAutoComplete.text?.toString()?.trim().orEmpty()
                    if (tagText.isEmpty()) {
                        tagInputLayout.error = getString(R.string.text_is_empty)
                        return@setOnClickListener
                    }
                    tagInputLayout.error = null
                    dialog.dismiss()
                    addOrUpdateTag(tagText, watch, hide, selectedWeight, normalizedColor)
                } else {
                    dialog.dismiss()
                    updateExistingTag(
                        existingItem.copy(
                            watched = watch,
                            hidden = hide,
                            weight = selectedWeight,
                            color = normalizedColor,
                        ),
                    )
                }
            }
        }
        dialog.show()
    }

    private fun addOrUpdateTag(
        tag: String,
        watch: Boolean,
        hidden: Boolean,
        weight: Int,
        color: String,
    ) {
        viewLifecycleOwner.lifecycleScope.launch {
            when (val outcome = controller.addOrUpdateTag(tag, watch, hidden, weight, color, ::renderState)) {
                MyTagsActionResult.Applied -> {
                    requireActivity().setResult(Activity.RESULT_OK)
                    showTip(R.string.my_tags_added, BaseScene.LENGTH_SHORT)
                }

                MyTagsActionResult.MissingCredentials -> {
                    showTip(R.string.my_tags_missing_api_key, BaseScene.LENGTH_SHORT)
                    loadMyTags(controller.currentTagSet, fromSwipe = false)
                }

                is MyTagsActionResult.Failed ->
                    showTip(ExceptionUtils.getReadableString(outcome.error), BaseScene.LENGTH_LONG)

                MyTagsActionResult.Ignored -> Unit
            }
        }
    }

    private inner class EhMyTagsGateway : MyTagsGateway {
        override suspend fun getMyTags(tagSet: Int): MyTagsPageResult =
            withContext(Dispatchers.IO) { EhEngine.getMyTags(tagSet) }

        override suspend fun addMyTag(
            tag: String,
            watch: Boolean,
            hidden: Boolean,
            weight: Int,
            color: String,
            tagSet: Int,
        ): MyTagsPageResult = withContext(Dispatchers.IO) {
            EhEngine.addMyTag(tag, watch, hidden, weight, color, tagSet)
        }

        override suspend fun deleteMyTags(tagIds: Collection<Int>, tagSet: Int): MyTagsPageResult =
            withContext(Dispatchers.IO) { EhEngine.deleteMyTags(tagIds, tagSet) }

        override suspend fun updateMyTagSet(
            tagSet: Int,
            enable: Boolean,
            color: String,
            name: String,
        ): MyTagsPageResult = withContext(Dispatchers.IO) {
            EhEngine.updateMyTagSet(tagSet, enable, color, name)
        }

        override suspend fun updateMyTag(
            apiUid: Long,
            apiKey: String,
            tagId: Int,
            watch: Boolean,
            hidden: Boolean,
            weight: Int,
            color: String,
        ) = withContext(Dispatchers.IO) {
            EhEngine.updateMyTag(apiUid, apiKey, tagId, watch, hidden, weight, color)
        }

        override fun fallbackApiUid(): Long =
            EhCookieStore.getCookieValue(EhUrl.HOST_E.toHttpUrl(), EhCookieStore.KEY_IPB_MEMBER_ID)
                ?.toLongOrNull() ?: -1L

        override fun translateTag(item: MyTagItem): String? {
            if (!Settings.showTagTranslations || !EhTagDatabase.isInitialized()) return null
            val prefix = EhTagDatabase.namespaceToPrefix(item.namespace)
            val tagTrans = EhTagDatabase.getTranslation(prefix, item.key) ?: return null
            val nsTrans = if (item.namespace.isNotEmpty() && item.namespace != "temp") {
                EhTagDatabase.getTranslation(tag = item.namespace)
            } else {
                null
            }
            return if (nsTrans != null) "$nsTrans:$tagTrans" else tagTrans
        }
    }

    private inner class MyTagViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val colorIndicator: View = itemView.findViewById(R.id.color_indicator)
        val tagTitle: TextView = itemView.findViewById(R.id.tag_title)
        val tagSubtitle: TextView = itemView.findViewById(R.id.tag_subtitle)
        val tagWeight: TextView = itemView.findViewById(R.id.tag_weight)
        val btnWatchContainer: View = itemView.findViewById(R.id.btn_watch_container)
        val btnWatch: TextView = itemView.findViewById(R.id.btn_watch)
        val btnHideContainer: View = itemView.findViewById(R.id.btn_hide_container)
        val btnHide: TextView = itemView.findViewById(R.id.btn_hide)

        val indicatorDrawable = GradientDrawable().apply {
            cornerRadius = indicatorCornerRadiusPx
        }
        val watchPillDrawable = GradientDrawable().apply {
            cornerRadius = pillCornerRadiusPx
        }
        val hidePillDrawable = GradientDrawable().apply {
            cornerRadius = pillCornerRadiusPx
        }

        init {
            colorIndicator.background = indicatorDrawable
            btnWatch.background = watchPillDrawable
            btnHide.background = hidePillDrawable
        }
    }

    private class RowDiffCallback : DiffUtil.ItemCallback<MyTagDisplayRow>() {
        override fun areItemsTheSame(oldItem: MyTagDisplayRow, newItem: MyTagDisplayRow): Boolean =
            oldItem.item.tagId == newItem.item.tagId

        override fun areContentsTheSame(oldItem: MyTagDisplayRow, newItem: MyTagDisplayRow): Boolean =
            oldItem == newItem
    }

    private inner class MyTagsAdapter : ListAdapter<MyTagDisplayRow, MyTagViewHolder>(RowDiffCallback()) {
        init {
            setHasStableIds(true)
        }

        override fun getItemId(position: Int): Long = getItem(position).item.tagId.toLong()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MyTagViewHolder =
            MyTagViewHolder(layoutInflater.inflate(R.layout.item_my_tag, parent, false))

        override fun onBindViewHolder(holder: MyTagViewHolder, position: Int) {
            val row = getItem(position)
            val item = row.item
            val displayName = row.translated ?: item.rawTag
            if (row.translated != null) {
                holder.tagTitle.text = row.translated
                holder.tagSubtitle.text = item.rawTag
                holder.tagSubtitle.visibility = View.VISIBLE
            } else {
                holder.tagTitle.text = item.rawTag
                holder.tagSubtitle.visibility = View.GONE
            }

            holder.tagWeight.text = MyTagsStateLogic.formatWeight(item.weight)

            val indicatorColor = when {
                item.color.isNotEmpty() -> runCatching { Color.parseColor(item.color) }.getOrDefault(themePrimaryColor)
                item.watched -> themePrimaryColor
                item.hidden -> hideAccentColor
                else -> themeDividerColor
            }
            holder.indicatorDrawable.setColor(indicatorColor)

            styleTogglePill(
                drawable = holder.watchPillDrawable,
                view = holder.btnWatch,
                active = item.watched,
                activeColor = themePrimaryColor,
            )
            styleTogglePill(
                drawable = holder.hidePillDrawable,
                view = holder.btnHide,
                active = item.hidden,
                activeColor = hideAccentColor,
            )

            holder.btnWatchContainer.isSelected = item.watched
            holder.btnWatchContainer.contentDescription = getString(R.string.my_tags_watch_cd, displayName)
            holder.btnHideContainer.isSelected = item.hidden
            holder.btnHideContainer.contentDescription = getString(R.string.my_tags_hide_cd, displayName)

            val enabled = !row.isPending
            holder.itemView.alpha = if (enabled) 1f else 0.55f
            holder.itemView.isEnabled = enabled
            holder.btnWatchContainer.isEnabled = enabled
            holder.btnHideContainer.isEnabled = enabled

            holder.btnWatchContainer.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                updateExistingTag(MyTagsStateLogic.toggleWatch(item))
            }
            holder.btnHideContainer.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                updateExistingTag(MyTagsStateLogic.toggleHide(item))
            }
            holder.itemView.setOnClickListener {
                showTagEditorDialog(existing = row)
            }
            holder.itemView.setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                confirmDeleteTag(row)
                true
            }
        }

        private fun styleTogglePill(
            drawable: GradientDrawable,
            view: TextView,
            active: Boolean,
            activeColor: Int,
        ) {
            if (active) {
                drawable.setColor(activeColor)
                drawable.setStroke(0, Color.TRANSPARENT)
                val contrastWithWhite = ColorUtils.calculateContrast(Color.WHITE, activeColor)
                view.setTextColor(if (contrastWithWhite >= 4.5) Color.WHITE else Color.parseColor("#121212"))
            } else {
                drawable.setColor(Color.TRANSPARENT)
                drawable.setStroke(strokeWidthPx, themeDividerColor)
                view.setTextColor(themeSecondaryTextColor)
            }
        }
    }

    private data class TagSuggestionItem(
        val rawTag: String,
        val display: String,
    ) {
        override fun toString(): String = display
    }

    private class TagSuggestionAdapter(
        context: android.content.Context,
        private val translate: Boolean,
    ) : ArrayAdapter<TagSuggestionItem>(context, android.R.layout.simple_dropdown_item_1line) {
        private val items = mutableListOf<TagSuggestionItem>()

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): TagSuggestionItem? = items.getOrNull(position)

        override fun getFilter(): Filter = object : Filter() {
            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val query = constraint?.toString()?.trim().orEmpty()
                val results = FilterResults()
                if (query.isEmpty() || !EhTagDatabase.isInitialized()) {
                    results.values = emptyList<TagSuggestionItem>()
                    results.count = 0
                    return results
                }
                val suggestions = EhTagDatabase.suggestTags(query, translate, limit = 20)
                    .filter { !it.isNamespace }
                    .map { hit ->
                        val fullNs = EhTagDatabase.getNamespaceLabel(hit.prefix, translate = false)
                        val rawTag = if (fullNs != null && fullNs != hit.prefix) {
                            "$fullNs:${hit.tag}"
                        } else {
                            hit.fullKeyword.removeSuffix("$").replace("\"", "")
                        }
                        val display = if (translate && !hit.translation.isNullOrEmpty()) {
                            "${hit.translation} ($rawTag)"
                        } else {
                            rawTag
                        }
                        TagSuggestionItem(rawTag = rawTag, display = display)
                    }
                results.values = suggestions
                results.count = suggestions.size
                return results
            }

            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                items.clear()
                (results?.values as? List<TagSuggestionItem>)?.let { items.addAll(it) }
                if (items.isNotEmpty()) {
                    notifyDataSetChanged()
                } else {
                    notifyDataSetInvalidated()
                }
            }
        }
    }

    companion object {
        private const val STATE_TAGSET = "state_tagset"
        private const val STATE_FILTER_MODE = "state_filter_mode"
        private const val STATE_SEARCH_QUERY = "state_search_query"
        private const val WEIGHT_OFFSET = 99
        private const val WEIGHT_MAX_PROGRESS = 198
        private val PRESET_COLORS = listOf(
            "#009688",
            "#2196F3",
            "#4CAF50",
            "#FF9800",
            "#E91E63",
            "#9C27B0",
            "#F44336",
            "#607D8B",
        )
    }
}
