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
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.hippo.easyrecyclerview.EasyRecyclerView
import com.hippo.easyrecyclerview.MarginItemDecoration
import com.hippo.ehviewer.EhApplication.Companion.galleryDetailCache
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhClient
import com.hippo.ehviewer.client.EhRequest
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.BaseGalleryInfo
import com.hippo.ehviewer.client.data.GalleryDetail
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.data.GalleryPreview
import com.hippo.ehviewer.client.data.PreviewSet
import com.hippo.ehviewer.client.data.hasAds
import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.coil.loadReaderPreviewCache
import com.hippo.ehviewer.coil.saveReaderPreviewCache
import com.hippo.ehviewer.spider.ThumbnailAdScanner
import com.hippo.ehviewer.spider.readFromCache
import com.hippo.ehviewer.spider.saveToCache
import com.hippo.ehviewer.ui.GalleryActivity
import com.hippo.util.getParcelableCompat
import com.hippo.util.runSuspendCatching
import com.hippo.widget.ContentLayout
import com.hippo.widget.ContentLayout.ContentHelper
import com.hippo.widget.LoadImageView
import com.hippo.widget.Slider
import com.hippo.widget.recyclerview.AutoGridLayoutManager
import com.hippo.yorozuya.LayoutUtils
import com.hippo.yorozuya.ViewUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class GalleryPreviewsScene : ToolbarScene() {
    private var mGalleryInfo: GalleryInfo? = null
    private var mRecyclerView: EasyRecyclerView? = null
    private var mAdapter: GalleryPreviewAdapter? = null
    private var mHelper: GalleryPreviewHelper? = null
    private var mHasFirstRefresh = false
    private var mScrollTo = 0
    private val mBlockedPages = java.util.Collections.synchronizedSet(mutableSetOf<Int>())

    private suspend fun refreshBlockedPages() {
        if (!Settings.stripExtraneousAds) {
            mBlockedPages.clear()
            mHelper?.data?.forEach { it.isAdBlocked = false }
            mAdapter?.notifyDataSetChanged()
            return
        }
        val info = mGalleryInfo ?: return
        val blocked = withContext(Dispatchers.IO) {
            val blocked = mutableSetOf<Int>()
            val spiderInfo = readFromCache(info.gid)
            val bypassed = spiderInfo?.bypassedAdPagesSnapshot().orEmpty()
            spiderInfo?.blockedAdPagesSnapshot()?.let { blocked.addAll(it) }
            info.token?.let { token ->
                loadReaderPreviewCache(info.gid, token)?.values?.filter { it.isAdBlocked }?.map { it.position }?.let {
                    blocked.addAll(it)
                }
            }
            blocked.removeAll(bypassed)
            blocked
        }
        mBlockedPages.clear()
        mBlockedPages.addAll(blocked)
        mHelper?.data?.forEach {
            it.isAdBlocked = it.position in blocked
        }
        mAdapter?.notifyDataSetChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            onInit()
        } else {
            onRestore(savedInstanceState)
        }
    }

    private fun onInit() {
        val args = arguments ?: return
        var info: GalleryInfo? = null
        if (args.containsKey(KEY_GID)) {
            val gid = args.getLong(KEY_GID, -1L)
            if (gid != -1L) {
                info = galleryDetailCache[gid]
            }
        }
        if (info == null) {
            info = args.getParcelableCompat(KEY_GALLERY_INFO)
        }
        mGalleryInfo = info
        mScrollTo = args.getInt(KEY_SCROLL_TO)
    }

    private fun onRestore(savedInstanceState: Bundle) {
        var info: GalleryInfo? = null
        val gid = savedInstanceState.getLong(KEY_GID, -1L)
        if (gid != -1L) {
            info = galleryDetailCache[gid]
            if (info == null) {
                val token = savedInstanceState.getString(KEY_TOKEN)
                if (token != null) {
                    info = BaseGalleryInfo(gid = gid, token = token)
                }
            }
        }
        if (info == null) {
            info = savedInstanceState.getParcelableCompat(KEY_GALLERY_INFO)
        }
        if (info == null) {
            val args = arguments
            if (args != null) {
                if (args.containsKey(KEY_GID)) {
                    val argsGid = args.getLong(KEY_GID, -1L)
                    if (argsGid != -1L) {
                        info = galleryDetailCache[argsGid]
                    }
                }
                if (info == null) {
                    info = args.getParcelableCompat(KEY_GALLERY_INFO)
                }
            }
        }
        mGalleryInfo = info
        mHasFirstRefresh = savedInstanceState.getBoolean(KEY_HAS_FIRST_REFRESH)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val hasFirstRefresh: Boolean = if (mHelper != null && 1 == mHelper!!.shownViewIndex) {
            false
        } else {
            mHasFirstRefresh
        }
        outState.putBoolean(KEY_HAS_FIRST_REFRESH, hasFirstRefresh)
        mGalleryInfo?.let {
            outState.putLong(KEY_GID, it.gid)
            it.token?.let { token -> outState.putString(KEY_TOKEN, token) }
        }
    }

    override fun onCreateViewWithToolbar(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val mContentLayout = inflater.inflate(
            R.layout.scene_gallery_previews,
            container,
            false,
        ) as ContentLayout
        mContentLayout.hideFastScroll()
        mRecyclerView = mContentLayout.recyclerView
        mAdapter = GalleryPreviewAdapter()
        mRecyclerView!!.adapter = mAdapter
        val columnWidth = Settings.previewSize
        val layoutManager =
            AutoGridLayoutManager(context, columnWidth, LayoutUtils.dp2pix(context, 16f))
        layoutManager.setStrategy(AutoGridLayoutManager.STRATEGY_SUITABLE_SIZE)
        mRecyclerView!!.layoutManager = layoutManager
        mRecyclerView!!.clipToPadding = false
        val padding = LayoutUtils.dp2pix(context, 4f)
        val decoration = MarginItemDecoration(padding, padding, padding, padding, padding)
        mRecyclerView!!.addItemDecoration(decoration)
        mHelper = GalleryPreviewHelper()
        mContentLayout.setHelper(mHelper!!)

        // Only refresh for the first time
        if (!mHasFirstRefresh) {
            mHasFirstRefresh = true
            if (mScrollTo == -1) {
                mHelper!!.goTo(1)
                mScrollTo = 0
            } else {
                mHelper!!.firstRefresh()
            }
        }
        return mContentLayout
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (null != mHelper) {
            if (1 == mHelper!!.shownViewIndex) {
                mHasFirstRefresh = false
            }
        }
        if (null != mRecyclerView) {
            mRecyclerView!!.stopScroll()
            mRecyclerView = null
        }
        mAdapter = null
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setTitle(R.string.gallery_previews)
        setNavigationIcon(R.drawable.v_arrow_left_dark_x24)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ThumbnailAdScanner.adBlockEvents.onSubscription {
                    // Subscribe first so events arriving during the cache read are
                    // applied after the snapshot, rather than lost or overwritten.
                    refreshBlockedPages()
                }.collect { event ->
                    if (event.gid == mGalleryInfo?.gid) {
                        val isBlocked = Settings.stripExtraneousAds && event.isBlocked
                        if (isBlocked) {
                            mBlockedPages.add(event.pageIndex)
                        } else {
                            mBlockedPages.remove(event.pageIndex)
                        }
                        val pos = mHelper?.data?.indexOfFirst { it.position == event.pageIndex } ?: -1
                        if (pos >= 0) {
                            mHelper?.data?.getOrNull(pos)?.isAdBlocked = isBlocked
                            mAdapter?.notifyItemChanged(pos)
                        }
                    }
                }
            }
        }
        val info = mGalleryInfo
        val token = info?.token
        if (Settings.stripExtraneousAds && info?.hasAds == true && info.pages > 0 && !token.isNullOrEmpty()) {
            val gd = info as? GalleryDetail
            val ppp = gd?.previewSet?.size()?.takeIf { it > 0 } ?: if (gd != null && gd.previewPages > 0) gd.pages / gd.previewPages else 40
            ThumbnailAdScanner.launchScan(
                requireContext(),
                info.gid,
                token,
                info.pages,
                ppp,
            )
        }
    }

    override fun getMenuResId(): Int = if ((mGalleryInfo as? GalleryDetail)?.previewPages?.let { it > 1 } == true) R.menu.scene_gallery_previews else 0

    override fun onMenuItemClick(item: MenuItem): Boolean {
        val context = context ?: return false
        val id = item.itemId
        if (id == R.id.action_go_to) {
            if (mHelper == null) {
                return true
            }
            val pages = mHelper!!.pages
            if (pages > 1 && mHelper!!.canGoTo()) {
                val helper = GoToDialogHelper(pages, mHelper!!.pageForTop)
                val dialog = AlertDialog.Builder(context).setTitle(R.string.go_to)
                    .setView(R.layout.dialog_go_to)
                    .setPositiveButton(android.R.string.ok, null)
                    .create()
                dialog.show()
                helper.setDialog(dialog)
            }
            return true
        }
        return false
    }

    override fun onNavigationClick() {
        (parentFragment as? GalleryDetailOverlayHost)?.closeDetailOverlay() ?: onBackPressed()
    }

    fun onItemClick(position: Int): Boolean {
        val context = context
        if (null != context && null != mHelper && null != mGalleryInfo) {
            val p = mHelper!!.getDataAtEx(position)
            if (p != null) {
                val intent = Intent(context, GalleryActivity::class.java)
                intent.action = GalleryActivity.ACTION_EH
                val info = mGalleryInfo!!
                if (info is GalleryDetail) {
                    intent.putExtra(GalleryActivity.KEY_GALLERY_INFO, info.galleryInfo)
                } else {
                    intent.putExtra(GalleryActivity.KEY_GALLERY_INFO, info)
                }
                val data = mHelper!!.data
                val token = info.token
                if (token != null && data.isNotEmpty()) {
                    saveReaderPreviewCache(info.gid, token, data.associateBy { it.position })
                }
                val initialPreviews = if (data.isNotEmpty()) {
                    val start = maxOf(0, position - 20)
                    val end = minOf(data.size, position + 60)
                    ArrayList(data.subList(start, end))
                } else {
                    null
                }
                initialPreviews?.let {
                    intent.putParcelableArrayListExtra(GalleryActivity.KEY_INITIAL_READER_PREVIEWS, it)
                }
                intent.putExtra(GalleryActivity.KEY_PAGE, p.position)
                startActivity(intent)
            }
        }
        return true
    }

    private fun onGetPreviewSetSuccess(result: Pair<PreviewSet, Int>, taskId: Int) {
        if (null != mHelper && mHelper!!.isCurrentTask(taskId) && null != mGalleryInfo) {
            val previewSet = result.first
            val size = previewSet.size()
            val list = ArrayList<GalleryPreview>(size)
            for (i in 0 until size) {
                val p = previewSet.getGalleryPreview(mGalleryInfo!!.gid, i)
                if (mBlockedPages.contains(p.position)) {
                    p.isAdBlocked = true
                }
                list.add(p)
            }
            mHelper!!.onGetPageData(
                taskId,
                result.second,
                0,
                null,
                null,
                list as List<GalleryPreview>,
            )
            if (mScrollTo != 0 && mScrollTo < size) {
                mHelper!!.scrollTo(mScrollTo)
                mScrollTo = 0
            }

            val info = mGalleryInfo!!
            val token = info.token
            if (!token.isNullOrEmpty()) {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val currentCache = loadReaderPreviewCache(info.gid, token)?.toMutableMap() ?: mutableMapOf()
                    for (p in list) {
                        currentCache[p.position] = p
                    }
                    saveReaderPreviewCache(info.gid, token, currentCache)
                }
            }

            if (Settings.stripExtraneousAds && info.hasAds) {
                val totalPages = info.pages.takeIf { it > 0 } ?: (mHelper?.size() ?: 0)
                val targetCandidates = list.filter {
                    it.position >= totalPages - 10 && !it.isAdBlocked && !mBlockedPages.contains(it.position)
                }.sortedBy { it.position }
                if (targetCandidates.isNotEmpty()) {
                    val appContext = requireContext().applicationContext
                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        for (p in targetCandidates) {
                            if (mBlockedPages.contains(p.position) ||
                                readFromCache(info.gid)?.isBypassedAdPage(p.position) == true
                            ) {
                                continue
                            }
                            val isAd = runSuspendCatching {
                                ThumbnailAdScanner.scanPreview(appContext, p)
                            }.getOrDefault(false)
                            if (isAd && readFromCache(info.gid)?.isBypassedAdPage(p.position) != true) {
                                val newlyBlocked = ThumbnailAdScanner.blockTailAdsFrom(
                                    gid = info.gid,
                                    token = token.orEmpty(),
                                    totalPages = totalPages,
                                    startAdIndex = p.position,
                                )
                                if (newlyBlocked.isNotEmpty()) {
                                    withContext(Dispatchers.Main) {
                                        mBlockedPages.addAll(newlyBlocked)
                                        val data = mHelper?.data
                                        if (data != null) {
                                            for (pageIdx in newlyBlocked) {
                                                val pos = data.indexOfFirst { it.position == pageIdx }
                                                if (pos >= 0) {
                                                    data[pos].isAdBlocked = true
                                                    mAdapter?.notifyItemChanged(pos)
                                                }
                                            }
                                        }
                                    }
                                }
                                break
                            }
                        }
                    }
                }
            }
        }
    }

    private fun onGetPreviewSetFailure(e: Exception, taskId: Int) {
        if (mHelper != null && mHelper!!.isCurrentTask(taskId)) {
            mHelper!!.onGetException(taskId, e)
        }
    }

    private class GalleryPreviewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        var image: LoadImageView
        var text: TextView

        init {
            image = itemView.findViewById(R.id.image)
            text = itemView.findViewById(R.id.text)
        }
    }

    private inner class GetPreviewSetListener(
        context: Context,
        private val mTaskId: Int,
    ) : EhCallback<GalleryPreviewsScene, Pair<PreviewSet, Int>>(context) {
        override fun onSuccess(result: Pair<PreviewSet, Int>) {
            val scene = this@GalleryPreviewsScene
            scene.onGetPreviewSetSuccess(result, mTaskId)
        }

        override fun onFailure(e: Exception) {
            val scene = this@GalleryPreviewsScene
            scene.onGetPreviewSetFailure(e, mTaskId)
        }

        override fun onCancel() {}
    }

    private inner class GalleryPreviewAdapter : RecyclerView.Adapter<GalleryPreviewHolder>() {
        private val mInflater: LayoutInflater = layoutInflater

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GalleryPreviewHolder = GalleryPreviewHolder(
            mInflater.inflate(
                R.layout.item_gallery_preview,
                parent,
                false,
            ),
        )

        @SuppressLint("SetTextI18n")
        override fun onBindViewHolder(holder: GalleryPreviewHolder, position: Int) {
            if (null != mHelper) {
                val preview = mHelper!!.getDataAtEx(position)
                if (preview != null) {
                    val isBlocked = if (Settings.stripExtraneousAds) {
                        preview.isAdBlocked || mBlockedPages.contains(preview.position)
                    } else {
                        false
                    }
                    if (isBlocked) {
                        preview.isAdBlocked = true
                        holder.image.loadAdBlocked()
                    } else {
                        preview.load(holder.image)
                    }
                    holder.text.text = (preview.position + 1).toString()
                }
            }
            holder.itemView.setOnClickListener { onItemClick(position) }
        }

        override fun getItemCount(): Int = if (mHelper != null) mHelper!!.size() else 0
    }

    private inner class GalleryPreviewHelper : ContentHelper<GalleryPreview>() {
        override fun getPageData(
            taskId: Int,
            type: Int,
            page: Int,
            index: String?,
            isNext: Boolean,
        ) {
            val activity = mainActivity
            if (null == activity || null == mGalleryInfo) {
                onGetException(taskId, EhException(getString(R.string.error_cannot_find_gallery)))
                return
            }
            val url =
                EhUrl.getGalleryDetailUrl(mGalleryInfo!!.gid, mGalleryInfo!!.token, page, false)
            val request = EhRequest()
            request.setMethod(EhClient.METHOD_GET_PREVIEW_SET)
            request.setCallback(
                GetPreviewSetListener(context, taskId),
            )
            request.setArgs(url)
            request.enqueue(this@GalleryPreviewsScene)
        }

        override val context
            get() = this@GalleryPreviewsScene.requireContext()

        @SuppressLint("NotifyDataSetChanged")
        override fun notifyDataSetChanged() {
            if (mAdapter != null) {
                mAdapter!!.notifyDataSetChanged()
            }
        }

        override fun notifyItemRangeInserted(positionStart: Int, itemCount: Int) {
            if (mAdapter != null) {
                mAdapter!!.notifyItemRangeInserted(positionStart, itemCount)
            }
        }

        override fun isDuplicate(d1: GalleryPreview, d2: GalleryPreview): Boolean = false
    }

    private inner class GoToDialogHelper(private val mPages: Int, private val mCurrentPage: Int) :
        View.OnClickListener,
        DialogInterface.OnDismissListener {
        private var mSlider: Slider? = null
        private var mDialog: Dialog? = null
        fun setDialog(dialog: AlertDialog) {
            mDialog = dialog
            (ViewUtils.`$$`(dialog, R.id.start) as TextView).text =
                String.format(Locale.US, "%d", 1)
            (ViewUtils.`$$`(dialog, R.id.end) as TextView).text =
                String.format(Locale.US, "%d", mPages)
            mSlider = ViewUtils.`$$`(dialog, R.id.slider) as Slider
            mSlider!!.setRange(1, mPages)
            mSlider!!.progress = mCurrentPage + 1
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(this)
            dialog.setOnDismissListener(this)
        }

        override fun onClick(v: View) {
            if (null == mSlider) {
                return
            }
            val page = mSlider!!.progress - 1
            if (page in 0 until mPages && mHelper != null) {
                mHelper!!.goTo(page)
                if (mDialog != null) {
                    mDialog!!.dismiss()
                    mDialog = null
                }
            } else {
                showTip(R.string.error_out_of_range, LENGTH_LONG)
            }
        }

        override fun onDismiss(dialog: DialogInterface) {
            mDialog = null
            mSlider = null
        }
    }

    companion object {
        const val KEY_GALLERY_INFO = "gallery_info"
        const val KEY_GID = "gid"
        const val KEY_TOKEN = "token"
        const val KEY_SCROLL_TO = "scroll_to"
        private const val KEY_HAS_FIRST_REFRESH = "has_first_refresh"
    }
}
