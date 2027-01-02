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

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.Toolbar
import androidx.core.util.size
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.CalendarConstraints.DateValidator
import com.google.android.material.datepicker.CompositeDateValidator
import com.google.android.material.datepicker.DateValidatorPointBackward
import com.google.android.material.datepicker.DateValidatorPointForward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.hippo.drawable.AddDeleteDrawable
import com.hippo.drawable.DrawerArrowDrawable
import com.hippo.easyrecyclerview.EasyRecyclerView
import com.hippo.easyrecyclerview.EasyRecyclerView.CustomChoiceListener
import com.hippo.easyrecyclerview.FastScroller.OnDragHandlerListener
import com.hippo.easyrecyclerview.LinearDividerItemDecoration
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.WindowInsetsAnimationHelper
import com.hippo.ehviewer.client.EhClient
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhRequest
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.FavListUrlBuilder
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.data.MyTagsCache
import com.hippo.ehviewer.client.exception.AddFavoritesRangeException
import com.hippo.ehviewer.client.parser.FavoritesParser
import com.hippo.ehviewer.dao.QuickSearch
import com.hippo.ehviewer.store.HistoryStore
import com.hippo.ehviewer.store.LocalFavoritesStore
import com.hippo.ehviewer.store.QuickSearchStore
import com.hippo.ehviewer.ui.CommonOperations
import com.hippo.ehviewer.widget.GalleryInfoContentHelper
import com.hippo.ehviewer.widget.SearchBar
import com.hippo.ehviewer.widget.SearchSyntaxMode
import com.hippo.scene.Announcer
import com.hippo.scene.LocalBackPreview
import com.hippo.util.getParcelableCompat
import com.hippo.util.launchIO
import com.hippo.util.toEpochMillis
import com.hippo.util.withUIContext
import com.hippo.view.ViewTransition
import com.hippo.widget.ContentLayout
import com.hippo.widget.FabLayout
import com.hippo.widget.FabLayout.OnClickFabListener
import com.hippo.widget.FabLayout.OnExpandListener
import com.hippo.widget.SearchBarMover
import com.hippo.yorozuya.LayoutUtils
import com.hippo.yorozuya.ObjectUtils
import com.hippo.yorozuya.SimpleHandler
import com.hippo.yorozuya.ViewUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import rikka.core.res.resolveColor
import rikka.preference.simplemenu.SimpleMenuPopupWindow
import java.lang.ref.WeakReference
import kotlin.time.Clock

