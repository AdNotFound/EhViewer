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
import android.graphics.Rect;
import android.util.Log;
import android.view.animation.Interpolator;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.Set;

import com.hippo.glview.anim.Animation;
import com.hippo.glview.view.GLView;
import com.hippo.glview.widget.GLProgressView;
import com.hippo.glview.widget.GLTextureView;
import com.hippo.yorozuya.AnimationUtils;
import com.hippo.yorozuya.AssertUtils;
import com.hippo.yorozuya.MathUtils;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

class PagerLayoutManager extends GalleryView.LayoutManager implements GalleryPageView.OnLoadedListener {
    public static final int MODE_LEFT_TO_RIGHT = 0;
    public static final int MODE_RIGHT_TO_LEFT = 1;
    private static final String TAG = PagerLayoutManager.class.getSimpleName();
    private static final float SCALE_MIN = 0.1f;
    private static final float SCALE_MAX = 10.0f;
    private static final Interpolator SMOOTH_SCROLLER_INTERPOLATOR = t -> {
        t -= 1.0f;
        return t * t * t * t * t + 1.0f;
    };
    private final SmoothScroller mSmoothScroller;
    private final PageFling mPageFling;
    private final SmoothScaler mSmoothScaler;
    private final BitSet mSpreads = new BitSet();
    private final BitSet mDetectedSpreads = new BitSet();
    private final Rect mTempRect = new Rect();
    private final android.graphics.Matrix mPairMatrix = new android.graphics.Matrix();
    private final android.graphics.RectF mBaseRectPrimary = new android.graphics.RectF();
    private final android.graphics.RectF mBaseRectSecondary = new android.graphics.RectF();
    private final android.graphics.RectF mDstRectPrimary = new android.graphics.RectF();
    private final android.graphics.RectF mDstRectSecondary = new android.graphics.RectF();
    private final android.graphics.RectF mTempRectF1 = new android.graphics.RectF();
    private final android.graphics.RectF mTempRectF2 = new android.graphics.RectF();
    private final android.graphics.RectF mTempRectF = new android.graphics.RectF();
    private final float[] mMatrixValues = new float[9];
    private GalleryView.Adapter mAdapter;
    private GLProgressView mProgress;
    private String mErrorStr;
    private GLTextureView mErrorView;
    private GalleryPageView mPrevious;
    private GalleryPageView mCurrent;
    private GalleryPageView mNext;
    private GalleryPageView mPreviousSecondary;
    private GalleryPageView mCurrentSecondary;
    private GalleryPageView mNextSecondary;
    private final GalleryPageView[] mSlotScratch = new GalleryPageView[6];
    private boolean mPendingPairRebind;
    private boolean mDoublePageMode = false;
    private boolean mDoublePageOffset = false;
    private int mDoublePageGap = 0;
    @Mode
    private int mMode = MODE_RIGHT_TO_LEFT;
    private int mScaleMode;
    private int mStartPosition;
    private float mScaleValue;
    private int mOffset;
    private boolean mCanScrollBetweenPages = false;
    private boolean mStopAnimationFinger;
    private int mInterval;
    private boolean mDisablePageAnimation = false;
    private int mIndex;
    private int mRequestedIndex = GalleryPageView.INVALID_INDEX;
    private final Set<Integer> mVisiblePageSet = new HashSet<>();
    private final Set<Integer> mAdjacentPageSet = new HashSet<>();
    private final Set<Integer> mLastVisiblePageSet = new HashSet<>();
    private final Set<Integer> mLastAdjacentPageSet = new HashSet<>();
    private int mLastWindowAnchor = GalleryPageView.INVALID_INDEX;

    public PagerLayoutManager(Context context, @NonNull GalleryView galleryView,
            int scaleMode, int startPoint, float scaleValue, int interval) {
        super(galleryView);

        mScaleMode = scaleMode;
        mStartPosition = startPoint;
        mScaleValue = scaleValue;

        mInterval = interval;
        mSmoothScroller = new SmoothScroller();
        mPageFling = new PageFling(context);
        mSmoothScaler = new SmoothScaler();
    }

    public void setDisablePageAnimation(boolean disable) {
        mDisablePageAnimation = disable;
    }

    public void setDoublePageMode(boolean enabled) {
        if (mDoublePageMode == enabled) {
            return;
        }
        mDoublePageMode = enabled;
        if (mAdapter != null) {
            cancelAllAnimations();
            removeProgress();
            removeErrorView();
            removeAllPages();
            resetParameters();
            mGalleryView.requestFill();
        }
    }

    public void setDoublePageOffset(boolean enabled) {
        if (mDoublePageOffset == enabled) {
            return;
        }
        mDoublePageOffset = enabled;
        if (mAdapter != null) {
            cancelAllAnimations();
            removeProgress();
            removeErrorView();
            removeAllPages();
            resetParameters();
            mGalleryView.requestFill();
        }
    }

    public void setInterval(int interval) {
        if (mInterval == interval) {
            return;
        }
        mInterval = interval;

        if (mAdapter != null) {
            int index = getInternalCurrentIndex();
            GalleryView.Adapter adapter = onDetach();
            onAttach(adapter);
            setCurrentIndex(index);
            mGalleryView.requestFill();
        }
    }

    public void setDoublePageGap(int gap) {
        if (mDoublePageGap == gap) {
            return;
        }
        mDoublePageGap = gap;
        if (mAdapter != null) {
            mGalleryView.requestFill();
        }
    }

    public void setSpreadPages(@NonNull BitSet spreadPages) {
        if (mSpreads.equals(spreadPages)) {
            return;
        }
        int newPairStart = GalleryPageView.INVALID_INDEX;
        boolean needRelayoutCurrentPair = false;
        if (mAdapter != null && mDoublePageMode) {
            int size = mAdapter.size();
            if (size > 0) {
                int requestedIndex = getRequestedIndex(size);
                int oldPairStart = getPairStart(requestedIndex);
                int oldPairSize = getPairSize(oldPairStart);

                mSpreads.clear();
                mSpreads.or(spreadPages);

                newPairStart = getPairStart(requestedIndex);
                int newPairSize = getPairSize(newPairStart);
                needRelayoutCurrentPair = oldPairStart != newPairStart || oldPairSize != newPairSize;
            } else {
                mSpreads.clear();
                mSpreads.or(spreadPages);
            }
        } else {
            mSpreads.clear();
            mSpreads.or(spreadPages);
        }
        if (mAdapter != null) {
            if (needRelayoutCurrentPair) {
                cancelAllAnimations();
                removeProgress();
                removeErrorView();
                mPendingPairRebind = true;
                resetParameters();
                mIndex = newPairStart;
            }
            mGalleryView.notifyPageStructureChanged();
            mGalleryView.requestFill();
        }
    }

    private int getRequestedIndex(int size) {
        int index = mRequestedIndex;
        if (index == GalleryPageView.INVALID_INDEX) {
            index = getInternalCurrentIndex();
        }
        if (index < 0) {
            return 0;
        }
        if (index >= size) {
            return size - 1;
        }
        return index;
    }

    private void resetParameters() {
        mOffset = 0;
        mCanScrollBetweenPages = false;
        mStopAnimationFinger = false;
        mBaseRectPrimary.setEmpty();
        mBaseRectSecondary.setEmpty();
        mDstRectPrimary.setEmpty();
        mDstRectSecondary.setEmpty();
        mPairMatrix.reset();
        mScaleValue = 1.0f;
    }

    // Helper: get the slot number for an index
    // With offset ON: slot 0 = index 0, slot 1 = indices 1-2, slot 2 = indices
    // 3-4...
    // With offset OFF: slot 0 = indices 0-1, slot 1 = indices 2-3...
    private static int getSlotForIndex(boolean doublePageOffset, int index) {
        if (doublePageOffset) {
            if (index == 0)
                return 0;
            return (index + 1) / 2;
        } else {
            return index / 2;
        }
    }

    private static int getSlotStart(boolean doublePageOffset, int slot) {
        if (doublePageOffset) {
            if (slot == 0)
                return 0;
            return slot * 2 - 1; // slot 1→1, slot 2→3, slot 3→5...
        } else {
            return slot * 2; // slot 0→0, slot 1→2, slot 2→4...
        }
    }

    static boolean isSpreadIndex(@NonNull BitSet spreads, @NonNull BitSet detectedSpreads, int index) {
        return index >= 0 && (spreads.get(index) || detectedSpreads.get(index));
    }

    private boolean isSpread(int index) {
        return isSpreadIndex(mSpreads, mDetectedSpreads, index);
    }

    static int computePairStart(boolean doublePageMode, boolean doublePageOffset,
            @NonNull BitSet spreads, @NonNull BitSet detectedSpreads, int index) {
        if (!doublePageMode || index < 0)
            return index;

        // If the index itself is a spread, it's always its own start
        if (isSpreadIndex(spreads, detectedSpreads, index))
            return index;

        int slot = getSlotForIndex(doublePageOffset, index);
        int slotStart = getSlotStart(doublePageOffset, slot);

        // If the slot-start is a spread, the second page of the slot becomes its own
        // solo start
        if (slotStart != index && isSpreadIndex(spreads, detectedSpreads, slotStart)) {
            return index;
        }
        return slotStart;
    }

