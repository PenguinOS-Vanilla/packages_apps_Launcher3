/*
 * Copyright (C) 2026 The PenguinOS Project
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

package com.android.launcher3.allapps;

import static com.android.app.animation.Interpolators.DECELERATE;
import static com.android.app.animation.Interpolators.LINEAR;
import static com.android.launcher3.util.Executors.MAIN_EXECUTOR;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.BubbleTextView;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.DropTarget;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.folder.FolderIcon;
import com.android.launcher3.folder.LargeFolderPreview;
import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.util.Themes;
import com.android.launcher3.dragndrop.DragController;
import com.android.launcher3.dragndrop.DragOptions;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.BaseDragLayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class CaddyCategoryView extends AbstractFloatingView {

    private static final int MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static final int SIDE_MARGIN_DP = 20;
    private static final int TITLE_TOP_DP = 120;
    private static final int COLUMNS = 4;
    private static final int TABLET_WIDTH_DP = 600;
    private static final int SCRIM_ALPHA = 0x59;
    // Springs timed from iOS's App Library.
    private static final float SPRING_OMEGA = 13f;
    private static final long STAGGER = 6;
    private static final int MAX_STAGGER_STEPS = 5;
    private static final long SETTLE_DURATION = 560;
    private static final long BEHIND_OUT = 110;
    private static final long BEHIND_RETURN_DELAY = 160;
    private static final long BEHIND_RETURN = 400;
    private static final long TITLE_IN_DELAY = 110;
    private static final long TITLE_IN = 120;
    private static final long TITLE_OUT = 110;
    private static final float BEHIND_SCALE = 0.92f;

    private final ActivityContext mActivityContext;
    private final Rect mTileRect = new Rect();
    private final List<BubbleTextView> mIcons = new ArrayList<>();
    private final Rect mTmpRect = new Rect();

    private TextView mTitle;
    private ScrollView mScroller;
    private FolderIcon mTile;
    private View mGridBehind;
    private ValueAnimator mAnimator;
    private boolean mClosing;
    // From the card (0) to its place (1). A run reversed midway carries on from there.
    private float[] mProgress;
    private float[] mStartProgress;
    private float mBehind;
    private float mStartBehind;
    private float mTitleAlpha;
    private float mStartTitle;

    private float[] mFromX;
    private float[] mFromY;
    private float[] mFromScale;
    private boolean[] mDrawnInTile;

    private final DragController.DragListener mDragListener = new DragController.DragListener() {
        @Override
        public void onDragStart(DropTarget.DragObject dragObject, DragOptions options) {
            close(false);
        }

        @Override
        public void onDragEnd() {
            DragController dc = mActivityContext.getDragController();
            if (dc != null) dc.removeDragListener(this);
        }
    };

    private final OnAttachStateChangeListener mTileDetachListener =
            new OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) { }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    MAIN_EXECUTOR.post(() -> {
                        if (!mIsOpen) return;
                        mIsOpen = false;
                        closeComplete();
                    });
                }
            };

    public CaddyCategoryView(Context context) {
        this(context, null);
    }

    public CaddyCategoryView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mActivityContext = ActivityContext.lookupContext(context);
    }

    public static CaddyCategoryView show(FolderIcon tile) {
        ActivityContext activityContext = ActivityContext.lookupContext(tile.getContext());
        AbstractFloatingView.closeAllOpenViewsExcept(activityContext, false, TYPE_TASKBAR_ALL_APPS);
        BaseDragLayer<?> dragLayer = activityContext.getDragLayer();

        CaddyCategoryView view = new CaddyCategoryView(tile.getContext());
        view.populate(tile);
        BaseDragLayer.LayoutParams lp = new BaseDragLayer.LayoutParams(MATCH_PARENT, MATCH_PARENT);
        lp.ignoreInsets = true;
        dragLayer.addView(view, lp);
        view.mIsOpen = true;
        tile.addOnAttachStateChangeListener(view.mTileDetachListener);
        view.animateOpenFrom(tile);
        return view;
    }

    private void populate(FolderIcon tile) {
        FolderInfo info = (tile.getTag() instanceof FolderInfo) ? (FolderInfo) tile.getTag() : null;
        Context context = getContext();
        mTile = tile;

        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
        setScrimAlpha(0);
        int side = dp(SIDE_MARGIN_DP);
        Rect insets = mActivityContext.getDeviceProfile().getInsets();
        Rect sheet = sheetRect(tile);
        int width = mActivityContext.getDragLayer().getWidth();
        int left = sheet != null ? Math.max(0, sheet.left) : 0;
        int right = sheet != null ? Math.max(0, width - sheet.right) : 0;
        int top = insets.top + dp(TITLE_TOP_DP);
        if (sheet != null) top = Math.max(top, sheet.top + dp(SIDE_MARGIN_DP));
        setPadding(left + side, top, right + side, insets.bottom);
        int cellW = Math.max(1, (width - left - right - 2 * side) / columns());
        if (info != null) setAccessibilityPaneTitle(info.title);

        mTitle = new TextView(context);
        mTitle.setText(info != null ? info.title : "");
        mTitle.setTextColor(Themes.getAttrColor(context, R.attr.folderTextColor));
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        mTitle.setTypeface(Typeface.create(
                Typeface.create("google-sans-flex", Typeface.NORMAL), 700, false));
        mTitle.setPadding(dp(4), 0, dp(4), dp(16));
        addView(mTitle, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        DeviceProfile dp = mActivityContext.getDeviceProfile();
        int cellH = dp.getAllAppsProfile().getCellHeightPx();
        mScroller = new ScrollView(context);
        mScroller.setClipChildren(false);
        mScroller.setClipToPadding(false);
        mScroller.setVerticalScrollBarEnabled(false);
        GridLayout grid = new GridLayout(context);
        grid.setColumnCount(columns());
        grid.setClipChildren(false);
        if (info != null) {
            List<ItemInfo> contents = new ArrayList<>(info.getContents());
            contents.sort(Comparator.comparingInt(item -> item.rank));
            for (ItemInfo item : contents) {
                if (!(item instanceof WorkspaceItemInfo)) {
                    continue;
                }
                BubbleTextView icon = (BubbleTextView) LayoutInflater.from(context)
                        .inflate(R.layout.all_apps_icon, grid, false);
                icon.reset();
                icon.applyFromWorkspaceItem((WorkspaceItemInfo) item);
                icon.verifyHighRes();
                icon.setOnClickListener(mActivityContext.getItemOnClickListener());
                View.OnLongClickListener longClick =
                        mActivityContext.getAllAppsItemLongClickListener();
                icon.setOnLongClickListener(v -> {
                    DragController dc = mActivityContext.getDragController();
                    if (dc != null) dc.addDragListener(mDragListener);
                    return longClick != null && longClick.onLongClick(v);
                });
                icon.setCustomActionsListener(
                        mActivityContext.getAllAppsItemCustomActionsListener());
                GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
                glp.width = cellW;
                glp.height = cellH;
                icon.setLayoutParams(glp);
                grid.addView(icon);
                mIcons.add(icon);
            }
        }

        mScroller.addView(grid, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        addView(mScroller, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f));
    }

    private void animateOpenFrom(FolderIcon tile) {
        mActivityContext.getDragLayer().getDescendantRectRelativeToSelf(tile, mTileRect);
        mGridBehind = gridHolding(tile);
        // The first frame comes out at full size, so it is drawn unseen.
        setAlpha(0f);
        getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                getViewTreeObserver().removeOnPreDrawListener(this);
                measureFlights();
                if (mGridBehind != null) {
                    mGridBehind.setPivotX(mTileRect.centerX());
                    mGridBehind.setPivotY(mTileRect.centerY());
                    mGridBehind.setLayerType(LAYER_TYPE_HARDWARE, null);
                }
                applyProgress();
                post(() -> {
                    if (!mIsOpen || mClosing) return;
                    setAlpha(1f);
                    setTileIconsHidden(true);
                    runTo(1f, null);
                });
                return true;
            }
        });
    }

    private void measureFlights() {
        int count = mIcons.size();
        mFromX = new float[count];
        mFromY = new float[count];
        mFromScale = new float[count];
        mDrawnInTile = new boolean[count];
        mProgress = new float[count];
        mStartProgress = new float[count];
        LargeFolderPreview preview = mTile.getLargeFolderPreview();
        BaseDragLayer<?> dragLayer = mActivityContext.getDragLayer();
        Rect dest = new Rect();
        for (int i = 0; i < count; i++) {
            BubbleTextView icon = mIcons.get(i);
            icon.getIconBounds(mTmpRect);
            icon.setPivotX(mTmpRect.exactCenterX());
            icon.setPivotY(mTmpRect.exactCenterY());
            dragLayer.getDescendantRectRelativeToSelf(icon, dest);
            float destX = dest.left + mTmpRect.exactCenterX();
            float destY = dest.top + mTmpRect.exactCenterY();
            int destSize = Math.max(1, mTmpRect.width());

            if (preview != null) {
                preview.getItemRect(i, mTmpRect);
            } else {
                mTmpRect.setEmpty();
            }
            mDrawnInTile[i] = !mTmpRect.isEmpty();
            float srcX = mTileRect.left + mTmpRect.exactCenterX();
            float srcY = mTileRect.top + mTmpRect.exactCenterY();
            mFromX[i] = srcX - destX;
            mFromY[i] = srcY - destY;
            mFromScale[i] = mDrawnInTile[i] ? (float) mTmpRect.width() / destSize : 0.2f;
        }
    }

    private int columns() {
        float density = getResources().getDisplayMetrics().density;
        int widthDp = Math.round(mActivityContext.getDragLayer().getWidth() / density);
        if (widthDp < TABLET_WIDTH_DP) return COLUMNS;
        return Math.max(COLUMNS, mActivityContext.getDeviceProfile().getAllAppsProfile()
                .getNumShownAllAppsColumns());
    }

    @Nullable
    private Rect sheetRect(FolderIcon tile) {
        for (ViewParent p = tile.getParent(); p instanceof View; p = p.getParent()) {
            if (p instanceof ActivityAllAppsContainerView<?> apps) {
                View sheet = apps.getVisibleContainerView();
                if (sheet == null || sheet.getWidth() == 0) return null;
                Rect rect = new Rect();
                mActivityContext.getDragLayer().getDescendantRectRelativeToSelf(sheet, rect);
                return rect;
            }
        }
        return null;
    }

    @Nullable
    private static View gridHolding(FolderIcon tile) {
        for (ViewParent p = tile.getParent(); p instanceof View; p = p.getParent()) {
            if (p instanceof ActivityAllAppsContainerView) {
                return (View) p;
            }
        }
        return null;
    }

    private void runTo(float target, @Nullable Runnable onEnd) {
        if (mAnimator != null) {
            mAnimator.removeAllListeners();
            mAnimator.cancel();
        }
        mClosing = target == 0f;
        System.arraycopy(mProgress, 0, mStartProgress, 0, mProgress.length);
        mStartBehind = mBehind;
        mStartTitle = mTitleAlpha;
        mAnimator = ValueAnimator.ofFloat(0f, 1f);
        mAnimator.setDuration(SETTLE_DURATION + STAGGER * MAX_STAGGER_STEPS);
        mAnimator.setInterpolator(LINEAR);
        mAnimator.addUpdateListener(a -> {
            step(a.getCurrentPlayTime(), target);
            applyProgress();
        });
        mAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                step(Long.MAX_VALUE / 2, target);
                applyProgress();
                if (onEnd != null) {
                    onEnd.run();
                }
            }
        });
        mAnimator.start();
    }

    private void step(long elapsed, float target) {
        int count = mProgress.length;
        for (int i = 0; i < count; i++) {
            int order = mClosing ? count - 1 - i : i;
            long delay = STAGGER * Math.min(order, MAX_STAGGER_STEPS);
            float s = spring(elapsed - delay);
            mProgress[i] = mStartProgress[i] + (target - mStartProgress[i]) * s;
        }
        if (mClosing) {
            mBehind = mStartBehind * (1f - DECELERATE.getInterpolation(
                    phase(elapsed, BEHIND_RETURN_DELAY, BEHIND_RETURN)));
            mTitleAlpha = mStartTitle * (1f - phase(elapsed, 0, TITLE_OUT));
        } else {
            mBehind = mStartBehind + (1f - mStartBehind) * DECELERATE.getInterpolation(
                    phase(elapsed, 0, BEHIND_OUT));
            mTitleAlpha = mStartTitle + (1f - mStartTitle)
                    * phase(elapsed, TITLE_IN_DELAY, TITLE_IN);
        }
    }

    private static float phase(long elapsed, long delay, long duration) {
        return Utilities.boundToRange((elapsed - delay) / (float) duration, 0f, 1f);
    }

    /** A critically damped spring from rest, scaled so it ends exactly at 1. */
    private static float spring(long elapsedMs) {
        if (elapsedMs <= 0) return 0f;
        float end = springRaw(SETTLE_DURATION / 1000f);
        return Math.min(1f, springRaw(elapsedMs / 1000f) / end);
    }

    private static float springRaw(float seconds) {
        float wt = SPRING_OMEGA * seconds;
        return 1f - (1f + wt) * (float) Math.exp(-wt);
    }

    private void applyProgress() {
        for (int i = 0; i < mIcons.size(); i++) {
            BubbleTextView icon = mIcons.get(i);
            float progress = mProgress[i];
            float remaining = 1f - progress;
            icon.setTranslationX(mFromX[i] * remaining);
            icon.setTranslationY(mFromY[i] * remaining);
            float scale = Utilities.mapRange(progress, mFromScale[i], 1f);
            icon.setScaleX(scale);
            icon.setScaleY(scale);
            icon.setAlpha(mDrawnInTile[i] ? 1f : mTitleAlpha * progress);
            icon.getFloatingViewTextAlpha().setValue(mTitleAlpha);
        }
        mTitle.setAlpha(mTitleAlpha);
        float lead = mProgress.length > 0 ? mProgress[0] : mTitleAlpha;
        mTitle.setTranslationY(dp(12) * (1f - lead));
        if (mGridBehind != null) {
            mGridBehind.setAlpha(1f - mBehind);
            float behind = Utilities.mapRange(mBehind, 1f, BEHIND_SCALE);
            mGridBehind.setScaleX(behind);
            mGridBehind.setScaleY(behind);
        }
        setScrimAlpha(Math.round(SCRIM_ALPHA * mBehind));
    }

    private void setTileIconsHidden(boolean hidden) {
        LargeFolderPreview preview = mTile != null ? mTile.getLargeFolderPreview() : null;
        if (preview != null) {
            preview.setIconsHidden(hidden);
        }
    }

    private void setScrimAlpha(int alpha) {
        setBackgroundColor(Color.argb(Math.max(0, Math.min(255, alpha)), 0, 0, 0));
    }

    @Override
    protected void handleClose(boolean animate) {
        if (!mIsOpen) {
            return;
        }
        mIsOpen = false;
        DragController dragController = mActivityContext.getDragController();
        if (!animate || mFromX == null
                || (dragController != null && dragController.isDragging())) {
            closeComplete();
            return;
        }
        mScroller.scrollTo(0, 0);
        runTo(0f, this::closeComplete);
    }

    private void closeComplete() {
        if (mAnimator != null) {
            mAnimator.removeAllListeners();
            mAnimator.cancel();
            mAnimator = null;
        }
        setTileIconsHidden(false);
        DragController dc = mActivityContext.getDragController();
        if (dc != null) dc.removeDragListener(mDragListener);
        if (mTile != null) mTile.removeOnAttachStateChangeListener(mTileDetachListener);
        if (mGridBehind != null) {
            mGridBehind.setLayerType(LAYER_TYPE_NONE, null);
            mGridBehind.setAlpha(1f);
            mGridBehind.setScaleX(1f);
            mGridBehind.setScaleY(1f);
            mGridBehind = null;
        }
        if (getParent() instanceof ViewGroup parent) {
            parent.removeView(this);
        }
    }

    @Override
    public boolean onControllerInterceptTouchEvent(MotionEvent ev) {
        if (ev.getAction() != MotionEvent.ACTION_DOWN) {
            return false;
        }
        BaseDragLayer<?> dragLayer = mActivityContext.getDragLayer();
        for (BubbleTextView icon : mIcons) {
            if (dragLayer.isEventOverView(icon, ev)) {
                return false;
            }
        }
        close(true);
        return true;
    }

    @Override
    public boolean onControllerTouchEvent(MotionEvent ev) {
        return false;
    }

    @Override
    protected boolean isOfType(int type) {
        return (type & TYPE_CADDY_CATEGORY) != 0;
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }
}
