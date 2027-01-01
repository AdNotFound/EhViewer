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

package com.hippo.glgallery;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hippo.glview.glrenderer.BasicTexture;
import com.hippo.glview.glrenderer.GLCanvas;
import com.hippo.glview.glrenderer.StringTexture;
import com.hippo.glview.glrenderer.Texture;
import com.hippo.glview.image.ImageMovableTextTexture;
import com.hippo.glview.image.ImageTexture;
import com.hippo.glview.util.GalleryUtils;
import com.hippo.glview.view.AnimationTime;
import com.hippo.glview.view.GLRoot;
import com.hippo.glview.view.GLView;
import com.hippo.glview.widget.GLTextureView;
import com.hippo.yorozuya.MathUtils;
import com.hippo.yorozuya.Pool;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class GalleryView extends GLView implements GestureRecognizer.Listener {
    public static final int LAYOUT_LEFT_TO_RIGHT = 0;
    public static final int LAYOUT_RIGHT_TO_LEFT = 1;
    public static final int LAYOUT_TOP_TO_BOTTOM = 2;
    public static final int SCALE_ORIGIN = ImageView.SCALE_ORIGIN;
    public static final int SCALE_FIT_WIDTH = ImageView.SCALE_FIT_WIDTH;
    public static final int SCALE_FIT_HEIGHT = ImageView.SCALE_FIT_HEIGHT;
    public static final int SCALE_FIT = ImageView.SCALE_FIT;
    public static final int SCALE_FIXED = ImageView.SCALE_FIXED;
    public static final int START_POSITION_TOP_LEFT = ImageView.START_POSITION_TOP_LEFT;
    public static final int START_POSITION_TOP_RIGHT = ImageView.START_POSITION_TOP_RIGHT;
    public static final int START_POSITION_BOTTOM_LEFT = ImageView.START_POSITION_BOTTOM_LEFT;
    public static final int START_POSITION_BOTTOM_RIGHT = ImageView.START_POSITION_BOTTOM_RIGHT;
    public static final int START_POSITION_CENTER = ImageView.START_POSITION_CENTER;
    private static final float[] LEFT_AREA = new float[] { 0.0f, 0.0f, 1.0f / 3.0f, 1.0f };
    private static final float[] RIGHT_AREA = new float[] { 2.0f / 3.0f, 0.0f, 1.0f, 1.0f };
    private static final float[] MENU_AREA = new float[] { 1.0f / 3.0f, 0.0f, 2.0f / 3.0f, 1.0f / 2.0f };
    private static final float[] SLIDER_AREA = new float[] { 1.0f / 3.0f, 1.0f / 2.0f, 2.0f / 3.0f, 1.0f };
    private static final int METHOD_ON_SINGLE_TAP_UP = 0;
    private static final int METHOD_ON_SINGLE_TAP_CONFIRMED = 1;
    private static final int METHOD_ON_DOUBLE_TAP = 2;
    private static final int METHOD_ON_DOUBLE_TAP_CONFIRMED = 3;
    private static final int METHOD_ON_LONG_PRESS = 4;
    private static final int METHOD_ON_SCROLL = 5;
    private static final int METHOD_ON_FLING = 6;
    private static final int METHOD_ON_SCALE_BEGIN = 7;
    private static final int METHOD_ON_SCALE = 8;
    private static final int METHOD_ON_SCALE_END = 9;
    private static final int METHOD_ON_DOWN = 10;
    private static final int METHOD_ON_UP = 11;
    private static final int METHOD_ON_POINTER_DOWN = 12;
    private static final int METHOD_ON_POINTER_UP = 13;
    private static final int METHOD_SET_LAYOUT_MODE = 14;
    private static final int METHOD_SET_CURRENT_PAGE = 15;
    private static final int METHOD_PAGE_LEFT = 16;
    private static final int METHOD_PAGE_RIGHT = 17;
    private static final int METHOD_SET_SCALE_MODE = 18;
    private static final int METHOD_SET_START_POSITION = 19;
    private static final int METHOD_ON_ATTACH_TO_ROOT = 20;
    private static final int METHOD_SET_PAGER_INTERVAL = 21;
    private static final int METHOD_SET_SCROLL_INTERVAL = 22;
    private static final int METHOD_SET_DOUBLE_PAGE_MODE = 23;
    private static final int METHOD_SET_DOUBLE_PAGE_OFFSET = 24;
    private static final int METHOD_SET_DOUBLE_PAGE_GAP = 25;
    private static final int METHOD_SET_SPREAD_PAGES = 26;
    private static final int METHOD_SET_COLOR_FILTER_MODE = 27;
    private static final int METHOD_SET_DISABLE_PAGE_ANIMATION = 28;
    private static final int METHOD_APPLY_READER_CONFIG = 29;
    private final Context mContext;
    private final GestureRecognizer mGestureRecognizer;
    @Nullable
    private final Listener mListener;
    private final Pool<GalleryPageView> mGalleryPageViewPool = new Pool<>(8);
    private final int mBackgroundColor;
    private final int mPageMinHeight;
    private final int mPageInfoInterval;
    private final int mProgressColor;
    private final int mProgressSize;
    private final int mPageTextColor;
    private final int mPageTextSize;
    private final Typeface mPageTextTypeface;
    private final int mErrorTextSize;
    private final int mErrorTextColor;

    private final String mEmptyString;
    private final Rect mLeftArea = new Rect();
    private final Rect mRightArea = new Rect();
    private final Rect mMenuArea = new Rect();
    private final Rect mSliderArea = new Rect();
    private final List<Integer> mMethodList = new ArrayList<>(5);
    private final List<Object[]> mArgsList = new ArrayList<>(5);
    private final List<Integer> mMethodListTemp = new ArrayList<>(5);
    private final List<Object[]> mArgsListTemp = new ArrayList<>(5);
    private final AtomicInteger mCurrentIndex = new AtomicInteger(GalleryPageView.INVALID_INDEX);
    private volatile boolean mCollectHudStats;
    private volatile ReaderStats mReaderStats;
    private int mConsecutiveActiveFrames;
    private int mFps;
    private long mLastFrameNs;
    private long mLastActiveRenderUptimeMs;
    private final float[] mFrameTimesMs = new float[32];
    private final float[] mFrameTimesSorted = new float[32];
    private int mFrameTimeIdx;
    private int mFrameTimeCount;
    private long mLastHudCollectTime;

    public static final class PageStats {
        public final int index;
        public final int state;
        @Nullable
        public final String networkInfo;
        public final float downloadPercent;
        @Nullable
        public final String gifInfo;
        public final int width;
        public final int height;
        public final int tiles;
        public final float scale;

        public PageStats(int index, int state, @Nullable String networkInfo,
                         float downloadPercent, @Nullable String gifInfo,
                         int width, int height, int tiles, float scale) {
            this.index = index;
            this.state = state;
            this.networkInfo = networkInfo;
            this.downloadPercent = downloadPercent;
            this.gifInfo = gifInfo;
            this.width = width;
            this.height = height;
            this.tiles = tiles;
            this.scale = scale;
        }
    }

    public static final class ReaderStats {
        public final int currentIndex;
        public final int activeFps;
        public final float p50FrameMs;
        public final float p95FrameMs;
        public final int textureCount;
        public final int totalTiles;
        public final int layoutMode;
        public final boolean doublePage;
        public final long lastRenderUptimeMs;
        @NonNull
        public final List<PageStats> pages;

        public ReaderStats(int currentIndex, int activeFps, float p50FrameMs, float p95FrameMs,
                           int textureCount, int totalTiles, int layoutMode, boolean doublePage,
                           long lastRenderUptimeMs, @NonNull List<PageStats> pages) {
            this.currentIndex = currentIndex;
            this.activeFps = activeFps;
            this.p50FrameMs = p50FrameMs;
            this.p95FrameMs = p95FrameMs;
            this.textureCount = textureCount;
            this.totalTiles = totalTiles;
            this.layoutMode = layoutMode;
            this.doublePage = doublePage;
            this.lastRenderUptimeMs = lastRenderUptimeMs;
            this.pages = pages;
        }
    }

    public int getCurrentIndex() {
        return mCurrentIndex.get();
    }

    @Nullable
    public ReaderStats getReaderStats() {
        return mReaderStats;
    }
    private int mCurrentPairSize = 1;
    private boolean mPageStructureChanged = false;
    private BitSet mSpreadPages = new BitSet();
    private Adapter mAdapter;

    public int getPagePairSize(int index) {
        if (mLayoutManager instanceof PagerLayoutManager) {
            return ((PagerLayoutManager) mLayoutManager).getPairSize(index);
        }
        return 1;
    }

    public int getPagePairStart(int index) {
        if (mLayoutManager != null) {
            return mLayoutManager.getPairStart(index);
        }
        return index;
    }

    void notifyPageStructureChanged() {
        mPageStructureChanged = true;
        invalidate();
    }

    private ImageMovableTextTexture mPageTextTexture;
    private PagerLayoutManager mPagerLayoutManager;
    private ScrollLayoutManager mScrollLayoutManager;
    @Nullable
    private LayoutManager mLayoutManager;
    private GLTextureView mErrorViewCache;
    private int mPagerInterval;
    private int mColorFilterMode = GLCanvas.COLOR_FILTER_NONE;
    private boolean mDisablePageAnimation = false;
    private int mScrollInterval;
    private boolean mEnableRequestFill = true;
    private boolean mRequestFill = false;
    private boolean mWillFill = false;
    private boolean mScale = false;
    private boolean mScroll = false;
    private boolean mFirstScroll = false;
    private int mLayoutMode;
    private int mScaleMode;
    private int mStartPosition;
    private int mIndex;
    private boolean mDoublePageMode;
    private boolean mDoublePageOffset;
    private int mDoublePageGap;

    private GalleryView(Builder build) {
        mContext = build.mContext;
        mAdapter = build.mAdapter;
        mAdapter.setGalleryView(this);
        mListener = build.mListener;
        mGestureRecognizer = new GestureRecognizer(mContext, this);

        mLayoutMode = build.mLayoutMode;
        mScaleMode = build.mScaleMode;
        mStartPosition = build.mStartPosition;
        mIndex = MathUtils.clamp(build.mStartPage, 0, Integer.MAX_VALUE);

        mBackgroundColor = build.mBackgroundColor;
        mPageMinHeight = build.mPageMinHeight;
        mPagerInterval = build.mPagerInterval;
        mColorFilterMode = sanitizeColorFilterMode(build.mColorFilterMode);
        mDisablePageAnimation = build.mDisablePageAnimation;
        mScrollInterval = build.mScrollInterval;
        mPageInfoInterval = build.mPageInfoInterval;
        mProgressColor = build.mProgressColor;
        mProgressSize = build.mProgressSize;
        mPageTextColor = build.mPageTextColor;
        mPageTextSize = build.mPageTextSize;
        mPageTextTypeface = build.mPageTextTypeface;
        mErrorTextColor = build.mErrorTextColor;
        mErrorTextSize = build.mErrorTextSize;

        mEmptyString = build.mEmptyString;
        mDoublePageOffset = build.mDoublePageOffset;
        mDoublePageGap = build.mDoublePageGap;
        mDoublePageMode = build.mDoublePageMode;
        mSpreadPages = (BitSet) build.mSpreadPages.clone();

        setBackgroundColor(mBackgroundColor);
    }

    @LayoutMode
    public static int sanitizeLayoutMode(int layoutMode) {
        if (layoutMode != GalleryView.LAYOUT_LEFT_TO_RIGHT &&
                layoutMode != GalleryView.LAYOUT_RIGHT_TO_LEFT &&
                layoutMode != GalleryView.LAYOUT_TOP_TO_BOTTOM) {
            return GalleryView.LAYOUT_LEFT_TO_RIGHT;
        } else {
            return layoutMode;
        }
    }

    @ScaleMode
    public static int sanitizeScaleMode(int scaleMode) {
        if (scaleMode != GalleryView.SCALE_ORIGIN &&
                scaleMode != GalleryView.SCALE_FIT_WIDTH &&
                scaleMode != GalleryView.SCALE_FIT_HEIGHT &&
                scaleMode != GalleryView.SCALE_FIT &&
                scaleMode != GalleryView.SCALE_FIXED) {
            return GalleryView.SCALE_FIT;
        } else {
            return scaleMode;
        }
    }

    public static int sanitizeColorFilterMode(int mode) {
        if (mode < GLCanvas.COLOR_FILTER_NONE || mode > GLCanvas.COLOR_FILTER_GRAYSCALE_INVERT) {
            return GLCanvas.COLOR_FILTER_NONE;
        }
        return mode;
    }

    @StartPosition
    public static int sanitizeStartPosition(int startPosition) {
        if (startPosition != GalleryView.START_POSITION_TOP_LEFT &&
                startPosition != GalleryView.START_POSITION_TOP_RIGHT &&
                startPosition != GalleryView.START_POSITION_BOTTOM_LEFT &&
                startPosition != GalleryView.START_POSITION_BOTTOM_RIGHT &&
                startPosition != GalleryView.START_POSITION_CENTER) {
            return GalleryView.START_POSITION_TOP_LEFT;
        } else {
            return startPosition;
        }
    }

    private void ensurePagerLayoutManager() {
        if (mPagerLayoutManager == null) {
            mPagerLayoutManager = new PagerLayoutManager(mContext, this,
                    mScaleMode, mStartPosition, 1.0f, mPagerInterval);
            mPagerLayoutManager.setDoublePageMode(mDoublePageMode);
            mPagerLayoutManager.setDoublePageOffset(mDoublePageOffset);
            mPagerLayoutManager.setDoublePageGap(mDoublePageGap);
            mPagerLayoutManager.setSpreadPages(mSpreadPages);
            mPagerLayoutManager.setDisablePageAnimation(mDisablePageAnimation);
        }
    }

    private void ensureScrollLayoutManager() {
        if (mScrollLayoutManager == null) {
            mScrollLayoutManager = new ScrollLayoutManager(mContext, this, mScrollInterval);
        }
    }

    private void attachLayoutManager() {
        if (null != mLayoutManager) {
            return;
        }

        switch (mLayoutMode) {
            case LAYOUT_LEFT_TO_RIGHT:
                ensurePagerLayoutManager();
                mPagerLayoutManager.setMode(PagerLayoutManager.MODE_LEFT_TO_RIGHT);
                mPagerLayoutManager.onAttach(mAdapter);
                mPagerLayoutManager.setCurrentIndex(mIndex);
                mAdapter = null;
                mLayoutManager = mPagerLayoutManager;
                break;
            case LAYOUT_RIGHT_TO_LEFT:
                ensurePagerLayoutManager();
                mPagerLayoutManager.setMode(PagerLayoutManager.MODE_RIGHT_TO_LEFT);
                mPagerLayoutManager.onAttach(mAdapter);
                mPagerLayoutManager.setCurrentIndex(mIndex);
                mAdapter = null;
                mLayoutManager = mPagerLayoutManager;
                break;
            case LAYOUT_TOP_TO_BOTTOM:
                ensureScrollLayoutManager();
                mScrollLayoutManager.onAttach(mAdapter);
                mScrollLayoutManager.setCurrentIndex(mIndex);
                mAdapter = null;
                mLayoutManager = mScrollLayoutManager;
                break;
        }

        requestFill();
    }

    private void detachLayoutManager() {
        if (null == mLayoutManager) {
            return;
        }

        mIndex = mLayoutManager.getInternalCurrentIndex();
        mAdapter = mLayoutManager.onDetach();
        mLayoutManager = null;
    }

    private void onAttachToRootInternal() {
        if (null == mPageTextTexture) {
            mPageTextTexture = ImageMovableTextTexture.create(mPageTextTypeface,
                    mPageTextSize, mPageTextColor,
                    new char[] { '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' });
        }
        attachLayoutManager();
    }

    private void setPagerIntervalInternal(int interval) {
        mPagerInterval = interval;
        if (mPagerLayoutManager != null) {
            mPagerLayoutManager.setInterval(interval);
        }
    }

    private void setScrollIntervalInternal(int interval) {
        mScrollInterval = interval;
        if (mScrollLayoutManager != null) {
            mScrollLayoutManager.setInterval(interval);
        }
    }

    @Override
    public void onAttachToRoot(GLRoot root) {
        super.onAttachToRoot(root);
        postMethod(METHOD_ON_ATTACH_TO_ROOT);
    }

    @Override
    public void onDetachFromRoot() {
        // When detached, render() will not be called. So do it here
        mReaderStats = null;
        detachLayoutManager();
        if (null != mPageTextTexture) {
            mPageTextTexture.recycle();
            mPageTextTexture = null;
        }
        while (mGalleryPageViewPool.pop() != null) {
            // Drain pooled page views
        }
        mErrorViewCache = null;

        super.onDetachFromRoot();
    }

    public int getLayoutMode() {
        return mLayoutMode;
    }

    public void setLayoutMode(@LayoutMode int layoutMode) {
        postMethod(METHOD_SET_LAYOUT_MODE, layoutMode);
    }

    @Override
    public void requestLayout() {
        // Do not need requestLayout, because the size will not change
        requestFill();
    }

    public void requestFill() {
        if (mEnableRequestFill) {
            mRequestFill = true;
            if (!mWillFill) {
                invalidate();
            }
        }
    }

    @Override
    protected boolean dispatchTouchEvent(MotionEvent event) {
        // Do not pass event to component, so handle event here
        mGestureRecognizer.onTouchEvent(event);
        return true;
    }

    String getEmptyStr() {
        return mEmptyString;
    }

    boolean isFirstScroll() {
        boolean firstScroll = mFirstScroll;
        mFirstScroll = false;
        return firstScroll;
    }

    // Make sure method run in render thread to ensure thread safe
    private void postMethod(int method, Object... args) {
        synchronized (this) {
            mMethodList.add(method);
            mArgsList.add(args);
        }

        invalidate();
    }

    public void setCurrentPage(int page) {
        postMethod(METHOD_SET_CURRENT_PAGE, page);
    }

    public void pageLeft() {
        postMethod(METHOD_PAGE_LEFT);
    }

    public void pageRight() {
        postMethod(METHOD_PAGE_RIGHT);
    }

    public void setScaleMode(int scaleMode) {
        postMethod(METHOD_SET_SCALE_MODE, scaleMode);
    }

    public void setStartPosition(int startPosition) {
        postMethod(METHOD_SET_START_POSITION, startPosition);
    }

    public void setPagerInterval(int interval) {
        postMethod(METHOD_SET_PAGER_INTERVAL, interval);
    }

    public void setScrollInterval(int interval) {
        postMethod(METHOD_SET_SCROLL_INTERVAL, interval);
    }

    @Override
    public boolean onSingleTapUp(float x, float y) {
        postMethod(METHOD_ON_SINGLE_TAP_UP, x, y);
        return true;
    }

    @Override
    public boolean onSingleTapConfirmed(float x, float y) {
        postMethod(METHOD_ON_SINGLE_TAP_CONFIRMED, x, y);
        return true;
    }

    @Override
    public boolean onDoubleTap(float x, float y) {
        postMethod(METHOD_ON_DOUBLE_TAP, x, y);
        return true;
    }

    @Override
    public boolean onDoubleTapConfirmed(float x, float y) {
        postMethod(METHOD_ON_DOUBLE_TAP_CONFIRMED, x, y);
        return true;
    }

    @Override
    public void onLongPress(float x, float y) {
        if (mLayoutManager != null && mLayoutManager.isTapOrPressDisable()) {
            return;
        }

        postMethod(METHOD_ON_LONG_PRESS, x, y);
    }

    @Override
    public boolean onScroll(float dx, float dy, float totalX, float totalY, float x, float y) {
        postMethod(METHOD_ON_SCROLL, dx, dy, totalX, totalY, x, y);
        return true;
    }

    @Override
    public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
        postMethod(METHOD_ON_FLING, velocityX, velocityY);
        return true;
    }

    @Override
    public boolean onScaleBegin(float focusX, float focusY) {
        postMethod(METHOD_ON_SCALE_BEGIN, focusX, focusY);
        return true;
    }

    @Override
    protected void onContextCreated() {
        super.onContextCreated();
        if (mAdapter != null) {
            mAdapter.onContextCreated();
        }
        if (mLayoutManager != null) {
            mLayoutManager.onContextCreated();
        }
    }

    @Override
    public boolean onScale(float focusX, float focusY, float scale) {
        postMethod(METHOD_ON_SCALE, focusX, focusY, scale);
        return true;
    }

    @Override
    public void onScaleEnd() {
        postMethod(METHOD_ON_SCALE_END);
    }

    @Override
    public void onDown(float x, float y) {
        postMethod(METHOD_ON_DOWN, x, y);
    }

    @Override
    public void onUp() {
        postMethod(METHOD_ON_UP);
    }

    @Override
    public void onPointerDown(float x, float y) {
        postMethod(METHOD_ON_POINTER_DOWN, x, y);
    }

    @Override
    public void onPointerUp() {
        postMethod(METHOD_ON_POINTER_UP);
    }

    @Override
    protected void onLayout(boolean changeSize, int left, int top, int right, int bottom) {
        // Pages must be remeasured when the viewport changes, even without a pending fill.
        mRequestFill |= changeSize;
        fill();
        if (changeSize) {
            int width = right - left;
            int height = bottom - top;
            mLeftArea.set((int) (LEFT_AREA[0] * width), (int) (LEFT_AREA[1] * height),
                    (int) (LEFT_AREA[2] * width), (int) (LEFT_AREA[3] * height));
            mRightArea.set((int) (RIGHT_AREA[0] * width), (int) (RIGHT_AREA[1] * height),
                    (int) (RIGHT_AREA[2] * width), (int) (RIGHT_AREA[3] * height));
            mMenuArea.set((int) (MENU_AREA[0] * width), (int) (MENU_AREA[1] * height),
                    (int) (MENU_AREA[2] * width), (int) (MENU_AREA[3] * height));
            mSliderArea.set((int) (SLIDER_AREA[0] * width), (int) (SLIDER_AREA[1] * height),
                    (int) (SLIDER_AREA[2] * width), (int) (SLIDER_AREA[3] * height));
        }
    }

    public void onDataChanged() {
        GalleryUtils.assertInRenderThread();

        if (mLayoutManager != null) {
            mLayoutManager.onDataChanged();
        }
    }

    private void onSingleTapUpInternal() {
    }

    private GalleryPageView findPageUnder(float x, float y) {
        for (int i = getComponentCount() - 1; i >= 0; i--) {
            GLView view = getComponent(i);
            if (view instanceof GalleryPageView && view.getVisibility() == VISIBLE
                    && view.bounds().contains((int) x, (int) y)) {
                GalleryPageView page = (GalleryPageView) view;
                float localX = x - page.bounds().left;
                float localY = y - page.bounds().top;
                if (page.isLoaded() && page.isUnderImage(localX, localY)) {
                    return null;
                }
                if (page.getIndex() != GalleryPageView.INVALID_INDEX &&
                        page.isError() &&
                        page.isUnderInfo(localX, localY)) {
                    return page;
                }
            }
        }
        return null;
    }

    private void onSingleTapConfirmedInternal(float x, float y) {
        if (mLayoutManager == null || mLayoutManager.isTapOrPressDisable()) {
            return;
        }

        GalleryPageView page = findPageUnder(x, y);
        if (page != null &&
                page.getIndex() != GalleryPageView.INVALID_INDEX &&
                page.isError() &&
                page.isUnderInfo(x - page.bounds().left, y - page.bounds().top)) {
            if (mListener != null) {
                mListener.onTapErrorText(page.getIndex());
            }
        } else if (mSliderArea.contains((int) x, (int) y)) {
            if (mListener != null) {
                mListener.onTapSliderArea();
            }
        } else if (mMenuArea.contains((int) x, (int) y)) {
            if (mListener != null) {
                mListener.onTapMenuArea();
            }
        } else if (mLeftArea.contains((int) x, (int) y)) {
            mLayoutManager.onPageLeft();
        } else if (mRightArea.contains((int) x, (int) y)) {
            mLayoutManager.onPageRight();
        }
    }

    private void onDoubleTapInternal() {
    }

    private void onDoubleTapConfirmedInternal(float x, float y) {
        if (mScale) {
            return;
        }

        if (mLayoutManager != null) {
            mLayoutManager.onDoubleTapConfirmed(x, y);
        }
    }

    private void onLongPressInternal(float x, float y) {
        if (mScale) {
            return;
        }

        if (mLayoutManager == null) {
            return;
        }

        int index = mLayoutManager.getIndexUnder(x, y);
        if (index == GalleryPageView.INVALID_INDEX) {
            return;
        }

        if (mListener != null) {
            mListener.onLongPressPage(index);
        }
    }

    private void onScrollInternal(float dx, float dy, float totalX, float totalY, float x, float y) {
        if (mScale) {
            return;
        }
        mScroll = true;

        if (mLayoutManager != null) {
            mLayoutManager.onScroll(dx, dy, totalX, totalY, x, y);
        }
    }

    private void onFlingInternal(float velocityX, float velocityY) {
        if (mLayoutManager != null) {
            mLayoutManager.onFling(velocityX, velocityY);
        }
    }

    private void onScaleBeginInternal(float focusX, float focusY) {
        onScaleInternal(focusX, focusY, 1.0f);
    }

    private void onScaleInternal(float focusX, float focusY, float scale) {
        if (mScroll || (mLayoutManager != null && !mLayoutManager.canScale())) {
            return;
        }
        mScale = true;

        if (mLayoutManager != null) {
            mLayoutManager.onScale(focusX, focusY, scale);
        }
    }

    private void onScaleEndInternal() {
    }

    private void onDownInternal() {
        mScale = false;
        mScroll = false;
        mFirstScroll = true;
        if (mLayoutManager != null) {
            mLayoutManager.onDown();
        }
    }

    private void onUpInternal() {
        if (mLayoutManager != null) {
            mLayoutManager.onUp();
        }
    }

    private void onPointerDownInternal() {
        if (!mScroll && (mLayoutManager != null && mLayoutManager.canScale())) {
            mScale = true;
        }
    }

    private void onPointerUpInternal() {
    }

    private void setLayoutModeInternal(int layoutMode) {
        if (mLayoutMode == layoutMode) {
            return;
        }
        mLayoutMode = layoutMode;

        if (mLayoutManager == null) {
            return;
        }

        switch (mLayoutMode) {
            case LAYOUT_LEFT_TO_RIGHT:
                if (mLayoutManager == mPagerLayoutManager) {
                    // mPagerLayoutManager already attached, just change mode
                    mPagerLayoutManager.setMode(PagerLayoutManager.MODE_LEFT_TO_RIGHT);
                } else {
                    ensurePagerLayoutManager();
                    mPagerLayoutManager.setMode(PagerLayoutManager.MODE_LEFT_TO_RIGHT);
                    int index = mLayoutManager.getInternalCurrentIndex();
                    mPagerLayoutManager.onAttach(mLayoutManager.onDetach());
                    mPagerLayoutManager.setCurrentIndex(index);
                    mLayoutManager = mPagerLayoutManager;
                }
                break;
            case LAYOUT_RIGHT_TO_LEFT:
                if (mLayoutManager == mPagerLayoutManager) {
                    // mPagerLayoutManager already attached, just change mode
                    mPagerLayoutManager.setMode(PagerLayoutManager.MODE_RIGHT_TO_LEFT);
                } else {
                    ensurePagerLayoutManager();
                    mPagerLayoutManager.setMode(PagerLayoutManager.MODE_RIGHT_TO_LEFT);
                    int index = mLayoutManager.getInternalCurrentIndex();
                    mPagerLayoutManager.onAttach(mLayoutManager.onDetach());
                    mPagerLayoutManager.setCurrentIndex(index);
                    mLayoutManager = mPagerLayoutManager;
                }
                break;
            case LAYOUT_TOP_TO_BOTTOM:
                ensureScrollLayoutManager();
                int index = mLayoutManager.getInternalCurrentIndex();
                mScrollLayoutManager.onAttach(mLayoutManager.onDetach());
                mScrollLayoutManager.setCurrentIndex(index);
                mLayoutManager = mScrollLayoutManager;
                break;
        }

        requestFill();
    }

    private void setCurrentPageInternal(int page) {
        if (mLayoutManager != null) {
            mLayoutManager.setCurrentIndex(page);
        } else {
            mIndex = page;
        }
    }

    private void pageLeftInternal() {
        if (mLayoutManager != null) {
            mLayoutManager.onPageLeft();
        }
    }

    private void pageRightInternal() {
        if (mLayoutManager != null) {
            mLayoutManager.onPageRight();
        }
    }

    private void setScaleModeInternal(int scaleMode) {
        mScaleMode = scaleMode;
        if (mPagerLayoutManager != null) {
            mPagerLayoutManager.setScaleMode(scaleMode);
        }
    }

    private void setStartPositionInternal(int startPosition) {
        mStartPosition = startPosition;
        if (mPagerLayoutManager != null) {
            mPagerLayoutManager.setStartPosition(startPosition);
        }
    }

    public static final class ReaderLayoutConfig {
        public final int layoutMode;
        public final int scaleMode;
        public final int startPosition;
        public final boolean doublePageMode;
        public final boolean doublePageOffset;
        public final int doublePageGapPx;
        public final int pagerIntervalPx;
        public final int scrollIntervalPx;
        public final int colorFilterMode;
        public final boolean disablePageAnimation;

        public ReaderLayoutConfig(
                int layoutMode,
                int scaleMode,
                int startPosition,
                boolean doublePageMode,
                boolean doublePageOffset,
                int doublePageGapPx,
                int pagerIntervalPx,
                int scrollIntervalPx,
                int colorFilterMode,
                boolean disablePageAnimation) {
            this.layoutMode = layoutMode;
            this.scaleMode = scaleMode;
            this.startPosition = startPosition;
            this.doublePageMode = doublePageMode;
            this.doublePageOffset = doublePageOffset;
            this.doublePageGapPx = doublePageGapPx;
            this.pagerIntervalPx = pagerIntervalPx;
            this.scrollIntervalPx = scrollIntervalPx;
            this.colorFilterMode = colorFilterMode;
            this.disablePageAnimation = disablePageAnimation;
        }
    }

    public void applyReaderConfig(@NonNull ReaderLayoutConfig config) {
        postMethod(METHOD_APPLY_READER_CONFIG, config);
    }

    private void applyReaderConfigInternal(@NonNull ReaderLayoutConfig config) {
        setScaleModeInternal(sanitizeScaleMode(config.scaleMode));
        setStartPositionInternal(sanitizeStartPosition(config.startPosition));
        setDoublePageModeInternal(config.doublePageMode);
        setDoublePageOffsetInternal(config.doublePageOffset);
        setDoublePageGapInternal(config.doublePageGapPx);
        setPagerIntervalInternal(config.pagerIntervalPx);
        setScrollIntervalInternal(config.scrollIntervalPx);
        setColorFilterModeInternal(sanitizeColorFilterMode(config.colorFilterMode));
        setDisablePageAnimationInternal(config.disablePageAnimation);
        setLayoutModeInternal(sanitizeLayoutMode(config.layoutMode));
    }

    public void setDoublePageMode(boolean doublePageMode) {
        postMethod(METHOD_SET_DOUBLE_PAGE_MODE, doublePageMode);
    }

    private void setDoublePageModeInternal(boolean doublePageMode) {
        mDoublePageMode = doublePageMode;
        if (mPagerLayoutManager != null) {
            mPagerLayoutManager.setDoublePageMode(doublePageMode);
        }
    }

    public void setDoublePageOffset(boolean doublePageOffset) {
        postMethod(METHOD_SET_DOUBLE_PAGE_OFFSET, doublePageOffset);
    }

    private void setDoublePageOffsetInternal(boolean doublePageOffset) {
        mDoublePageOffset = doublePageOffset;
        if (mPagerLayoutManager != null) {
            mPagerLayoutManager.setDoublePageOffset(doublePageOffset);
        }
    }

    public void setDoublePageGap(int doublePageGap) {
        postMethod(METHOD_SET_DOUBLE_PAGE_GAP, doublePageGap);
    }

    private void setDoublePageGapInternal(int doublePageGap) {
        mDoublePageGap = doublePageGap;
        if (mPagerLayoutManager != null) {
            mPagerLayoutManager.setDoublePageGap(doublePageGap);
        }
    }

    public void setSpreadPages(@NonNull BitSet spreadPages) {
        postMethod(METHOD_SET_SPREAD_PAGES, (BitSet) spreadPages.clone());
    }

    public void setColorFilterMode(int mode) {
        postMethod(METHOD_SET_COLOR_FILTER_MODE, sanitizeColorFilterMode(mode));
    }

    private void setColorFilterModeInternal(int mode) {
        if (mColorFilterMode == mode) {
            return;
        }
        mColorFilterMode = mode;
        for (int i = 0, n = getComponentCount(); i < n; i++) {
            GLView child = getComponent(i);
            if (child instanceof GalleryPageView) {
                ((GalleryPageView) child).getImageView().setColorFilterMode(mode);
            }
        }
        invalidate();
    }

    public void setDisablePageAnimation(boolean disable) {
        postMethod(METHOD_SET_DISABLE_PAGE_ANIMATION, disable);
    }

    private void setDisablePageAnimationInternal(boolean disable) {
        mDisablePageAnimation = disable;
        if (mPagerLayoutManager != null) {
            mPagerLayoutManager.setDisablePageAnimation(disable);
        }
    }

    private void setSpreadPagesInternal(@NonNull BitSet spreadPages) {
        mSpreadPages = (BitSet) spreadPages.clone();
        if (mPagerLayoutManager != null) {
            mPagerLayoutManager.setSpreadPages(mSpreadPages);
        }
    }

    void forceFill() {
        mRequestFill = true;
        fill();
    }

    private void fill() {
        GalleryUtils.assertInRenderThread();

        if (!mRequestFill) {
            return;
        }

        // Disable request layout
        mEnableRequestFill = false;
        if (mLayoutManager != null) {
            mLayoutManager.onFill();
        }
        mEnableRequestFill = true;
        mRequestFill = false;
    }

    private void dispatchMethod() {
        List<Integer> methodListTemp = mMethodListTemp;
        List<Object[]> argsListTemp = mArgsListTemp;

        synchronized (this) {
            if (mMethodList.isEmpty()) {
                return;
            }

            methodListTemp.addAll(mMethodList);
            argsListTemp.addAll(mArgsList);
            mMethodList.clear();
            mArgsList.clear();
        }

        for (int i = 0, n = methodListTemp.size(); i < n; i++) {
            int method = methodListTemp.get(i);
            Object[] args = argsListTemp.get(i);

            switch (method) {
                case METHOD_ON_SINGLE_TAP_UP:
                    onSingleTapUpInternal();
                    break;
                case METHOD_ON_SINGLE_TAP_CONFIRMED:
                    onSingleTapConfirmedInternal((Float) args[0], (Float) args[1]);
                    break;
                case METHOD_ON_DOUBLE_TAP:
                    onDoubleTapInternal();
                    break;
                case METHOD_ON_DOUBLE_TAP_CONFIRMED:
                    onDoubleTapConfirmedInternal((Float) args[0], (Float) args[1]);
                    break;
                case METHOD_ON_LONG_PRESS:
                    onLongPressInternal((Float) args[0], (Float) args[1]);
                    break;
                case METHOD_ON_SCROLL:
                    onScrollInternal((Float) args[0], (Float) args[1], (Float) args[2],
                            (Float) args[3], (Float) args[4], (Float) args[5]);
                    break;
                case METHOD_ON_FLING:
                    onFlingInternal((Float) args[0], (Float) args[1]);
                    break;
                case METHOD_ON_SCALE_BEGIN:
                    onScaleBeginInternal((Float) args[0], (Float) args[1]);
                    break;
                case METHOD_ON_SCALE:
                    onScaleInternal((Float) args[0], (Float) args[1], (Float) args[2]);
                    break;
                case METHOD_ON_SCALE_END:
                    onScaleEndInternal();
                    break;
                case METHOD_ON_DOWN:
                    onDownInternal();
                    break;
                case METHOD_ON_UP:
                    onUpInternal();
                    break;
                case METHOD_ON_POINTER_DOWN:
                    onPointerDownInternal();
                    break;
                case METHOD_ON_POINTER_UP:
                    onPointerUpInternal();
                    break;
                case METHOD_SET_LAYOUT_MODE:
                    setLayoutModeInternal((Integer) args[0]);
                    break;
                case METHOD_SET_CURRENT_PAGE:
                    setCurrentPageInternal((Integer) args[0]);
                    break;
                case METHOD_PAGE_LEFT:
                    pageLeftInternal();
                    break;
                case METHOD_PAGE_RIGHT:
                    pageRightInternal();
                    break;
                case METHOD_SET_SCALE_MODE:
                    setScaleModeInternal((Integer) args[0]);
                    break;
                case METHOD_SET_START_POSITION:
                    setStartPositionInternal((Integer) args[0]);
                    break;
                case METHOD_ON_ATTACH_TO_ROOT:
                    onAttachToRootInternal();
                    break;
                case METHOD_SET_PAGER_INTERVAL:
                    setPagerIntervalInternal((Integer) args[0]);
                    break;
                case METHOD_SET_SCROLL_INTERVAL:
                    setScrollIntervalInternal((Integer) args[0]);
                    break;
                case METHOD_SET_DOUBLE_PAGE_MODE:
                    setDoublePageModeInternal((Boolean) args[0]);
                    break;
                case METHOD_SET_DOUBLE_PAGE_OFFSET:
                    setDoublePageOffsetInternal((Boolean) args[0]);
                    break;
                case METHOD_SET_DOUBLE_PAGE_GAP:
                    setDoublePageGapInternal((Integer) args[0]);
                    break;
                case METHOD_SET_SPREAD_PAGES:
                    setSpreadPagesInternal((BitSet) args[0]);
                    break;
                case METHOD_SET_COLOR_FILTER_MODE:
                    setColorFilterModeInternal((Integer) args[0]);
                    break;
                case METHOD_SET_DISABLE_PAGE_ANIMATION:
                    setDisablePageAnimationInternal((Boolean) args[0]);
                    break;
                case METHOD_APPLY_READER_CONFIG:
                    applyReaderConfigInternal((ReaderLayoutConfig) args[0]);
                    break;
            }
        }

        methodListTemp.clear();
        argsListTemp.clear();
    }

    @Override
    public void render(GLCanvas canvas) {
        if (mCollectHudStats) {
            long nowNs = System.nanoTime();
            if (mLastFrameNs != 0L) {
                float deltaMs = (nowNs - mLastFrameNs) / 1_000_000f;
                if (deltaMs > 0.5f && deltaMs < 60f) {
                    mConsecutiveActiveFrames++;
                    mFrameTimesMs[mFrameTimeIdx] = deltaMs;
                    mFrameTimeIdx = (mFrameTimeIdx + 1) % mFrameTimesMs.length;
                    if (mFrameTimeCount < mFrameTimesMs.length) {
                        mFrameTimeCount++;
                    }
                    if (mConsecutiveActiveFrames >= 4) {
                        mLastActiveRenderUptimeMs = SystemClock.uptimeMillis();
                    }
                } else {
                    mConsecutiveActiveFrames = 0;
                }
            }
            mLastFrameNs = nowNs;
        }
        mWillFill = true;
        int oldCurrentIndex = mCurrentIndex.get();

        // Dispatch method
        dispatchMethod();

        long time = AnimationTime.get();
        if (mLayoutManager != null && mLayoutManager.onUpdateAnimation(time)) {
            invalidate();
        }

        fill();
        if (mLayoutManager != null) {
            mLayoutManager.syncPageWindow();
        }
        mWillFill = false;

        super.render(canvas);

        int newCurrentIndex;
        if (mLayoutManager != null) {
            newCurrentIndex = mLayoutManager.getCurrentIndex();
        } else {
            newCurrentIndex = GalleryPageView.INVALID_INDEX;
        }
        mCurrentIndex.lazySet(newCurrentIndex);
        int newPairSize = getPagePairSize(newCurrentIndex);
        boolean pairSizeChanged = (mCurrentPairSize != newPairSize);
        mCurrentPairSize = newPairSize;
        boolean pageStructureChanged = mPageStructureChanged;
        mPageStructureChanged = false;

        if (mCollectHudStats) {
            if (oldCurrentIndex != newCurrentIndex || pairSizeChanged || pageStructureChanged) {
                mLastHudCollectTime = 0;
            }
            long now = SystemClock.uptimeMillis();
            if (now - mLastHudCollectTime >= 250) {
                mLastHudCollectTime = now;
                publishReaderStats(now);
            }
        }

        if ((oldCurrentIndex != newCurrentIndex || pairSizeChanged || pageStructureChanged) && mListener != null) {
            mListener.onUpdateCurrentIndex(newCurrentIndex);
        }
    }

    public void setCollectHudStats(boolean enable) {
        mCollectHudStats = enable;
        if (!enable) {
            mReaderStats = null;
            mConsecutiveActiveFrames = 0;
            mLastFrameNs = 0L;
            mLastActiveRenderUptimeMs = 0L;
            mFrameTimeCount = 0;
            mFrameTimeIdx = 0;
            mFps = 0;
        } else {
            mLastHudCollectTime = 0L;
            mLastActiveRenderUptimeMs = 0L;
            mConsecutiveActiveFrames = 0;
            invalidate();
        }
    }

    private float computePercentileFrameMs(double percentile) {
        int n = mFrameTimeCount;
        if (n <= 0) return 0f;
        System.arraycopy(mFrameTimesMs, 0, mFrameTimesSorted, 0, n);
        Arrays.sort(mFrameTimesSorted, 0, n);
        int idx = Math.min(n - 1, (int) Math.ceil(n * percentile) - 1);
        return mFrameTimesSorted[Math.max(0, idx)];
    }

    private void publishReaderStats(long now) {
        float p50 = computePercentileFrameMs(0.50);
        float p95 = computePercentileFrameMs(0.95);

        // Only update active FPS from continuous frame bursts (< 60ms frame delta),
        // so discrete page-refresh / low-fps animation redraws never overwrite scroll FPS.
        if (mConsecutiveActiveFrames >= 4 && p50 > 0.5f) {
            mFps = Math.min(240, Math.round(1000f / p50));
        }

        int totalTiles = 0;
        int current = mCurrentIndex.get();
        boolean doublePage = false;
        List<PageStats> pageStatsList;
        if (current != GalleryPageView.INVALID_INDEX) {
            int start = getPagePairStart(current);
            int pairSize = getPagePairSize(current);
            doublePage = pairSize > 1;
            pageStatsList = new ArrayList<>(pairSize);
            for (int offset = 0; offset < pairSize; offset++) {
                GalleryPageView page = findPageByIndex(start + offset);
                if (page == null) continue;
                ImageView iv = page.getImageView();
                ImageTexture tex = iv.getImageTexture();
                String gifInfo = null;
                int w = 0;
                int h = 0;
                int tiles = 0;
                if (tex != null) {
                    w = tex.getWidth();
                    h = tex.getHeight();
                    tiles = tex.getTileCount();
                    totalTiles += tiles;
                    if (tex.isRunning()) {
                        gifInfo = tex.getAnimDebugInfo();
                    }
                }
                pageStatsList.add(new PageStats(
                        page.getIndex(),
                        page.getPageState(),
                        page.getCurrentNetworkInfo(),
                        page.getDownloadPercent(),
                        gifInfo,
                        w,
                        h,
                        tiles,
                        iv.getScale()
                ));
            }
        } else {
            pageStatsList = Collections.emptyList();
        }

        mReaderStats = new ReaderStats(
                current,
                mFps,
                p50,
                p95,
                BasicTexture.getTextureCount(),
                totalTiles,
                mLayoutMode,
                doublePage,
                mLastActiveRenderUptimeMs,
                pageStatsList
        );
    }

    public GalleryPageView findPageByIndex(int id) {
        if (mLayoutManager != null) {
            return mLayoutManager.findPageByIndex(id);
        } else {
            return null;
        }
    }

    GalleryPageView obtainPage() {
        GalleryPageView page = mGalleryPageViewPool.pop();
        if (page == null) {
            page = new GalleryPageView(mPageTextTexture,
                    mProgressColor, mBackgroundColor, mProgressSize,
                    mPageMinHeight, mPageInfoInterval);
        }
        page.getImageView().setColorFilterMode(mColorFilterMode);
        return page;
    }

    void releasePage(GalleryPageView page) {
        mGalleryPageViewPool.push(page);
    }

    GLTextureView obtainErrorView() {
        GLTextureView errorView;
        if (mErrorViewCache != null) {
            errorView = mErrorViewCache;
            mErrorViewCache = null;
        } else {
            errorView = new GLTextureView();
        }
        return errorView;
    }

    void unbindErrorView(GLTextureView errorView) {
        Texture texture = errorView.getTexture();
        if (texture != null) {
            errorView.setTexture(null);
            if (texture instanceof BasicTexture) {
                ((BasicTexture) texture).recycle();
            }
        }
    }

    private static final int ERROR_MAX_LINES = 8;

    void bindErrorView(GLTextureView errorView, String error) {
        bindErrorView(errorView, error, getWidth());
    }

    void bindErrorView(GLTextureView errorView, String error, int containerWidth) {
        unbindErrorView(errorView);

        int effectiveWidth = containerWidth > 0 ? containerWidth : getWidth();
        int limit = effectiveWidth * 85 / 100;
        Texture texture = StringTexture.newInstance(
                error, mErrorTextSize, mErrorTextColor, limit, false, ERROR_MAX_LINES);
        errorView.setTexture(texture);
    }

    void releaseErrorView(GLTextureView errorView) {
        unbindErrorView(errorView);
        mErrorViewCache = errorView;
    }

    @IntDef({ LAYOUT_LEFT_TO_RIGHT, LAYOUT_RIGHT_TO_LEFT, LAYOUT_TOP_TO_BOTTOM })
    @Retention(RetentionPolicy.SOURCE)
    public @interface LayoutMode {
    }

    @IntDef({ SCALE_ORIGIN, SCALE_FIT_WIDTH, SCALE_FIT_HEIGHT, SCALE_FIT, SCALE_FIXED })
    @Retention(RetentionPolicy.SOURCE)
    public @interface ScaleMode {
    }

    @IntDef({ START_POSITION_TOP_LEFT, START_POSITION_TOP_RIGHT, START_POSITION_BOTTOM_LEFT,
            START_POSITION_BOTTOM_RIGHT, START_POSITION_CENTER })
    @Retention(RetentionPolicy.SOURCE)
    public @interface StartPosition {
    }

    public interface Listener {
        void onUpdateCurrentIndex(int index);

        void onTapSliderArea();

        void onTapMenuArea();

        void onTapErrorText(int index);

        void onLongPressPage(int index);
    }

    public static class Builder {
        private final Context mContext;
        private final Adapter mAdapter;
        private Listener mListener;
        private int mLayoutMode = LAYOUT_LEFT_TO_RIGHT;
        private int mScaleMode = SCALE_FIT;
        private int mStartPosition = START_POSITION_TOP_LEFT;
        private int mStartPage = 0;
        private int mBackgroundColor = Color.BLACK;
        private int mPagerInterval = 48;
        private int mColorFilterMode = GLCanvas.COLOR_FILTER_NONE;
        private boolean mDisablePageAnimation = false;
        private int mScrollInterval = 24;
        private boolean mDoublePageMode = false;
        private boolean mDoublePageOffset = false;
        private int mDoublePageGap = 0;
        private BitSet mSpreadPages = new BitSet();
        private int mPageMinHeight = 256;
        private int mPageInfoInterval = 24;
        private int mProgressColor = Color.WHITE;
        private int mProgressSize = 56;
        private int mPageTextColor = Color.WHITE;
        private int mPageTextSize = 56;
        private Typeface mPageTextTypeface = Typeface.DEFAULT;
        private int mErrorTextColor = Color.RED;
        private int mErrorTextSize = 24;
        private String mEmptyString = "Empty";

        public Builder(@NonNull Context context, @NonNull Adapter adapter) {
            mContext = context;
            mAdapter = adapter;
        }

        public Builder setListener(Listener listener) {
            mListener = listener;
            return this;
        }

        public Builder setLayoutMode(@LayoutMode int layoutMode) {
            mLayoutMode = layoutMode;
            return this;
        }

        public Builder setScaleMode(@ScaleMode int scaleMode) {
            mScaleMode = scaleMode;
            return this;
        }

        public Builder setStartPosition(@StartPosition int startPosition) {
            mStartPosition = startPosition;
            return this;
        }

        public Builder setStartPage(int startPage) {
            mStartPage = startPage;
            return this;
        }

        public Builder setBackgroundColor(int backgroundColor) {
            mBackgroundColor = backgroundColor;
            return this;
        }

        public Builder setPagerInterval(int pagerInterval) {
            mPagerInterval = pagerInterval;
            return this;
        }

        public Builder setColorFilterMode(int colorFilterMode) {
            mColorFilterMode = colorFilterMode;
            return this;
        }

        public Builder setDisablePageAnimation(boolean disablePageAnimation) {
            mDisablePageAnimation = disablePageAnimation;
            return this;
        }

        public Builder setScrollInterval(int scrollInterval) {
            mScrollInterval = scrollInterval;
            return this;
        }

        public Builder setDoublePageMode(boolean doublePageMode) {
            mDoublePageMode = doublePageMode;
            return this;
        }

        public Builder setDoublePageOffset(boolean doublePageOffset) {
            mDoublePageOffset = doublePageOffset;
            return this;
        }

        public Builder setDoublePageGap(int doublePageGap) {
            mDoublePageGap = doublePageGap;
            return this;
        }

        public Builder setSpreadPages(@NonNull BitSet spreadPages) {
            mSpreadPages = (BitSet) spreadPages.clone();
            return this;
        }

        public Builder setPageMinHeight(int pageMinHeight) {
            mPageMinHeight = pageMinHeight;
            return this;
        }

        public Builder setPageInfoInterval(int pageInfoInterval) {
            mPageInfoInterval = pageInfoInterval;
            return this;
        }

        public Builder setProgressColor(int progressColor) {
            mProgressColor = progressColor;
            return this;
        }

        public Builder setProgressSize(int progressSize) {
            mProgressSize = progressSize;
            return this;
        }

        public Builder setPageTextColor(int pageTextColor) {
            mPageTextColor = pageTextColor;
            return this;
        }

        public Builder setPageTextSize(int pageTextSize) {
            mPageTextSize = pageTextSize;
            return this;
        }

        public Builder setPageTextTypeface(Typeface pageTextTypeface) {
            mPageTextTypeface = pageTextTypeface;
            return this;
        }

        public Builder setErrorTextColor(int errorTextColor) {
            mErrorTextColor = errorTextColor;
            return this;
        }

        public Builder setErrorTextSize(int errorTextSize) {
            mErrorTextSize = errorTextSize;
            return this;
        }

        public Builder setEmptyString(String emptyString) {
            mEmptyString = emptyString;
            return this;
        }

        public GalleryView build() {
            return new GalleryView(this);
        }
    }

    public static abstract class Adapter {
        protected GalleryView mGalleryView;

        private void setGalleryView(@NonNull GalleryView galleryView) {
            mGalleryView = galleryView;
        }

        public void bind(GalleryPageView view, int index) {
            bind(view, index, true);
        }

        public void bind(GalleryPageView view, int index, boolean isVisible) {
            onBind(view, index, isVisible);
            view.setIndex(index);
        }

        public void unbind(GalleryPageView view) {
            onUnbind(view, view.getIndex());
            view.setIndex(GalleryPageView.INVALID_INDEX);
        }

        public abstract void onBind(GalleryPageView view, int index);

        public void onBind(GalleryPageView view, int index, boolean isVisible) {
            onBind(view, index);
        }

        public void updatePageWindow(
                int anchorIndex,
                @NonNull Set<Integer> visiblePages,
                @NonNull Set<Integer> adjacentPages
        ) {
        }

        public abstract void onUnbind(GalleryPageView view, int index);

        public abstract int size();

        public void onContextCreated() {
        }

        public void syncPageWindow() {
        }
    }

    public static abstract class LayoutManager {
        protected GalleryView mGalleryView;

        public LayoutManager(@NonNull GalleryView galleryView) {
            mGalleryView = galleryView;
        }

        public abstract void onAttach(Adapter iterator);

        public abstract Adapter onDetach();

        public abstract void onFill();

        public abstract void onDown();

        public abstract void onUp();

        public abstract void onDoubleTapConfirmed(float x, float y);

        public abstract void onScroll(float dx, float dy, float totalX, float totalY, float x, float y);

        public abstract void onFling(float velocityX, float velocityY);

        public abstract boolean canScale();

        public abstract void onScale(float focusX, float focusY, float scale);

        public abstract boolean onUpdateAnimation(long time);

        public abstract void onDataChanged();

        public abstract void onPageLeft();

        public abstract void onPageRight();

        public abstract boolean isTapOrPressDisable();

        public abstract GalleryPageView findPageByIndex(int index);

        /**
         * @return {@link GalleryPageView#INVALID_INDEX} for error
         */
        public abstract int getCurrentIndex();

        public abstract void setCurrentIndex(int index);

        public abstract int getIndexUnder(float x, float y);

        public int getPairStart(int index) {
            return index;
        }

        abstract int getInternalCurrentIndex();

        public void onContextCreated() {
        }

        public void syncPageWindow() {
        }

        protected void placeCenter(GLView view) {
            int spec = GLView.MeasureSpec.makeMeasureSpec(GLView.LayoutParams.WRAP_CONTENT,
                    GLView.LayoutParams.WRAP_CONTENT);
            view.measure(spec, spec);
            int viewWidth = view.getMeasuredWidth();
            int viewHeight = view.getMeasuredHeight();
            int viewLeft = mGalleryView.getWidth() / 2 - viewWidth / 2;
            int viewTop = mGalleryView.getHeight() / 2 - viewHeight / 2;
            view.layout(viewLeft, viewTop, viewLeft + viewWidth, viewTop + viewHeight);
        }
    }
}