    static int computePairSize(boolean doublePageMode, boolean doublePageOffset,
            @NonNull BitSet spreads, @NonNull BitSet detectedSpreads, int size, int index) {
        if (!doublePageMode)
            return 1;
        if (isSpreadIndex(spreads, detectedSpreads, index))
            return 1;
        if (doublePageOffset && index == 0)
            return 1;
        if (index >= size - 1)
            return 1;
        if (isSpreadIndex(spreads, detectedSpreads, index + 1))
            return 1;

        // Check if this is a slot-start position
        int slot = getSlotForIndex(doublePageOffset, index);
        int slotStart = getSlotStart(doublePageOffset, slot);

        if (index == slotStart) {
            // This is a slot-start, can pair
            return 2;
        } else {
            // This is the second page of a slot
            // If the slot-start was a spread, this becomes solo
            if (isSpreadIndex(spreads, detectedSpreads, slotStart)) {
                return 1;
            }
            // Otherwise, we shouldn't be called for non-start indices
            // (getPairStart should have returned slotStart)
            return 1;
        }
    }

    @Override
    public int getPairStart(int index) {
        return computePairStart(mDoublePageMode, mDoublePageOffset, mSpreads, mDetectedSpreads, index);
    }

    public int getPairSize(int index) {
        return computePairSize(mDoublePageMode, mDoublePageOffset, mSpreads, mDetectedSpreads, mAdapter.size(), index);
    }

    private boolean cancelAllAnimations() {
        boolean running = mSmoothScroller.isRunning() ||
                mPageFling.isRunning() ||
                mSmoothScaler.isRunning();
        mSmoothScroller.cancel();
        mPageFling.cancel();
        mSmoothScaler.cancel();
        return running;
    }

    public void setMode(@Mode int mode) {
        if (mMode == mode) {
            return;
        }

        mMode = mode;
        if (mAdapter != null) {
            // It is attached, refill
            // Cancel all animations
            cancelAllAnimations();
            // Remove all view
            removeProgress();
            removeErrorView();
            removeAllPages();
            // Reset parameters
            resetParameters();
            // Request fill
            mGalleryView.requestFill();
        }
    }

    private void updatePagesScaleOffset() {
        GalleryPageView[] pages = { mPrevious, mCurrent, mNext, mPreviousSecondary, mCurrentSecondary, mNextSecondary };
        for (GalleryPageView page : pages) {
            if (page != null) {
                page.getImageView().setScaleOffset(mScaleMode, mStartPosition, mScaleValue);
            }
        }
    }

    public void setScaleMode(int scaleMode) {
        if (mScaleMode == scaleMode) {
            return;
        }
        mScaleMode = scaleMode;
        updatePagesScaleOffset();
    }

    public void setStartPosition(int startPosition) {
        if (mStartPosition == startPosition) {
            return;
        }
        mStartPosition = startPosition;
        updatePagesScaleOffset();
    }

    @Override
    public void onAttach(GalleryView.Adapter adapter) {
        AssertUtils.assertNull("The PagerLayoutManager is attached", mAdapter);
        AssertUtils.assertNotNull("The adapter is null", adapter);
        mAdapter = adapter;
        mDetectedSpreads.clear();
        // Reset parameters
        resetParameters();
    }

    private void removeProgress() {
        if (mProgress != null) {
            mGalleryView.removeComponent(mProgress);
            mProgress = null;
        }
    }

    private void removeErrorView() {
        if (mErrorView != null) {
            mGalleryView.removeComponent(mErrorView);
            mGalleryView.releaseErrorView(mErrorView);
            mErrorView = null;
            mErrorStr = null;
        }
    }

    private void removePage(@NonNull GalleryPageView page) {
        page.removeOnLoadedListener(this);
        page.getImageView().disableCustomPlace();
        mGalleryView.removeComponent(page);
        page.setVisibility(GLView.VISIBLE);
        page.setPagePosition(0);
        mAdapter.unbind(page);
        mGalleryView.releasePage(page);
    }

    private void removeAllPages() {
        mPendingPairRebind = false;
        // Remove gallery view
        if (mPrevious != null) {
            removePage(mPrevious);
            mPrevious = null;
        }
        if (mCurrent != null) {
            removePage(mCurrent);
            mCurrent = null;
        }
        if (mNext != null) {
            removePage(mNext);
            mNext = null;
        }
        if (mPreviousSecondary != null) {
            removePage(mPreviousSecondary);
            mPreviousSecondary = null;
        }
        if (mCurrentSecondary != null) {
            removePage(mCurrentSecondary);
            mCurrentSecondary = null;
        }
        if (mNextSecondary != null) {
            removePage(mNextSecondary);
            mNextSecondary = null;
        }
    }

    @Override
    public GalleryView.Adapter onDetach() {
        AssertUtils.assertNotNull("The PagerLayoutManager is not attached", mAdapter);

        // Cancel all animations
        cancelAllAnimations();

        // Remove all view
        removeProgress();
        removeErrorView();
        removeAllPages();

        // Clear iterator
        GalleryView.Adapter adapter = mAdapter;
        mAdapter = null;
        mLastWindowAnchor = GalleryPageView.INVALID_INDEX;
        mLastVisiblePageSet.clear();
        mLastAdjacentPageSet.clear();

        return adapter;
    }

    private GalleryPageView getLeftPage() {
        return mMode == MODE_LEFT_TO_RIGHT ? mPrevious : mNext;
    }

    private GalleryPageView getRightPage() {
        return mMode == MODE_LEFT_TO_RIGHT ? mNext : mPrevious;
    }

    private GalleryPageView obtainPage() {
        GalleryPageView page = mGalleryView.obtainPage();
        page.setVisibility(GLView.VISIBLE);
        page.setPagePosition(0);
        page.addOnLoadedListener(this);
        page.getImageView().setScaleOffset(mScaleMode, mStartPosition, mScaleValue);
        return page;
    }

    @Override
    public void onLoaded(GalleryPageView page) {
        if (mGalleryView == null)
            return;

        if (mDoublePageMode && mAdapter != null) {
            ImageView imageView = page.getImageView();
            int index = page.getIndex();
            if (index >= 0 && imageView.isLoaded()) {
                int w = imageView.getImageTexture().getWidth();
                int h = imageView.getImageTexture().getHeight();
                if (w > h && !isSpread(index)) {
                    int size = mAdapter.size();
                    int requestedIndex = size > 0 ? getRequestedIndex(size) : GalleryPageView.INVALID_INDEX;
                    int oldPairStart = requestedIndex >= 0 ? getPairStart(requestedIndex)
                            : GalleryPageView.INVALID_INDEX;
                    int oldPairSize = oldPairStart >= 0 ? getPairSize(oldPairStart) : 1;

                    mDetectedSpreads.set(index);
                    // Defer unbinding until onFill(), outside the loaded-listener iteration.
                    // Clear old current and neighbor bindings before requesting their replacements.
                    mPendingPairRebind = true;

                    int newPairStart = requestedIndex >= 0 ? getPairStart(requestedIndex)
                            : GalleryPageView.INVALID_INDEX;
                    int newPairSize = newPairStart >= 0 ? getPairSize(newPairStart) : 1;
                    if (oldPairStart != newPairStart || oldPairSize != newPairSize) {
                        cancelAllAnimations();
                        resetParameters();
                        if (newPairStart >= 0) {
                            mIndex = newPairStart;
                        }
                    }
                    mGalleryView.notifyPageStructureChanged();
                }
            }
        }

        mGalleryView.requestFill();
    }

    private void layoutPage(GalleryPageView page, int widthSpec, int heightSpec,
            int left, int right, int bottom) {
        Rect rect = mTempRect;
        page.getValidRect(rect);
        boolean oldValid = !rect.isEmpty();
        page.measure(widthSpec, heightSpec);
        page.layout(left, 0, right, bottom);
        page.getValidRect(rect);
        boolean newValid = !rect.isEmpty();
        if (!oldValid && newValid) {
            page.getImageView().setScaleOffset(mScaleMode, mStartPosition, mScaleValue);
        }
    }

