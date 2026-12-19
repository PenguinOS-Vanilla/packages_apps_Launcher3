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

package com.android.quickstep;

import static android.app.WindowConfiguration.ACTIVITY_TYPE_STANDARD;
import static android.app.WindowConfiguration.WINDOWING_MODE_FREEFORM;
import static android.view.WindowManager.TRANSIT_CHANGE;
import static android.view.WindowManager.TRANSIT_OPEN;
import static android.view.WindowManager.TRANSIT_TO_FRONT;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherApps;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.window.IRemoteTransitionFinishedCallback;
import android.window.RemoteTransition;
import android.window.RemoteTransitionStub;
import android.window.TransitionInfo;

import android.animation.ValueAnimator;

import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import com.android.app.animation.Interpolators;
import com.android.launcher3.R;
import com.android.launcher3.util.Executors;
import com.android.launcher3.views.BaseDragLayer;
import com.android.systemui.shared.system.ActivityManagerWrapper;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

public final class PenguinFloatTargets {

    public static final int NONE = 0;
    public static final int SPLIT = 1;
    public static final int FLOAT = 2;

    public static boolean isEnabled(Context context) {
        return Settings.Global.getInt(context.getContentResolver(),
                "penguin_floating_windows", 0) != 0;
    }

    /**
     * The small window spot in the top right corner, filling leftwards past other floating
     * windows; WM Shell parks the window on the same grid.
     */
    public static Rect slotBounds(Context context, int displayWidth, int displayHeight,
            int topInset, int taskId) {
        final float density = context.getResources().getDisplayMetrics().density;
        final int margin = Math.round(10 * density);
        final float scale = Math.min(0.3f, 240f * density / Math.max(1, displayWidth));
        final int width = Math.round(displayWidth * scale);
        final int height = Math.round(displayHeight * scale);
        final ArrayList<Rect> others = new ArrayList<>();
        for (ActivityManager.RunningTaskInfo info
                : ActivityManagerWrapper.getInstance().getRunningTasks(false)) {
            if (info.taskId != taskId && info.isVisible
                    && info.getWindowingMode() == WINDOWING_MODE_FREEFORM) {
                others.add(info.configuration.windowConfiguration.getBounds());
            }
        }
        final int columns = Math.max(1, (displayWidth - margin) / (width + margin));
        for (int i = 0; ; i++) {
            final int right = displayWidth - margin - (i % columns) * (width + margin);
            final int top = topInset + margin + (i / columns) * (height + margin);
            if (top + height > displayHeight) break;
            final Rect slot = new Rect(right - width, top, right, top + height);
            boolean free = true;
            for (Rect other : others) {
                if (Rect.intersects(slot, other)) {
                    free = false;
                    break;
                }
            }
            if (free) return slot;
        }
        final int top = topInset + margin;
        return new Rect(displayWidth - margin - width, top, displayWidth - margin, top + height);
    }

    /**
     * Opens an app as a small floating window: its running task if it has one, else a new one.
     */
    public static void launchApp(Context context, ComponentName component, UserHandle user) {
        final WindowMetrics metrics =
                context.getSystemService(WindowManager.class).getCurrentWindowMetrics();
        final Rect display = metrics.getBounds();
        final int top = metrics.getWindowInsets()
                .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
        int taskId = -1;
        for (ActivityManager.RunningTaskInfo info
                : ActivityManagerWrapper.getInstance().getRunningTasks(false)) {
            final ComponentName base = info.baseActivity != null ? info.baseActivity
                    : info.baseIntent != null ? info.baseIntent.getComponent() : null;
            if (base != null && info.userId == user.getIdentifier()
                    && base.getPackageName().equals(component.getPackageName())
                    && info.getActivityType() == ACTIVITY_TYPE_STANDARD) {
                taskId = info.taskId;
                break;
            }
        }
        final ActivityOptions options = ActivityOptions.makeBasic();
        options.setLaunchWindowingMode(WINDOWING_MODE_FREEFORM);
        options.setLaunchBounds(slotBounds(context, display.width(), display.height(), top,
                taskId));
        if (taskId != -1
                && ActivityManagerWrapper.getInstance().startActivityFromRecents(taskId, options)) {
            return;
        }
        final LauncherApps apps = context.getSystemService(LauncherApps.class);
        if (apps != null) apps.startMainActivity(component, user, null, options.toBundle());
    }

