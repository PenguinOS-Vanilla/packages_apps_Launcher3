/*
 * Copyright (C) 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.views;

import static com.android.app.animation.Interpolators.LINEAR;
import static com.android.launcher3.Utilities.boundToRange;
import static com.android.launcher3.Utilities.mapToRange;
import static com.android.launcher3.anim.AnimatorListeners.forEndCallback;
import static com.android.launcher3.icons.IconNormalizer.ICON_VISIBLE_AREA_FACTOR;
import static com.android.launcher3.views.FloatingIconView.SHAPE_PROGRESS_DURATION;

import static java.lang.Math.max;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup.MarginLayoutParams;
import android.view.ViewOutlineProvider;

import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.Flags;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.dragndrop.FolderAdaptiveIcon;
import com.android.launcher3.folder.LargeFolderPreview;
import com.android.launcher3.graphics.PathWrapper;
import com.android.launcher3.graphics.ShapeDelegate;
import com.android.launcher3.graphics.ThemeManager;
import com.android.launcher3.util.Themes;

/**
 * A view used to draw both layers of an {@link AdaptiveIconDrawable}.
 * Supports springing just the foreground layer.
 * Supports clipping the icon to/from its icon shape.
 */
public class ClipIconView extends View implements ClipPathView {

    private static final Rect sTmpRect = new Rect();
    private static final Rect sTmpRectFG = new Rect();

    /**
     * Bounds of the adaptive icon's foreground layer. Per instance: it is derived from this view's
     * own {@link #mFinalDrawableBounds}, so a static one let whichever ClipIconView called
     * setIcon() last decide how big every other one drew its foreground.
     */
    private final Rect mForegroundBounds = new Rect();

    private final int mBlurSizeOutline;
    private static final float BIG_FOLDER_RADIUS_RATIO =
            LargeFolderPreview.PANEL_RADIUS_FRACTION * 2f;

    private final boolean mIsRtl;

    private @Nullable Drawable mForeground;
    private @Nullable Drawable mBackground;
    private @Nullable ColorDrawable mSplashBackground;
    private float mSplashAmount = 1f;
    private ShapeDelegate mCurrentShape;

    private boolean mIsAdaptiveIcon = false;
    private boolean mIsFolderIcon = false;
    private boolean mIsBigFolderIcon = false;
    private boolean mIsMultiSpanSuperIcon = false;
    private int mOriginalWidth = 0;
    private int mOriginalHeight = 0;
    private int mSuperIconSpanX = 1;
    private int mSuperIconSpanY = 1;
    private float mSuperIconCornerRadius = 0f;
    private int mForegroundAlpha = 255;
    @Nullable private BubbleTextView mSuperIconSourceView;

    private ValueAnimator mRevealAnimator;

    private final Rect mStartRevealRect = new Rect();
    private final Rect mEndRevealRect = new Rect();
    private PathWrapper mClipPath;
    private float mTaskCornerRadius;

    private final Rect mOutline = new Rect();
    private final Rect mFinalDrawableBounds = new Rect();

    @Nullable private TaskViewArtist mTaskViewArtist;

    public ClipIconView(Context context) {
        this(context, null);
    }