    private void calculateDoublePageRects(GalleryPageView primary, GalleryPageView secondary, boolean isRTL,
            android.graphics.RectF rectPrimary, android.graphics.RectF rectSecondary) {
        rectPrimary.setEmpty();
        rectSecondary.setEmpty();

        int width = mGalleryView.getWidth();
        int height = mGalleryView.getHeight();
        if (width <= 0 || height <= 0)
            return;

        ImageView primaryView = primary.getImageView();
        boolean pLoaded = primaryView.isLoaded();
        int pIndex = primary.getIndex();
        boolean pSpread = pLoaded && isSpread(pIndex);

        if (pSpread) {
            secondary = null;
        }

        ImageView secondaryView = secondary != null ? secondary.getImageView() : null;
        boolean sLoaded = secondaryView != null && secondaryView.isLoaded();
        int sIdx = secondary != null ? secondary.getIndex() : GalleryPageView.INVALID_INDEX;
        boolean sSpread = sIdx != GalleryPageView.INVALID_INDEX && isSpread(sIdx);
        if (sSpread) {
            secondary = null;
            secondaryView = null;
            sLoaded = false;
        }

        if (!pLoaded && !sLoaded) {
            return;
        }

        // Dimensions of primary and secondary (assume symmetric placeholder when one side is still loading)
        int w1;
        int h1;
        float w2;
        if (pLoaded) {
            w1 = primaryView.getImageTexture().getWidth();
            h1 = primaryView.getImageTexture().getHeight();
            if (sLoaded) {
                int w2Raw = secondaryView.getImageTexture().getWidth();
                int h2Raw = secondaryView.getImageTexture().getHeight();
                if (h1 != h2Raw) {
                    float ratio = (float) h1 / h2Raw;
                    w2 = w2Raw * ratio;
                } else {
                    w2 = w2Raw;
                }
            } else if (secondary != null) {
                // Keep primary on its half while secondary is still loading/errored
                w2 = w1;
            } else {
                w2 = 0;
            }
        } else {
            // Secondary is loaded while primary is still loading/errored
            int w2Raw = secondaryView.getImageTexture().getWidth();
            int h2Raw = secondaryView.getImageTexture().getHeight();
            w1 = w2Raw;
            h1 = h2Raw;
            w2 = w2Raw;
        }

        // Total width at "native" height h1
        float totalWidth = w1 + w2;
        float totalHeight = h1;

        // Scale to fit screen
        float sH = (float) height / totalHeight;
        float sW = (float) width / totalWidth;
        float baseScaleFixed = Math.min(sH, sW);

        // Re-calculate total width with gap included in the scale calculation
        if (w2 > 0) {
            float displayGapNative = mDoublePageGap / baseScaleFixed;
            totalWidth += displayGapNative;
            sW = (float) width / totalWidth;
            baseScaleFixed = Math.min(sH, sW);
        }

        float displayW1 = w1 * baseScaleFixed;
        float displayW2 = w2 * baseScaleFixed;
        float displayGap = (w2 > 0) ? mDoublePageGap : 0;
        float displayH = totalHeight * baseScaleFixed;

        // Base Layout (Centered)
        float startX = (width - (displayW1 + displayW2 + displayGap)) / 2f;
        float startY = (height - displayH) / 2f;

        if (isRTL) {
            // [Secondary] <gap> [Primary]
            rectSecondary.set(startX, startY, startX + displayW2, startY + displayH);
            rectPrimary.set(startX + displayW2 + displayGap, startY, startX + displayW2 + displayGap + displayW1,
                    startY + displayH);
        } else {
            // [Primary] <gap> [Secondary]
            rectPrimary.set(startX, startY, startX + displayW1, startY + displayH);
            rectSecondary.set(startX + displayW1 + displayGap, startY, startX + displayW1 + displayGap + displayW2,
                    startY + displayH);
        }
    }

    private void updateDoublePageLayout() {
        if (!mDoublePageMode || mCurrent == null)
            return;

        ImageView primaryView = mCurrent.getImageView();
        ImageView secondaryView = mCurrentSecondary != null ? mCurrentSecondary.getImageView() : null;
        boolean pLoaded = primaryView.isLoaded();
        boolean sLoaded = secondaryView != null && secondaryView.isLoaded();

        if (!pLoaded && !sLoaded) {
            mBaseRectPrimary.setEmpty();
            mBaseRectSecondary.setEmpty();
            mDstRectPrimary.setEmpty();
            mDstRectSecondary.setEmpty();
            primaryView.disableCustomPlace();
            if (secondaryView != null)
                secondaryView.disableCustomPlace();
            updatePagePairLayouts(mCurrent, mCurrentSecondary);
            return;
        }

        // Track if this is the first valid layout (transition from unloaded to loaded)
        boolean wasBaseEmpty = mBaseRectPrimary.isEmpty() && mBaseRectSecondary.isEmpty();

        calculateDoublePageRects(mCurrent, mCurrentSecondary,
                mMode == MODE_RIGHT_TO_LEFT, mBaseRectPrimary, mBaseRectSecondary);

        // Reset matrix on first load to prevent offset flash from pre-load touch events.
        // Skip if a SmoothScaler animation is running — the animation owns the matrix.
        boolean hasBaseRect = !mBaseRectPrimary.isEmpty() || !mBaseRectSecondary.isEmpty();
        if (wasBaseEmpty && hasBaseRect && !mSmoothScaler.isRunning()) {
            mPairMatrix.reset();
            mScaleValue = 1.0f;
        }

        // Apply Transformation Matrix
        if (pLoaded && !mBaseRectPrimary.isEmpty()) {
            mPairMatrix.mapRect(mDstRectPrimary, mBaseRectPrimary);
            primaryView.setCustomPlace(mDstRectPrimary);
        } else {
            mDstRectPrimary.setEmpty();
            primaryView.disableCustomPlace();
        }
        if (sLoaded && mBaseRectSecondary.width() > 0) {
            mPairMatrix.mapRect(mDstRectSecondary, mBaseRectSecondary);
            secondaryView.setCustomPlace(mDstRectSecondary);
        } else {
            mDstRectSecondary.setEmpty();
            if (secondaryView != null) {
                secondaryView.disableCustomPlace();
            }
        }

        // Apply to Views
        updatePagePairLayouts(mCurrent, mCurrentSecondary);
    }

    /**
     * Adjust double-page content position to stay within screen bounds.
     * Equivalent to ImageView.adjustPosition() for single-page mode.
     */
    private boolean clampDoublePageMatrix() {
        if (mBaseRectPrimary.isEmpty()) return false;

        mPairMatrix.mapRect(mDstRectPrimary, mBaseRectPrimary);
        android.graphics.RectF union = mTempRectF;
        union.set(mDstRectPrimary);
        if (mBaseRectSecondary.width() > 0) {
            mPairMatrix.mapRect(mDstRectSecondary, mBaseRectSecondary);
            union.union(mDstRectSecondary);
        }

        int width = mGalleryView.getWidth();
        int height = mGalleryView.getHeight();
        float fixX = 0, fixY = 0;

        if (union.width() > width) {
            if (union.left > 0) fixX = -union.left;
            else if (union.right < width) fixX = width - union.right;
        } else {
            fixX = (width - union.width()) / 2f - union.left;
        }
        if (union.height() > height) {
            if (union.top > 0) fixY = -union.top;
            else if (union.bottom < height) fixY = height - union.bottom;
        } else {
            fixY = (height - union.height()) / 2f - union.top;
        }

        if (fixX != 0 || fixY != 0) {
            mPairMatrix.postTranslate(fixX, fixY);
            return true;
        }
        return false;
    }

    private void adjustDoublePagePosition() {
        if (clampDoublePageMatrix()) {
            updateDoublePageLayout();
        }
    }

    static final class PairLayoutState {
        final int primaryVisibility;
        final int primaryPagePosition;
        final int secondaryVisibility;
        final int secondaryPagePosition;
        final boolean bringPrimaryToFront;
        final boolean bringSecondaryToFront;

        PairLayoutState(int primaryVisibility, int primaryPagePosition,
                int secondaryVisibility, int secondaryPagePosition,
                boolean bringPrimaryToFront, boolean bringSecondaryToFront) {
            this.primaryVisibility = primaryVisibility;
            this.primaryPagePosition = primaryPagePosition;
            this.secondaryVisibility = secondaryVisibility;
            this.secondaryPagePosition = secondaryPagePosition;
            this.bringPrimaryToFront = bringPrimaryToFront;
            this.bringSecondaryToFront = bringSecondaryToFront;
        }
    }

    private static final PairLayoutState STATE_PRIMARY_SPREAD_SEC_GONE =
            new PairLayoutState(GLView.VISIBLE, 0, GLView.GONE, -1, true, false);
    private static final PairLayoutState STATE_PRIMARY_LOADED_RTL =
            new PairLayoutState(GLView.VISIBLE, 2, GLView.VISIBLE, 1, true, false);
    private static final PairLayoutState STATE_PRIMARY_LOADED_LTR =
            new PairLayoutState(GLView.VISIBLE, 1, GLView.VISIBLE, 2, true, false);
    private static final PairLayoutState STATE_SECONDARY_LOADED_RTL =
            new PairLayoutState(GLView.VISIBLE, 2, GLView.VISIBLE, 1, false, true);
    private static final PairLayoutState STATE_SECONDARY_LOADED_LTR =
            new PairLayoutState(GLView.VISIBLE, 1, GLView.VISIBLE, 2, false, true);
    private static final PairLayoutState STATE_BOTH_VISIBLE =
            new PairLayoutState(GLView.VISIBLE, -1, GLView.VISIBLE, -1, false, false);
    private static final PairLayoutState STATE_SECONDARY_GONE =
            new PairLayoutState(GLView.VISIBLE, -1, GLView.GONE, -1, false, false);

