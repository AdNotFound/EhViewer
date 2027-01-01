/*
 * Copyright 2022 Tarsin Norbin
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

package com.hippo.ehviewer;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.view.WindowInsetsAnimationCompat;
import androidx.core.view.WindowInsetsCompat;

import com.hippo.yorozuya.MathUtils;

import java.util.HashMap;
import java.util.List;

public class WindowInsetsAnimationHelper extends WindowInsetsAnimationCompat.Callback {
    private final View[] views;
    private final HashMap<View, Integer> startPaddings = new HashMap<>();
    private final HashMap<View, Integer> endPaddings = new HashMap<>();
    private WindowInsetsAnimationCompat imeAnimation;

    public WindowInsetsAnimationHelper(int dispatchMode, View... views) {
        super(dispatchMode);
        this.views = views;
    }

    private static boolean isImeAnimation(@NonNull WindowInsetsAnimationCompat animation) {
        return (animation.getTypeMask() & WindowInsetsCompat.Type.ime()) != 0;
    }

    @Override
    public void onPrepare(@NonNull WindowInsetsAnimationCompat animation) {
        super.onPrepare(animation);
        if (!isImeAnimation(animation)) {
            return;
        }
        this.imeAnimation = animation;
        for (View view : views) {
            if (view == null) {
                continue;
            }
            startPaddings.put(view, view.getPaddingBottom());
        }
    }

    @NonNull
    @Override
    public WindowInsetsAnimationCompat.BoundsCompat onStart(@NonNull WindowInsetsAnimationCompat animation, @NonNull WindowInsetsAnimationCompat.BoundsCompat bounds) {
        if (!isImeAnimation(animation)) {
            return bounds;
        }
        this.imeAnimation = animation;
        for (View view : views) {
            if (view == null) {
                continue;
            }
            endPaddings.put(view, view.getPaddingBottom());
            Integer padding = startPaddings.get(view);
            int startPadding = (padding != null) ? padding : 0;
            view.setTranslationY(-(startPadding - view.getPaddingBottom()));
        }
        return bounds;
    }

    @NonNull
    @Override
    public WindowInsetsCompat onProgress(@NonNull WindowInsetsCompat insets, @NonNull List<WindowInsetsAnimationCompat> runningAnimations) {
        if (imeAnimation == null) {
            return insets;
        }
        WindowInsetsAnimationCompat activeIme = null;
        for (WindowInsetsAnimationCompat animation : runningAnimations) {
            if (isImeAnimation(animation)) {
                activeIme = animation;
                break;
            }
        }
        if (activeIme != null) {
            float fraction = activeIme.getInterpolatedFraction();
            for (View view : views) {
                if (view == null) {
                    continue;
                }
                Integer padding1 = startPaddings.get(view);
                int startPadding = (padding1 != null) ? padding1 : 0;
                Integer padding2 = endPaddings.get(view);
                int endPadding = (padding2 != null) ? padding2 : 0;
                view.setTranslationY(MathUtils.lerp(endPadding - startPadding, 0, fraction));
            }
        }
        return insets;
    }

    @Override
    public void onEnd(@NonNull WindowInsetsAnimationCompat animation) {
        super.onEnd(animation);
        if (animation != imeAnimation) {
            return;
        }
        startPaddings.clear();
        endPaddings.clear();
        this.imeAnimation = null;
        for (View view : views) {
            if (view == null) {
                continue;
            }
            view.setTranslationY(0);
        }
    }
}