    public static void launch(int taskId, Rect bounds, Runnable onShown) {
        final ActivityOptions options = ActivityOptions.makeBasic();
        options.setLaunchWindowingMode(WINDOWING_MODE_FREEFORM);
        options.setLaunchBounds(bounds);
        options.setDisableStartingWindow(true);
        options.setRemoteTransition(new RemoteTransition(new Arrive(taskId, bounds, onShown),
                "PenguinFloatArrive"));
        if (!ActivityManagerWrapper.getInstance().startActivityFromRecents(taskId, options)) {
            onShown.run();
        }
    }

    public static View showStandIn(ViewGroup parent, Bitmap shot, Rect bounds, float radius) {
        final ImageView view = new ImageView(parent.getContext());
        view.setImageBitmap(shot);
        view.setScaleType(ImageView.ScaleType.FIT_XY);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
        final BaseDragLayer.LayoutParams lp =
                new BaseDragLayer.LayoutParams(bounds.width(), bounds.height());
        lp.customPosition = true;
        lp.x = bounds.left;
        lp.y = bounds.top;
        parent.addView(view, lp);
        return view;
    }

    private static final class Arrive extends RemoteTransitionStub {
        private final int mTaskId;
        private final Rect mFrom;
        private final Runnable mOnShown;
        private ValueAnimator mAnimator;
        private boolean mTerminal;

        Arrive(int taskId, Rect from, Runnable onShown) {
            mTaskId = taskId;
            mFrom = new Rect(from);
            mOnShown = onShown;
        }

        @Override
        public void startAnimation(IBinder transition, TransitionInfo info,
                SurfaceControl.Transaction t, IRemoteTransitionFinishedCallback finishCallback) {
            Executors.MAIN_EXECUTOR.execute(() -> start(info, t, finishCallback));
        }

        @Override
        public void onTransitionConsumed(IBinder transition, boolean aborted) {
            Executors.MAIN_EXECUTOR.execute(() -> {
                if (mTerminal) {
                    return;
                }
                // Someone else owns the window now: stop writing to it and drop the picture.
                mTerminal = true;
                stopAnimator();
                mOnShown.run();
            });
        }