    static PairLayoutState resolvePairLayoutState(
            boolean pLoaded, boolean pError,
            boolean sLoaded, boolean sError,
            boolean hasSecondary, boolean secondarySpread,
            boolean isRTL) {
        if (pLoaded && !sLoaded && hasSecondary) {
            if (secondarySpread) {
                return STATE_PRIMARY_SPREAD_SEC_GONE;
            }
            return isRTL ? STATE_PRIMARY_LOADED_RTL : STATE_PRIMARY_LOADED_LTR;
        } else if (!pLoaded && sLoaded && hasSecondary) {
            return isRTL ? STATE_SECONDARY_LOADED_RTL : STATE_SECONDARY_LOADED_LTR;
        } else {
            return (hasSecondary && secondarySpread) ? STATE_SECONDARY_GONE : STATE_BOTH_VISIBLE;
        }
    }

    private void applyPagePosition(GalleryPageView page, int position) {
        if (position < 0 || page.getPagePosition() == position) return;
        page.setPagePosition(position);
        int width = page.getWidth();
        int height = page.getHeight();
        if (width > 0 && height > 0) {
            Rect bounds = page.bounds();
            page.measure(
                    GLView.MeasureSpec.makeMeasureSpec(width, GLView.MeasureSpec.EXACTLY),
                    GLView.MeasureSpec.makeMeasureSpec(height, GLView.MeasureSpec.EXACTLY));
            page.layout(bounds.left, bounds.top, bounds.right, bounds.bottom);
        }
    }

    private void bringPageToFrontIfNeeded(GalleryPageView page) {
        int count = mGalleryView.getComponentCount();
        if (count > 0 && mGalleryView.getComponent(count - 1) != page) {
            mGalleryView.bringComponentToFront(page);
        }
    }

    private void updatePagePairLayouts(GalleryPageView primary, GalleryPageView secondary) {
        if (primary == null)
            return;
        boolean pLoaded = primary.getImageView().isLoaded();
        boolean sLoaded = secondary != null && secondary.getImageView().isLoaded();
        int sIdx = secondary != null ? secondary.getIndex() : GalleryPageView.INVALID_INDEX;
        boolean secondarySpread = sIdx != GalleryPageView.INVALID_INDEX && isSpread(sIdx);
        PairLayoutState state = resolvePairLayoutState(
                pLoaded, primary.isError(),
                sLoaded, secondary != null && secondary.isError(),
                secondary != null, secondarySpread,
                mMode == MODE_RIGHT_TO_LEFT);

        primary.setVisibility(state.primaryVisibility);
        applyPagePosition(primary, state.primaryPagePosition);
        if (secondary != null) {
            secondary.setVisibility(state.secondaryVisibility);
            applyPagePosition(secondary, state.secondaryPagePosition);
        }
        if (state.bringPrimaryToFront) {
            bringPageToFrontIfNeeded(primary);
        }
        if (state.bringSecondaryToFront && secondary != null) {
            bringPageToFrontIfNeeded(secondary);
        }
    }

    // Helper method to apply unified seamless layout to any page pair (for
    // neighbors)
    private void applyUnifiedLayoutToPagePair(GalleryPageView primary, GalleryPageView secondary, boolean isRTL) {
        if (primary == null)
            return;

        ImageView primaryView = primary.getImageView();
        ImageView secondaryView = secondary != null ? secondary.getImageView() : null;
        boolean pLoaded = primaryView.isLoaded();
        boolean sLoaded = secondaryView != null && secondaryView.isLoaded();

        if (!pLoaded && !sLoaded) {
            primaryView.disableCustomPlace();
            if (secondaryView != null)
                secondaryView.disableCustomPlace();
            updatePagePairLayouts(primary, secondary);
            return;
        }

        android.graphics.RectF rectPrimary = mTempRectF1;
        android.graphics.RectF rectSecondary = mTempRectF2;

        calculateDoublePageRects(primary, secondary,
                isRTL, rectPrimary, rectSecondary);

        // Apply to Views
        updatePagePairLayouts(primary, secondary);
        if (pLoaded && !rectPrimary.isEmpty()) {
            primaryView.setCustomPlace(rectPrimary);
        } else {
            primaryView.disableCustomPlace();
        }
        if (secondaryView != null) {
            if (sLoaded && rectSecondary.width() > 0) {
                secondaryView.setCustomPlace(rectSecondary);
            } else {
                secondaryView.disableCustomPlace();
            }
        }
    }

    private static boolean matchesSlot(GalleryPageView page, int expectedIndex) {
        if (expectedIndex == GalleryPageView.INVALID_INDEX) {
            return page == null;
        }
        return page != null && page.getIndex() == expectedIndex;
    }

    private GalleryPageView claimMatchingPage(int targetIndex) {
        if (targetIndex == GalleryPageView.INVALID_INDEX) {
            return null;
        }
        for (int i = 0; i < mSlotScratch.length; i++) {
            GalleryPageView candidate = mSlotScratch[i];
            if (candidate != null && candidate.getIndex() == targetIndex) {
                mSlotScratch[i] = null;
                candidate.setVisibility(GLView.VISIBLE);
                return candidate;
            }
        }
        return null;
    }

    private GalleryPageView bindIfMissing(
            GalleryView galleryView,
            GalleryView.Adapter adapter,
            GalleryPageView existing,
            int targetIndex,
            boolean isVisible) {
        if (existing != null || targetIndex == GalleryPageView.INVALID_INDEX) {
            return existing;
        }
        GalleryPageView page = obtainPage();
        galleryView.addComponent(page);
        adapter.bind(page, targetIndex, isVisible);
        return page;
    }

    private void reconcileDoublePageSlots(
            GalleryView galleryView,
            GalleryView.Adapter adapter,
            int currIdx, int currSecIdx,
            int prevIdx, int prevSecIdx,
            int nextIdx, int nextSecIdx) {
        if (!mPendingPairRebind
                && matchesSlot(mCurrent, currIdx)
                && matchesSlot(mCurrentSecondary, currSecIdx)
                && matchesSlot(mPrevious, prevIdx)
                && matchesSlot(mPreviousSecondary, prevSecIdx)
                && matchesSlot(mNext, nextIdx)
                && matchesSlot(mNextSecondary, nextSecIdx)) {
            return;
        }
        mPendingPairRebind = false;

        mSlotScratch[0] = mCurrent;
        mSlotScratch[1] = mCurrentSecondary;
        mSlotScratch[2] = mPrevious;
        mSlotScratch[3] = mPreviousSecondary;
        mSlotScratch[4] = mNext;
        mSlotScratch[5] = mNextSecondary;

        mCurrent = claimMatchingPage(currIdx);
        mCurrentSecondary = claimMatchingPage(currSecIdx);
        mPrevious = claimMatchingPage(prevIdx);
        mPreviousSecondary = claimMatchingPage(prevSecIdx);
        mNext = claimMatchingPage(nextIdx);
        mNextSecondary = claimMatchingPage(nextSecIdx);

        // Release obsolete slots back to the pool before obtaining new replacements.
        for (int i = 0; i < mSlotScratch.length; i++) {
            GalleryPageView obsolete = mSlotScratch[i];
            if (obsolete != null) {
                mSlotScratch[i] = null;
                removePage(obsolete);
            }
        }

        mCurrent = bindIfMissing(galleryView, adapter, mCurrent, currIdx, true);
        mCurrentSecondary = bindIfMissing(galleryView, adapter, mCurrentSecondary, currSecIdx, true);
        mPrevious = bindIfMissing(galleryView, adapter, mPrevious, prevIdx, false);
        mPreviousSecondary = bindIfMissing(galleryView, adapter, mPreviousSecondary, prevSecIdx, false);
        mNext = bindIfMissing(galleryView, adapter, mNext, nextIdx, false);
        mNextSecondary = bindIfMissing(galleryView, adapter, mNextSecondary, nextSecIdx, false);
    }

