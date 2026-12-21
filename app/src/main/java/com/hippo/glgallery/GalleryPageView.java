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

import com.hippo.glview.glrenderer.BasicTexture;
import com.hippo.glview.glrenderer.Texture;
import com.hippo.glview.image.GLImageMovableTextView;
import com.hippo.glview.image.ImageMovableTextTexture;
import com.hippo.glview.image.ImageTexture;
import com.hippo.glview.view.Gravity;
import com.hippo.glview.widget.GLFrameLayout;
import com.hippo.glview.widget.GLLinearLayout;
import com.hippo.glview.widget.GLProgressView;
import com.hippo.glview.widget.GLTextureView;

import java.util.ArrayList;
import java.util.List;

public class GalleryPageView extends GLFrameLayout {
    public static final int INVALID_INDEX = -1;

    public static final float PROGRESS_GONE = -1.0f;
    public static final float PROGRESS_INDETERMINATE = -2.0f;

    private final ImageView mImage;
    private final GLLinearLayout mInfo;
    private final GLImageMovableTextView mPage;
    private final GLTextureView mError;
    private final GLProgressView mProgress;

    private final int mMinHeight;

    public static final int PAGE_STATE_NONE = 0;
    public static final int PAGE_STATE_WAITING = 1;
    public static final int PAGE_STATE_DOWNLOADING = 2;
    public static final int PAGE_STATE_FINISHED = 3;
    public static final int PAGE_STATE_FAILED = 4;

    private int mPageState = PAGE_STATE_NONE;
    private String mCurrentNetworkInfo;
    private float mDownloadPercent;

    private String mErrorText;
    private GalleryView mErrorGalleryView;
    private int mErrorBoundWidth;

    private int mIndex = INVALID_INDEX;
    private final List<OnLoadedListener> mOnLoadedListeners = new ArrayList<>();

    public interface OnLoadedListener {
        void onLoaded(GalleryPageView page);
    }

    public void addOnLoadedListener(OnLoadedListener listener) {
        if (listener != null)
            mOnLoadedListeners.add(listener);
    }

    public void removeOnLoadedListener(OnLoadedListener listener) {
        if (listener != null)
            mOnLoadedListeners.remove(listener);
    }

    private void notifyOnLoaded() {
        for (OnLoadedListener listener : mOnLoadedListeners) {
            listener.onLoaded(this);
        }
    }

    public GalleryPageView(ImageMovableTextTexture pageTextTexture,
            int progressColor, int progressBgColor, int progressSize,
            int minHeight, int infoInterval) {
        // Add image
        mImage = new ImageView();
        GravityLayoutParams glp = new GravityLayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT);
        addComponent(mImage, glp);

        // Add other panel
        mInfo = new GLLinearLayout();
        mInfo.setOrientation(GLLinearLayout.VERTICAL);
        mInfo.setInterval(infoInterval);
        glp = new GravityLayoutParams(LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT);
        glp.gravity = Gravity.CENTER;
        addComponent(mInfo, glp);

        // Add page
        mPage = new GLImageMovableTextView();
        mPage.setTextTexture(pageTextTexture);
        GLLinearLayout.LayoutParams lp = new GLLinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        mInfo.addComponent(mPage, lp);

        // Add error
        mError = new GLTextureView();
        lp = new GLLinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        mInfo.addComponent(mError, lp);

        // Add progress
        mProgress = new GLProgressView();
        mProgress.setBgColor(progressBgColor);
        mProgress.setColor(progressColor);
        mProgress.setMinimumWidth(progressSize);
        mProgress.setMinimumHeight(progressSize);
        lp = new GLLinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        mInfo.addComponent(mProgress, lp);

