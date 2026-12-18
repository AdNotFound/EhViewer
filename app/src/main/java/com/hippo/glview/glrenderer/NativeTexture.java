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

package com.hippo.glview.glrenderer;

import android.opengl.GLES20;

import javax.microedition.khronos.opengles.GL11;

public abstract class NativeTexture extends BasicTexture {
    private boolean mContentValid = true;

    private boolean mOpaque = true;

    public void invalidateContent() {
        mContentValid = false;
    }

    protected abstract void texImage(boolean init);

    private void uploadToCanvas(GLCanvas canvas) {
        // Get id
        mId = canvas.getGLId().generateTexture();

        // Prepare
        canvas.setTextureParameters(this);

        // Call glTexImage2D
        GLES20.glBindTexture(getTarget(), mId);
        GLES20Canvas.checkError();
        texImage(true);
        GLES20Canvas.checkError();

        setAssociatedCanvas(canvas);
        mState = STATE_LOADED;
        mContentValid = true;
    }

    public void updateContent(GLCanvas canvas) {
        if (!isLoaded()) {
            uploadToCanvas(canvas);
        } else if (!mContentValid) {
            // Call glTexSubImage2D
            GLES20.glBindTexture(getTarget(), mId);
            GLES20Canvas.checkError();
            texImage(false);
            GLES20Canvas.checkError();
            mContentValid = true;
        }
    }

    /**
     * Whether the content on GPU is valid.
     */
    public boolean isContentValid() {
        return isLoaded() && mContentValid;
    }

    @Override
    protected boolean onBind(GLCanvas canvas) {
        updateContent(canvas);
        return isContentValid();
    }

    @Override
    protected int getTarget() {
        return GL11.GL_TEXTURE_2D;
    }

    @Override
    public boolean isOpaque() {
        return mOpaque;
    }

    public void setOpaque(boolean isOpaque) {
        mOpaque = isOpaque;
    }
}