    @Override
    public void onFill() {
        GalleryView.Adapter adapter = mAdapter;
        GalleryView galleryView = mGalleryView;
        AssertUtils.assertNotNull("The PagerLayoutManager is not attached", adapter);

        int width = galleryView.getWidth();
        int height = galleryView.getHeight();
        int size = adapter.size();

        if (size == 0) { // Get empty, show error text
            String errorStr = galleryView.getEmptyStr();
            removeProgress();
            removeAllPages();
            if (mErrorView == null) {
                mErrorView = galleryView.obtainErrorView();
                galleryView.addComponent(mErrorView);
            }
            if (!errorStr.equals(mErrorStr)) {
                mErrorStr = errorStr;
                galleryView.bindErrorView(mErrorView, errorStr);
            }
            placeCenter(mErrorView);
            return;
        }

        removeProgress();
        removeErrorView();

        int index = mIndex;
        if (index < 0) {
            index = 0;
        } else if (index >= size) {
            index = size - 1;
        }
        if (mIndex != index) {
            mIndex = index;
            removeAllPages();
        }

        int widthSpec = GLView.MeasureSpec.makeMeasureSpec(width, GLView.MeasureSpec.EXACTLY);
        int heightSpec = GLView.MeasureSpec.makeMeasureSpec(height, GLView.MeasureSpec.EXACTLY);
        boolean isRTL = mMode == MODE_RIGHT_TO_LEFT;

        if (mDoublePageMode) {
            index = getPairStart(index);
            mIndex = index;

            int currPairSize = getPairSize(index);
            int currSecIdx = currPairSize > 1 ? index + 1 : GalleryPageView.INVALID_INDEX;

            int prevIdx = index > 0 ? getPairStart(index - 1) : GalleryPageView.INVALID_INDEX;
            int prevSecIdx = (prevIdx != GalleryPageView.INVALID_INDEX && getPairSize(prevIdx) > 1)
                    ? prevIdx + 1 : GalleryPageView.INVALID_INDEX;

            int nextIndex = index + currPairSize;
            int nextIdx = nextIndex < size ? nextIndex : GalleryPageView.INVALID_INDEX;
            int nextSecIdx = (nextIdx != GalleryPageView.INVALID_INDEX && getPairSize(nextIdx) > 1)
                    ? nextIdx + 1 : GalleryPageView.INVALID_INDEX;

            reconcileDoublePageSlots(
                    galleryView, adapter,
                    index, currSecIdx,
                    prevIdx, prevSecIdx,
                    nextIdx, nextSecIdx);

            // Set page info positions to avoid overlap
            if (mCurrent != null)
                mCurrent.setPagePosition(getPairSize(index) > 1 ? (isRTL ? 2 : 1) : 0);
            if (mCurrentSecondary != null)
                mCurrentSecondary.setPagePosition(isRTL ? 1 : 2);

            if (mPrevious != null) {
                int prevIndex = getPairStart(index - 1);
                mPrevious.setPagePosition(getPairSize(prevIndex) > 1 ? (isRTL ? 2 : 1) : 0);
            }
            if (mPreviousSecondary != null)
                mPreviousSecondary.setPagePosition(isRTL ? 1 : 2);

            if (mNext != null) {
                mNext.setPagePosition(getPairSize(nextIndex) > 1 ? (isRTL ? 2 : 1) : 0);
            }
            if (mNextSecondary != null)
                mNextSecondary.setPagePosition(isRTL ? 1 : 2);

            // Layout!
            GalleryPageView leftPage = getLeftPage();
            GalleryPageView rightPage = getRightPage();
            int min = rightPage == null ? 0 : -width - mInterval + 1;
            int max = leftPage == null ? 0 : width + mInterval - 1;
            mOffset = MathUtils.clamp(mOffset, min, max);
            int offset = mOffset;

            // Current (Double Page Unified)
            if (mCurrent != null) {
                // We layout both views to FULL SCREEN
                layoutPage(mCurrent, widthSpec, heightSpec, offset, offset + width, height);
                if (mCurrentSecondary != null) {
                    layoutPage(mCurrentSecondary, widthSpec, heightSpec, offset, offset + width, height);
                }
                // Apply Unified Layout
                updateDoublePageLayout();
            }

            // Neighbors - use unified seamless layout
            int prevOffset = isRTL ? offset + width + mInterval : offset - width - mInterval;
            int nextOffset = isRTL ? offset - width - mInterval : offset + width + mInterval;

            // Previous
            if (mPrevious != null) {
                layoutPage(mPrevious, widthSpec, heightSpec, prevOffset, prevOffset + width, height);
                if (mPreviousSecondary != null) {
                    layoutPage(mPreviousSecondary, widthSpec, heightSpec, prevOffset, prevOffset + width, height);
                }
                applyUnifiedLayoutToPagePair(mPrevious, mPreviousSecondary, isRTL);
            }

            // Next
            if (mNext != null) {
                layoutPage(mNext, widthSpec, heightSpec, nextOffset, nextOffset + width, height);
                if (mNextSecondary != null) {
                    layoutPage(mNextSecondary, widthSpec, heightSpec, nextOffset, nextOffset + width, height);
                }
                applyUnifiedLayoutToPagePair(mNext, mNextSecondary, isRTL);
            }

        } else {
            // Single Page Mode
            mPendingPairRebind = false;
            if (mPreviousSecondary != null) {
                removePage(mPreviousSecondary);
                mPreviousSecondary = null;
            }
            if (mCurrentSecondary != null) {
                removePage(mCurrentSecondary);
                mCurrentSecondary = null;
            }
            if (mNextSecondary != null) {
                removePage(mNextSecondary);
                mNextSecondary = null;
            }

            if (mCurrent == null) {
                mCurrent = obtainPage();
                galleryView.addComponent(mCurrent);
                adapter.bind(mCurrent, index, true);
            }
            if (mPrevious == null && index > 0) {
                mPrevious = obtainPage();
                galleryView.addComponent(mPrevious);
                adapter.bind(mPrevious, index - 1, false);
            } else if (mPrevious != null && index == 0) {
                removePage(mPrevious);
                mPrevious = null;
            }
            if (mNext == null && index < size - 1) {
                mNext = obtainPage();
                galleryView.addComponent(mNext);
                adapter.bind(mNext, index + 1, false);
            } else if (mNext != null && index == size - 1) {
                removePage(mNext);
                mNext = null;
            }

            GalleryPageView leftPage = getLeftPage();
            GalleryPageView rightPage = getRightPage();
            int min = rightPage == null ? 0 : -width - mInterval + 1;
            int max = leftPage == null ? 0 : width + mInterval - 1;
            mOffset = MathUtils.clamp(mOffset, min, max);
            int offset = mOffset;

            if (mCurrent != null) {
                mCurrent.setPagePosition(0);
                layoutPage(mCurrent, widthSpec, heightSpec, offset, width + offset, height);
            }
            if (leftPage != null) {
                leftPage.setPagePosition(0);
                layoutPage(leftPage, widthSpec, heightSpec, -mInterval - width + offset, -mInterval + offset,
                        height);
            }
            if (rightPage != null) {
                rightPage.setPagePosition(0);
                layoutPage(rightPage, widthSpec, heightSpec, width + mInterval + offset,
                        width + mInterval + width + offset, height);
            }
        }
    }

    @Override
    public void onDown() {
        mStopAnimationFinger = cancelAllAnimations();
    }

    @Override
    public void onUp() {
        if (mCurrent == null) {
            return;
        }

        // Scroll
        if (mOffset != 0) {
            int width = mGalleryView.getWidth();
            int dx;
            if (mOffset >= mInterval && getLeftPage() != null) {
                dx = mOffset - width - mInterval;
            } else if (mOffset <= -mInterval && getRightPage() != null) {
                dx = mOffset + width + mInterval;
            } else {
                dx = mOffset;
            }
            final float pageDelta = 7 * (float) Math.abs(mOffset) / (width + mInterval);
            int duration = (int) ((pageDelta + 1) * 100);
            mSmoothScroller.startSmoothScroll(dx, duration);
        }
    }

    // Helper to find page under point since getIndexUnder returns index
    private GalleryPageView findPageUnder(float x, float y) {
        int index = getIndexUnder(x, y);
        return findPageByIndex(index);
    }

    private void pagePrevious() {
        if (mIndex <= 0) {
            return;
        }

        if (mDoublePageMode) {
            mPairMatrix.reset();
            mScaleValue = 1.0f;
            int jump = getPairSize(getPairStart(mIndex - 1));
            mIndex -= jump;
            if (mIndex < 0) {
                mIndex = 0;
            }
            mRequestedIndex = mIndex;

            if (mNextSecondary != null) {
                removePage(mNextSecondary);
            }
            if (mNext != null) {
                removePage(mNext);
            }
            mNext = mCurrent;
            mNextSecondary = mCurrentSecondary;

            mCurrent = mPrevious;
            mCurrentSecondary = mPreviousSecondary;

            mPrevious = null;
            mPreviousSecondary = null;

            if (mIndex > 0) {
                // Determine previous pair
                int prevIndex = getPairStart(mIndex - 1);
                if (prevIndex >= 0) {
                    mPrevious = obtainPage();
                    mGalleryView.addComponent(mPrevious);
                    mAdapter.bind(mPrevious, prevIndex, false);

                    if (getPairSize(prevIndex) > 1) {
                        mPreviousSecondary = obtainPage();
                        mGalleryView.addComponent(mPreviousSecondary);
                        mAdapter.bind(mPreviousSecondary, prevIndex + 1, false);
                    }
                }
            }
        } else {
            mIndex--;
            mRequestedIndex = mIndex;

            if (mNext != null) {
                removePage(mNext);
            }
            mNext = mCurrent;
            mCurrent = mPrevious;
            mPrevious = null;

            if (mIndex > 0) {
                mPrevious = obtainPage();
                mGalleryView.addComponent(mPrevious);
                mAdapter.bind(mPrevious, mIndex - 1, false);
            }
        }
    }