        mMinHeight = minHeight;
    }

    @Override
    protected int getSuggestedMinimumHeight() {
        // The height of the actual image may be smaller than mPageMinHeight.
        // Set min height as 0 when the image is visible.
        // For PageLayoutManager, min height is useless.
        if (mImage.getVisibility() == VISIBLE) {
            return 0;
        } else {
            return mMinHeight;
        }
    }

    int getIndex() {
        return mIndex;
    }

    void setIndex(int index) {
        mIndex = index;
    }

    public void showImage() {
        mImage.setVisibility(VISIBLE);
        mInfo.setVisibility(GONE);
    }

    public void showInfo() {
        // For image valid rect
        mImage.setVisibility(INVISIBLE);
        mInfo.setVisibility(VISIBLE);
    }

    private void unbindImage() {
        ImageTexture texture = mImage.getImageTexture();
        if (texture != null) {
            mImage.setImageTexture(null);
            texture.recycle();
        }
    }

    public void setImage(ImageTexture imageTexture) {
        unbindImage();
        if (imageTexture != null) {
            mImage.setImageTexture(imageTexture);
            notifyOnLoaded();
        }
    }

    public void setPage(int page) {
        mPage.setVisibility(VISIBLE);
        mPage.setText(Integer.toString(page));
    }

    public void setProgress(float progress) {
        mDownloadPercent = progress;
        if (progress == PROGRESS_GONE) {
            mProgress.setVisibility(GONE);
        } else if (progress == PROGRESS_INDETERMINATE) {
            mProgress.setVisibility(VISIBLE);
            mProgress.setIndeterminate(true);
        } else {
            mProgress.setVisibility(VISIBLE);
            mProgress.setIndeterminate(false);
            mProgress.setProgress(progress);
        }
    }

    private void unbindError() {
        mErrorText = null;
        mErrorGalleryView = null;
        mErrorBoundWidth = 0;
        Texture texture = mError.getTexture();
        if (texture != null) {
            mError.setTexture(null);
            if (texture instanceof BasicTexture) {
                ((BasicTexture) texture).recycle();
            }
        }
    }

    public void setError(String error, GalleryView galleryView) {
        unbindError();
        if (error == null) {
            mError.setVisibility(GONE);
        } else {
            mErrorText = error;
            mErrorGalleryView = galleryView;
            int width = getWidth();
            mErrorBoundWidth = getErrorContainerWidth(width > 0 ? width : galleryView.getWidth());
            mError.setVisibility(VISIBLE);
            galleryView.bindErrorView(mError, error, mErrorBoundWidth);
        }
    }

    public int getPageState() {
        return mPageState;
    }

    public void setPageState(int state) {
        mPageState = state;
    }

    public String getCurrentNetworkInfo() {
        return mCurrentNetworkInfo;
    }

    public float getDownloadPercent() {
        return mDownloadPercent;
    }

    public void setNetworkInfo(String info) {
        mCurrentNetworkInfo = info;
    }

    ImageView getImageView() {
        return mImage;
    }

    boolean isLoaded() {
        return mImage.getVisibility() == VISIBLE;
    }

    boolean isError() {
        return mError.getVisibility() == VISIBLE;
    }

    private int mPagePosition = 0; // 0: Center, 1: Left 1/4, 2: Right 1/4, 3: Left Edge, 4: Right Edge

    int getPagePosition() {
        return mPagePosition;
    }

    public void setPagePosition(int position) {
        if (mPagePosition != position) {
            mPagePosition = position;
            requestLayout();
        }
    }

    private int getErrorContainerWidth(int pageWidth) {
        // In double-page mode the page view is full-width but its info panel is
        // centered in one half, so wrap error text to that half.
        return switch (mPagePosition) {
            case 1, 2 -> pageWidth / 2;
            case 3, 4 -> pageWidth / 4;
            default -> pageWidth;
        };
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (mErrorText != null && mErrorGalleryView != null && mError.getVisibility() == VISIBLE) {
            int specMode = MeasureSpec.getMode(widthSpec);
            int specWidth = MeasureSpec.getSize(widthSpec);
            int errorWidth = getErrorContainerWidth(specWidth);
            if (specMode != MeasureSpec.UNSPECIFIED && errorWidth > 0 && errorWidth != mErrorBoundWidth) {
                mErrorBoundWidth = errorWidth;
                mErrorGalleryView.bindErrorView(mError, mErrorText, errorWidth);
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (mPagePosition != 0) {
            int width = right - left;
            int centerX;
            switch (mPagePosition) {
                case 1 -> centerX = width / 4;
                case 2 -> centerX = width * 3 / 4;
                case 3 -> centerX = width / 8;
                case 4 -> centerX = width * 7 / 8;
                default -> centerX = width / 2;
            }
            int infoWidth = mInfo.getWidth();
            int infoHeight = mInfo.getHeight();
            int centerY = (bottom - top) / 2;
            mInfo.layout(centerX - infoWidth / 2, centerY - infoHeight / 2,
                    centerX + infoWidth / 2, centerY + infoHeight / 2);
        }
    }

    boolean isUnderImage(float x, float y) {
        return mImage.getVisibility() == VISIBLE && mImage.containsRenderedImage(x, y);
    }

    boolean isUnderInfo(float x, float y) {
        return mInfo.bounds().contains((int) x, (int) y);
    }
}
