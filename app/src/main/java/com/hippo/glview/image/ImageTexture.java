/*
 * Copyright (C) 2015 Hippo Seven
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

package com.hippo.glview.image;

import android.graphics.RectF;
import android.graphics.drawable.Animatable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;

import com.hippo.glview.glrenderer.GLCanvas;
import com.hippo.glview.glrenderer.NativeTexture;
import com.hippo.glview.glrenderer.Texture;
import com.hippo.glview.view.GLRoot;
import com.hippo.image.AnimatedFrameRenderer;
import com.hippo.image.Image;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public class ImageTexture implements Texture, Animatable {
    private static final int TILE_SMALL = 0;
    private static final int TILE_LARGE = 1;
    private static final int SMALL_CONTENT_SIZE = 254;
    private static final int SMALL_BORDER_SIZE = 1;
    private static final int SMALL_TILE_SIZE = SMALL_CONTENT_SIZE + 2 * SMALL_BORDER_SIZE;
    private static final int LARGE_CONTENT_SIZE = SMALL_CONTENT_SIZE * 2;
    private static final int LARGE_BORDER_SIZE = SMALL_BORDER_SIZE * 2;
    private static final int LARGE_TILE_SIZE = LARGE_CONTENT_SIZE + 2 * LARGE_BORDER_SIZE;
    private static final int SINGLE_ANIM_MAX_SIZE = 2048;
    private static final int INIT_CAPACITY = 8;
    private static final Tile[] EMPTY_TILES = new Tile[0];
    // We are targeting at 60fps, so we have 16ms for each frame.
    // In this 16ms, we use about 4~8 ms to upload tiles.
    private static final long UPLOAD_TILE_LIMIT = 4; // ms
    private static final long ANIM_CALLBACK_GRACE_MS = 50L;
    private static final long ANIM_STALL_WATCHDOG_MS = 300L;
    private static final Object sFreeTileLock = new Object();
    private static Tile sSmallFreeTileHead = null;
    private static Tile sLargeFreeTileHead = null;

    private final ImageWrapper mImage;
    private final Tile[] mTiles;  // Can be modified in different threads.
    private final SingleAnimTexture mSingleAnimTexture;
    private final int mWidth;
    // Should be protected by "synchronized."
    private final int mHeight;
    private final boolean mOpaque;
    private final RectF mSrcRect = new RectF();
    private final RectF mDestRect = new RectF();
    private final AtomicBoolean mRunning = new AtomicBoolean();
    private final AtomicBoolean mFrameDirty = new AtomicBoolean();
    private final AtomicBoolean mReleased = new AtomicBoolean();
    private final Handler mAnimHandler = new Handler(Looper.getMainLooper());
    private final Object mAnimLock = new Object();
    private long mWatchdogDeadlineUptimeMs = 0L;
    private boolean mWatchdogScheduled = false;
    private final Runnable mAnimPoller = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.uptimeMillis();
            synchronized (mAnimLock) {
                if (!mRunning.get() || AnimatedFrameRenderer.isGlobalPaused()) {
                    mWatchdogScheduled = false;
                    return;
                }
                long remaining = mWatchdogDeadlineUptimeMs - now;
                if (remaining > 0) {
                    mAnimHandler.postAtTime(this, mWatchdogDeadlineUptimeMs);
                    return;
                }
                long nextInterval = mCbCount >= 2
                        ? getEventDrivenWatchdogMs()
                        : getFallbackIntervalMs();
                mWatchdogDeadlineUptimeMs = now + nextInterval;
                mAnimHandler.postAtTime(this, mWatchdogDeadlineUptimeMs);
                mPollerCount++;
            }
            mImage.requestAnimatedFrame();
        }
    };
    private int mUploadIndex = 0;
    private boolean mImageBusy = false;
    private volatile int mCbCount = 0;
    private volatile int mPollerCount = 0;
    private volatile int mDrawCount = 0;
    private int mFpsCount = 0;
    private volatile int mFps = 0;
    private long mLastFpsTime = 0;

    private WeakReference<Callback> mCallback;

    /**
     * Call {@link ImageWrapper#obtain()} first
     */
    public ImageTexture(@NonNull ImageWrapper image) {
        mImage = image;
        int width = mWidth = image.getWidth();
        int height = mHeight = image.getHeight();
        boolean opaque = mOpaque = image.isOpaque();

        if (image.getAnimated() && !image.hasCutRect()
                && width > 0 && height > 0
                && width <= SINGLE_ANIM_MAX_SIZE && height <= SINGLE_ANIM_MAX_SIZE) {
            mTiles = EMPTY_TILES;
            mSingleAnimTexture = new SingleAnimTexture(image, width, height, opaque);
            return;
        }

        mSingleAnimTexture = null;
        ArrayList<Tile> list = new ArrayList<>();

        for (int x = 0; x < width; x += LARGE_CONTENT_SIZE) {
            for (int y = 0; y < height; y += LARGE_CONTENT_SIZE) {
                int w = Math.min(LARGE_CONTENT_SIZE, width - x);
                int h = Math.min(LARGE_CONTENT_SIZE, height - y);

                if (w <= SMALL_CONTENT_SIZE) {
                    Tile tile = obtainSmallTile();
                    tile.offsetX = x;
                    tile.offsetY = y;
                    tile.image = image;
                    tile.setSize(TILE_SMALL, w, Math.min(SMALL_CONTENT_SIZE, h));
                    tile.setOpaque(opaque);
                    list.add(tile);

                    int nextHeight = h - SMALL_CONTENT_SIZE;
                    if (nextHeight > 0) {
                        Tile nextTile = obtainSmallTile();
                        nextTile.offsetX = x;
                        nextTile.offsetY = y + SMALL_CONTENT_SIZE;
                        nextTile.image = image;
                        nextTile.setSize(TILE_SMALL, w, nextHeight);
                        nextTile.setOpaque(opaque);
                        list.add(nextTile);
                    }
                } else if (h <= SMALL_CONTENT_SIZE) {
                    Tile tile = obtainSmallTile();
                    tile.offsetX = x;
                    tile.offsetY = y;
                    tile.image = image;
                    tile.setSize(TILE_SMALL, SMALL_CONTENT_SIZE, h);
                    tile.setOpaque(opaque);
                    list.add(tile);

                    int nextWidth = w - SMALL_CONTENT_SIZE;
                    Tile nextTile = obtainSmallTile();
                    nextTile.offsetX = x + SMALL_CONTENT_SIZE;
                    nextTile.offsetY = y;
                    nextTile.image = image;
                    nextTile.setSize(TILE_SMALL, nextWidth, h);
                    nextTile.setOpaque(opaque);
                    list.add(nextTile);
                } else {
                    Tile tile = obtainLargeTile();
                    tile.offsetX = x;
                    tile.offsetY = y;
                    tile.image = image;
                    tile.setSize(TILE_LARGE, w, h);
                    tile.setOpaque(opaque);
                    list.add(tile);
                }
            }
        }

        mTiles = list.toArray(new Tile[0]);
    }

    private static Tile obtainSmallTile() {
        synchronized (sFreeTileLock) {
            Tile result = sSmallFreeTileHead;
            if (result == null) {
                return new Tile();
            } else {
                sSmallFreeTileHead = result.nextFreeTile;
                result.nextFreeTile = null;
            }
            return result;
        }
    }

    private static Tile obtainLargeTile() {
        synchronized (sFreeTileLock) {
            Tile result = sLargeFreeTileHead;
            if (result == null) {
                return new Tile();
            } else {
                sLargeFreeTileHead = result.nextFreeTile;
                result.nextFreeTile = null;
            }
            return result;
        }
    }

    // We want to draw the "source" on the "target".
    // This method is to find the "output" rectangle which is
    // the corresponding area of the "src".
    //                                   (x,y)  target
    // (x0,y0)  source                     +---------------+
    //    +----------+                     |               |
    //    | src      |                     | output        |
    //    | +--+     |    linear map       | +----+        |
    //    | +--+     |    ---------->      | |    |        |
    //    |          | by (scaleX, scaleY) | +----+        |
    //    +----------+                     |               |
    //      Texture                        +---------------+
    //                                          Canvas
    private static void mapRect(RectF output,
                                RectF src, float x0, float y0, float x, float y, float scaleX,
                                float scaleY) {
        output.set(x + (src.left - x0) * scaleX,
                y + (src.top - y0) * scaleY,
                x + (src.right - x0) * scaleX,
                y + (src.bottom - y0) * scaleY);
    }

    public Callback getCallback() {
        if (mCallback != null) {
            return mCallback.get();
        }
        return null;
    }

    public final void setCallback(Callback cb) {
        mCallback = new WeakReference<>(cb);
    }

    public void invalidateSelf() {
        final Callback callback = getCallback();
        if (callback != null) {
            callback.invalidateImageTexture(this);
        }
    }

    private long getFallbackIntervalMs() {
        return Math.max(mImage.getDelay(), 16);
    }

    private long getEventDrivenWatchdogMs() {
        return Math.max(getFallbackIntervalMs() + ANIM_CALLBACK_GRACE_MS, ANIM_STALL_WATCHDOG_MS);
    }

    private void updateWatchdog(long deadlineUptimeMs, boolean pullEarlier, boolean pushLater) {
        synchronized (mAnimLock) {
            if (!mRunning.get()) {
                return;
            }
            if (!mWatchdogScheduled || (pullEarlier && deadlineUptimeMs < mWatchdogDeadlineUptimeMs)) {
                mWatchdogScheduled = true;
                mWatchdogDeadlineUptimeMs = deadlineUptimeMs;
                mAnimHandler.removeCallbacks(mAnimPoller);
                mAnimHandler.postAtTime(mAnimPoller, deadlineUptimeMs);
            } else if (pushLater && deadlineUptimeMs > mWatchdogDeadlineUptimeMs) {
                mWatchdogDeadlineUptimeMs = deadlineUptimeMs;
            }
        }
    }

    private void stopAnimationState() {
        synchronized (mAnimLock) {
            mRunning.set(false);
            mWatchdogScheduled = false;
            mWatchdogDeadlineUptimeMs = 0L;
            mAnimHandler.removeCallbacks(mAnimPoller);
        }
    }

    @Override
    public void start() {
        synchronized (mImage) {
            if (!mImageBusy) {
                mImageBusy = true;
            } else {
                return;
            }
        }

        boolean end = mReleased.get() || mImage.isImageRecycled() ||
                (!mImage.getAnimated()) || mRunning.get();

        synchronized (mImage) {
            mImageBusy = false;
        }

        if (end) {
            return;
        }

        mRunning.set(true);
        mCbCount = 0;
        mPollerCount = 0;
        mDrawCount = 0;
        mFpsCount = 0;
        mFps = 0;
        mLastFpsTime = 0;

        // Primary: event-driven frame notification from the background decode thread.
        mImage.setFrameCallback(new Image.FrameCallback() {
            @Override
            public void onFrameInvalidated() {
                if (mRunning.get()) {
                    mCbCount++;
                    mFrameDirty.lazySet(true);
                    invalidateSelf();
                    long now = SystemClock.uptimeMillis();
                    updateWatchdog(now + getEventDrivenWatchdogMs(), false, true);
                }
            }

            @Override
            public void onWatchdogFrameReady() {
                if (mRunning.get()) {
                    mFrameDirty.lazySet(true);
                    invalidateSelf();
                }
            }

            @Override
            public void onFrameDrawFinished(long scheduledUptimeMs, boolean invalidatedDuringDraw) {
                if (!mRunning.get()) {
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (scheduledUptimeMs > 0) {
                    long deadline = Math.max(scheduledUptimeMs, now) + ANIM_CALLBACK_GRACE_MS;
                    updateWatchdog(deadline, true, true);
                } else if (invalidatedDuringDraw || mCbCount >= 2) {
                    updateWatchdog(now + getEventDrivenWatchdogMs(), false, true);
                } else if (mPollerCount > 0) {
                    updateWatchdog(now + getFallbackIntervalMs(), true, false);
                }
            }
        });
        mImage.start();

        // Fallback: stall watchdog waits for event-driven callbacks before falling back to
        // frame-interval polling on legacy drawables that never invoke Drawable.Callback.
        long now = SystemClock.uptimeMillis();
        updateWatchdog(now + getEventDrivenWatchdogMs(), false, true);
    }

    @Override
    public void stop() {
        stopAnimationState();
        mImage.setFrameCallback(null);
        mImage.stop();
    }

    @Override
    public boolean isRunning() {
        return mRunning.get();
    }

    private boolean uploadNextTile(GLCanvas canvas) {
        if (mSingleAnimTexture != null) {
            synchronized (mTiles) {
                if (mUploadIndex >= 1) return true;
                mUploadIndex = 1;
                if (mSingleAnimTexture.image != null) {
                    boolean hasBeenLoad = mSingleAnimTexture.isLoaded();
                    mSingleAnimTexture.updateContent(canvas);
                    if (!hasBeenLoad) mSingleAnimTexture.draw(canvas, 0, 0);
                }
            }
            return true;
        }

        if (mUploadIndex == mTiles.length) return true;

        synchronized (mTiles) {
            Tile next = mTiles[mUploadIndex++];

            // Make sure tile has not already been recycled by the time
            // this is called (race condition in onGLIdle)
            if (next.image != null) {
                boolean hasBeenLoad = next.isLoaded();
                next.updateContent(canvas);

                // It will take some time for a texture to be drawn for the first
                // time. When scrolling, we need to draw several tiles on the screen
                // at the same time. It may cause a UI jank even these textures has
                // been uploaded.
                if (!hasBeenLoad) next.draw(canvas, 0, 0);
            }
        }
        return mUploadIndex == mTiles.length;
    }

    @Override
    public int getWidth() {
        return mWidth;
    }

    @Override
    public int getHeight() {
        return mHeight;
    }

    private void syncFrame() {
        if (mFrameDirty.getAndSet(false)) {
            mDrawCount++;
            mFpsCount++;
            long now = SystemClock.uptimeMillis();
            if (mLastFpsTime == 0) {
                mLastFpsTime = now;
            } else if (now - mLastFpsTime >= 1000) {
                mFps = mFpsCount;
                mFpsCount = 0;
                mLastFpsTime = now;
            }
            if (mSingleAnimTexture != null) {
                mSingleAnimTexture.invalidateContent();
            } else {
                // invalid tiles
                for (Tile tile : mTiles) {
                    tile.invalidateContent();
                }
                mImage.setFrameUpdateAllowed(true);
            }
        }
    }

    @Override
    public void draw(GLCanvas canvas, int x, int y) {
        draw(canvas, x, y, mWidth, mHeight);
    }

    // Draws the texture on to the specified rectangle.
    @Override
    public void draw(GLCanvas canvas, int x, int y, int w, int h) {
        RectF src = mSrcRect;
        RectF dest = mDestRect;

        syncFrame();
        if (mSingleAnimTexture != null) {
            src.set(0, 0, mWidth, mHeight);
            dest.set(x, y, x + w, y + h);
            canvas.drawTexture(mSingleAnimTexture, src, dest);
            return;
        }

        float scaleX = (float) w / mWidth;
        float scaleY = (float) h / mHeight;
        for (Tile t : mTiles) {
            src.set(0, 0, t.contentWidth, t.contentHeight);
            src.offset(t.offsetX, t.offsetY);
            mapRect(dest, src, 0, 0, x, y, scaleX, scaleY);
            src.offset(t.borderSize - t.offsetX, t.borderSize - t.offsetY);
            canvas.drawTexture(t, src, dest);
        }
    }

    // Draws a sub region of this texture on to the specified rectangle.
    @Override
    public void draw(GLCanvas canvas, RectF source, RectF target) {
        RectF src = mSrcRect;
        RectF dest = mDestRect;

        syncFrame();
        if (mSingleAnimTexture != null) {
            src.set(source);
            dest.set(target);
            canvas.drawTexture(mSingleAnimTexture, src, dest);
            return;
        }

        float x0 = source.left;
        float y0 = source.top;
        float x = target.left;
        float y = target.top;
        float scaleX = target.width() / source.width();
        float scaleY = target.height() / source.height();
        for (Tile t : mTiles) {
            src.set(0, 0, t.contentWidth, t.contentHeight);
            src.offset(t.offsetX, t.offsetY);
            if (!src.intersect(source)) {
                continue;
            }
            mapRect(dest, src, x0, y0, x, y, scaleX, scaleY);
            src.offset(t.borderSize - t.offsetX, t.borderSize - t.offsetY);
            canvas.drawTexture(t, src, dest);
        }
    }

    // Draws a mixed color of this texture and a specified color onto the
    // a rectangle. The used color is: from * (1 - ratio) + to * ratio.
    public void drawMixed(GLCanvas canvas, int color, float ratio,
                          int x, int y, int width, int height) {
        RectF src = mSrcRect;
        RectF dest = mDestRect;

        syncFrame();
        if (mSingleAnimTexture != null) {
            src.set(0, 0, mWidth, mHeight);
            dest.set(x, y, x + width, y + height);
            canvas.drawMixed(mSingleAnimTexture, color, ratio, src, dest);
            return;
        }

        float scaleX = (float) width / mWidth;
        float scaleY = (float) height / mHeight;
        for (Tile t : mTiles) {
            src.set(0, 0, t.contentWidth, t.contentHeight);
            src.offset(t.offsetX, t.offsetY);
            mapRect(dest, src, 0, 0, x, y, scaleX, scaleY);
            src.offset(t.borderSize - t.offsetX, t.borderSize - t.offsetY);
            canvas.drawMixed(t, color, ratio, src, dest);
        }
    }

    public void drawMixed(GLCanvas canvas, int color, float ratio,
                          RectF source, RectF target) {
        RectF src = mSrcRect;
        RectF dest = mDestRect;

        syncFrame();
        if (mSingleAnimTexture != null) {
            src.set(source);
            dest.set(target);
            canvas.drawMixed(mSingleAnimTexture, color, ratio, src, dest);
            return;
        }

        float x0 = source.left;
        float y0 = source.top;
        float x = target.left;
        float y = target.top;
        float scaleX = target.width() / source.width();
        float scaleY = target.height() / source.height();
        for (Tile t : mTiles) {
            src.set(0, 0, t.contentWidth, t.contentHeight);
            src.offset(t.offsetX, t.offsetY);
            if (!src.intersect(source)) {
                continue;
            }
            mapRect(dest, src, x0, y0, x, y, scaleX, scaleY);
            src.offset(t.borderSize - t.offsetX, t.borderSize - t.offsetY);
            canvas.drawMixed(t, color, ratio, src, dest);
        }
    }

    @Override
    public boolean isOpaque() {
        return mOpaque;
    }

    public boolean isReady() {
        synchronized (mTiles) {
            if (mSingleAnimTexture != null) {
                if (mUploadIndex >= 1) {
                    if (!mSingleAnimTexture.isLoaded()) {
                        mUploadIndex = 0;
                        return false;
                    }
                    return true;
                }
                return false;
            }
            if (mUploadIndex == mTiles.length) {
                for (Tile tile : mTiles) {
                    if (!tile.isLoaded()) {
                        mUploadIndex = 0;
                        return false;
                    }
                }
                return true;
            }
            return false;
        }
    }

    public void recycle() {
        stopAnimationState();
        mImage.setFrameCallback(null);
        mImage.stop();

        if (mSingleAnimTexture != null) {
            synchronized (mTiles) {
                mSingleAnimTexture.invalidateContent();
                mSingleAnimTexture.image = null;
            }
            mSingleAnimTexture.recycle();
        } else {
            for (Tile mTile : mTiles) {
                mTile.free();
            }
        }

        if (!mReleased.get()) {
            mImage.release();
            mReleased.lazySet(true);
        }
    }

    @IntDef({TILE_SMALL, TILE_LARGE})
    @Retention(RetentionPolicy.SOURCE)
    private @interface TileType {
    }

    public interface Callback {
        void invalidateImageTexture(ImageTexture who);
    }

    public String getAnimDebugInfo() {
        return mFps + "fps cb=" + mCbCount + " poll=" + mPollerCount + " draw=" + mDrawCount;
    }

    public int getAnimDelay() {
        return mImage.getDelay();
    }

    public int getTileCount() {
        return mSingleAnimTexture != null ? 1 : mTiles.length;
    }

    public static class Uploader implements GLRoot.OnGLIdleListener {
        private final ArrayDeque<ImageTexture> mTextures =
                new ArrayDeque<>(INIT_CAPACITY);

        private final GLRoot mGlRoot;
        private boolean mIsQueued = false;

        public Uploader(GLRoot glRoot) {
            mGlRoot = glRoot;
        }

        public synchronized void clear() {
            mTextures.clear();
        }

        public synchronized void addTexture(ImageTexture t) {
            if (t.isReady()) return;
            mTextures.addLast(t);

            if (mIsQueued) return;
            mIsQueued = true;
            mGlRoot.addOnGLIdleListener(this);
        }

        @Override
        public boolean onGLIdle(GLCanvas canvas, boolean renderRequested) {
            ArrayDeque<ImageTexture> deque = mTextures;
            synchronized (this) {
                long now = SystemClock.uptimeMillis();
                long dueTime = now + UPLOAD_TILE_LIMIT;
                while (now < dueTime && !deque.isEmpty()) {
                    ImageTexture t = deque.peekFirst();
                    if (t != null && t.uploadNextTile(canvas)) {
                        deque.removeFirst();
                        mGlRoot.requestRender();
                    }
                    now = SystemClock.uptimeMillis();
                }
                mIsQueued = !mTextures.isEmpty();

                // return true to keep this listener in the queue
                return mIsQueued;
            }
        }
    }

    private static class Tile extends NativeTexture {
        public int offsetX;
        public int offsetY;
        public volatile ImageWrapper image;
        public Tile nextFreeTile;
        public int contentWidth;
        public int contentHeight;
        public int borderSize;
        @TileType
        private int mTileType;

        private static void freeSmallTile(Tile tile) {
            tile.invalidate();
            synchronized (sFreeTileLock) {
                tile.nextFreeTile = sSmallFreeTileHead;
                sSmallFreeTileHead = tile;
            }
        }

        private static void freeLargeTile(Tile tile) {
            tile.invalidate();
            synchronized (sFreeTileLock) {
                tile.nextFreeTile = sLargeFreeTileHead;
                sLargeFreeTileHead = tile;
            }
        }

        public void setSize(@TileType int tileType, int width, int height) {
            mTileType = tileType;
            int tileSize;
            if (tileType == TILE_SMALL) {
                borderSize = SMALL_BORDER_SIZE;
                tileSize = SMALL_TILE_SIZE;
            } else if (tileType == TILE_LARGE) {
                borderSize = LARGE_BORDER_SIZE;
                tileSize = LARGE_TILE_SIZE;
            } else {
                throw new IllegalStateException("Not support tile type: " + tileType);
            }
            contentWidth = width;
            contentHeight = height;

            this.mWidth = width + 2 * borderSize;
            this.mHeight = height + 2 * borderSize;
            mTextureWidth = tileSize;
            mTextureHeight = tileSize;
        }

        @Override
        protected void texImage(boolean init) {
            if (image != null && !image.isRecycled()) {
                int w, h;
                if (init) {
                    w = mTextureWidth;
                    h = mTextureHeight;
                } else {
                    w = mWidth;
                    h = mHeight;
                }
                image.texImage(init, offsetX - borderSize, offsetY - borderSize, w, h);
            }
        }

        private void invalidate() {
            invalidateContent();
            image = null;
        }

        public void free() {
            switch (mTileType) {
                case TILE_SMALL:
                    freeSmallTile(this);
                    break;
                case TILE_LARGE:
                    freeLargeTile(this);
                    break;
                default:
                    throw new IllegalStateException("Not support tile type: " + mTileType);
            }
        }
    }

    private static class SingleAnimTexture extends NativeTexture {
        public ImageWrapper image;

        SingleAnimTexture(ImageWrapper image, int width, int height, boolean opaque) {
            this.image = image;
            mWidth = width;
            mHeight = height;
            mTextureWidth = width;
            mTextureHeight = height;
            setOpaque(opaque);
        }

        @Override
        protected void texImage(boolean init) {
            ImageWrapper img = image;
            if (img != null && !img.isRecycled()) {
                img.texImageSingle(init);
            }
        }
    }

}