    private void pageNext() {
        GalleryView.Adapter adapter = mAdapter;
        int size = adapter.size();
        if (mIndex >= size - 1) {
            return;
        }

        if (mDoublePageMode) {
            mPairMatrix.reset();
            mScaleValue = 1.0f;
            int jump = getPairSize(mIndex);
            mIndex += jump;
            if (mIndex >= size) {
                mIndex = getPairStart(size - 1);
            }
            mRequestedIndex = mIndex;

            // Check if we actually advanced?
            // To simplify: Just Re-Fill if logic is complex.
            // But let's support shifting for animation.

            if (mPrevious != null) {
                removePage(mPrevious);
            }
            if (mPreviousSecondary != null) {
                removePage(mPreviousSecondary);
            }

            mPrevious = mCurrent;
            mPreviousSecondary = mCurrentSecondary;

            mCurrent = mNext;
            mCurrentSecondary = mNextSecondary;
            mNext = null;
            mNextSecondary = null;

            if (mIndex + getPairSize(mIndex) < size) {
                int nextIndex = mIndex + getPairSize(mIndex);
                mNext = obtainPage();
                mGalleryView.addComponent(mNext);
                adapter.bind(mNext, nextIndex, false);

                if (nextIndex + 1 < size && getPairSize(nextIndex) > 1) {
                    mNextSecondary = obtainPage();
                    mGalleryView.addComponent(mNextSecondary);
                    adapter.bind(mNextSecondary, nextIndex + 1, false);
                }
            }
        } else {
            mIndex++;
            mRequestedIndex = mIndex;

            if (mPrevious != null) {
                removePage(mPrevious);
            }
            mPrevious = mCurrent;
            mCurrent = mNext;
            mNext = null;

            if (mIndex < size - 1) {
                mNext = obtainPage();
                mGalleryView.addComponent(mNext);
                adapter.bind(mNext, mIndex + 1, false);
            }
        }
    }

    private void pageLeft() {
        if (mMode == MODE_LEFT_TO_RIGHT) {
            pagePrevious();
        } else {
            pageNext();
        }
    }

    private void pageRight() {
        if (mMode == MODE_LEFT_TO_RIGHT) {
            pageNext();
        } else {
            pagePrevious();
        }
    }

    private int scrollBetweenPages(int dx) {
        GalleryPageView leftPage = getLeftPage();
        GalleryPageView rightPage = getRightPage();
        int width = mGalleryView.getWidth();

        int remain;
        if (dx < 0) { // Try to show left
            int limit;
            if (leftPage == null) {
                limit = 0;
            } else {
                limit = width + mInterval;
            }

            if (dx > mOffset - limit) {
                remain = 0;
                mOffset -= dx;
            } else {
                // Go to left page if left page not null
                if (leftPage != null) {
                    pageLeft();
                }
                remain = dx + limit - mOffset;
                mOffset = 0;
            }
        } else { // Try to show right
            int limit;
            if (rightPage == null) {
                limit = 0;
            } else {
                limit = -width - mInterval;
            }

            if (dx < mOffset - limit) {
                remain = 0;
                mOffset -= dx;
            } else {
                // Go to right page if right page not null
                if (rightPage != null) {
                    pageRight();
                }
                remain = dx + limit - mOffset;
                mOffset = 0;
            }
        }

        return remain;
    }

    public void scrollInternal(float dx, float dy) {
        if (mCurrent == null) {
            return;
        }

        boolean needFill = false;
        boolean canImageScroll = true;
        int remainX = (int) dx;
        int remainY = (int) dy;

        if (mGalleryView.isFirstScroll()) {
            mCanScrollBetweenPages = Math.abs(dx) > Math.abs(dy) * 1.5;
        }

        while (remainX != 0 || remainY != 0) {
            if (mOffset == 0 && canImageScroll) {
                if (mDoublePageMode) {
                    // Unified Double Page Scroll
                    float dxF = remainX;
                    float dyF = remainY;
                    mPairMatrix.postTranslate(-dxF, -dyF);

                    // Calc Union Rect
                    android.graphics.RectF union = mTempRectF;
                    mPairMatrix.mapRect(mDstRectPrimary, mBaseRectPrimary);
                    union.set(mDstRectPrimary);
                    // Check if secondary has valid base rect (width > 0)
                    if (mBaseRectSecondary.width() > 0) {
                        mPairMatrix.mapRect(mDstRectSecondary, mBaseRectSecondary);
                        union.union(mDstRectSecondary);
                    }

                    int width = mGalleryView.getWidth();
                    int height = mGalleryView.getHeight();

                    // Fix X
                    float fixX = 0;
                    if (union.width() > width) {
                        if (union.left > 0)
                            fixX = -union.left;
                        else if (union.right < width)
                            fixX = width - union.right;
                    } else {
                        // Center
                        float cx = (width - union.width()) / 2f;
                        fixX = cx - union.left;
                    }

                    // Fix Y
                    float fixY = 0;
                    if (union.height() > height) {
                        if (union.top > 0)
                            fixY = -union.top;
                        else if (union.bottom < height)
                            fixY = height - union.bottom;
                    } else {
                        // Center
                        float cy = (height - union.height()) / 2f;
                        fixY = cy - union.top;
                    }

                    if (fixX != 0 || fixY != 0) {
                        mPairMatrix.postTranslate(fixX, fixY);
                    }

                    if (dxF != 0 || dyF != 0 || fixX != 0 || fixY != 0) {
                        updateDoublePageLayout();
                    }

                    // If content fits screen, centering fix undoes the scroll — remain stays unchanged for page-turn detection.
                    // If content overflows, we consumed all except the clamping correction.
                    if (union.width() > width) {
                        remainX = (int) fixX;
                    }
                    remainY = union.height() > height ? (int) fixY : 0;

                } else {
                    ImageView image = mCurrent.getImageView();
                    // Single page mode might still need remainX update?
                    // Actually ImageView.scroll(int, int, int[]) updates mScrollRemain.
                    // Let's use a local array instead of field to be safe if it's really needed.
                    int[] remain = new int[2];
                    image.scroll(remainX, remainY, remain);
                    remainX = remain[0];
                    remainY = remain[1];
                }
                canImageScroll = false;
            } else if (remainX == 0 ||
                    (getLeftPage() == null && mOffset == 0 && remainX < 0) ||
                    (getRightPage() == null && mOffset == 0 && remainX > 0)) {
                // On edge
                remainX = 0;
                remainY = 0;
            } else if (mCanScrollBetweenPages) {
                remainX = scrollBetweenPages(remainX);
                canImageScroll = true;
                needFill = true;
            } else {
                remainX = 0;
                remainY = 0;
            }
        }

        if (needFill) {
            mGalleryView.requestFill();
        }
    }

    @Override
    public void onScroll(float dx, float dy, float totalX, float totalY, float x, float y) {
        scrollInternal(dx, dy);
    }

    @Override
    public void onFling(float velocityX, float velocityY) {
        if (mCurrent == null || mOffset != 0 || !mCurrent.getImageView().isLoaded() ||
                !mCurrent.getImageView().canFling()) {
            return;
        }

        if (mDoublePageMode) {
            // Use already-computed destination rects for fling limits
            android.graphics.RectF union = mTempRectF;
            union.set(mDstRectPrimary);
            if (mDstRectSecondary.width() > 0) {
                union.union(mDstRectSecondary);
            }

            int width = mGalleryView.getWidth();
            int height = mGalleryView.getHeight();

            // Limits for TRANSLATION change
            // dx+ moves content right (swipe right), dx- moves content left (swipe left)
            // scrollInternal(dx, dy) uses postTranslate(-dx, -dy)
            // So to move content right, we pass negative dx to scrollInternal.
            // PageFling.onCalculate uses -offsetX.

            int minX = 0, maxX = 0, minY = 0, maxY = 0;
            if (union.width() > width) {
                minX = (int) (width - union.right);
                maxX = (int) (-union.left);
            }
            if (union.height() > height) {
                minY = (int) (height - union.bottom);
                maxY = (int) (-union.top);
            }

            if (minX == 0 && maxX == 0 && minY == 0 && maxY == 0) {
                return;
            }

            mPageFling.startFling((int) velocityX, minX, maxX, (int) velocityY, minY, maxY);
            return;
        }

        ImageView image = mCurrent.getImageView();
        mPageFling.startFling((int) velocityX, image.getMinDx(), image.getMaxDx(),
                (int) velocityY, image.getMinDy(), image.getMaxDy());
    }

    @Override
    public boolean canScale() {
        return mCurrent != null && mOffset == 0 && mCurrent.getImageView().isLoaded();
    }

