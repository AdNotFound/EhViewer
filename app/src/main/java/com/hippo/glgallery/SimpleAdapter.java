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

import androidx.annotation.NonNull;

import com.hippo.glview.image.ImageTexture;
import com.hippo.glview.image.ImageWrapper;
import com.hippo.glview.view.GLRootView;

import java.util.Set;

public class SimpleAdapter extends GalleryView.Adapter implements GalleryProvider.Listener {
    private final GalleryProvider mProvider;
    private final ImageTexture.Uploader mUploader;

    public SimpleAdapter(@NonNull GLRootView glRootView, @NonNull GalleryProvider provider) {
        mProvider = provider;
        mUploader = new ImageTexture.Uploader(glRootView);
    }

    public void clearUploader() {
        mUploader.clear();
    }

    @Override
    public void onBind(GalleryPageView view, int index) {
        onBind(view, index, true);
    }

    @Override
    public void onBind(GalleryPageView view, int index, boolean isVisible) {
        mProvider.request(index, isVisible);
        view.showInfo();
        view.setImage(null);
        view.setPage(index + 1);
        view.setProgress(GalleryPageView.PROGRESS_INDETERMINATE);
        view.setError(null, null);
        view.setNetworkInfo(null);
    }

    @Override
    public void updatePageWindow(
            int anchorIndex,
            @NonNull Set<Integer> visiblePages,
            @NonNull Set<Integer> adjacentPages
    ) {
        mProvider.updatePageWindow(anchorIndex, visiblePages, adjacentPages);
    }

    @Override
    public void onUnbind(GalleryPageView view, int index) {
        mProvider.cancelRequest(index);
        view.setImage(null);
        view.setError(null, null);
        view.setNetworkInfo(null);
    }

    @Override
    public int size() {
        return mProvider.getSize();
    }

    @Override
    public void onContextCreated() {
        if (mGalleryView == null)
            return;
        for (int i = 0, n = mGalleryView.getComponentCount(); i < n; i++) {
            com.hippo.glview.view.GLView child = mGalleryView.getComponent(i);
            if (child instanceof GalleryPageView) {
                GalleryPageView page = (GalleryPageView) child;
                ImageTexture texture = page.getImageView().getImageTexture();
                if (texture != null) {
                    mUploader.addTexture(texture);
                }
            }
        }
    }

    @Override
    public void onDataChanged() {
        mGalleryView.onDataChanged();
    }

    @Override
    public void onPageWait(int index) {
        GalleryPageView page = findPageByIndex(index);
        if (page != null) {
            page.showInfo();
            page.setImage(null);
            page.setPage(index + 1);
            page.setProgress(GalleryPageView.PROGRESS_INDETERMINATE);
            page.setError(null, null);
            page.setPageState(GalleryPageView.PAGE_STATE_WAITING);
        }
    }

    @Override
    public void onPagePercent(int index, float percent) {
        GalleryPageView page = findPageByIndex(index);
        if (page != null && page.getPageState() != GalleryPageView.PAGE_STATE_FINISHED) {
            page.showInfo();
            page.setImage(null);
            page.setPage(index + 1);
            page.setProgress(percent);
            page.setError(null, null);
            page.setPageState(GalleryPageView.PAGE_STATE_DOWNLOADING);
        }
    }

    @Override
    public void onPageSucceed(int index, ImageWrapper image) {
        GalleryPageView page = findPageByIndex(index);
        if (page != null) {
            if (image.obtain()) {
                ImageTexture imageTexture = new ImageTexture(image);
                mUploader.addTexture(imageTexture);
                page.showImage();
                page.setImage(imageTexture);
                page.setPage(index + 1);
                page.setProgress(GalleryPageView.PROGRESS_GONE);
                page.setError(null, null);
                page.setPageState(GalleryPageView.PAGE_STATE_FINISHED);
            } else {
                // The image is recycled, request again.
                // TODO request loop ?
                mProvider.request(index);
            }
        }
    }

    @Override
    public void onPageFailed(int index, String error) {
        GalleryPageView page = findPageByIndex(index);
        if (page != null) {
            page.showInfo();
            page.setImage(null);
            page.setPage(index + 1);
            page.setProgress(GalleryPageView.PROGRESS_GONE);
            page.setError(error, mGalleryView);
            page.setPageState(GalleryPageView.PAGE_STATE_FAILED);
        }
    }

    @Override
    public void onPageNetworkInfo(int index, String info) {
        GalleryPageView page = findPageByIndex(index);
        if (page != null) {
            page.setNetworkInfo(info);
        }
    }

    @Override
    public void onDataChanged(int index) {
        GalleryPageView page = findPageByIndex(index);
        if (page != null) {
            mProvider.request(index);
        }
    }

    private GalleryPageView findPageByIndex(int index) {
        return mGalleryView != null ? mGalleryView.findPageByIndex(index) : null;
    }
}
