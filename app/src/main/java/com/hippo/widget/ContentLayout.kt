/*
 * Copyright 2015 Hippo Seven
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
package com.hippo.widget

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Parcelable
import android.util.AttributeSet
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout.OnRefreshListener
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.hippo.easyrecyclerview.EasyRecyclerView
import com.hippo.easyrecyclerview.FastScroller
import com.hippo.easyrecyclerview.HandlerDrawable
import com.hippo.easyrecyclerview.LayoutManagerUtils
import com.hippo.easyrecyclerview.LayoutManagerUtils.OnScrollToPositionListener
import com.hippo.ehviewer.R
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.exception.CloudflareBypassException
import com.hippo.ehviewer.ui.WebViewActivity
import com.hippo.util.ExceptionUtils
import com.hippo.util.getParcelableCompat
import com.hippo.view.ViewTransition
import com.hippo.view.ViewTransition.OnShowViewListener
import com.hippo.yorozuya.IntIdGenerator
import com.hippo.yorozuya.LayoutUtils
import com.hippo.yorozuya.collect.IntList
import rikka.core.res.resolveColor

class ContentLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {
    private lateinit var mContentHelper: ContentHelper<*>
    private val mProgressView: CircularProgressIndicator
    private val mMessageView: ViewGroup
    private val mRetryButton: Button
    private val mTipView: TextView
    private val mContentView: ViewGroup
    private val mRefreshLayout: SwipeRefreshLayout
    private val mBottomProgress: LinearProgressIndicator
    private val mRecyclerView: EasyRecyclerView
    private val mFastScroller: FastScroller
    private val mRecyclerViewOriginBottom: Int
    private val mFastScrollerOriginBottom: Int

    init {
        (context as Activity).layoutInflater.inflate(R.layout.widget_content_layout, this)
        clipChildren = false
        clipToPadding = false
        mProgressView = findViewById(R.id.progress)
        mMessageView = findViewById(R.id.content_message)
        mRetryButton = findViewById(R.id.content_retry)
        mTipView = findViewById(R.id.tip)
        mContentView = findViewById(R.id.content_view)
        mRefreshLayout = mContentView.findViewById(R.id.refresh_layout)
        mBottomProgress = mContentView.findViewById(R.id.bottom_progress)
        mFastScroller = mContentView.findViewById(R.id.fast_scroller)
        mRecyclerView = mRefreshLayout.findViewById(R.id.recycler_view)
        mFastScroller.attachToRecyclerView(mRecyclerView)
        val drawable = HandlerDrawable()
        drawable.setColor(context.theme.resolveColor(R.attr.widgetColorThemeAccent))
        mFastScroller.setHandlerDrawable(drawable)
        mRefreshLayout.setColorSchemeResources(
            R.color.loading_indicator_red,
            R.color.loading_indicator_purple,
            R.color.loading_indicator_blue,
            R.color.loading_indicator_cyan,
            R.color.loading_indicator_green,
            R.color.loading_indicator_yellow,
        )
        mBottomProgress.setIndicatorColor(
            context.getColor(R.color.loading_indicator_red),
            context.getColor(R.color.loading_indicator_blue),
            context.getColor(R.color.loading_indicator_green),
            context.getColor(R.color.loading_indicator_orange),
        )
        mBottomProgress.indeterminateAnimationType = LinearProgressIndicator.INDETERMINATE_ANIMATION_TYPE_CONTIGUOUS
        mRecyclerViewOriginBottom = mRecyclerView.paddingBottom
        mFastScrollerOriginBottom = mFastScroller.paddingBottom
    }

    val recyclerView
        get() = mRecyclerView

    val fastScroller
        get() = mFastScroller

    fun setHelper(helper: ContentHelper<*>) {
        mContentHelper = helper
        helper.init(this)
    }

    fun hideFastScroll() {
        mFastScroller.detachedFromRecyclerView()
    }

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        super.setPadding(left, top, right, 0)
        setFitPaddingBottom(bottom)
    }

    fun setFitPaddingTop(fitPaddingTop: Int) {
        // RefreshLayout
        mRefreshLayout.setProgressViewOffset(
            true,
            0,
            fitPaddingTop + LayoutUtils.dp2pix(context, 32f),
        ) // TODO
    }

    private fun setFitPaddingBottom(fitPaddingBottom: Int) {
        // RecyclerView
        mRecyclerView.setPadding(
            mRecyclerView.paddingLeft,
            mRecyclerView.paddingTop,
            mRecyclerView.paddingRight,
            mRecyclerViewOriginBottom + fitPaddingBottom,
        )
        mMessageView.setPadding(
            mMessageView.paddingLeft,
            mMessageView.paddingTop,
            mMessageView.paddingRight,
            fitPaddingBottom,
        )
        mProgressView.setPadding(
            mProgressView.paddingLeft,
            mProgressView.paddingTop,
            mProgressView.paddingRight,
            fitPaddingBottom,
        )
        mFastScroller.setPadding(
            mFastScroller.paddingLeft,
            mFastScroller.paddingTop,
            mFastScroller.paddingRight,
            mFastScrollerOriginBottom + fitPaddingBottom,
        )
        if (fitPaddingBottom > LayoutUtils.dp2pix(context, 16f)) {
            mBottomProgress.setPadding(0, 0, 0, fitPaddingBottom)
        } else {
            mBottomProgress.setPadding(0, 0, 0, 0)
        }
    }

    override fun onSaveInstanceState(): Parcelable = mContentHelper.saveInstanceState(super.onSaveInstanceState())

    override fun onRestoreInstanceState(state: Parcelable) {
        super.onRestoreInstanceState(mContentHelper.restoreInstanceState(state))
    }

    abstract class ContentHelper<E : Parcelable?> : OnShowViewListener {
        /**
         * Generate task id
         */
        private val mIdGenerator = IntIdGenerator()
        private val mOnScrollToPositionListener =
            OnScrollToPositionListener { position: Int -> onScrollToPosition(position) }
        protected var mPrev: String? = null
        protected var mNext: String? = null
        private var mTipView: TextView? = null
        private var mRetryButton: Button? = null
        private var mErrorSnackbar: Snackbar? = null
        private var mShowingEmpty = false
        private var mShowingFilteredEmpty = false
        private var mFilteredEmptyForward = true
        private var mEmptyActionLabel = R.string.refresh
        private var mEmptyAction: (() -> Unit)? = null
        private var mConsecutiveEmptyPages = 0
        private var mHasFilteredItems = false
        private var mLastRequestIndex: String? = null
        private var mLastRequestIsNext = true
        private var mIsPaddingEmptyPages = false
        private var mRefreshLayout: SwipeRefreshLayout? = null
        private var mBottomProgress: LinearProgressIndicator? = null
        private var mRecyclerView: EasyRecyclerView? = null
        private var mViewTransition: ViewTransition? = null

        /**
         * Store data
         */
        private var mData = ArrayList<E>()

        /**
         * Store the page divider index
         *
         *
         * For example, the data contain page 3, page 4, page 5,
         * page 3 size is 7, page 4 size is 8, page 5 size is 9,
         * so `mPageDivider` contain 7, 15, 24.
         */
        private var mPageDivider: IntList? = IntList()

        /**
         * The first page in `mData`
         */
        private var mStartPage = 0

        /**
         * The last page + 1 in `mData`
         */
        private var mEndPage = 0

        /**
         * The available page count.
         */
        var pages = 0
            private set
        private var mNextPage = 0
        private var mCurrentTaskId = 0
        private var mInFlightTaskId = IntIdGenerator.INVALID_ID
        private var mCurrentTaskType = 0
        private var mCurrentTaskPage = 0
        private val mOnRefreshListener = OnRefreshListener {
            if (mPrev != null || mStartPage > 0) {
                mConsecutiveEmptyPages = 0
                mHasFilteredItems = false
                mCurrentTaskId = mIdGenerator.nextId()
                mCurrentTaskType = TYPE_PRE_PAGE_KEEP_POS
                mCurrentTaskPage = mStartPage - 1
                mLastRequestIndex = mPrev
                mLastRequestIsNext = false
                mInFlightTaskId = mCurrentTaskId
                getPageData(mCurrentTaskId, mCurrentTaskType, mCurrentTaskPage, mPrev, false)
            } else {
                doRefresh()
            }
        }
        private var mNextPageScrollSize = 0
        private var mEmptyString = "No hint"
        private val mOnScrollListener: RecyclerView.OnScrollListener =
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (!mRefreshLayout!!.isRefreshing && !recyclerView.canScrollVertically(1)) {
                        if (mNext != null || mEndPage < pages) {
                            if (isSameRequestInFlight(TYPE_NEXT_PAGE_KEEP_POS, mEndPage, mNext, true)) {
                                return
                            }
                            mBottomProgress!!.show()
                            // Get next page
                            // Fill pages before NextPage with empty list
                            mIsPaddingEmptyPages = true
                            try {
                                while (mNextPage > mEndPage && mEndPage < pages) {
                                    mCurrentTaskId = mIdGenerator.nextId()
                                    mCurrentTaskType = TYPE_NEXT_PAGE_KEEP_POS
                                    mCurrentTaskPage = mEndPage
                                    onGetPageData(
                                        mCurrentTaskId,
                                        pages,
                                        mNextPage,
                                        null,
                                        null,
                                        emptyList(),
                                    )
                                }
                            } finally {
                                mIsPaddingEmptyPages = false
                            }
                            mConsecutiveEmptyPages = 0
                            mHasFilteredItems = false
                            mCurrentTaskId = mIdGenerator.nextId()
                            mCurrentTaskType = TYPE_NEXT_PAGE_KEEP_POS
                            mCurrentTaskPage = mEndPage
                            mLastRequestIndex = mNext
                            mLastRequestIsNext = true
                            mInFlightTaskId = mCurrentTaskId
                            getPageData(
                                mCurrentTaskId,
                                mCurrentTaskType,
                                mCurrentTaskPage,
                                mNext,
                                true,
                            )
                        } else if (mStartPage > 0 && mEndPage == pages) {
                            if (isSameRequestInFlight(TYPE_REFRESH_PAGE, mEndPage - 1, null, true)) {
                                return
                            }
                            mBottomProgress!!.show()
                            // Refresh last page
                            mConsecutiveEmptyPages = 0
                            mHasFilteredItems = false
                            mCurrentTaskId = mIdGenerator.nextId()
                            mCurrentTaskType = TYPE_REFRESH_PAGE
                            mCurrentTaskPage = mEndPage - 1
                            mLastRequestIndex = null
                            mLastRequestIsNext = true
                            mInFlightTaskId = mCurrentTaskId
                            getPageData(
                                mCurrentTaskId,
                                mCurrentTaskType,
                                mCurrentTaskPage,
                                null,
                                true,
                            )
                        }
                    }
                }
            }
        private var mSavedDataId = IntIdGenerator.INVALID_ID
        fun init(contentLayout: ContentLayout) {
            mNextPageScrollSize = LayoutUtils.dp2pix(contentLayout.context, 48f)
            val mProgressView = contentLayout.mProgressView
            mTipView = contentLayout.mTipView
            mRetryButton = contentLayout.mRetryButton
            val mContentView = contentLayout.mContentView
            mRefreshLayout = contentLayout.mRefreshLayout
            mBottomProgress = contentLayout.mBottomProgress
            mRecyclerView = contentLayout.mRecyclerView
            val drawable = ContextCompat.getDrawable(context, R.drawable.big_sad_pandroid)!!
            drawable.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)
            mTipView!!.setCompoundDrawables(null, drawable, null, null)
            mViewTransition = ViewTransition(mContentView, mProgressView, contentLayout.mMessageView)
            mViewTransition!!.setOnShowViewListener(this)
            mRecyclerView!!.addOnScrollListener(mOnScrollListener)
            mRefreshLayout!!.setOnRefreshListener(mOnRefreshListener)
            mRetryButton!!.setOnClickListener {
                when {
                    mShowingFilteredEmpty -> continueLoadingFilteredPages(mFilteredEmptyForward, fromEmptyView = true)
                    mShowingEmpty && mEmptyAction != null -> mEmptyAction!!.invoke()
                    else -> refresh()
                }
            }
        }

        /**
         * Call [.onGetPageData] when get data
         *
         * @param taskId task id
         * @param page   the page to get
         * @param index  the index to get
         * @param isNext the index is next or prev
         */
        protected abstract fun getPageData(
            taskId: Int,
            type: Int,
            page: Int,
            index: String?,
            isNext: Boolean,
        )

        protected abstract val context: Context
        protected abstract fun notifyDataSetChanged()
        protected abstract fun notifyItemRangeInserted(positionStart: Int, itemCount: Int)
        protected open fun onScrollToPosition(position: Int) {}
        override fun onShowView(hiddenView: View, shownView: View) {}
        val shownViewIndex: Int
            get() = mViewTransition!!.shownViewIndex

        fun setRefreshLayoutEnable(enable: Boolean) {
            mRefreshLayout!!.isEnabled = enable
        }

        fun setEnable(enable: Boolean) {
            mRefreshLayout!!.isEnabled = enable
        }

        fun setEmptyAction(label: Int, action: () -> Unit) {
            mEmptyActionLabel = label
            mEmptyAction = action
            updateRetryButton()
        }

        private fun updateRetryButton() {
            mRetryButton?.setText(
                when {
                    mShowingFilteredEmpty -> R.string.ui_load_more
                    mShowingEmpty -> mEmptyActionLabel
                    else -> R.string.ui_retry
                },
            )
        }

        fun setEmptyString(str: String) {
            mEmptyString = str
        }

        val data: List<E>
            get() = mData

        fun getDataAtEx(location: Int): E? = if (location >= 0 && location < mData.size) {
            mData[location]
        } else {
            null
        }

        val firstVisibleItem: E?
            get() = getDataAtEx(LayoutManagerUtils.getFirstVisibleItemPosition(mRecyclerView!!.layoutManager!!))

        fun size(): Int = mData.size

        fun isCurrentTask(taskId: Int): Boolean = mCurrentTaskId == taskId

        protected abstract fun isDuplicate(d1: E, d2: E): Boolean
        private fun removeDuplicateData(data: List<E>, start: Int, end: Int, fromEnd: Boolean = false): List<E> {
            val safeStart = start.coerceAtLeast(0)
            val safeEnd = end.coerceAtMost(mData.size)
            if (data.isEmpty() || safeStart >= safeEnd) {
                return data
            }
            val slicedData = mData.subList(safeStart, safeEnd)
            val predicate: (E) -> Boolean = { d1 ->
                slicedData.any { d2 ->
                    isDuplicate(d1, d2)
                }
            }
            return if (fromEnd) {
                data.dropLastWhile(predicate)
            } else {
                data.dropWhile(predicate)
            }
        }

        protected open fun onAddData(data: List<E>) {}
        protected open fun onRemoveData(data: List<E>) {}
        protected open fun onClearData() {}
        fun onGetPageData(
            taskId: Int,
            pages: Int,
            nextPage: Int,
            prev: String?,
            next: String?,
            data: List<E>,
            filtered: Boolean = false,
        ) {
            if (mCurrentTaskId == taskId) {
                if (mInFlightTaskId == taskId) {
                    mInFlightTaskId = IntIdGenerator.INVALID_ID
                }
                if (filtered) {
                    mHasFilteredItems = true
                }
                val dataSize: Int
                when (mCurrentTaskType) {
                    TYPE_REFRESH -> {
                        mStartPage = 0
                        mEndPage = 1
                        this.pages = pages
                        mNextPage = nextPage
                        mPrev = prev
                        mNext = next
                        mPageDivider!!.clear()
                        mPageDivider!!.add(data.size)
                        if (data.isEmpty()) {
                            mData.clear()
                            onClearData()
                            notifyDataSetChanged()

                            if (canAutoLoadNext()) {
                                mConsecutiveEmptyPages++
                                if (mConsecutiveEmptyPages <= MAX_AUTO_SKIP_EMPTY_PAGES) {
                                    startAutoLoadNext(fromEmptyView = false)
                                } else {
                                    mRefreshLayout!!.isRefreshing = false
                                    mBottomProgress!!.hide()
                                    showFilteredEmptyString(forward = true)
                                }
                            } else {
                                // Not found
                                // Ui change, show empty string
                                mConsecutiveEmptyPages = 0
                                mRefreshLayout!!.isRefreshing = false
                                mBottomProgress!!.hide()
                                showEmptyOrAllFilteredString()
                            }
                        } else {
                            mConsecutiveEmptyPages = 0
                            mHasFilteredItems = false
                            mData.clear()
                            onClearData()
                            mData.addAll(data)
                            onAddData(data)
                            notifyDataSetChanged()

                            // Ui change, show content
                            mRefreshLayout!!.isRefreshing = false
                            mBottomProgress!!.hide()
                            showContent()

                            // RecyclerView scroll
                            if (mRecyclerView!!.isAttachedToWindow) {
                                mRecyclerView!!.stopScroll()
                                LayoutManagerUtils.scrollToPositionWithOffset(
                                    mRecyclerView!!.layoutManager!!,
                                    0,
                                    0,
                                )
                                onScrollToPosition(0)
                            }
                        }
                    }

                    TYPE_PRE_PAGE, TYPE_PRE_PAGE_KEEP_POS -> {
                        val pageData = removeDuplicateData(data, 0, CHECK_DUPLICATE_RANGE, fromEnd = true)
                        dataSize = pageData.size
                        var i = 0
                        val n = mPageDivider!!.size
                        while (i < n) {
                            mPageDivider!![i] = mPageDivider!![i] + dataSize
                            i++
                        }
                        mPageDivider!!.add(0, dataSize)
                        mStartPage--
                        this.pages = pages.coerceAtLeast(mEndPage)
                        mPrev = prev
                        // assert mStartPage >= 0
                        if (pageData.isEmpty()) {
                            if (canAutoLoadPrev()) {
                                mConsecutiveEmptyPages++
                                if (mConsecutiveEmptyPages <= MAX_AUTO_SKIP_EMPTY_PAGES) {
                                    startAutoLoadPrev(fromEmptyView = false)
                                } else {
                                    mRefreshLayout!!.isRefreshing = false
                                    mBottomProgress!!.hide()
                                    if (mData.isEmpty()) {
                                        showFilteredEmptyString(forward = false)
                                    } else {
                                        showContent()
                                        showFilteredMoreSnackbar(forward = false)
                                    }
                                }
                            } else {
                                // OK, that's all
                                mConsecutiveEmptyPages = 0
                                if (mData.isEmpty()) {
                                    // Ui change, show empty string
                                    mRefreshLayout!!.isRefreshing = false
                                    mBottomProgress!!.hide()
                                    showEmptyOrAllFilteredString()
                                } else {
                                    // Ui change, show content
                                    mRefreshLayout!!.isRefreshing = false
                                    mBottomProgress!!.hide()
                                    showContent()
                                    if (mCurrentTaskType == TYPE_PRE_PAGE && mRecyclerView!!.isAttachedToWindow) {
                                        // RecyclerView scroll, to top
                                        mRecyclerView!!.stopScroll()
                                        LayoutManagerUtils.scrollToPositionWithOffset(
                                            mRecyclerView!!.layoutManager!!,
                                            0,
                                            0,
                                        )
                                        onScrollToPosition(0)
                                    }
                                }
                            }
                        } else {
                            mConsecutiveEmptyPages = 0
                            mHasFilteredItems = false
                            val wasEmpty = mData.isEmpty()
                            mData.addAll(0, pageData)
                            onAddData(pageData)
                            notifyItemRangeInserted(0, pageData.size)

                            // Ui change, show content
                            mRefreshLayout!!.isRefreshing = false
                            mBottomProgress!!.hide()
                            showContent()
                            if (mRecyclerView!!.isAttachedToWindow) {
                                // RecyclerView scroll
                                if (mCurrentTaskType == TYPE_PRE_PAGE_KEEP_POS && !wasEmpty) {
                                    mRecyclerView!!.stopScroll()
                                    LayoutManagerUtils.scrollToPositionProperly(
                                        mRecyclerView!!.layoutManager!!,
                                        context,
                                        dataSize - 1,
                                        mOnScrollToPositionListener,
                                    )
                                } else {
                                    mRecyclerView!!.stopScroll()
                                    LayoutManagerUtils.scrollToPositionWithOffset(
                                        mRecyclerView!!.layoutManager!!,
                                        0,
                                        0,
                                    )
                                    onScrollToPosition(0)
                                }
                            }
                        }
                    }

                    TYPE_NEXT_PAGE, TYPE_NEXT_PAGE_KEEP_POS -> {
                        val pageData = removeDuplicateData(data, mData.size - CHECK_DUPLICATE_RANGE, mData.size)
                        dataSize = pageData.size
                        val oldDataSize = mData.size
                        mPageDivider!!.add(oldDataSize + dataSize)
                        mEndPage++
                        mNextPage = nextPage
                        this.pages = pages.coerceAtLeast(mEndPage)
                        mNext = next
                        if (pageData.isEmpty()) {
                            if (!mIsPaddingEmptyPages && canAutoLoadNext()) {
                                mConsecutiveEmptyPages++
                                if (mConsecutiveEmptyPages <= MAX_AUTO_SKIP_EMPTY_PAGES) {
                                    startAutoLoadNext(fromEmptyView = false)
                                } else {
                                    mRefreshLayout!!.isRefreshing = false
                                    mBottomProgress!!.hide()
                                    if (mData.isEmpty()) {
                                        showFilteredEmptyString(forward = true)
                                    } else {
                                        showContent()
                                        showFilteredMoreSnackbar(forward = true)
                                    }
                                }
                            } else {
                                // OK, that's all
                                if (!mIsPaddingEmptyPages) {
                                    mConsecutiveEmptyPages = 0
                                }
                                if (mData.isEmpty()) {
                                    // Ui change, show empty string
                                    mRefreshLayout!!.isRefreshing = false
                                    mBottomProgress!!.hide()
                                    showEmptyOrAllFilteredString()
                                } else {
                                    // Ui change, show content
                                    mRefreshLayout!!.isRefreshing = false
                                    mBottomProgress!!.hide()
                                    showContent()
                                    if (mCurrentTaskType == TYPE_NEXT_PAGE && mRecyclerView!!.isAttachedToWindow) {
                                        // RecyclerView scroll
                                        mRecyclerView!!.stopScroll()
                                        LayoutManagerUtils.scrollToPositionWithOffset(
                                            mRecyclerView!!.layoutManager!!,
                                            oldDataSize,
                                            0,
                                        )
                                        onScrollToPosition(oldDataSize)
                                    }
                                }
                            }
                        } else {
                            mConsecutiveEmptyPages = 0
                            mHasFilteredItems = false
                            mData.addAll(pageData)
                            onAddData(pageData)
                            notifyItemRangeInserted(oldDataSize, dataSize)

                            // Ui change, show content
                            mRefreshLayout!!.isRefreshing = false
                            mBottomProgress!!.hide()
                            showContent()
                            if (mRecyclerView!!.isAttachedToWindow) {
                                if (oldDataSize == 0) {
                                    mRecyclerView!!.stopScroll()
                                    LayoutManagerUtils.scrollToPositionWithOffset(
                                        mRecyclerView!!.layoutManager!!,
                                        0,
                                        0,
                                    )
                                    onScrollToPosition(0)
                                } else if (mCurrentTaskType == TYPE_NEXT_PAGE_KEEP_POS) {
                                    mRecyclerView!!.stopScroll()
                                    mRecyclerView!!.smoothScrollBy(0, mNextPageScrollSize)
                                } else {
                                    mRecyclerView!!.stopScroll()
                                    LayoutManagerUtils.scrollToPositionWithOffset(
                                        mRecyclerView!!.layoutManager!!,
                                        oldDataSize,
                                        0,
                                    )
                                    onScrollToPosition(oldDataSize)
                                }
                            }
                        }
                    }

                    TYPE_SOMEWHERE -> {
                        mStartPage = mCurrentTaskPage
                        mEndPage = mCurrentTaskPage + 1
                        mNextPage = nextPage
                        this.pages = pages
                        mPrev = prev
                        mNext = next
                        mPageDivider!!.clear()
                        mPageDivider!!.add(data.size)
                        if (data.isEmpty()) {
                            mData.clear()
                            onClearData()
                            notifyDataSetChanged()

                            val forward = when {
                                mLastRequestIsNext && canAutoLoadNext() -> true
                                !mLastRequestIsNext && canAutoLoadPrev() -> false
                                canAutoLoadNext() -> true
                                canAutoLoadPrev() -> false
                                else -> null
                            }
                            if (forward != null) {
                                mConsecutiveEmptyPages++
                                if (mConsecutiveEmptyPages <= MAX_AUTO_SKIP_EMPTY_PAGES) {
                                    if (forward) {
                                        startAutoLoadNext(fromEmptyView = false)
                                    } else {
                                        startAutoLoadPrev(fromEmptyView = false)
                                    }
                                } else {
                                    mRefreshLayout!!.isRefreshing = false
                                    mBottomProgress!!.hide()
                                    showFilteredEmptyString(forward = forward)
                                }
                            } else {
                                // Not found
                                // Ui change, show empty string
                                mConsecutiveEmptyPages = 0
                                mRefreshLayout!!.isRefreshing = false
                                mBottomProgress!!.hide()
                                showEmptyOrAllFilteredString()
                            }
                        } else {
                            mConsecutiveEmptyPages = 0
                            mHasFilteredItems = false
                            mData.clear()
                            onClearData()
                            mData.addAll(data)
                            onAddData(data)
                            notifyDataSetChanged()

                            // Ui change, show content
                            mRefreshLayout!!.isRefreshing = false
                            mBottomProgress!!.hide()
                            showContent()
                            if (mRecyclerView!!.isAttachedToWindow) {
                                // RecyclerView scroll
                                mRecyclerView!!.stopScroll()
                                LayoutManagerUtils.scrollToPositionWithOffset(
                                    mRecyclerView!!.layoutManager!!,
                                    0,
                                    0,
                                )
                                onScrollToPosition(0)
                            }
                        }
                    }

                    TYPE_REFRESH_PAGE -> {
                        if (mCurrentTaskPage < mStartPage || mCurrentTaskPage >= mEndPage) {
                            Log.e(
                                TAG,
                                "TYPE_REFRESH_PAGE, but mCurrentTaskPage = " + mCurrentTaskPage +
                                    ", mStartPage = " + mStartPage + ", mEndPage = " + mEndPage,
                            )
                            return
                        }
                        if (mCurrentTaskPage == mEndPage - 1) {
                            mNextPage = nextPage
                        }
                        this.pages = pages.coerceAtLeast(mEndPage)
                        val oldIndexStart =
                            if (mCurrentTaskPage == mStartPage) 0 else mPageDivider!![mCurrentTaskPage - mStartPage - 1]
                        val oldIndexEnd = mPageDivider!![mCurrentTaskPage - mStartPage]
                        val toRemove = mData.subList(oldIndexStart, oldIndexEnd)
                        onRemoveData(toRemove)
                        toRemove.clear()
                        val pageData = removeDuplicateData(
                            removeDuplicateData(
                                data,
                                oldIndexStart - CHECK_DUPLICATE_RANGE,
                                oldIndexStart,
                            ),
                            oldIndexStart,
                            oldIndexStart + CHECK_DUPLICATE_RANGE,
                            fromEnd = true,
                        )
                        val newIndexEnd = oldIndexStart + pageData.size
                        mData.addAll(oldIndexStart, pageData)
                        onAddData(pageData)
                        notifyDataSetChanged()
                        var i = mCurrentTaskPage - mStartPage
                        val n = mPageDivider!!.size
                        while (i < n) {
                            mPageDivider!![i] = mPageDivider!![i] - oldIndexEnd + newIndexEnd
                            i++
                        }
                        if (mData.isEmpty()) {
                            // Ui change, show empty string
                            mConsecutiveEmptyPages = 0
                            mRefreshLayout!!.isRefreshing = false
                            mBottomProgress!!.hide()
                            showEmptyOrAllFilteredString()
                        } else {
                            mConsecutiveEmptyPages = 0
                            mHasFilteredItems = false
                            // Ui change, show content
                            mRefreshLayout!!.isRefreshing = false
                            mBottomProgress!!.hide()
                            showContent()

                            // RecyclerView scroll
                            if (newIndexEnd > oldIndexEnd && newIndexEnd > 0 && mRecyclerView!!.isAttachedToWindow) {
                                mRecyclerView!!.stopScroll()
                                LayoutManagerUtils.scrollToPositionWithOffset(
                                    mRecyclerView!!.layoutManager!!,
                                    newIndexEnd - 1,
                                    0,
                                )
                                onScrollToPosition(newIndexEnd - 1)
                            }
                        }
                    }
                }
            }
        }

        fun onGetCancel(taskId: Int) {
            if (mInFlightTaskId == taskId) {
                mInFlightTaskId = IntIdGenerator.INVALID_ID
            }
            if (mCurrentTaskId == taskId) {
                mRefreshLayout?.isRefreshing = false
                mBottomProgress?.hide()
            }
        }

        fun onGetException(taskId: Int, e: Exception?) {
            if (mCurrentTaskId == taskId) {
                if (mInFlightTaskId == taskId) {
                    mInFlightTaskId = IntIdGenerator.INVALID_ID
                }
                mConsecutiveEmptyPages = 0
                mHasFilteredItems = false
                mRefreshLayout!!.isRefreshing = false
                mBottomProgress!!.hide()
                val readableError = ExceptionUtils.getReadableString(e)
                if (mViewTransition!!.shownViewIndex == 0) {
                    mErrorSnackbar?.dismiss()
                    mErrorSnackbar = Snackbar.make(mRecyclerView!!, readableError, Snackbar.LENGTH_INDEFINITE)
                        .setAction(R.string.ui_retry) { refresh() }
                    mErrorSnackbar!!.show()
                } else {
                    showText(readableError)
                }
                if (e?.cause is CloudflareBypassException) {
                    val dialog = AlertDialog.Builder(context)
                        .setTitle(R.string.cloudflare_bypass_failed)
                        .setMessage(R.string.open_in_webview)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            context.startActivity(WebViewActivity.newIntent(context, EhUrl.host))
                        }
                    dialog.show()
                }
            }
        }

        private fun isSameRequestInFlight(
            type: Int,
            page: Int,
            index: String?,
            isNext: Boolean,
        ): Boolean = mInFlightTaskId != IntIdGenerator.INVALID_ID &&
            mInFlightTaskId == mCurrentTaskId &&
            mCurrentTaskType == type &&
            mCurrentTaskPage == page &&
            mLastRequestIndex == index &&
            mLastRequestIsNext == isNext

        private fun canAutoLoadNext(): Boolean =
            (mNext != null && mNext != mLastRequestIndex) || (mNext == null && mEndPage < pages)

        private fun canAutoLoadPrev(): Boolean =
            (mPrev != null && mPrev != mLastRequestIndex) || (mPrev == null && mStartPage > 0)

        private fun startAutoLoadNext(fromEmptyView: Boolean) {
            if (fromEmptyView) {
                showProgressBar()
            } else if (mViewTransition!!.shownViewIndex == 0 && !mRefreshLayout!!.isRefreshing) {
                mBottomProgress!!.show()
            }
            mCurrentTaskId = mIdGenerator.nextId()
            mCurrentTaskType = TYPE_NEXT_PAGE_KEEP_POS
            mCurrentTaskPage = mEndPage
            mLastRequestIndex = mNext
            mLastRequestIsNext = true
            mInFlightTaskId = mCurrentTaskId
            getPageData(mCurrentTaskId, mCurrentTaskType, mCurrentTaskPage, mNext, true)
        }

        private fun startAutoLoadPrev(fromEmptyView: Boolean) {
            if (fromEmptyView) {
                showProgressBar()
            } else if (mViewTransition!!.shownViewIndex == 0) {
                mRefreshLayout!!.isRefreshing = true
            }
            mCurrentTaskId = mIdGenerator.nextId()
            mCurrentTaskType = TYPE_PRE_PAGE_KEEP_POS
            mCurrentTaskPage = mStartPage - 1
            mLastRequestIndex = mPrev
            mLastRequestIsNext = false
            mInFlightTaskId = mCurrentTaskId
            getPageData(mCurrentTaskId, mCurrentTaskType, mCurrentTaskPage, mPrev, false)
        }

        private fun continueLoadingFilteredPages(forward: Boolean, fromEmptyView: Boolean) {
            mConsecutiveEmptyPages = 0
            mErrorSnackbar?.dismiss()
            if (forward && canAutoLoadNext()) {
                startAutoLoadNext(fromEmptyView)
            } else if (!forward && canAutoLoadPrev()) {
                startAutoLoadPrev(fromEmptyView)
            } else {
                refresh()
            }
        }

        private fun filteredMoreMessageResId(): Int =
            if (mHasFilteredItems) R.string.ui_filtered_empty_has_more else R.string.ui_empty_pages_has_more

        private fun showFilteredMoreSnackbar(forward: Boolean) {
            mErrorSnackbar?.dismiss()
            mErrorSnackbar = Snackbar.make(
                mRecyclerView!!,
                filteredMoreMessageResId(),
                Snackbar.LENGTH_LONG,
            ).setAction(R.string.ui_load_more) {
                continueLoadingFilteredPages(forward, fromEmptyView = false)
            }
            mErrorSnackbar!!.show()
        }

        private fun showContent() {
            mShowingEmpty = false
            mShowingFilteredEmpty = false
            mErrorSnackbar?.dismiss()
            mViewTransition!!.showView(0)
        }

        private val isContentShowing: Boolean
            get() = mViewTransition!!.shownViewIndex == 0

        fun showProgressBar(animation: Boolean = true) {
            mShowingEmpty = false
            mShowingFilteredEmpty = false
            mErrorSnackbar?.dismiss()
            mViewTransition!!.showView(1, animation)
        }

        private fun showText(text: CharSequence?) {
            mShowingEmpty = false
            mShowingFilteredEmpty = false
            updateRetryButton()
            mTipView!!.text = text
            mViewTransition!!.showView(2)
        }

        private fun showEmptyString() {
            showText(mEmptyString)
            mShowingEmpty = true
            updateRetryButton()
        }

        private fun showEmptyOrAllFilteredString() {
            if (mHasFilteredItems) {
                showText(context.getString(R.string.ui_all_filtered_empty))
                mShowingEmpty = true
                updateRetryButton()
            } else {
                showEmptyString()
            }
        }

        private fun showFilteredEmptyString(forward: Boolean) {
            showText(context.getString(filteredMoreMessageResId()))
            mShowingFilteredEmpty = true
            mFilteredEmptyForward = forward
            updateRetryButton()
        }

        private fun doRefresh() {
            mConsecutiveEmptyPages = 0
            mHasFilteredItems = false
            mCurrentTaskId = mIdGenerator.nextId()
            mCurrentTaskType = TYPE_REFRESH
            mCurrentTaskPage = 0
            mLastRequestIndex = null
            mLastRequestIsNext = true
            mInFlightTaskId = mCurrentTaskId
            getPageData(mCurrentTaskId, mCurrentTaskType, mCurrentTaskPage, null, true)
        }

        /**
         * Like [.refresh], but no animation when show progress bar
         */
        fun firstRefresh() {
            showProgressBar(false)
            doRefresh()
        }

        /**
         * Show progress bar first, than do refresh
         */
        fun refresh() {
            showProgressBar()
            doRefresh()
        }

        private fun cancelCurrentTask() {
            mConsecutiveEmptyPages = 0
            mHasFilteredItems = false
            mCurrentTaskId = mIdGenerator.nextId()
            mInFlightTaskId = IntIdGenerator.INVALID_ID
            mRefreshLayout!!.isRefreshing = false
            mBottomProgress!!.hide()
        }

        private fun getPageStart(page: Int): Int = if (mStartPage == page) {
            0
        } else {
            mPageDivider!![page - mStartPage - 1]
        }

        private fun getPageForPosition(position: Int): Int {
            if (position < 0) {
                return -1
            }
            val pageDivider = mPageDivider
            var i = 0
            val n = pageDivider!!.size
            while (i < n) {
                if (position < pageDivider[i]) {
                    return i + mStartPage
                }
                i++
            }
            return -1
        }

        val pageForTop: Int
            get() = getPageForPosition(LayoutManagerUtils.getFirstVisibleItemPosition(mRecyclerView!!.layoutManager!!))
        val pageForBottom: Int
            get() = getPageForPosition(LayoutManagerUtils.getLastVisibleItemPosition(mRecyclerView!!.layoutManager!!))

        fun canGoTo(): Boolean = isContentShowing

        /**
         * Check range first!
         *
         * @param page the target page
         * @throws IndexOutOfBoundsException
         */
        @Throws(IndexOutOfBoundsException::class)
        fun goTo(page: Int) {
            if (page < 0 || (page >= pages && pages != 0)) {
                throw IndexOutOfBoundsException("Page count is $pages, page is $page")
            } else if (page in mStartPage until mEndPage) {
                cancelCurrentTask()
                val position = getPageStart(page)
                mRecyclerView!!.stopScroll()
                LayoutManagerUtils.scrollToPositionWithOffset(
                    mRecyclerView!!.layoutManager!!,
                    position,
                    0,
                )
                onScrollToPosition(position)
            } else if (page == mStartPage - 1) {
                mConsecutiveEmptyPages = 0
                mHasFilteredItems = false
                mRefreshLayout!!.isRefreshing = true
                mBottomProgress!!.hide()
                mCurrentTaskId = mIdGenerator.nextId()
                mCurrentTaskType = TYPE_PRE_PAGE
                mCurrentTaskPage = page
                mLastRequestIndex = null
                mLastRequestIsNext = false
                mInFlightTaskId = mCurrentTaskId
                getPageData(mCurrentTaskId, mCurrentTaskType, mCurrentTaskPage, null, true)
            } else if (page == mEndPage) {
                mConsecutiveEmptyPages = 0
                mHasFilteredItems = false
                mRefreshLayout!!.isRefreshing = false
                mBottomProgress!!.show()
                mCurrentTaskId = mIdGenerator.nextId()
                mCurrentTaskType = TYPE_NEXT_PAGE
                mCurrentTaskPage = page
                mLastRequestIndex = null
                mLastRequestIsNext = true
                mInFlightTaskId = mCurrentTaskId
                getPageData(mCurrentTaskId, mCurrentTaskType, mCurrentTaskPage, null, true)
            } else {
                mConsecutiveEmptyPages = 0
                mHasFilteredItems = false
                mRefreshLayout!!.isRefreshing = true
                mBottomProgress!!.hide()
                mCurrentTaskId = mIdGenerator.nextId()
                mCurrentTaskType = TYPE_SOMEWHERE
                mCurrentTaskPage = page
                mLastRequestIndex = null
                mLastRequestIsNext = true
                mInFlightTaskId = mCurrentTaskId
                getPageData(mCurrentTaskId, mCurrentTaskType, mCurrentTaskPage, null, true)
            }
        }

        fun goTo(index: String?, isNext: Boolean) {
            mConsecutiveEmptyPages = 0
            mHasFilteredItems = false
            mRefreshLayout!!.isRefreshing = true
            mBottomProgress!!.hide()
            mCurrentTaskId = mIdGenerator.nextId()
            mCurrentTaskType = TYPE_SOMEWHERE
            mCurrentTaskPage = 0
            mLastRequestIndex = index
            mLastRequestIsNext = isNext
            mInFlightTaskId = mCurrentTaskId
            getPageData(mCurrentTaskId, mCurrentTaskType, mCurrentTaskPage, index, isNext)
        }

        fun scrollTo(position: Int) {
            cancelCurrentTask()
            mRecyclerView!!.stopScroll()
            LayoutManagerUtils.scrollToPositionWithOffset(mRecyclerView!!.layoutManager!!, position, 0)
            onScrollToPosition(position)
        }

        open fun saveInstanceState(superState: Parcelable?): Parcelable {
            if (mData.isNotEmpty()) cancelCurrentTask()
            val bundle = Bundle()
            bundle.putParcelable(KEY_SUPER, superState)
            val shownView = mViewTransition!!.shownViewIndex
            bundle.putInt(KEY_SHOWN_VIEW, shownView)
            bundle.putString(KEY_TIP, mTipView!!.text.toString())
            bundle.putBoolean("showing_empty", mShowingEmpty)
            bundle.putBoolean(KEY_SHOWING_FILTERED_EMPTY, mShowingFilteredEmpty)
            bundle.putBoolean(KEY_FILTERED_EMPTY_FORWARD, mFilteredEmptyForward)
            bundle.putBoolean(KEY_HAS_FILTERED_ITEMS, mHasFilteredItems)

            if (mSavedDataId != IntIdGenerator.INVALID_ID) {
                sDataMap.remove(mSavedDataId)
                mSavedDataId = IntIdGenerator.INVALID_ID
            }
            mSavedDataId = sIdGenerator.nextId()
            sDataMap[mSavedDataId] = mData
            bundle.putInt(KEY_DATA, mSavedDataId)
            bundle.putInt(KEY_NEXT_ID, mIdGenerator.nextId())
            bundle.putParcelable(KEY_PAGE_DIVIDER, mPageDivider)
            bundle.putInt(KEY_START_PAGE, mStartPage)
            bundle.putInt(KEY_END_PAGE, mEndPage)
            bundle.putInt(KEY_PAGES, pages)
            bundle.putString(KEY_PREV, mPrev)
            bundle.putString(KEY_NEXT, mNext)
            return bundle
        }

        @Suppress("UNCHECKED_CAST")
        open fun restoreInstanceState(state: Parcelable): Parcelable? = if (state is Bundle) {
            mViewTransition!!.showView(state.getInt(KEY_SHOWN_VIEW), false)
            mTipView!!.text = state.getString(KEY_TIP)
            mShowingEmpty = state.getBoolean("showing_empty")
            mShowingFilteredEmpty = state.getBoolean(KEY_SHOWING_FILTERED_EMPTY)
            mFilteredEmptyForward = state.getBoolean(KEY_FILTERED_EMPTY_FORWARD, true)
            mHasFilteredItems = state.getBoolean(KEY_HAS_FILTERED_ITEMS)
            updateRetryButton()
            mSavedDataId = state.getInt(KEY_DATA)
            var newData: ArrayList<E>? = null
            if (mSavedDataId != IntIdGenerator.INVALID_ID) {
                newData = sDataMap.remove(mSavedDataId) as? ArrayList<E>
                mSavedDataId = IntIdGenerator.INVALID_ID
                if (newData != null) {
                    mData = newData
                }
            }
            mIdGenerator.setNextId(state.getInt(KEY_NEXT_ID))
            mPageDivider = state.getParcelableCompat(KEY_PAGE_DIVIDER)
            mStartPage = state.getInt(KEY_START_PAGE)
            mEndPage = state.getInt(KEY_END_PAGE)
            pages = state.getInt(KEY_PAGES)
            mPrev = state.getString(KEY_PREV)
            mNext = state.getString(KEY_NEXT)
            notifyDataSetChanged()
            if (newData == null) {
                mPageDivider!!.clear()
                mStartPage = 0
                mEndPage = 0
                pages = 0
                mPrev = null
                mNext = null
                firstRefresh()
            }
            state.getParcelableCompat(KEY_SUPER)
        } else {
            state
        }

        companion object {
            const val TYPE_REFRESH = 0
            const val TYPE_PRE_PAGE = 1
            const val TYPE_PRE_PAGE_KEEP_POS = 2
            const val TYPE_NEXT_PAGE = 3
            const val TYPE_NEXT_PAGE_KEEP_POS = 4
            const val TYPE_SOMEWHERE = 5
            const val TYPE_REFRESH_PAGE = 6
            private val TAG = ContentHelper::class.java.simpleName
            private const val CHECK_DUPLICATE_RANGE = 50
            private const val MAX_AUTO_SKIP_EMPTY_PAGES = 5
            private const val KEY_SHOWING_FILTERED_EMPTY = "showing_filtered_empty"
            private const val KEY_FILTERED_EMPTY_FORWARD = "filtered_empty_forward"
            private const val KEY_HAS_FILTERED_ITEMS = "has_filtered_items"
            private const val KEY_SUPER = "super"
            private const val KEY_SHOWN_VIEW = "shown_view"
            private const val KEY_TIP = "tip"
            private const val KEY_DATA = "data"
            private const val KEY_NEXT_ID = "next_id"
            private const val KEY_PAGE_DIVIDER = "page_divider"
            private const val KEY_START_PAGE = "start_page"
            private const val KEY_END_PAGE = "end_page"
            private const val KEY_PAGES = "pages"
            private const val KEY_PREV = "prev"
            private const val KEY_NEXT = "next"
            private const val MAX_SAVED_DATA = 32
            private val sDataMap = object : LinkedHashMap<Int, Any>(MAX_SAVED_DATA, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Any>?): Boolean =
                    size > MAX_SAVED_DATA
            }
            private val sIdGenerator = IntIdGenerator()
        }
    }
}