    @Override
    public void onScale(float focusX, float focusY, float scale) {
        if (mDoublePageMode) {
            mPairMatrix.postScale(scale, scale, focusX, focusY);
            updateDoublePageLayout();
            float[] values = mMatrixValues;
            mPairMatrix.getValues(values);
            mScaleValue = values[android.graphics.Matrix.MSCALE_X];
            return;
        }

        GalleryPageView page = findPageUnder(focusX, focusY);
        if (page == null || !page.getImageView().isLoaded()) {
            // Fallback to mCurrent if focused page is invalid/null to avoid crash
            if (mCurrent == null || !mCurrent.getImageView().isLoaded())
                return;
            page = mCurrent;
        }

        page.getImageView().scale(focusX, focusY, scale);
        mScaleValue = page.getImageView().getScale();
    }

    @Override
    public boolean onUpdateAnimation(long time) {
        boolean invalidate = mSmoothScroller.calculate(time);
        invalidate |= mPageFling.calculate(time);
        invalidate |= mSmoothScaler.calculate(time);
        if (invalidate) {
            mGalleryView.requestFill();
        }
        return invalidate;
    }

    @Override
    public void onDataChanged() {
        AssertUtils.assertNotNull("The PagerLayoutManager is not attached", mAdapter);

        // Cancel all animations
        cancelAllAnimations();
        // Remove all views
        removeProgress();
        removeErrorView();
        removeAllPages();
        mDetectedSpreads.clear();
        // Reset parameters
        resetParameters();
        mGalleryView.requestFill();
    }

    @Override
    public void onPageLeft() {
        GalleryView.Adapter adapter = mAdapter;
        if (adapter == null || adapter.size() <= 0 || mCurrent == null) {
            return;
        }

        int index;
        if (mMode == MODE_LEFT_TO_RIGHT) {
            index = mDoublePageMode ? getPairStart(mIndex - 1) : mIndex - 1;
        } else {
            index = mDoublePageMode ? mIndex + getPairSize(mIndex) : mIndex + 1;
        }

        if (index >= 0 && index < mAdapter.size()) {
            setCurrentIndex(index);
        }
    }

    @Override
    public void onPageRight() {
        GalleryView.Adapter adapter = mAdapter;
        if (adapter == null || adapter.size() <= 0 || mCurrent == null) {
            return;
        }

        int index;
        if (mMode == MODE_LEFT_TO_RIGHT) {
            index = mDoublePageMode ? mIndex + getPairSize(mIndex) : mIndex + 1;
        } else {
            index = mDoublePageMode ? getPairStart(mIndex - 1) : mIndex - 1;
        }

        if (index >= 0 && index < mAdapter.size()) {
            setCurrentIndex(index);
        }
    }

    @Override
    public boolean isTapOrPressDisable() {
        return mStopAnimationFinger;
    }

    @Override
    public GalleryPageView findPageByIndex(int index) {
        if (mCurrent != null && mCurrent.getIndex() == index) {
            return mCurrent;
        }
        if (mPrevious != null && mPrevious.getIndex() == index) {
            return mPrevious;
        }
        if (mNext != null && mNext.getIndex() == index) {
            return mNext;
        }
        if (mCurrentSecondary != null && mCurrentSecondary.getIndex() == index) {
            return mCurrentSecondary;
        }
        if (mPreviousSecondary != null && mPreviousSecondary.getIndex() == index) {
            return mPreviousSecondary;
        }
        if (mNextSecondary != null && mNextSecondary.getIndex() == index) {
            return mNextSecondary;
        }
        return null;
    }

    @Override
    public int getCurrentIndex() {
        if (mCurrent != null) {
            return mCurrent.getIndex();
        } else {
            return GalleryPageView.INVALID_INDEX;
        }
    }

    @Override
    public void syncPageWindow() {
        if (mAdapter == null || mCurrent == null) {
            return;
        }
        int anchor = mCurrent.getIndex();
        if (anchor == GalleryPageView.INVALID_INDEX) {
            return;
        }
        mVisiblePageSet.clear();
        mAdjacentPageSet.clear();
        addValidPageIndex(mVisiblePageSet, mCurrent);
        addValidPageIndex(mVisiblePageSet, mCurrentSecondary);
        addValidPageIndex(mAdjacentPageSet, mPrevious);
        addValidPageIndex(mAdjacentPageSet, mPreviousSecondary);
        addValidPageIndex(mAdjacentPageSet, mNext);
        addValidPageIndex(mAdjacentPageSet, mNextSecondary);

        if (anchor != mLastWindowAnchor ||
                !mVisiblePageSet.equals(mLastVisiblePageSet) ||
                !mAdjacentPageSet.equals(mLastAdjacentPageSet)) {
            mLastWindowAnchor = anchor;
            mLastVisiblePageSet.clear();
            mLastVisiblePageSet.addAll(mVisiblePageSet);
            mLastAdjacentPageSet.clear();
            mLastAdjacentPageSet.addAll(mAdjacentPageSet);
            mAdapter.updatePageWindow(anchor, mVisiblePageSet, mAdjacentPageSet);
        }
    }

    private static void addValidPageIndex(Set<Integer> target, GalleryPageView page) {
        if (page != null) {
            int idx = page.getIndex();
            if (idx != GalleryPageView.INVALID_INDEX) {
                target.add(idx);
            }
        }
    }

    @Override
    public void setCurrentIndex(int index) {
        GalleryView galleryView = mGalleryView;
        int size = mAdapter.size();
        if (size <= 0) {
            return;
        }
        if (index < 0 || index >= size) {
            return;
        }
        mRequestedIndex = index;

        if (!mDoublePageMode && index == mIndex) {
            return;
        }

        if (mDoublePageMode) {
            mPairMatrix.reset();
            mScaleValue = 1.0f;
            // Align to start of pair
            index = getPairStart(index);
        }

        if (index == mIndex)
            return;

        boolean isConnectedJump;
        if (mDoublePageMode) {
            isConnectedJump = (index == mIndex + getPairSize(mIndex)
                    || (mIndex > 0 && index == getPairStart(mIndex - 1)));
        } else {
            isConnectedJump = (index == mIndex - 1 || index == mIndex + 1);
        }

        cancelAllAnimations();
        resetParameters();

        if (isConnectedJump && mCurrent != null) {
            if (index < mIndex) {
                pagePrevious();
            } else {
                pageNext();
            }
        } else {
            mIndex = index;
            removeProgress();
            removeErrorView();
            removeAllPages();
        }
        galleryView.requestFill();
    }

    @Override
    public int getIndexUnder(float x, float y) {
        if (mDoublePageMode) {
            if (mCurrent == null) {
                return GalleryPageView.INVALID_INDEX;
            }
            boolean primaryVisible = mCurrent.getVisibility() == GLView.VISIBLE
                    && mCurrent.getIndex() != GalleryPageView.INVALID_INDEX;
            boolean secondaryVisible = mCurrentSecondary != null
                    && mCurrentSecondary.getVisibility() == GLView.VISIBLE
                    && mCurrentSecondary.getIndex() != GalleryPageView.INVALID_INDEX;
            boolean primaryLoaded = primaryVisible
                    && mCurrent.isLoaded()
                    && mCurrent.getImageView().isLoaded();
            boolean secondaryLoaded = secondaryVisible
                    && mCurrentSecondary.isLoaded()
                    && mCurrentSecondary.getImageView().isLoaded();

            // 1. Exact hit on loading/error/ad-blocked info overlay first (rendered on top when paired)
            if (primaryVisible && !mCurrent.isLoaded()) {
                Rect b = mCurrent.bounds();
                if (mCurrent.isUnderInfo(x - b.left, y - b.top)) {
                    return mCurrent.getIndex();
                }
            }
            if (secondaryVisible && !mCurrentSecondary.isLoaded()) {
                Rect b = mCurrentSecondary.bounds();
                if (mCurrentSecondary.isUnderInfo(x - b.left, y - b.top)) {
                    return mCurrentSecondary.getIndex();
                }
            }

            // 2. Exact hit on loaded page images
            if (primaryLoaded && mDstRectPrimary.contains(x, y)) {
                return mCurrent.getIndex();
            }
            if (secondaryLoaded && mDstRectSecondary.contains(x, y)) {
                return mCurrentSecondary.getIndex();
            }

            // 3. Fallback to visible page bounds (handles unloaded/blocked halves, letterboxing, and gap)
            int intX = (int) x;
            int intY = (int) y;
            if (primaryVisible && !secondaryVisible) {
                if (mCurrent.bounds().contains(intX, intY)) {
                    return mCurrent.getIndex();
                }
            } else if (!primaryVisible && secondaryVisible) {
                if (mCurrentSecondary.bounds().contains(intX, intY)) {
                    return mCurrentSecondary.getIndex();
                }
            } else if (primaryVisible) {
                Rect b = mCurrent.bounds();
                if (b.contains(intX, intY)) {
                    boolean isRTL = mMode == MODE_RIGHT_TO_LEFT;
                    float splitX;
                    if (primaryLoaded && secondaryLoaded
                            && !mDstRectPrimary.isEmpty() && !mDstRectSecondary.isEmpty()) {
                        splitX = isRTL
                                ? (mDstRectSecondary.right + mDstRectPrimary.left) / 2f
                                : (mDstRectPrimary.right + mDstRectSecondary.left) / 2f;
                    } else {
                        splitX = (b.left + b.right) / 2f;
                    }
                    boolean isLeftHalf = x < splitX;
                    return (isRTL ? !isLeftHalf : isLeftHalf)
                            ? mCurrent.getIndex()
                            : mCurrentSecondary.getIndex();
                }
            }
            return GalleryPageView.INVALID_INDEX;
        }

        int intX = (int) x;
        int intY = (int) y;
        if (mCurrent != null && mCurrent.bounds().contains(intX, intY)) {
            return mCurrent.getIndex();
        } else if (mPrevious != null && mPrevious.bounds().contains(intX, intY)) {
            return mPrevious.getIndex();
        } else if (mNext != null && mNext.bounds().contains(intX, intY)) {
            return mNext.getIndex();
        } else {
            return GalleryPageView.INVALID_INDEX;
        }
    }