@SuppressLint("NotifyDataSetChanged", "RtlHardcoded")
class FavoritesScene :
    BaseScene(),
    OnDragHandlerListener,
    SearchBarMover.Helper,
    SearchBar.Helper,
    OnClickFabListener,
    OnExpandListener,
    CustomChoiceListener {
    // For modify action
    private val mModifyGiList: MutableList<GalleryInfo> = ArrayList()
    var current = 0 // -1 for error
    var limit = 0 // -1 for error
    private var mRecyclerView: EasyRecyclerView? = null
    private var mSearchBar: SearchBar? = null
    private var mFabLayout: FabLayout? = null
    private var mAdapter: FavoritesAdapter? = null
    private var mHelper: FavoritesHelper? = null
    private var mSearchBarMover: SearchBarMover? = null
    private var mLeftDrawable: DrawerArrowDrawable? = null
    private var mActionFabDrawable: AddDeleteDrawable? = null
    private var mDrawerLayout: DrawerLayout? = null
    private var mDrawerAdapter: FavDrawerAdapter? = null
    private var mQsDrawerAdapter: QsDrawerAdapter? = null
    private var mQuickSearchList: MutableList<QuickSearch> = ArrayList()
    private var mQuickSearchJob: Job? = null
    private var mItemTouchHelper: ItemTouchHelper? = null
    private var mDrawerViewTransition: ViewTransition? = null
    private var mDrawerToolbar: Toolbar? = null
    private var mDrawerTitleView: TextView? = null
    private var mDrawerRecyclerView: EasyRecyclerView? = null
    private var mDrawerQuickSearch = false
    private var mMyTagsCacheVersion = MyTagsCache.version
    private var mLastHighlightMyTagsMode = Settings.highlightMyTagsListMode
    private var mFavSortOrder: String? = null
    private var mPrevFavCat: Int? = null
        set(value) {
            field = value
            updateBackHandling()
        }
    private var mPrevKeyword: String? = null
    private var mClient: EhClient? = null
    private var mFavCatArray: Array<String>? = Settings.favCat
    private var mFavCountArray: IntArray? = Settings.favCount
    private var mUrlBuilder: FavListUrlBuilder? = null
    private val expandSelectionFabsRunnable = Runnable {
        mFabLayout?.isExpanded = true
    }

    private val showNormalFabsRunnable = Runnable {
        if (mFabLayout != null) {
            updateJumpFab() // Index: 1, 2
            mFabLayout!!.setSecondaryFabVisibilityAt(0, true)
            mFabLayout!!.setSecondaryFabVisibilityAt(3, true)
            mFabLayout!!.setSecondaryFabVisibilityAt(4, false)
            mFabLayout!!.setSecondaryFabVisibilityAt(5, false)
            mFabLayout!!.setSecondaryFabVisibilityAt(6, false)
            mFabLayout!!.setSecondaryFabVisibilityAt(7, false)
            mFabLayout!!.setSecondaryFabVisibilityAt(8, false)
        }
    }
    private var mFavLocalCount = 0
    private var mFavCountSum = 0
    private var mHasFirstRefresh = false
    private var mSearchMode = false

    // Avoid unnecessary search bar update
    private var mOldFavCat: String? = null
    private var mOldKeyword: String? = null

    // For modify action
    private var mEnableModify = false
    private var mModifyAdd = false
    private var mModifyFavCat = 0
    private var mFavSlot = -2

    override fun getNavCheckedItem(): Int = R.id.nav_favourite

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mClient = EhClient
        mFavLocalCount = Settings.favLocalCount
        mFavCountSum = Settings.favCloudCount
        if (savedInstanceState == null) {
            onInit()
        } else {
            onRestore(savedInstanceState)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onResume() {
        super.onResume()
        mFabLayout?.let(::addAboveSnackView)
        mAdapter?.type = Settings.listMode
        val highlightMode = Settings.highlightMyTagsListMode
        val highlightMyTags = highlightMode != Settings.MY_TAGS_LIST_OFF
        val currentTagsVersion = MyTagsCache.version
        if (mLastHighlightMyTagsMode != highlightMode ||
            (highlightMyTags && mMyTagsCacheVersion != currentTagsVersion)
        ) {
            mAdapter?.notifyDataSetChanged()
        }
        mLastHighlightMyTagsMode = highlightMode
        mMyTagsCacheVersion = currentTagsVersion
        if (highlightMyTags) {
            val memberId = EhUrl.HOST_E.toHttpUrlOrNull()
                ?.let { EhCookieStore.getCookieValue(it, EhCookieStore.KEY_IPB_MEMBER_ID) }
            val site = Settings.gallerySite
            if (MyTagsCache.tryAcquirePrefetchSlot(memberId, site)) {
                lifecycleScope.launchIO {
                    MyTagsCache.fetchAndCacheAll(memberId, site, EhEngine::getMyTags) {
                        withUIContext {
                            if (isAdded) {
                                mMyTagsCacheVersion = MyTagsCache.version
                                mAdapter?.notifyDataSetChanged()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun onInit() {
        mUrlBuilder = FavListUrlBuilder()
        mUrlBuilder!!.favCat = Settings.recentFavCat
        mSearchMode = false
        mDrawerQuickSearch = Settings.favDrawerQuickSearch
    }

    private fun onRestore(savedInstanceState: Bundle) {
        mUrlBuilder = savedInstanceState.getParcelableCompat(KEY_URL_BUILDER)
        if (mUrlBuilder == null) {
            mUrlBuilder = FavListUrlBuilder()
        }
        mSearchMode = savedInstanceState.getBoolean(KEY_SEARCH_MODE)
        mHasFirstRefresh = savedInstanceState.getBoolean(KEY_HAS_FIRST_REFRESH)
        mFavCountArray = savedInstanceState.getIntArray(KEY_FAV_COUNT_ARRAY)
        mDrawerQuickSearch = savedInstanceState.getBoolean(KEY_DRAWER_QUICK_SEARCH, Settings.favDrawerQuickSearch)
        mPrevFavCat = if (savedInstanceState.containsKey(KEY_PREV_FAV_CAT)) {
            savedInstanceState.getInt(KEY_PREV_FAV_CAT)
        } else {
            null
        }
        mPrevKeyword = savedInstanceState.getString(KEY_PREV_KEYWORD)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val hasFirstRefresh: Boolean = if (mHelper != null && 1 == mHelper!!.shownViewIndex) {
            false
        } else {
            mHasFirstRefresh
        }
        outState.putBoolean(KEY_HAS_FIRST_REFRESH, hasFirstRefresh)
        outState.putParcelable(KEY_URL_BUILDER, mUrlBuilder)
        outState.putBoolean(KEY_SEARCH_MODE, mSearchMode)
        outState.putIntArray(KEY_FAV_COUNT_ARRAY, mFavCountArray)
        outState.putBoolean(KEY_DRAWER_QUICK_SEARCH, mDrawerQuickSearch)
        mPrevFavCat?.let { outState.putInt(KEY_PREV_FAV_CAT, it) }
        outState.putString(KEY_PREV_KEYWORD, mPrevKeyword)
    }

    override fun onDestroy() {
        super.onDestroy()
        mClient = null
        mFavCatArray = null
        mFavCountArray = null
        mFavCountSum = 0
        mUrlBuilder = null
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val view = inflater.inflate(R.layout.scene_favorites, container, false)
        val context = requireContext()
        val mContentLayout = view.findViewById<ContentLayout>(R.id.content_layout)
        val activity = mainActivity!!
        mDrawerLayout = ViewUtils.`$$`(activity, R.id.draw_view) as DrawerLayout
        mRecyclerView = mContentLayout.recyclerView
        val fastScroller = mContentLayout.fastScroller
        mSearchBar = ViewUtils.`$$`(view, R.id.search_bar) as SearchBar
        mFabLayout = ViewUtils.`$$`(view, R.id.fab_layout) as FabLayout
        ViewCompat.setWindowInsetsAnimationCallback(
            view,
            WindowInsetsAnimationHelper(
                WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_STOP,
                mFabLayout,
            ),
        )
        val paddingTopSB = resources.getDimensionPixelOffset(R.dimen.gallery_padding_top_search_bar)
        mHelper = FavoritesHelper()
        mHelper!!.setEmptyString(resources.getString(R.string.gallery_list_empty_hit))
        mContentLayout.setHelper(mHelper!!)
        mHelper!!.setEmptyAction(R.string.search) { enterSearchMode(true) }
        mContentLayout.fastScroller.setOnDragHandlerListener(this)
        mContentLayout.setFitPaddingTop(paddingTopSB)
        mAdapter = FavoritesAdapter(inflater, resources, mRecyclerView!!, Settings.listMode)
        mRecyclerView!!.clipToPadding = false
        mRecyclerView!!.clipChildren = false
        mRecyclerView!!.setChoiceMode(EasyRecyclerView.CHOICE_MODE_MULTIPLE_CUSTOM)
        mRecyclerView!!.setCustomCheckedListener(this)
        fastScroller.setPadding(
            fastScroller.paddingLeft,
            fastScroller.paddingTop + paddingTopSB,
            fastScroller.paddingRight,
            fastScroller.paddingBottom,
        )
        mLeftDrawable = DrawerArrowDrawable(context, theme.resolveColor(android.R.attr.colorControlNormal))
        mSearchBar!!.setRightActionClearsText(false)
        mSearchBar!!.setLeftDrawable(mLeftDrawable!!)
        mSearchBar!!.setRightDrawable(AppCompatResources.getDrawable(context, R.drawable.v_magnify_x24)!!)
        mSearchBar!!.setHelper(this)
        mSearchBar!!.setAllowEmptySearch(false)
        mSearchBar!!.setSyntaxMode(SearchSyntaxMode.FAVORITES)
        updateSearchBar()
        updateJumpFab()
        mSearchBarMover = SearchBarMover(this, mSearchBar, mRecyclerView)
        mActionFabDrawable = AddDeleteDrawable(context, context.getColor(R.color.primary_drawable_dark))
        mFabLayout!!.primaryFab!!.setImageDrawable(mActionFabDrawable)
        mFabLayout!!.setExpanded(expanded = false, animation = false)
        mFabLayout!!.setAutoCancel(true)
        mFabLayout!!.setHidePrimaryFab(false)
        mFabLayout!!.setOnClickFabListener(this)
        mFabLayout!!.setOnExpandListener(this)

        // Restore search mode
        if (mSearchMode) {
            mSearchMode = false
            enterSearchMode(false)
        }

        // Only refresh for the first time
        if (!mHasFirstRefresh) {
            mHasFirstRefresh = true
            mHelper!!.firstRefresh()
        }
        return view
    }

    // keyword of mUrlBuilder, fav cat of mUrlBuilder, mFavCatArray.
    // They changed, call it
    private fun updateSearchBar() {
        val context = context
        if (null == context || null == mUrlBuilder || null == mSearchBar || null == mFavCatArray) {
            return
        }

        // Update title
        val favCatName: String = when (val favCat = mUrlBuilder!!.favCat) {
            in 0..9 -> {
                mFavCatArray!![favCat]
            }

            FavListUrlBuilder.FAV_CAT_LOCAL -> {
                getString(R.string.local_favorites)
            }

            else -> {
                getString(R.string.cloud_favorites)
            }
        }
        val keyword = mUrlBuilder!!.keyword
        if (TextUtils.isEmpty(keyword)) {
            if (!ObjectUtils.equal(favCatName, mOldFavCat)) {
                mSearchBar!!.setTitle(getString(R.string.favorites_title, favCatName))
            }
        } else {
            if (!ObjectUtils.equal(favCatName, mOldFavCat) ||
                !ObjectUtils.equal(
                    keyword,
                    mOldKeyword,
                )
            ) {
                mSearchBar!!.setTitle(getString(R.string.favorites_title_2, favCatName, keyword))
            }
        }

        // Update hint
        if (!ObjectUtils.equal(favCatName, mOldFavCat)) {
            mSearchBar!!.setEditTextHint(getString(R.string.favorites_search_bar_hint, favCatName))
        }
        mOldFavCat = favCatName
        mOldKeyword = keyword

        // Save recent fav cat
        Settings.putRecentFavCat(mUrlBuilder!!.favCat)
    }

    // Hide jump fab and cloud sort action on local fav cat
    private fun updateJumpFab() {
        val isCloudFav = mUrlBuilder != null && mUrlBuilder!!.favCat != FavListUrlBuilder.FAV_CAT_LOCAL
        if (mFabLayout != null && mUrlBuilder != null) {
            mFabLayout!!.setSecondaryFabVisibilityAt(1, isCloudFav)
            mFabLayout!!.setSecondaryFabVisibilityAt(2, isCloudFav)
        }
        mDrawerToolbar?.menu?.findItem(R.id.action_favorites_sort)?.isVisible =
            !mDrawerQuickSearch && isCloudFav
    }

    override fun onPause() {
        mFabLayout?.let(::removeAboveSnackView)
        mSearchBarMover?.cancelAnimation()
        super.onPause()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        SimpleHandler.getInstance().removeCallbacks(showNormalFabsRunnable)
        SimpleHandler.getInstance().removeCallbacks(expandSelectionFabsRunnable)
        mSearchBarMover?.cancelAnimation()
        if (null != mHelper) {
            mHelper!!.destroy()
            if (1 == mHelper!!.shownViewIndex) {
                mHasFirstRefresh = false
            }
        }
        if (null != mRecyclerView) {
            mRecyclerView!!.stopScroll()
            mRecyclerView = null
        }
        if (null != mFabLayout) {
            removeAboveSnackView(mFabLayout!!)
            mFabLayout = null
        }
        mAdapter = null
        mSearchBar = null
        mSearchBarMover = null
        mLeftDrawable = null
        mActionFabDrawable = null
        mDrawerLayout = null
        mOldFavCat = null
        mOldKeyword = null
    }

    @SuppressLint("RestrictedApi")
    override fun onCreateDrawerView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        val view = inflater.inflate(R.layout.drawer_list_rv, container, false)
        val context = requireContext()
        val toolbar = ViewUtils.`$$`(view, R.id.toolbar) as Toolbar
        mDrawerToolbar = toolbar
        val titleView = TextView(toolbar.context).apply {
            setTextAppearance(androidx.appcompat.R.style.TextAppearance_Widget_AppCompat_Toolbar_Title)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = LayoutUtils.dp2pix(context, 4f)
            val dropDownDrawable = AppCompatResources.getDrawable(toolbar.context, R.drawable.v_arrow_drop_down)
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, dropDownDrawable, null)
        }
        toolbar.addView(
            titleView,
            Toolbar.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL,
            ),
        )
        mDrawerTitleView = titleView
        toolbar.setOnClickListener {
            val popupContext = ContextThemeWrapper(
                context,
                rikka.preference.simplemenu.R.style.ThemeOverlay_Preference_SimpleMenuPreference_PopupMenu,
            )
            SimpleMenuPopupWindow(popupContext).apply {
                setEntries(
                    arrayOf(
                        getString(R.string.collections),
                        getString(R.string.quick_search),
                    ),
                )
                setSelectedIndex(if (mDrawerQuickSearch) 1 else 0)
                setOnItemClickListener { which ->
                    val quickSearch = which == 1
                    if (quickSearch != mDrawerQuickSearch) {
                        mDrawerQuickSearch = quickSearch
                        Settings.putFavDrawerQuickSearch(quickSearch)
                        updateDrawerMode()
                    }
                }
                show(toolbar, toolbar.parent as View, titleView.left)
            }
        }
        toolbar.setOnMenuItemClickListener { item: MenuItem ->
            when (item.itemId) {
                R.id.action_favorites_sort -> {
                    showFavoritesSortDialog()
                    true
                }

                R.id.action_default_favorites_slot -> {
                    val items = arrayOfNulls<String>(12)
                    items[0] = getString(R.string.let_me_select)
                    items[1] = getString(R.string.local_favorites)
                    val favCat = Settings.favCat
                    System.arraycopy(favCat, 0, items, 2, 10)
                    AlertDialog.Builder(context)
                        .setTitle(R.string.default_favorites_collection)
                        .setItems(items) { _: DialogInterface?, which: Int ->
                            Settings.putDefaultFavSlot(
                                which - 2,
                            )
                            if (which == 0) {
                                Settings.putNeverAddFavNotes(false)
                            }
                        }
                        .show()
                    true
                }

                R.id.action_add -> {
                    showFavoritesAddQuickSearchDialog()
                    true
                }

                R.id.action_help -> {
                    QuickSearchDrawerHelper.showTipDialog(context)
                    true
                }

                else -> false
            }
        }
        val recyclerView = view.findViewById<EasyRecyclerView>(R.id.recycler_view_drawer)
        mDrawerRecyclerView = recyclerView
        val tip = ViewUtils.`$$`(view, R.id.tip) as TextView
        tip.setText(R.string.favorites_quick_search_empty)
        mDrawerViewTransition = ViewTransition(recyclerView, tip)
        recyclerView.layoutManager = LinearLayoutManager(context)
        val decoration = LinearDividerItemDecoration(
            LinearDividerItemDecoration.VERTICAL,
            theme.resolveColor(R.attr.dividerColor),
            LayoutUtils.dp2pix(context, 1f),
        )
        decoration.setShowLastDivider(true)
        recyclerView.addItemDecoration(decoration)
        mDrawerAdapter = FavDrawerAdapter(inflater)
        mQsDrawerAdapter = QsDrawerAdapter(inflater).apply {
            setHasStableIds(true)
        }
        mItemTouchHelper = ItemTouchHelper(
            QuickSearchItemTouchHelperCallback(
                quickSearchList = { mQuickSearchList },
                adapter = mQsDrawerAdapter!!,
            ),
        )
        mQuickSearchList = QuickSearchStore.items.value.toMutableList()
        updateDrawerMode()
        QuickSearchStore.loadIfNeeded()
        mQuickSearchJob?.cancel()
        mQuickSearchJob = lifecycleScope.launch {
            QuickSearchStore.items.collect { list ->
                if (mQuickSearchList != list) {
                    mQuickSearchList = list.toMutableList()
                    if (mDrawerQuickSearch) {
                        mQsDrawerAdapter?.notifyDataSetChanged()
                        updateDrawerEmptyState(false)
                    }
                }
            }
        }
        return view
    }

    private fun updateDrawerMode() {
        val toolbar = mDrawerToolbar ?: return
        val recyclerView = mDrawerRecyclerView ?: return
        mDrawerTitleView?.setText(
            if (mDrawerQuickSearch) R.string.quick_search else R.string.collections,
        )
        toolbar.menu.clear()
        toolbar.inflateMenu(
            if (mDrawerQuickSearch) R.menu.drawer_gallery_list else R.menu.drawer_favorites,
        )
        val isCloudFav = mUrlBuilder != null && mUrlBuilder!!.favCat != FavListUrlBuilder.FAV_CAT_LOCAL
        toolbar.menu.findItem(R.id.action_favorites_sort)?.isVisible =
            !mDrawerQuickSearch && isCloudFav
        if (mDrawerQuickSearch) {
            recyclerView.adapter = mQsDrawerAdapter
            mItemTouchHelper?.attachToRecyclerView(recyclerView)
        } else {
            mItemTouchHelper?.attachToRecyclerView(null)
            recyclerView.adapter = mDrawerAdapter
        }
        updateDrawerEmptyState(false)
    }

    private fun updateDrawerEmptyState(animation: Boolean) {
        val showEmpty = mDrawerQuickSearch && mQuickSearchList.isEmpty()
        mDrawerViewTransition?.showView(if (showEmpty) 1 else 0, animation)
    }

    private fun showFavoritesSortDialog() {
        val context = context ?: return
        val urlBuilder = mUrlBuilder ?: return
        val helper = mHelper ?: return
        if (urlBuilder.favCat == FavListUrlBuilder.FAV_CAT_LOCAL) return
        val labels = arrayOf(
            getString(R.string.favorites_sort_favorited),
            getString(R.string.favorites_sort_published),
        )
        val values = arrayOf(
            FavListUrlBuilder.INLINE_SET_FAVORITED,
            FavListUrlBuilder.INLINE_SET_PUBLISHED,
        )
        val checkedItem = values.indexOf(mFavSortOrder)
        AlertDialog.Builder(context)
            .setTitle(R.string.favorites_sort_order)
            .setSingleChoiceItems(labels, checkedItem) { dialog: DialogInterface, which: Int ->
                dialog.dismiss()
                val selected = values[which]
                mFavSortOrder = selected
                urlBuilder.inlineSet = selected
                closeDrawer(GravityCompat.END)
                helper.refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showFavoritesAddQuickSearchDialog() {
        val context = context ?: return
        val urlBuilder = mUrlBuilder ?: return
        val keyword = urlBuilder.keyword
        val supportsProgress = mHelper?.isProgressJumpSupported() == true
        val gi = if (supportsProgress) mHelper?.firstVisibleItem else null
        val next = if (gi != null) "@" + (gi.gid + 1) else null
        for (q in mQuickSearchList) {
            if (q.keyword == keyword && !keyword.isNullOrEmpty()) {
                val i = q.name!!.lastIndexOf("@")
                if (next != null && i != -1 && q.name!!.substring(i) == next) {
                    showTip(getString(R.string.duplicate_quick_search, q.name), LENGTH_LONG)
                    return
                }
            }
        }
        QuickSearchDrawerHelper.showAddDialog(
            context = context,
            quickSearchList = mQuickSearchList,
            initialName = keyword ?: "",
            initialKeyword = keyword,
            nextSuffix = next,
            showSaveProgress = supportsProgress,
            createQuickSearch = { name, editedKeyword ->
                QuickSearch().apply {
                    this.name = name
                    this.keyword = editedKeyword ?: name.substringBefore("@")
                }
            },
        )
    }

    private fun executeQuickSearch(quickSearch: QuickSearch) {
        if (mUrlBuilder == null || mHelper == null) {
            return
        }
        if (mPrevFavCat == null) {
            mPrevFavCat = mUrlBuilder!!.favCat
            mPrevKeyword = mUrlBuilder!!.keyword
        }
        exitSearchMode()
        mUrlBuilder!!.keyword = quickSearch.keyword
        updateSearchBar()
        updateJumpFab()
        if (mHelper!!.isProgressJumpSupported()) {
            val i = quickSearch.name?.lastIndexOf("@") ?: -1
            mHelper!!.goTo(if (i != -1) quickSearch.name!!.substring(i + 1) else null, true)
        } else {
            mHelper!!.refresh()
        }
        closeDrawer(GravityCompat.END)
    }

    override fun onDestroyDrawerView() {
        super.onDestroyDrawerView()
        mQuickSearchJob?.cancel()
        mQuickSearchJob = null
        mDrawerAdapter = null
        mQsDrawerAdapter = null
        mItemTouchHelper = null
        mDrawerViewTransition = null
        mDrawerToolbar = null
        mDrawerTitleView = null
        mDrawerRecyclerView = null
    }

    override fun localBackAction(): (() -> Unit)? = when {
        mRecyclerView?.isInCustomChoice == true -> ({ mRecyclerView?.outOfCustomChoiceMode() })
        mFabLayout?.isExpanded == true -> ({ mFabLayout?.toggle() })
        mSearchMode -> ::exitSearchMode
        mPrevFavCat != null && mUrlBuilder != null && mHelper != null -> ({
            mUrlBuilder!!.favCat = mPrevFavCat!!
            mUrlBuilder!!.keyword = mPrevKeyword
            mPrevFavCat = null
            mPrevKeyword = null
            updateSearchBar()
            updateJumpFab()
            mHelper!!.refresh()
        })
        else -> null
    }

    override fun createLocalBackPreview(swipeEdge: Int): LocalBackPreview? {
        if (mRecyclerView?.isInCustomChoice == true || mFabLayout?.isExpanded == true || !mSearchMode) {
            return null
        }
        val searchBar = mSearchBar ?: return null
        if (!searchBar.startBackPreview()) return null
        mLeftDrawable?.cancelAnimation()
        return object : LocalBackPreview {
            override fun seek(progress: Float, swipeEdge: Int) {
                searchBar.seekBackPreview(progress)
                mLeftDrawable?.progress = 1f - progress
            }

            override fun commit() {
                searchBar.finishBackPreviewOnCommit()
                exitSearchMode()
            }

            override fun dispose(committed: Boolean) {
                if (!committed) {
                    searchBar.cancelBackPreview(animate = false)
                    mLeftDrawable?.progress = 1f
                }
            }
        }
    }

    override fun onStartDragHandler() {
        // Lock right drawer
        setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, GravityCompat.END)
    }

    override fun onEndDragHandler() {
        // Restore right drawer
        if (null != mRecyclerView && !mRecyclerView!!.isInCustomChoice) {
            setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, GravityCompat.END)
        }
        mSearchBarMover?.returnSearchBarPosition()
    }

    fun onItemClick(view: View, position: Int): Boolean {
        if (mDrawerLayout != null && mDrawerLayout!!.isDrawerOpen(GravityCompat.END)) {
            // Skip if in search mode
            if (mRecyclerView != null && mRecyclerView!!.isInCustomChoice) {
                return false
            }
            if (mUrlBuilder == null || mHelper == null) {
                return false
            }

            // Local favorite position is 0, All favorite position is 1, so position - 2 is OK
            val newFavCat = position - 2

            // Check is the same
            if (mUrlBuilder!!.favCat == newFavCat) {
                return true
            }
            exitSearchMode()
            mPrevFavCat = null
            mPrevKeyword = null
            mUrlBuilder!!.keyword = null
            mUrlBuilder!!.favCat = newFavCat
            updateSearchBar()
            updateJumpFab()
            mHelper!!.refresh()
            closeDrawer(GravityCompat.END)
        } else {
            if (mRecyclerView != null && mRecyclerView!!.isInCustomChoice) {
                mRecyclerView!!.toggleItemChecked(position)
            } else if (mHelper != null) {
                val gi = mHelper!!.getDataAtEx(position) ?: return false
                val args = Bundle()
                args.putString(
                    GalleryDetailScene.KEY_ACTION,
                    GalleryDetailScene.ACTION_GALLERY_INFO,
                )
                args.putParcelable(GalleryDetailScene.KEY_GALLERY_INFO, gi)
                val announcer = Announcer(GalleryDetailScene::class.java).setArgs(args)
                view.findViewById<View>(R.id.thumb)?.let {
                    announcer.setTranHelper(EnterGalleryDetailTransaction(it))
                }
                startScene(announcer)
            }
        }
        return true
    }

    fun onItemLongClick(position: Int): Boolean {
        // Can not into
        if (mRecyclerView != null && !mSearchMode) {
            if (!mRecyclerView!!.isInCustomChoice) {
                mRecyclerView!!.intoCustomChoiceMode()
            }
            mRecyclerView!!.toggleItemChecked(position)
        }
        return true
    }

    // SearchBarMover.Helper
    override fun isValidView(recyclerView: RecyclerView): Boolean = recyclerView == mRecyclerView

    // SearchBarMover.Helper
    override fun getValidRecyclerView(): RecyclerView? = mRecyclerView

    // SearchBarMover.Helper
    override fun forceShowSearchBar(): Boolean = false

    // SearchBar.Helper
    override fun onClickTitle() {
        // Skip if in search mode
        if (mRecyclerView != null && mRecyclerView!!.isInCustomChoice) {
            return
        }
        if (!mSearchMode) {
            enterSearchMode(true)
        }
    }

    // SearchBar.Helper
    override fun onClickLeftIcon() {
        // Skip if in search mode
        if (mRecyclerView != null && mRecyclerView!!.isInCustomChoice) {
            return
        }
        if (mSearchMode) {
            exitSearchMode()
        } else {
            toggleDrawer(GravityCompat.START)
        }
    }

    // SearchBar.Helper
    override fun onClickRightIcon() {
        // Skip if in search mode
        if (mRecyclerView != null && mRecyclerView!!.isInCustomChoice) {
            return
        }
        if (!mSearchMode) {
            enterSearchMode(true)
        } else if (mSearchBar != null) {
            if (mSearchBar!!.getEditText().length() == 0) {
                exitSearchMode()
            } else {
                mSearchBar!!.applySearch()
            }
        }
    }

    // SearchBar.Helper
    override fun onSearchEditTextClick() {}

    // SearchBar.Helper
    override fun onApplySearch(query: String) {
        // Skip if in search mode
        if (mRecyclerView != null && mRecyclerView!!.isInCustomChoice) {
            return
        }
        if (mUrlBuilder == null || mHelper == null) {
            return
        }
        exitSearchMode()
        mPrevFavCat = null
        mPrevKeyword = null
        mUrlBuilder!!.keyword = query
        updateSearchBar()
        mHelper!!.refresh()
    }

    // SearchBar.Helper
    override fun onSearchEditTextBackPressed() {
        navigateBack()
    }

    override fun canHandleSearchBack(): Boolean =
        mainActivity?.isDrawerOpen != true &&
            mFabLayout?.isExpanded != true &&
            mRecyclerView?.isInCustomChoice != true &&
            mSearchMode

    // SearchBar.Helper
    override fun onReceiveContent(uri: Uri?) {}

    override fun onExpand(expanded: Boolean) {
        updateBackHandling()
        mFabLayout?.primaryFab?.contentDescription = getString(
            when {
                mRecyclerView?.isInCustomChoice == true -> R.string.ui_end_selection
                expanded -> R.string.ui_close_actions
                else -> R.string.ui_more_actions
            },
        )
        if (expanded) {
            mActionFabDrawable!!.setDelete(ANIMATE_TIME)
        } else {
            mActionFabDrawable!!.setAdd(ANIMATE_TIME)
        }
    }

    override fun onClickPrimaryFab(view: FabLayout, fab: FloatingActionButton) {
        if (mRecyclerView != null && mFabLayout != null) {
            if (mRecyclerView!!.isInCustomChoice) {
                mRecyclerView!!.outOfCustomChoiceMode()
            } else {
                mFabLayout!!.toggle()
            }
        }
    }

    private fun showGoToDialog() {
        val context = context
        if (null == context || null == mHelper) {
            return
        }
        val initial = LocalDate(2007, 3, 21)
        val yesterday = Clock.System.todayIn(TimeZone.UTC).minus(1, DateTimeUnit.DAY)
        val initialMillis = initial.toEpochMillis()
        val yesterdayMillis = yesterday.toEpochMillis()
        val listValidators = ArrayList<DateValidator>()
        listValidators.add(DateValidatorPointForward.from(initialMillis))
        listValidators.add(DateValidatorPointBackward.before(yesterdayMillis))
        val constraintsBuilder = CalendarConstraints.Builder()
            .setStart(initialMillis)
            .setEnd(yesterdayMillis)
            .setValidator(CompositeDateValidator.allOf(listValidators))
        val datePicker = MaterialDatePicker.Builder.datePicker()
            .setCalendarConstraints(constraintsBuilder.build())
            .setTitleText(R.string.go_to)
            .setSelection(yesterdayMillis)
            .build()
        datePicker.show(requireActivity().supportFragmentManager, "date-picker")
        datePicker.addOnPositiveButtonClickListener { v: Long? ->
            mHelper!!.goTo(
                v!!,
                true,
            )
        }
    }

    override fun onClickSecondaryFab(view: FabLayout, fab: FloatingActionButton, position: Int) {
        val context = context
        if (null == context || null == mRecyclerView || null == mHelper) {
            return
        }
        if (!mRecyclerView!!.isInCustomChoice) {
            when (position) {
                // Open right
                0 -> openDrawer(GravityCompat.END)

                // Go to
                1 -> showGoToDialog()

                // Last page
                2 -> mHelper!!.goTo("1-0", false)

                // Refresh
                3 -> mHelper!!.refresh()
            }
            view.isExpanded = false
            return
        }
        mModifyGiList.clear()
        mRecyclerView!!.checkedItemPositions?.let {
            for (i in 0 until it.size) {
                if (it.valueAt(i)) {
                    mHelper!!.getDataAtEx(it.keyAt(i))?.let { gi ->
                        mModifyGiList.add(gi)
                    }
                }
            }
        }
        when (position) {
            // Check all
            4 -> mRecyclerView!!.checkAll()

            // Download
            5 -> {
                val activity: Activity? = mainActivity
                if (activity != null) {
                    // CommonOperations Actions
                    CommonOperations.startDownload(mainActivity!!, mModifyGiList, false)
                }
                mModifyGiList.clear()
                if (mRecyclerView != null && mRecyclerView!!.isInCustomChoice) {
                    mRecyclerView!!.outOfCustomChoiceMode()
                }
            }

            // Delete
            6 -> {
                val helper = DeleteDialogHelper()
                AlertDialog.Builder(context)
                    .setTitle(R.string.delete_favorites_dialog_title)
                    .setMessage(
                        getString(
                            R.string.delete_favorites_dialog_message,
                            mModifyGiList.size,
                        ),
                    )
                    .setPositiveButton(android.R.string.ok, helper)
                    .setOnCancelListener(helper)
                    .show()
            }

            // Move
            7 -> {
                val helper = MoveDialogHelper()
                // First is local favorite, the other 10 is cloud favorite
                val array = arrayOfNulls<String>(11)
                array[0] = getString(R.string.local_favorites)
                System.arraycopy(Settings.favCat, 0, array, 1, 10)
                AlertDialog.Builder(context)
                    .setTitle(R.string.move_favorites_dialog_title)
                    .setItems(array, helper)
                    .setOnCancelListener(helper)
                    .show()
            }

            // Edit favorite note (single selection)
            8 -> {
                val activity = mainActivity
                val gi = mModifyGiList.firstOrNull()
                val checkedPos = mRecyclerView?.checkedItemPositions?.let { positions ->
                    (0 until positions.size).firstOrNull { positions.valueAt(it) }?.let { positions.keyAt(it) }
                } ?: -1
                mModifyGiList.clear()
                if (mRecyclerView != null && mRecyclerView!!.isInCustomChoice) {
                    mRecyclerView!!.outOfCustomChoiceMode()
                }
                if (activity != null && gi != null) {
                    CommonOperations.editFavoriteNote(
                        activity,
                        gi,
                        skipFetchIfNull = true,
                        onSaved = {
                            showTip(R.string.favorite_note_updated, LENGTH_SHORT)
                            if (checkedPos >= 0) {
                                mAdapter?.notifyItemChanged(checkedPos)
                            }
                        },
                        onFailure = {
                            showTip(R.string.favorite_note_update_failed, LENGTH_SHORT)
                        },
                    )
                }
            }
        }
    }

    private fun showNormalFabs() {
        // Delay showing normal fabs to avoid mutation
        SimpleHandler.getInstance().removeCallbacks(showNormalFabsRunnable)
        SimpleHandler.getInstance().postDelayed(showNormalFabsRunnable, 300)
    }

    private fun showSelectionFabs() {
        mFabLayout?.primaryFab?.setContentDescription(getString(R.string.ui_end_selection))
        SimpleHandler.getInstance().removeCallbacks(showNormalFabsRunnable)
        if (mFabLayout != null) {
            mFabLayout!!.setSecondaryFabVisibilityAt(0, false)
            mFabLayout!!.setSecondaryFabVisibilityAt(1, false)
            mFabLayout!!.setSecondaryFabVisibilityAt(2, false)
            mFabLayout!!.setSecondaryFabVisibilityAt(3, false)
            mFabLayout!!.setSecondaryFabVisibilityAt(4, true)
            mFabLayout!!.setSecondaryFabVisibilityAt(5, true)
            mFabLayout!!.setSecondaryFabVisibilityAt(6, true)
            mFabLayout!!.setSecondaryFabVisibilityAt(7, true)
            mFabLayout!!.setSecondaryFabVisibilityAt(8, mRecyclerView?.checkedItemCount == 1)
        }
    }

    override fun onIntoCustomChoice(view: EasyRecyclerView) {
        updateBackHandling()
        if (mFabLayout != null) {
            showSelectionFabs()
            mFabLayout!!.setAutoCancel(false)
            // Delay expanding action to make layout work fine
            SimpleHandler.getInstance().post(expandSelectionFabsRunnable)
        }
        mHelper?.setRefreshLayoutEnable(false)
        // Lock drawer
        setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, GravityCompat.START)
        setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, GravityCompat.END)
    }

    override fun onOutOfCustomChoice(view: EasyRecyclerView) {
        updateBackHandling()
        if (mFabLayout != null) {
            showNormalFabs()
            mFabLayout!!.setAutoCancel(true)
            mFabLayout!!.isExpanded = false
        }
        mHelper?.setRefreshLayoutEnable(true)
        // Unlock drawer
        setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, GravityCompat.START)
        setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, GravityCompat.END)
    }

    override fun onItemCheckedStateChanged(
        view: EasyRecyclerView,
        position: Int,
        id: Long,
        checked: Boolean,
    ) {
        if (view.checkedItemCount == 0) {
            view.outOfCustomChoiceMode()
        } else {
            mFabLayout?.setSecondaryFabVisibilityAt(8, view.checkedItemCount == 1)
        }
    }

    private fun enterSearchMode(animation: Boolean) {
        if (mSearchMode || mSearchBar == null || mSearchBarMover == null || mLeftDrawable == null) {
            return
        }
        mSearchMode = true
        updateBackHandling()
        mSearchBar!!.setState(SearchBar.STATE_SEARCH_LIST, animation)
        mSearchBarMover!!.returnSearchBarPosition(animation)
        mLeftDrawable!!.setArrow(ANIMATE_TIME)
    }

    private fun exitSearchMode() {
        if (!mSearchMode || mSearchBar == null || mSearchBarMover == null || mLeftDrawable == null) {
            return
        }
        mSearchMode = false
        updateBackHandling()
        mSearchBar!!.setState(SearchBar.STATE_NORMAL, true)
        mSearchBarMover!!.returnSearchBarPosition()
        mLeftDrawable!!.setMenu(ANIMATE_TIME)
    }

    private fun onGetFavoritesSuccess(result: FavoritesParser.Result, taskId: Int) {
        val cloudSum = result.countArray.sum()
        Settings.putFavCloudCount(cloudSum)
        if (!isAdded) {
            return
        }
        if (mHelper != null && mHelper!!.isCurrentTask(taskId)) {
            if (result.sortOrder != null) {
                mFavSortOrder = result.sortOrder
            }
            if (mFavCatArray != null) {
                System.arraycopy(result.catArray, 0, mFavCatArray!!, 0, 10)
            }
            mFavCountArray = result.countArray
            mFavCountSum = cloudSum
            updateSearchBar()
            mHelper!!.onGetPageData(taskId, 0, 0, result.prev, result.next, result.galleryInfoList)
            mDrawerAdapter?.notifyDataSetChanged()
            if (BuildConfig.DEBUG) {
                Log.d("EhTest", "favorites_ready ok=true source=cloud count=${result.galleryInfoList.size}")
            }
        }
    }

    private fun onGetFavoritesFailure(e: Exception, taskId: Int) {
        if (!isAdded) {
            return
        }
        if (mHelper != null && mHelper!!.isCurrentTask(taskId)) {
            mHelper!!.onGetException(taskId, e)
            if (BuildConfig.DEBUG) {
                Log.d("EhTest", "favorites_ready ok=false err=${e.javaClass.simpleName}")
            }
        }
    }

    private fun onGetFavoritesLocal(keyword: String?, taskId: Int) {
        if (!isAdded || mHelper == null || !mHelper!!.isCurrentTask(taskId) || view == null) {
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val snapshot = LocalFavoritesStore.query(keyword)
            val helper = mHelper ?: return@launch
            if (!helper.isCurrentTask(taskId)) {
                return@launch
            }
            val list = snapshot.items
            if (list.isEmpty()) {
                helper.onGetPageData(taskId, 0, 0, null, null, list)
            } else {
                helper.onGetPageData(taskId, 1, 0, null, null, list)
            }
            snapshot.totalCount?.let { count ->
                mFavLocalCount = count
                Settings.putFavLocalCount(mFavLocalCount)
                mDrawerAdapter?.notifyDataSetChanged()
            }
            if (BuildConfig.DEBUG) {
                Log.d("EhTest", "favorites_ready ok=true source=local count=${list.size}")
            }
        }
    }

    // Update fav cat on history
    private fun updateHistoryFavSlot(gidArray: LongArray?, slot: Int) {
        if (gidArray != null && gidArray.isNotEmpty()) {
            HistoryStore.updateFavoriteSlots(gidArray, slot)
        }
    }

    private class FavDrawerHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val key: TextView = ViewUtils.`$$`(itemView, R.id.key) as TextView
        val value: TextView = ViewUtils.`$$`(itemView, R.id.value) as TextView
    }

    private class AddFavoritesListener(
        context: Context,
        scene: FavoritesScene,
        private val mTaskId: Int,
        private val mKeyword: String?,
        private val mGidArray: LongArray?,
        private val mSlot: Int,
    ) : EhCallback<FavoritesScene?, Void?>(context) {
        private val sceneRef = WeakReference(scene)

        override fun onSuccess(result: Void?) {
            val scene = sceneRef.get()
            val gids = mGidArray
            if (gids != null && gids.isNotEmpty()) {
                LocalFavoritesStore.removeAsync(gids)
                scene?.updateHistoryFavSlot(gids, mSlot)
            }
            scene?.onGetFavoritesLocal(mKeyword, mTaskId)
        }

        override fun onFailure(e: Exception) {
            val scene = sceneRef.get()
            val completedCount = (e as? AddFavoritesRangeException)?.completedCount ?: 0
            val gids = mGidArray
            if (completedCount > 0 && gids != null) {
                val completedGids = gids.copyOfRange(0, minOf(completedCount, gids.size))
                LocalFavoritesStore.removeAsync(completedGids)
                scene?.updateHistoryFavSlot(completedGids, mSlot)
            }
            scene?.onGetFavoritesLocal(mKeyword, mTaskId)
        }

        override fun onCancel() {
            // Same as failure: reload local favorites so the in-flight
            // pagination marker for this task is cleared
            sceneRef.get()?.onGetFavoritesLocal(mKeyword, mTaskId)
        }
    }

    private class GetFavoritesListener(
        context: Context,
        scene: FavoritesScene,
        private val mTaskId: Int,
        // Local fav is shown now, but operation need be done for cloud fav
        private val mLocal: Boolean,
        private val mKeyword: String?,
        private val mGidArray: LongArray?,
        private val mSlot: Int,
    ) : EhCallback<FavoritesScene?, FavoritesParser.Result>(context) {
        private val sceneRef = WeakReference(scene)

        override fun onSuccess(result: FavoritesParser.Result) {
            // Put fav cat
            Settings.favCat = result.catArray
            Settings.favCount = result.countArray
            val scene = sceneRef.get() ?: return
            scene.updateHistoryFavSlot(mGidArray, mSlot)
            if (mLocal) {
                scene.onGetFavoritesLocal(mKeyword, mTaskId)
            } else {
                scene.onGetFavoritesSuccess(result, mTaskId)
            }
        }

        override fun onFailure(e: Exception) {
            val scene = sceneRef.get() ?: return
            if (mLocal) {
                e.printStackTrace()
                scene.onGetFavoritesLocal(mKeyword, mTaskId)
            } else {
                scene.onGetFavoritesFailure(e, mTaskId)
            }
        }

        override fun onCancel() {
            if (mLocal) {
                // Local favorites are shown, reload them like onFailure does
                // so the in-flight pagination marker is cleared
                sceneRef.get()?.onGetFavoritesLocal(mKeyword, mTaskId)
            } else {
                sceneRef.get()?.mHelper?.onGetCancel(mTaskId)
            }
        }
    }

    private inner class FavDrawerAdapter(private val mInflater: LayoutInflater) : RecyclerView.Adapter<FavDrawerHolder>() {
        override fun getItemViewType(position: Int): Int = position

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FavDrawerHolder = FavDrawerHolder(mInflater.inflate(R.layout.item_drawer_favorites, parent, false))

        @SuppressLint("SetTextI18n")
        override fun onBindViewHolder(holder: FavDrawerHolder, position: Int) {
            when (position) {
                0 -> {
                    holder.key.setText(R.string.local_favorites)
                    holder.value.text = mFavLocalCount.toString()
                    holder.itemView.isEnabled = true
                }

                1 -> {
                    holder.key.setText(R.string.cloud_favorites)
                    holder.value.text = mFavCountSum.toString()
                    holder.itemView.isEnabled = true
                }

                else -> {
                    if (null == mFavCatArray || null == mFavCountArray || mFavCatArray!!.size < position - 1 || mFavCountArray!!.size < position - 1) {
                        return
                    }
                    holder.key.text = mFavCatArray!![position - 2]
                    holder.value.text = mFavCountArray!![position - 2].toString()
                    holder.itemView.isEnabled = true
                }
            }
            holder.itemView.setOnClickListener { onItemClick(holder.itemView, position) }
        }

        override fun getItemCount(): Int = if (null == mFavCatArray) {
            2
        } else {
            12
        }
    }

    private inner class DeleteDialogHelper :
        DialogInterface.OnClickListener,
        DialogInterface.OnCancelListener {
        override fun onClick(dialog: DialogInterface, which: Int) {
            if (which != DialogInterface.BUTTON_POSITIVE) {
                return
            }
            if (mRecyclerView == null || mHelper == null || mUrlBuilder == null) {
                return
            }
            mRecyclerView!!.outOfCustomChoiceMode()
            mFavSlot = -2
            if (mUrlBuilder!!.favCat == FavListUrlBuilder.FAV_CAT_LOCAL) { // Delete local fav
                val gidArray = LongArray(mModifyGiList.size)
                var i = 0
                val n = mModifyGiList.size
                while (i < n) {
                    gidArray[i] = mModifyGiList[i].gid
                    i++
                }
                LocalFavoritesStore.removeAsync(gidArray)
                updateHistoryFavSlot(gidArray, mFavSlot)
                mModifyGiList.clear()
                mHelper!!.refresh()
            } else { // Delete cloud fav
                mEnableModify = true
                mModifyFavCat = -1
                mModifyAdd = false
                mHelper!!.refresh()
            }
        }

        override fun onCancel(dialog: DialogInterface) {
            mModifyGiList.clear()
        }
    }

    private inner class MoveDialogHelper :
        DialogInterface.OnClickListener,
        DialogInterface.OnCancelListener {
        override fun onClick(dialog: DialogInterface, which: Int) {
            if (mRecyclerView == null || mHelper == null || mUrlBuilder == null) {
                return
            }
            val srcCat = mUrlBuilder!!.favCat
            val dstCat: Int = if (which == 0) {
                FavListUrlBuilder.FAV_CAT_LOCAL
            } else {
                which - 1
            }
            if (srcCat == dstCat) {
                return
            }
            mRecyclerView!!.outOfCustomChoiceMode()
            if (srcCat == FavListUrlBuilder.FAV_CAT_LOCAL) { // Move from local to cloud
                mEnableModify = true
                mModifyFavCat = dstCat
                mModifyAdd = true
                mFavSlot = dstCat
                mHelper!!.refresh()
            } else if (dstCat == FavListUrlBuilder.FAV_CAT_LOCAL) { // Move from cloud to local
                LocalFavoritesStore.putAsync(ArrayList(mModifyGiList))
                mEnableModify = true
                mModifyFavCat = -1
                mModifyAdd = false
                mFavSlot = -1
                mHelper!!.refresh()
            } else {
                mEnableModify = true
                mModifyFavCat = dstCat
                mModifyAdd = false
                mFavSlot = dstCat
                mHelper!!.refresh()
            }
        }

        override fun onCancel(dialog: DialogInterface) {
            mModifyGiList.clear()
        }
    }

    private inner class FavoritesAdapter(
        inflater: LayoutInflater,
        resources: Resources,
        recyclerView: RecyclerView,
        type: Int,
    ) : GalleryAdapter(inflater, resources, recyclerView, type, false) {
        override fun getItemCount(): Int = if (null != mHelper) mHelper!!.size() else 0

        override fun onItemClick(view: View, position: Int) {
            this@FavoritesScene.onItemClick(view, position)
        }

        override fun onItemLongClick(view: View, position: Int): Boolean = this@FavoritesScene.onItemLongClick(position)

        override fun getDataAt(position: Int): GalleryInfo? = if (null != mHelper) mHelper!!.getDataAtEx(position) else null
    }

    private inner class FavoritesHelper : GalleryInfoContentHelper() {
        fun isProgressJumpSupported(): Boolean {
            if (mUrlBuilder?.favCat == FavListUrlBuilder.FAV_CAT_LOCAL) {
                return false
            }
            val cursor = mNext ?: mPrev ?: return false
            return cursor.isNotEmpty() && !cursor.contains('-')
        }
        override fun getPageData(
            taskId: Int,
            type: Int,
            page: Int,
            index: String?,
            isNext: Boolean,
        ) {
            val activity = mainActivity
            if (null == activity || null == mUrlBuilder || null == mClient) {
                // No request is enqueued, so clear the in-flight marker ourselves
                mHelper?.onGetCancel(taskId)
                return
            }
            if (mEnableModify) {
                mEnableModify = false
                val local = mUrlBuilder!!.favCat == FavListUrlBuilder.FAV_CAT_LOCAL
                val gidArray = LongArray(mModifyGiList.size)
                if (mModifyAdd) {
                    val tokenArray = arrayOfNulls<String>(mModifyGiList.size)
                    var i = 0
                    val n = mModifyGiList.size
                    while (i < n) {
                        val gi = mModifyGiList[i]
                        gidArray[i] = gi.gid
                        tokenArray[i] = gi.token
                        i++
                    }
                    mModifyGiList.clear()
                    val request = EhRequest()
                    request.setMethod(EhClient.METHOD_ADD_FAVORITES_RANGE)
                    request.setCallback(
                        AddFavoritesListener(
                            context,
                            this@FavoritesScene,
                            taskId,
                            mUrlBuilder!!.keyword,
                            gidArray,
                            mFavSlot,
                        ),
                    )
                    request.setArgs(gidArray, tokenArray, mModifyFavCat)
                    request.enqueue(activity)
                } else {
                    var i = 0
                    val n = mModifyGiList.size
                    while (i < n) {
                        gidArray[i] = mModifyGiList[i].gid
                        i++
                    }
                    mModifyGiList.clear()
                    val url: String = if (local) {
                        // Local fav is shown now, but operation need be done for cloud fav
                        EhUrl.favoritesUrl
                    } else {
                        mUrlBuilder!!.build()
                    }
                    mUrlBuilder!!.setIndex(index, true)
                    val request = EhRequest()
                    request.setMethod(EhClient.METHOD_MODIFY_FAVORITES)
                    request.setCallback(
                        GetFavoritesListener(
                            context,
                            this@FavoritesScene,
                            taskId,
                            local,
                            mUrlBuilder!!.keyword,
                            gidArray,
                            mFavSlot,
                        ),
                    )
                    request.setArgs(url, gidArray, mModifyFavCat)
                    request.enqueue(activity)
                }
            } else if (mUrlBuilder!!.favCat == FavListUrlBuilder.FAV_CAT_LOCAL) {
                val keyword = mUrlBuilder!!.keyword
                onGetFavoritesLocal(keyword, taskId)
            } else {
                mUrlBuilder!!.setIndex(index, isNext)
                mUrlBuilder!!.jumpTo = jumpTo
                val url = mUrlBuilder!!.build()
                mUrlBuilder!!.inlineSet = null
                val request = EhRequest()
                request.setMethod(EhClient.METHOD_GET_FAVORITES)
                request.setCallback(
                    GetFavoritesListener(
                        context,
                        this@FavoritesScene,
                        taskId,
                        false,
                        mUrlBuilder!!.keyword,
                        null,
                        -2,
                    ),
                )
                request.setArgs(url)
                request.enqueue(this@FavoritesScene)
            }
        }

        override val context
            get() = this@FavoritesScene.requireContext()

        override fun notifyDataSetChanged() {
            // Ensure outOfCustomChoiceMode to avoid error
            mRecyclerView?.outOfCustomChoiceMode()
            mAdapter?.notifyDataSetChanged()
        }

        override fun notifyItemRangeInserted(positionStart: Int, itemCount: Int) {
            mAdapter?.notifyItemRangeInserted(positionStart, itemCount)
        }

        override fun onShowView(hiddenView: View, shownView: View) {
            mSearchBarMover?.showSearchBar()
        }

        override fun isDuplicate(d1: GalleryInfo?, d2: GalleryInfo?): Boolean = d1?.gid == d2?.gid && d1 != null && d2 != null

        override fun onScrollToPosition(position: Int) {
            if (0 == position) {
                mSearchBarMover?.showSearchBar()
            }
        }
    }

    private inner class QsDrawerAdapter(
        private val mInflater: LayoutInflater,
    ) : RecyclerView.Adapter<QuickSearchDrawerHolder>() {
        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): QuickSearchDrawerHolder {
            val holder = QuickSearchDrawerHolder(
                mInflater.inflate(R.layout.item_drawer_list, parent, false),
            ) { mItemTouchHelper }
            holder.itemView.setOnClickListener {
                val position = holder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) {
                    return@setOnClickListener
                }
                executeQuickSearch(mQuickSearchList[position])
            }
            holder.itemView.setOnLongClickListener {
                val index = holder.bindingAdapterPosition
                if (index == RecyclerView.NO_POSITION) {
                    return@setOnLongClickListener true
                }
                val quickSearch = mQuickSearchList[index]
                val popupMenu = PopupMenu(requireContext(), holder.option)
                popupMenu.inflate(R.menu.quicksearch_option)
                popupMenu.setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        R.id.menu_qs_edit -> {
                            QuickSearchDrawerHelper.showEditDialog(
                                requireContext(),
                                mQuickSearchList,
                                quickSearch,
                            )
                            true
                        }

                        R.id.menu_qs_remove -> {
                            QuickSearchDrawerHelper.showDeleteDialog(requireContext(), quickSearch) {
                                QuickSearchStore.delete(quickSearch)
                            }
                            true
                        }

                        else -> false
                    }
                }
                popupMenu.show()
                true
            }
            return holder
        }

        override fun onBindViewHolder(holder: QuickSearchDrawerHolder, position: Int) {
            holder.key.text = mQuickSearchList[position].name
        }

        override fun getItemId(position: Int): Long = mQuickSearchList[position].id ?: position.toLong()

        override fun getItemCount(): Int = mQuickSearchList.size
    }

    companion object {
        private const val ANIMATE_TIME = 300L
        private const val KEY_URL_BUILDER = "url_builder"
        private const val KEY_SEARCH_MODE = "search_mode"
        private const val KEY_HAS_FIRST_REFRESH = "has_first_refresh"
        private const val KEY_FAV_COUNT_ARRAY = "fav_count_array"
        private const val KEY_DRAWER_QUICK_SEARCH = "drawer_quick_search"
        private const val KEY_PREV_FAV_CAT = "prev_fav_cat"
        private const val KEY_PREV_KEYWORD = "prev_keyword"
    }
}