    public ClipIconView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ClipIconView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mBlurSizeOutline = getResources().getDimensionPixelSize(
                R.dimen.blur_size_medium_outline);
        mIsRtl = Utilities.isRtl(getResources());
    }

    public void setMultiSpanSuperIconParams(boolean isMultiSpan, int spanX, int spanY,
            float cornerRadius, @Nullable BubbleTextView sourceView) {
        mIsMultiSpanSuperIcon = isMultiSpan;
        mSuperIconSpanX = spanX;
        mSuperIconSpanY = spanY;
        mSuperIconCornerRadius = cornerRadius;
        mSuperIconSourceView = sourceView;
    }

    /**
     * Sets a {@link TaskViewArtist} that will draw a {@link com.android.quickstep.views.TaskView}
     * within the clip bounds of this view.
     */
    public void setTaskViewArtist(TaskViewArtist taskViewArtist) {
        mTaskViewArtist = taskViewArtist;
        invalidate();
    }

    /**
     * Update the icon UI to match the provided parameters during an animation frame
     */
    public void update(RectF rect, float progress, float shapeProgressStart, float cornerRadius,
            boolean isOpening, View container, DeviceProfile dp) {
        update(rect, progress, shapeProgressStart, cornerRadius, isOpening, container, dp, 255);
    }

    /**
     * Update the icon UI to match the provided parameters during an animation frame, optionally
     * varying the alpha of the {@link TaskViewArtist}
     */
    public void update(RectF rect, float progress, float shapeProgressStart, float cornerRadius,
            boolean isOpening, View container, DeviceProfile dp, int taskViewDrawAlpha) {
        MarginLayoutParams lp = (MarginLayoutParams) container.getLayoutParams();

        float dX = mIsRtl
                ? rect.left - (dp.getDeviceProperties().getWidthPx() - lp.getMarginStart() - lp.width)
                : rect.left - lp.getMarginStart();
        float dY = rect.top - lp.topMargin;
        container.setTranslationX(dX);
        container.setTranslationY(dY);

        float minSize = Math.min(lp.width, lp.height);
        // A closing window may land with a small bounce below the icon size.
        final float minScale = isOpening ? 1f : 0.9f;
        final float scale;
        if (mIsMultiSpanSuperIcon && mOriginalWidth > 0 && mOriginalHeight > 0) {
            float scaleX = rect.width() / (float) mOriginalWidth;
            float scaleY = rect.height() / (float) mOriginalHeight;
            scale = Math.max(minScale, Math.min(scaleX, scaleY));
        } else {
            float scaleX = rect.width() / minSize;
            float scaleY = rect.height() / minSize;
            scale = Math.max(minScale, Math.min(scaleX, scaleY));
        }
        if (mTaskViewArtist != null) {
            mTaskViewArtist.taskViewDrawWidth = lp.width;
            mTaskViewArtist.taskViewDrawHeight = lp.height;
            mTaskViewArtist.taskViewDrawAlpha = taskViewDrawAlpha;
            mTaskViewArtist.taskViewDrawScale = (mTaskViewArtist.drawForPortraitLayout
                    ? Math.min(lp.height, lp.width) : Math.max(lp.height, lp.width))
                    / mTaskViewArtist.taskViewMinSize;
        }

        if (Float.isNaN(scale) || Float.isInfinite(scale)) {
            // Views are no longer laid out, do not update.
            return;
        }

        update(rect, progress, shapeProgressStart, cornerRadius, isOpening, scale, minSize, dp);

        container.setPivotX(0);
        container.setPivotY(0);
        container.setScaleX(scale);
        container.setScaleY(scale);

        container.invalidate();
    }

    private void update(RectF rect, float progress, float shapeProgressStart, float cornerRadius,
            boolean isOpening, float scale, float minSize, DeviceProfile dp) {
        // shapeRevealProgress = 1 when progress = shapeProgressStart + SHAPE_PROGRESS_DURATION
        float toMax = isOpening ? 1 / SHAPE_PROGRESS_DURATION : 1f;

        float shapeRevealProgress = boundToRange(mapToRange(max(shapeProgressStart, progress),
                shapeProgressStart, 1f, 0, toMax, LINEAR), 0, 1);

        // On open the splash colour covers the icon background while it is window sized and
        // gives way to the real icon background as it shrinks. Closing has no reliable window
        // colour (the task's declared background is often white under dark content), so the icon
        // keeps its own background there.
        mSplashAmount = isOpening ? boundToRange(progress / 0.3f, 0f, 1f) : 0f;

        if (mIsMultiSpanSuperIcon) {
            mOutline.set(0, 0, Math.round(rect.width() / scale), Math.round(rect.height() / scale));
            float windowRadius = cornerRadius / scale;
            float iconRadius = mSuperIconCornerRadius;
            float iconMorphFraction = isOpening ? (1f - shapeRevealProgress) : shapeRevealProgress;
            mTaskCornerRadius = windowRadius + iconMorphFraction * (iconRadius - windowRadius);
            if (mIsAdaptiveIcon) updateMultiSpanSuperIconBounds();
            invalidate();
            invalidateOutline();
            return;
        }

        if (dp.getDeviceProperties().isLandscape()) {
            mOutline.right = (int) (rect.width() / scale);
        } else {
            mOutline.bottom = (int) (rect.height() / scale);
        }

        mTaskCornerRadius = cornerRadius / scale;
        if (mIsAdaptiveIcon) {
            if ((!isOpening || Flags.enableLauncherIconShapes())
                    && progress >= shapeProgressStart) {
                if (mRevealAnimator == null) {
                    ShapeDelegate shape;
                    if (Flags.enableLauncherIconShapes()) {
                        shape = mCurrentShape;
                    } else {
                        final ThemeManager themeManager = ThemeManager.INSTANCE.get(getContext());
                        shape = mIsBigFolderIcon
                                ? new ShapeDelegate.RoundedSquare(BIG_FOLDER_RADIUS_RATIO)
                                : mIsFolderIcon ? themeManager.getFolderShape()
                                        : themeManager.getIconShape();
                    }
                    mRevealAnimator = shape.createRevealAnimator(this, mStartRevealRect,
                            mOutline, mTaskCornerRadius, !isOpening);
                    mRevealAnimator.addListener(forEndCallback(() -> mRevealAnimator = null));
                    mRevealAnimator.start();
                    // We pause here so we can set the current fraction ourselves.
                    mRevealAnimator.pause();
                }
                mRevealAnimator.setCurrentFraction(shapeRevealProgress);
            }

            float drawableScale = (dp.getDeviceProperties().isLandscape() ? mOutline.width() : mOutline.height())
                    / minSize;
            setBackgroundDrawableBounds(drawableScale, dp.getDeviceProperties().isLandscape());

            // Center align foreground
            int height = mFinalDrawableBounds.height();
            int width = mFinalDrawableBounds.width();
            int diffY = dp.getDeviceProperties().isLandscape() ? 0
                    : (int) (((height * drawableScale) - height) / 2);
            int diffX = dp.getDeviceProperties().isLandscape() ? (int) (((width * drawableScale) - width) / 2)
                    : 0;
            sTmpRectFG.set(mForegroundBounds);
            sTmpRect.set(mFinalDrawableBounds);
            sTmpRect.offset(diffX, diffY);
            sTmpRectFG.offset(diffX, diffY);
            mForeground.setBounds(sTmpRectFG);
        }
        invalidate();
        invalidateOutline();
    }

    private void setBackgroundDrawableBounds(float scale, boolean isLandscape) {
        sTmpRect.set(mFinalDrawableBounds);
        Utilities.scaleRectAboutCenter(sTmpRect, scale);
        // Since the drawable is at the top of the view, we need to offset to keep it centered.
        if (isLandscape) {
            sTmpRect.offsetTo((int) (mFinalDrawableBounds.left * scale), sTmpRect.top);
        } else {
            sTmpRect.offsetTo(sTmpRect.left, (int) (mFinalDrawableBounds.top * scale));
        }
        mBackground.setBounds(sTmpRect);
    }

    private void updateMultiSpanSuperIconBounds() {
        if (mBackground != null) mBackground.setBounds(mOutline);
        if (mForeground != null) {
            int baseW = mOriginalWidth > 0 ? mOriginalWidth : mOutline.width();
            int baseH = mOriginalHeight > 0 ? mOriginalHeight : mOutline.height();
            int glyphTargetSize;
            if (mSuperIconSpanX == 2 && mSuperIconSpanY == 1) {
                glyphTargetSize = Math.round(baseH * 0.62f);
            } else if (mSuperIconSpanX == 1 && mSuperIconSpanY == 2) {
                glyphTargetSize = Math.round(baseW * 0.62f);
            } else if (mSuperIconSpanX == 2 && mSuperIconSpanY == 2) {
                glyphTargetSize = Math.round(Math.min(baseW, baseH) * 0.52f);
            } else {
                glyphTargetSize = Math.round(Math.min(baseW, baseH) * 0.62f);
            }
            int fullFgSize = Math.round(glyphTargetSize * 1.5f);
            int fgLeft = Math.round(mOutline.centerX() - fullFgSize / 2f);
            int fgTop = Math.round(mOutline.centerY() - fullFgSize / 2f);
            mForeground.setBounds(fgLeft, fgTop, fgLeft + fullFgSize, fgTop + fullFgSize);
        }
    }

    void setForegroundAlpha(float alpha) {
        int drawableAlpha = Math.round(255f * Utilities.boundToRange(alpha, 0f, 1f));
        mForegroundAlpha = drawableAlpha;
        if (mForeground != null) mForeground.setAlpha(drawableAlpha);
        else if (getBackground() != null) getBackground().setAlpha(drawableAlpha);
    }

    protected void endReveal() {
        if (mRevealAnimator != null) {
            mRevealAnimator.end();
        }
    }

    /**
     * Sets the icon for this view as part of initial setup
     */
    public void setIcon(@Nullable Drawable drawable, int iconOffset, MarginLayoutParams lp,
            boolean isOpening, boolean usingCustomShape, DeviceProfile dp) {
        mIsAdaptiveIcon = drawable instanceof AdaptiveIconDrawable;
        if (mIsAdaptiveIcon) {
            mIsFolderIcon = drawable instanceof FolderAdaptiveIcon;
            final ThemeManager themeManager = ThemeManager.INSTANCE.get(getContext());
            mIsBigFolderIcon = mIsFolderIcon
                    && ((FolderAdaptiveIcon) drawable).isBigFolder();
            if (mIsBigFolderIcon) {
                mCurrentShape = new ShapeDelegate.RoundedSquare(BIG_FOLDER_RADIUS_RATIO);
            } else if (mIsFolderIcon) {
                mCurrentShape = themeManager.getFolderShape();
            } else if (usingCustomShape) {
                mCurrentShape = themeManager.getIconShape();
            } else {
                mCurrentShape = ThemeManager.DEFAULT_SHAPE_DELEGATE;
            }

            AdaptiveIconDrawable adaptiveIcon = (AdaptiveIconDrawable) drawable;
            Drawable background = adaptiveIcon.getBackground();
            if (background == null) {
                background = new ColorDrawable(Color.TRANSPARENT);
            }
            mBackground = background;
            Drawable foreground = adaptiveIcon.getForeground();
            if (foreground == null) {
                foreground = new ColorDrawable(Color.TRANSPARENT);
            }
            mForeground = foreground;

            final int originalHeight = lp.height;
            final int originalWidth = lp.width;
            mOriginalWidth = originalWidth;
            mOriginalHeight = originalHeight;

            int blurMargin = mBlurSizeOutline / 2;
            mFinalDrawableBounds.set(0, 0, originalWidth, originalHeight);

            if (!mIsFolderIcon && !mIsMultiSpanSuperIcon) {
                mFinalDrawableBounds.inset(iconOffset - blurMargin, iconOffset - blurMargin);
            }
            mForegroundBounds.set(mFinalDrawableBounds);
            if (!mIsFolderIcon && Themes.isNosThemedIconsEnabled(getContext())) {
                mForegroundBounds.inset(mFinalDrawableBounds.width() / 4,
                        mFinalDrawableBounds.height() / 4);
            }
            mForeground.setBounds(mForegroundBounds);
            mBackground.setBounds(mFinalDrawableBounds);

            mStartRevealRect.set(0, 0, originalWidth, originalHeight);

            if (!mIsFolderIcon && !mIsMultiSpanSuperIcon) {
                Utilities.scaleRectAboutCenter(mStartRevealRect, ICON_VISIBLE_AREA_FACTOR);
            }

            float aspectRatio = dp.getDeviceProperties().getAspectRatio();
            if (dp.getDeviceProperties().isLandscape()) {
                lp.width = (int) Math.max(lp.width, lp.height * aspectRatio);
                if (mIsMultiSpanSuperIcon && aspectRatio > 0) {
                    lp.height = (int) Math.max(lp.height, Math.ceil(originalWidth / aspectRatio));
                }
            } else {
                lp.height = (int) Math.max(lp.height, lp.width * aspectRatio);
                if (mIsMultiSpanSuperIcon && aspectRatio > 0) {
                    lp.width = (int) Math.max(lp.width, Math.ceil(originalHeight / aspectRatio));
                }
            }

            int left = mIsRtl
                    ? dp.getDeviceProperties().getWidthPx() - lp.getMarginStart() - lp.width
                    : lp.leftMargin;
            layout(left, lp.topMargin, left + lp.width, lp.topMargin + lp.height);

            if (mIsMultiSpanSuperIcon) {
                if (isOpening) {
                    mOutline.set(0, 0, originalWidth, originalHeight);
                    mTaskCornerRadius = mSuperIconCornerRadius;
                } else {
                    mOutline.set(0, 0, lp.width, lp.height);
                }
                updateMultiSpanSuperIconBounds();
            } else {
                float scale = Math.max((float) lp.height / originalHeight,
                        (float) lp.width / originalWidth);
                float bgDrawableStartScale;
                if (isOpening) {
                    bgDrawableStartScale = 1f;
                    mOutline.set(0, 0, originalWidth, originalHeight);
                } else {
                    bgDrawableStartScale = scale;
                    mOutline.set(0, 0, lp.width, lp.height);
                }
                setBackgroundDrawableBounds(bgDrawableStartScale,
                        dp.getDeviceProperties().isLandscape());
            }
            mEndRevealRect.set(0, 0, lp.width, lp.height);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(mOutline, mTaskCornerRadius);
                }
            });
            setClipToOutline(true);
        } else {
            setBackground(drawable);
            setClipToOutline(false);
        }

        invalidate();
        invalidateOutline();
    }

    @Override
    public void setClipPath(PathWrapper clipPath) {
        mClipPath = clipPath;
        invalidate();
    }

    void setSplashBackgroundColor(int color) {
        mSplashBackground = new ColorDrawable(color | 0xFF000000);
        invalidate();
    }

    @Override
    public void draw(Canvas canvas) {
        int count1 = canvas.save();
        if (mClipPath != null) {
            canvas.clipPath(mClipPath.getPath());
        }
        int count2 = canvas.save();
        if (mBackground != null) {
            mBackground.draw(canvas);
            if (mSplashBackground != null && !mIsMultiSpanSuperIcon && mSplashAmount > 0f) {
                mSplashBackground.setBounds(mBackground.getBounds());
                mSplashBackground.setAlpha(Math.round(mSplashAmount * 255));
                mSplashBackground.draw(canvas);
            }
        }
        if (mIsMultiSpanSuperIcon && mSuperIconSourceView != null) {
            if (mForegroundAlpha > 0) {
                int baseW = mOriginalWidth > 0 ? mOriginalWidth : mOutline.width();
                int baseH = mOriginalHeight > 0 ? mOriginalHeight : mOutline.height();
                Rect contentBounds = new Rect(
                        Math.round(mOutline.centerX() - baseW / 2f),
                        Math.round(mOutline.centerY() - baseH / 2f),
                        Math.round(mOutline.centerX() + baseW / 2f),
                        Math.round(mOutline.centerY() + baseH / 2f));
                if (mForegroundAlpha < 255) {
                    int alphaCount = canvas.saveLayerAlpha(contentBounds.left, contentBounds.top,
                            contentBounds.right, contentBounds.bottom, mForegroundAlpha);
                    mSuperIconSourceView.drawSuperIconContentForFloatingView(canvas, contentBounds);
                    canvas.restoreToCount(alphaCount);
                } else {
                    mSuperIconSourceView.drawSuperIconContentForFloatingView(canvas, contentBounds);
                }
            }
        } else if (mForeground != null) {
            mForeground.draw(canvas);
        }
        canvas.restoreToCount(count2);
        super.draw(canvas);
        if (mTaskViewArtist != null) {
            canvas.saveLayerAlpha(
                    0,
                    0,
                    mTaskViewArtist.taskViewDrawWidth,
                    mTaskViewArtist.taskViewDrawHeight,
                    mTaskViewArtist.taskViewDrawAlpha);
            float drawScale = mTaskViewArtist.taskViewDrawScale;
            canvas.translate(drawScale * mTaskViewArtist.taskViewTranslationX,
                    drawScale * mTaskViewArtist.taskViewTranslationY);
            canvas.scale(drawScale, drawScale);
            mTaskViewArtist.taskViewDrawCallback.accept(canvas);
        }
        canvas.restoreToCount(count1);
    }

    void recycle() {
        setBackground(null);
        mIsAdaptiveIcon = false;
        mIsFolderIcon = false;
        mIsMultiSpanSuperIcon = false;
        mOriginalWidth = 0;
        mOriginalHeight = 0;
        mSuperIconSpanX = 1;
        mSuperIconSpanY = 1;
        mSuperIconCornerRadius = 0f;
        mForegroundAlpha = 255;
        mSuperIconSourceView = null;
        mForeground = null;
        mBackground = null;
        mSplashBackground = null;
        mClipPath = null;
        mFinalDrawableBounds.setEmpty();
        if (mRevealAnimator != null) {
            mRevealAnimator.cancel();
        }
        mRevealAnimator = null;
        mTaskCornerRadius = 0;
        mOutline.setEmpty();
        mTaskViewArtist = null;
    }

    /**
     * Utility class to help draw a {@link com.android.quickstep.views.TaskView} within
     * a {@link ClipIconView} bounds.
     */
    public static class TaskViewArtist {

        public final Consumer<Canvas> taskViewDrawCallback;
        public final float taskViewTranslationX;
        public final float taskViewTranslationY;
        public final float taskViewMinSize;
        public final boolean drawForPortraitLayout;

        public int taskViewDrawAlpha;
        public float taskViewDrawScale;
        public int taskViewDrawWidth;
        public int taskViewDrawHeight;

        public TaskViewArtist(
                Consumer<Canvas> taskViewDrawCallback,
                float taskViewTranslationX,
                float taskViewTranslationY,
                float taskViewMinSize,
                boolean drawForPortraitLayout) {
            this.taskViewDrawCallback = taskViewDrawCallback;
            this.taskViewTranslationX = taskViewTranslationX;
            this.taskViewTranslationY = taskViewTranslationY;
            this.taskViewMinSize = taskViewMinSize;
            this.drawForPortraitLayout = drawForPortraitLayout;
        }
    }
}