    public void onDoubleTapConfirmed(float x, float y) {
        if (mDoublePageMode) {
            float[] values = mMatrixValues;
            mPairMatrix.getValues(values);
            float currentScale = values[android.graphics.Matrix.MSCALE_X];

            // Guard: base rects must be calculated
            if (mBaseRectPrimary.isEmpty()) {
                return;
            }

            // Build scale levels matching single-page behavior:
            // [1.0, fitWidth, fitHeight, max(fitW,fitH)*2]
            int width = mGalleryView.getWidth();
            int height = mGalleryView.getHeight();
            float totalW = mBaseRectPrimary.width() + mBaseRectSecondary.width();
            float totalH = mBaseRectPrimary.height();
            float fitW = totalW > 0 ? (float) width / totalW : 1.0f;
            float fitH = totalH > 0 ? (float) height / totalH : 1.0f;
            float maxFit = Math.max(fitW, fitH);
            // Snap fit values near 1.0 (gap rounding can produce 0.98 etc.)
            if (Math.abs(fitW - 1.0f) < 0.05f) fitW = 1.0f;
            if (Math.abs(fitH - 1.0f) < 0.05f) fitH = 1.0f;
            maxFit = Math.max(fitW, fitH);

            float[] raw = new float[] {
                    MathUtils.clamp(1.0f, SCALE_MIN, SCALE_MAX),
                    MathUtils.clamp(fitW, SCALE_MIN, SCALE_MAX),
                    MathUtils.clamp(fitH, SCALE_MIN, SCALE_MAX),
                    MathUtils.clamp(maxFit * 2, SCALE_MIN, SCALE_MAX)
            };
            Arrays.sort(raw);
            // Deduplicate near-identical values
            int count = 1;
            for (int i = 1; i < 4; i++) {
                if (raw[i] - raw[count - 1] > 0.01f) {
                    raw[count++] = raw[i];
                }
            }
            float[] scales = Arrays.copyOf(raw, count);

            // Find next scale level (same logic as single-page)
            float endScale = scales[0];
            for (float value : scales) {
                if (currentScale < value - 0.01f) {
                    endScale = value;
                    break;
                }
            }

            if (Math.abs(endScale - currentScale) < 0.01f) {
                return;
            }

            mSmoothScaler.startSmoothScaler(x, y, currentScale, endScale,
                    0, 0, 0, 0, 300, null);
            return;
        }

        int index = getIndexUnder(x, y);
        GalleryPageView page = findPageByIndex(index);

        if (page == null || !page.getImageView().isLoaded()) {
            return;
        }

        float[] scales = new float[4];
        ImageView image = page.getImageView();
        image.getScaleDefault(scales);
        float scale = image.getScale();
        float endScale = scales[0];
        for (float value : scales) {
            if (scale < value - 0.01f) {
                endScale = value;
                break;
            }
        }

        mSmoothScaler.startSmoothScaler(x, y, scale, endScale, 0, 0, 0, 0, 300, page);
    }

    @Override
    int getInternalCurrentIndex() {
        int currentIndex = getCurrentIndex();
        if (currentIndex == GalleryPageView.INVALID_INDEX) {
            currentIndex = mIndex;
        }
        return currentIndex;
    }

    @IntDef({ MODE_LEFT_TO_RIGHT, MODE_RIGHT_TO_LEFT })
    @Retention(RetentionPolicy.SOURCE)
    private @interface Mode {
    }

    private class SmoothScroller extends Animation {
        private int mDx;
        private int mLastX;

        public SmoothScroller() {
            setInterpolator(SMOOTH_SCROLLER_INTERPOLATOR);
        }

        public void startSmoothScroll(int dx, int duration) {
            if (mDisablePageAnimation) {
                int offsetX = dx;
                while (offsetX != 0) {
                    int oldOffsetX = offsetX;
                    offsetX = scrollBetweenPages(offsetX);
                    if (offsetX == oldOffsetX) {
                        break;
                    }
                }
                mGalleryView.invalidate();
                return;
            }
            mDx = dx;
            mLastX = 0;
            setDuration(duration);
            start();
            mGalleryView.invalidate();
        }

        @Override
        protected void onCalculate(float progress) {
            int x = (int) (mDx * progress);
            int offsetX = x - mLastX;
            while (offsetX != 0) {
                int oldOffsetX = offsetX;
                offsetX = scrollBetweenPages(offsetX);
                // Avoid loop infinitely
                if (offsetX == oldOffsetX) {
                    break;
                } else {
                    mGalleryView.requestFill();
                }
            }
            mLastX = x;
        }
    }

    private class PageFling extends Fling {
        private int mDx;
        private int mDy;
        private int mLastX;
        private int mLastY;

        public PageFling(Context context) {
            super(context);
        }

        public void startFling(int velocityX, int minX, int maxX,
                int velocityY, int minY, int maxY) {
            mDx = (int) (getSplineFlingDistance(velocityX) * Math.signum(velocityX));
            mDy = (int) (getSplineFlingDistance(velocityY) * Math.signum(velocityY));
            mLastX = 0;
            mLastY = 0;
            int durationX = getSplineFlingDuration(velocityX);
            int durationY = getSplineFlingDuration(velocityY);

            if (mDx < minX) {
                durationX = adjustDuration(mDx, minX, durationX);
                mDx = minX;
            }
            if (mDx > maxX) {
                durationX = adjustDuration(mDx, maxX, durationX);
                mDx = maxX;
            }
            if (mDy < minY) {
                durationY = adjustDuration(mDy, minY, durationY);
                mDy = minY;
            }
            if (mDy > maxY) {
                durationY = adjustDuration(mDy, maxY, durationY);
                mDy = maxY;
            }

            if (mDx == 0 && mDy == 0) {
                return;
            }

            setDuration(Math.max(durationX, durationY));
            start();
            mGalleryView.invalidate();
        }

        @Override
        protected void onCalculate(float progress) {
            int x = (int) (mDx * progress);
            int y = (int) (mDy * progress);
            int offsetX = x - mLastX;
            int offsetY = y - mLastY;
            if (offsetX != 0 || offsetY != 0) {
                if (mDoublePageMode) {
                    scrollInternal(-offsetX, -offsetY);
                } else if (mCurrent != null) {
                    int[] remain = new int[2];
                    mCurrent.getImageView().scroll(-offsetX, -offsetY, remain);
                }
            }
            mLastX = x;
            mLastY = y;
        }
    }

    private class SmoothScaler extends Animation {
        private float mFocusX;
        private float mFocusY;
        private float mStartScale;
        private float mEndScale;
        private float mStartTx;
        private float mEndTx;
        private float mStartTy;
        private float mEndTy;
        private float mLastScale;
        private GalleryPageView mTarget;

        public SmoothScaler() {
            setInterpolator(AnimationUtils.FAST_SLOW_INTERPOLATOR);
        }

        public void startSmoothScaler(float focusX, float focusY,
                float startScale, float endScale, float startTx, float endTx, float startTy, float endTy, int duration,
                GalleryPageView target) {
            mFocusX = focusX;
            mFocusY = focusY;
            mStartScale = startScale;
            mEndScale = endScale;
            mStartTx = startTx;
            mEndTx = endTx;
            mStartTy = startTy;
            mEndTy = endTy;
            mLastScale = startScale;
            // Target is optional for Double Page Mode
            mTarget = target;
            setDuration(duration);
            start();
            mGalleryView.invalidate();
        }

        @Override
        protected void onCalculate(float progress) {
            float scale = MathUtils.lerp(mStartScale, mEndScale, progress);

            if (mDoublePageMode) {
                float dScale = scale / mLastScale;
                mPairMatrix.postScale(dScale, dScale, mFocusX, mFocusY);
                clampDoublePageMatrix();
                updateDoublePageLayout();
                mLastScale = scale;
                mScaleValue = scale;
                return;
            }

            if (mTarget == null) {
                return;
            }

            mTarget.getImageView().scale(mFocusX, mFocusY, scale / mLastScale);
            mLastScale = scale;
            mScaleValue = scale;
        }
    }
}