        private void start(TransitionInfo info, SurfaceControl.Transaction t,
                IRemoteTransitionFinishedCallback finishCallback) {
            TransitionInfo.Change task = null;
            for (TransitionInfo.Change change : info.getChanges()) {
                final ActivityManager.RunningTaskInfo taskInfo = change.getTaskInfo();
                if (taskInfo != null && taskInfo.taskId == mTaskId) {
                    task = change;
                }
                final int mode = change.getMode();
                if (mode == TRANSIT_OPEN || mode == TRANSIT_TO_FRONT || mode == TRANSIT_CHANGE) {
                    t.show(change.getLeash());
                    t.setAlpha(change.getLeash(), 1f);
                }
            }
            if (mTerminal) {
                t.apply();
                try {
                    finishCallback.onTransitionFinished(null, null);
                } catch (RemoteException e) {
                }
                return;
            }
            if (task == null || task.getTaskInfo().getWindowingMode()
                    != WINDOWING_MODE_FREEFORM || task.getEndAbsBounds().isEmpty()) {
                t.apply();
                finish(finishCallback, null);
                return;
            }
            if (task.getSnapshot() != null) {
                t.hide(task.getSnapshot());
            }
            final SurfaceControl leash = task.getLeash();
            final Rect to = new Rect(task.getEndAbsBounds());
            // Round from the first frame; WM Shell keeps the same radius once it takes over.
            final float radius = 18 * Resources.getSystem().getDisplayMetrics().density;
            // Where the window sits while the transition animates; the leash may still be at
            // its old full screen spot, so always place it, even when nothing needs to move.
            float animX = task.getEndRelOffset().x;
            float animY = task.getEndRelOffset().y;
            if (task.getParent() == null) {
                final int root = info.findRootIndex(task.getEndDisplayId());
                if (root >= 0) {
                    animX = to.left - info.getRoot(root).getOffset().x;
                    animY = to.top - info.getRoot(root).getOffset().y;
                }
            }
            final SurfaceControl.Transaction done = new SurfaceControl.Transaction()
                    .setMatrix(leash, 1, 0, 0, 1)
                    .setPosition(leash, task.getEndRelOffset().x, task.getEndRelOffset().y)
                    .setWindowCrop(leash, to.width(), to.height())
                    .setCornerRadius(leash, radius);
            t.setWindowCrop(leash, to.width(), to.height());
            final float sx = mFrom.isEmpty() ? 1f : (float) mFrom.width() / to.width();
            final float sy = mFrom.isEmpty() ? 1f : (float) mFrom.height() / to.height();
            final float dx = mFrom.isEmpty() ? 0f : mFrom.left - to.left;
            final float dy = mFrom.isEmpty() ? 0f : mFrom.top - to.top;
            if (dx == 0 && dy == 0 && sx == 1f && sy == 1f) {
                t.setMatrix(leash, 1, 0, 0, 1).setPosition(leash, animX, animY)
                        .setCornerRadius(leash, radius);
                t.apply();
                finish(finishCallback, done);
                return;
            }
            final float x = animX;
            final float y = animY;
            t.setMatrix(leash, sx, 0, 0, sy).setPosition(leash, x + dx, y + dy)
                    .setCornerRadius(leash, radius / sx);
            t.apply();
            mAnimator = ValueAnimator.ofFloat(0f, 1f);
            mAnimator.setDuration(320);
            mAnimator.setInterpolator(Interpolators.EMPHASIZED_DECELERATE);
            mAnimator.addUpdateListener(a -> {
                if (mTerminal || !leash.isValid()) {
                    return;
                }
                final float f = (float) a.getAnimatedValue();
                final SurfaceControl.Transaction step = new SurfaceControl.Transaction();
                final float scaleX = sx + (1f - sx) * f;
                step.setMatrix(leash, scaleX, 0, 0, sy + (1f - sy) * f);
                step.setCornerRadius(leash, radius / scaleX);
                step.setPosition(leash, x + dx * (1f - f), y + dy * (1f - f));
                step.apply();
            });
            mAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    finish(finishCallback, done);
                }
            });
            mAnimator.start();
        }

        private void stopAnimator() {
            if (mAnimator != null) {
                mAnimator.removeAllUpdateListeners();
                mAnimator.removeAllListeners();
                mAnimator.cancel();
                mAnimator = null;
            }
        }

        private void finish(IRemoteTransitionFinishedCallback callback,
                SurfaceControl.Transaction t) {
            if (mTerminal) {
                return;
            }
            mTerminal = true;
            stopAnimator();
            Executors.MAIN_EXECUTOR.getHandler().postDelayed(mOnShown, 120);
            try {
                callback.onTransitionFinished(null, t);
            } catch (RemoteException e) {
                mOnShown.run();
            }
        }
    }

    private static final String TAG = "PenguinFloatTargets";
    private static final Object ROOT_TAG = new Object();
    private static WeakReference<PenguinFloatTargets> sActive;
    private static final long REMOVE_TIMEOUT_MS = 2000;

    private final Context mContext;
    private final ViewGroup mParent;
    private final DisplayMetrics mMetrics;
    private final TargetRoot mRoot;
    private final TargetCard mSplit;
    private final TargetCard mFloat;
    private final ArrayList<SpringAnimation> mSprings = new ArrayList<>();
    private final Runnable mRemoveFallback = this::destroy;
    private final float mTop;
    private final float mCardHeight;
    private float mWidth;
    private float mHeight;
    private int mTarget = NONE;
    private boolean mShown;
    private boolean mHiding;
    private boolean mStartingExit;
    private boolean mDestroyed;
    private boolean mDetaching;
    private boolean mFloatsHidden;
    private static boolean sTargetsHideFloats;
    private static boolean sOverviewHidesFloats;

    public PenguinFloatTargets(ViewGroup parent, int topInset) {
        mParent = parent;
        mContext = parent.getContext();
        mMetrics = mContext.getResources().getDisplayMetrics();
        mWidth = parent.getWidth() > 0 ? parent.getWidth() : mMetrics.widthPixels;
        mHeight = parent.getHeight() > 0 ? parent.getHeight() : mMetrics.heightPixels;
        mTop = topInset + dp(40);

        mRoot = new TargetRoot();
        mRoot.setTag(ROOT_TAG);
        mRoot.setClipChildren(false);
        mRoot.setClipToPadding(false);
        mRoot.setElevation(dp(32));
        mSplit = new TargetCard(R.drawable.penguin_float_target_split,
                R.string.penguin_float_target_split);
        mFloat = new TargetCard(R.drawable.penguin_float_target_float,
                R.string.penguin_float_target_float);
        mCardHeight = dp(12 + 24 + 4 + 12)
                + Math.max(mSplit.mNormalLabel.getHeight(), mFloat.mNormalLabel.getHeight());
        mSplit.setStartBounds(normalBounds(SPLIT));
        mFloat.setStartBounds(normalBounds(FLOAT));
        mRoot.addView(mSplit, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mRoot.addView(mFloat, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, mMetrics);
    }

    private RectF normalBounds(int target) {
        final float width = dp(160);
        final float gap = dp(8);
        final float left = target == SPLIT ? (mWidth - gap) / 2 - width
                : (mWidth + gap) / 2;
        return new RectF(left, mTop, left + width, mTop + mCardHeight);
    }

    private RectF selectedBounds(int target) {
        final float right = mWidth - dp(16);
        final float left = target == SPLIT ? dp(16) : right - dp(135);
        final float height = Math.min(dp(target == SPLIT ? 360 : 240),
                Math.max(mCardHeight, mHeight - mTop - dp(16)));
        return new RectF(left, mTop, right, mTop + height);
    }

    private RectF exitBounds(int target) {
        final float width = dp(160) / 2;
        final float left = target == SPLIT ? -width : mWidth;
        return new RectF(left, mTop, left + width, mTop + mCardHeight / 2);
    }

    /** Tears down a panel a previous gesture left behind, if any. */
    public static void removeStale(ViewGroup dragLayer) {
        final PenguinFloatTargets active = sActive != null ? sActive.get() : null;
        if (active != null) {
            active.destroy();
        }
        sActive = null;
    }

    public void show() {
        if (mShown || mDestroyed) {
            return;
        }
        removeStale(mParent);
        mShown = true;
        sActive = new WeakReference<>(this);
        // The overlay draws above every drag layer child, including the Recents task cards.
        mParent.getOverlay().add(mRoot);
        mRoot.measure(View.MeasureSpec.makeMeasureSpec(Math.round(mWidth),
                        View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(mHeight), View.MeasureSpec.EXACTLY));
        mRoot.layout(0, 0, Math.round(mWidth), Math.round(mHeight));
        animateTargets();
    }

    private boolean mInRow;

    public int update(float x, float y) {
        if (!mShown || mHiding || mDestroyed) {
            return NONE;
        }
        int target = NONE;
        final float halfNeutral = dp(60) / 2;
        // The row the zones live in; the other apps stay away while the app is held here.
        mInRow = y < mHeight * (mInRow ? 0.68f : 0.6f);
        if (y < mHeight * (mTarget == NONE ? 0.6f : 0.68f)) {
            if (x < mWidth / 2 - halfNeutral
                    && x < mWidth * (mTarget == SPLIT ? 0.45f : 0.38f)) {
                target = SPLIT;
            } else if (x > mWidth / 2 + halfNeutral
                    && x > mWidth * (mTarget == FLOAT ? 0.55f : 0.62f)) {
                target = FLOAT;
            }
        }
        if (target == mTarget) {
            return mTarget;
        }
        mTarget = target;
        if (target != NONE) {
            mRoot.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        setFloatsHidden(target != NONE);
        animateTargets();
        return mTarget;
    }

    private void animateTargets() {
        mSplit.animateTo(mTarget == SPLIT ? selectedBounds(SPLIT) : normalBounds(SPLIT),
                mTarget == FLOAT ? 0f : 1f, mTarget == SPLIT);
        mFloat.animateTo(mTarget == FLOAT ? selectedBounds(FLOAT) : normalBounds(FLOAT),
                mTarget == SPLIT ? 0f : 1f, mTarget == FLOAT);
    }

    public int getTarget() {
        return mTarget;
    }

    /** Whether the app is held up in the zones' row (selected or not). */
    public boolean isInRow() {
        return mShown && !mHiding && !mDestroyed && mInRow;
    }

    public void hide() {
        if (mHiding || mDestroyed) {
            return;
        }
        if (!mShown) {
            destroy();
            return;
        }
        cancelSprings();
        mHiding = true;
        mTarget = NONE;
        setFloatsHidden(false);
        mRoot.postDelayed(mRemoveFallback, REMOVE_TIMEOUT_MS);
        mStartingExit = true;
        mSplit.animateTo(exitBounds(SPLIT), 0f, false);
        mFloat.animateTo(exitBounds(FLOAT), 0f, false);
        mStartingExit = false;
        finishHideIfReady();
    }

    public void destroy() {
        if (mDestroyed) {
            return;
        }
        mDestroyed = true;
        mHiding = true;
        mTarget = NONE;
        mRoot.removeCallbacks(mRemoveFallback);
        mRoot.setVisibility(View.INVISIBLE);
        mRoot.setAlpha(0f);
        cancelSprings();
        // The parent is already removing a detaching root; don't remove it again from here.
        if (!mDetaching && mRoot.getParent() != null) {
            mParent.getOverlay().remove(mRoot);
        }
        if (sActive != null && sActive.get() == this) {
            sActive = null;
        }
        setFloatsHidden(false);
    }

    /** Hides floating windows over a target; Overview may still keep them hidden after. */
    private void setFloatsHidden(boolean hidden) {
        if (mFloatsHidden == hidden) return;
        mFloatsHidden = hidden;
        sTargetsHideFloats = hidden;
        pushFloatsHidden(mContext);
    }

    /** Overview hides floating windows while their cards are shown. */
    public static void setOverviewHidesFloats(Context context, boolean hidden) {
        sOverviewHidesFloats = hidden;
        pushFloatsHidden(context);
    }

    // The shell keeps one hidden state: send it what both the targets and Overview want.
    private static void pushFloatsHidden(Context context) {
        Log.d(TAG, "floats hidden: targets=" + sTargetsHideFloats
                + " overview=" + sOverviewHidesFloats);
        SystemUiProxy.INSTANCE.get(context)
                .setFloatingTasksHidden(sTargetsHideFloats || sOverviewHidesFloats);
    }

    private void cancelSprings() {
        for (SpringAnimation spring : mSprings) {
            spring.cancel();
        }
    }

    private void finishHideIfReady() {
        if (!mHiding || mStartingExit || mDestroyed) {
            return;
        }
        for (SpringAnimation spring : mSprings) {
            if (spring.isRunning()) {
                return;
            }
        }
        destroy();
    }

    private SpringAnimation spring(float start, boolean alpha,
            DynamicAnimation.OnAnimationUpdateListener updateListener) {
        final SpringAnimation spring = new SpringAnimation(new FloatValueHolder(start));
        spring.setSpring(new SpringForce().setStiffness(alpha ? 440f : 158f)
                .setDampingRatio(alpha ? 1f : 0.78f));
        spring.setMinimumVisibleChange(0.002f);
        spring.addUpdateListener(updateListener);
        spring.addEndListener((animation, canceled, value, velocity) -> {
            if (mHiding && !mDestroyed) {
                if (canceled) {
                    destroy();
                } else {
                    finishHideIfReady();
                }
            }
        });
        mSprings.add(spring);
        return spring;
    }

    private final class TargetRoot extends FrameLayout {
        TargetRoot() {
            super(PenguinFloatTargets.this.mContext);
        }

        void destroyTargets() {
            destroy();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            mDetaching = true;
            destroy();
            mDetaching = false;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (mDestroyed || mHiding || w <= 0 || h <= 0 || (w == mWidth && h == mHeight)) {
                return;
            }
            mWidth = w;
            mHeight = h;
            animateTargets();
        }
    }

    private final class TargetCard extends View {
        private final RectF mBounds = new RectF();
        private final Paint mBackground = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint mTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable mIcon;
        private final StaticLayout mNormalLabel;
        private final int mLabelRes;
        private final SpringAnimation[] mBoundsSprings = new SpringAnimation[4];
        private final SpringAnimation mScaleSpring;
        private final SpringAnimation mContentScaleSpring;
        private final SpringAnimation mAlphaSpring;
        private final SpringAnimation mBackgroundSpring;
        private StaticLayout mLabel;
        private float mScale = 0.9f;
        private float mContentScale = 1f;

        TargetCard(int iconRes, int labelRes) {
            super(PenguinFloatTargets.this.mContext);
            mLabelRes = labelRes;
            mIcon = mContext.getDrawable(iconRes).mutate();
            mTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            mTextPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 12, mMetrics));
            // Keeps the white label readable over light wallpapers.
            mTextPaint.setShadowLayer(dp(6), 0, dp(1), Color.argb(90, 0, 0, 0));
            mNormalLabel = makeLabel(labelRes, dp(160));
            mLabel = mNormalLabel;
            setContentDescription(mContext.getString(labelRes));
            setAlpha(0f);
            setColors(0.2f);
            for (int i = 0; i < mBoundsSprings.length; i++) {
                final int edge = i;
                mBoundsSprings[i] = spring(0f, false, (animation, value, velocity) -> {
                    switch (edge) {
                        case 0:
                            mBounds.left = value;
                            break;
                        case 1:
                            mBounds.top = value;
                            break;
                        case 2:
                            mBounds.right = value;
                            break;
                        case 3:
                            mBounds.bottom = value;
                            break;
                    }
                    invalidate();
                });
            }
            mScaleSpring = spring(mScale, false, (animation, value, velocity) -> {
                mScale = value;
                invalidate();
            });
            mContentScaleSpring = spring(mContentScale, false, (animation, value, velocity) -> {
                mContentScale = value;
                invalidate();
            });
            mAlphaSpring = spring(0f, true, (animation, value, velocity) ->
                    setAlpha(Math.max(0f, Math.min(1f, value))));
            mBackgroundSpring = spring(0.2f, true,
                    (animation, value, velocity) -> setColors(value));
        }

        private StaticLayout makeLabel(int labelRes, float width) {
            final String text = mContext.getString(labelRes);
            final int textWidth = Math.round(Math.max(dp(1), Math.min(dp(120), width - dp(48))));
            return StaticLayout.Builder.obtain(text, 0, text.length(), mTextPaint, textWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setIncludePad(false)
                    .setMaxLines(3)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build();
        }

        private void setColors(float backgroundAlpha) {
            final float alpha = Math.max(0.2f, Math.min(0.6f, backgroundAlpha));
            final int channel = Math.round(255 * (1f - (alpha - 0.2f) / 0.4f));
            final int color = Color.rgb(channel, channel, channel);
            mBackground.setColor(Color.argb(Math.round(255 * alpha), 255, 255, 255));
            mTextPaint.setColor(color);
            mIcon.setTint(color);
            invalidate();
        }

        void setStartBounds(RectF bounds) {
            mBounds.set(bounds);
            final float[] edges = {bounds.left, bounds.top, bounds.right, bounds.bottom};
            for (int i = 0; i < mBoundsSprings.length; i++) {
                mBoundsSprings[i].setStartValue(edges[i]);
            }
        }

        void animateTo(RectF bounds, float alpha, boolean hot) {
            final int labelRes = hot && mLabelRes == R.string.penguin_float_target_float
                    ? R.string.penguin_float_target_release : mLabelRes;
            mLabel = hot ? makeLabel(labelRes, bounds.width()) : mNormalLabel;
            setContentDescription(mContext.getString(labelRes));
            final float[] edges = {bounds.left, bounds.top, bounds.right, bounds.bottom};
            for (int i = 0; i < mBoundsSprings.length; i++) {
                mBoundsSprings[i].animateToFinalPosition(edges[i]);
            }
            mScaleSpring.animateToFinalPosition(1f);
            mContentScaleSpring.animateToFinalPosition(mHiding ? 0.5f : 1f);
            mAlphaSpring.animateToFinalPosition(alpha);
            mBackgroundSpring.animateToFinalPosition(hot ? 0.6f : 0.2f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            final int save = canvas.save();
            canvas.scale(mScale, mScale, mBounds.centerX(), mBounds.centerY());
            canvas.drawRoundRect(mBounds, dp(9), dp(9), mBackground);
            canvas.scale(mContentScale, mContentScale, mBounds.centerX(), mBounds.top);
            final float iconLeft = mBounds.centerX() - dp(12);
            final float iconTop = mBounds.top + dp(12);
            mIcon.setBounds(Math.round(iconLeft), Math.round(iconTop),
                    Math.round(iconLeft + dp(24)), Math.round(iconTop + dp(24)));
            mIcon.draw(canvas);
            canvas.translate(mBounds.centerX() - mLabel.getWidth() / 2f,
                    iconTop + dp(24 + 4));
            mLabel.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    public static RectF toRectF(Rect r) {
        return new RectF(r);
    }
}
