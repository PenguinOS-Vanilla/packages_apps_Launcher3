/* Copyright (C) 2026 The PenguinOS Project. SPDX-License-Identifier: Apache-2.0 */
package com.android.launcher3.util;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import com.android.internal.graphics.drawable.BackgroundBlurDrawable;

/** A live, bounded frost with a quiet rim; never blurs the icon artwork. */
public final class PenguinDockGlass extends Drawable {
    /** Shared dock material in renderengine BlurFilter; opt-in, independent of COS style. */
    public static final int MATERIAL = 11;
    /** Penguin Laboratory's navigator glass, with its wash and rim drawn here. */
    public static final int NAVIGATOR_MATERIAL = 12;
    /** The Lab tab bar's wash in light theme: white at 42%. */
    private static final int NAVIGATOR_LIGHT_WASH = 0x6BFFFFFF;
    /** The Lab tab bar's wash in dark theme, over its surface-container-high colour. */
    private static final float NAVIGATOR_DARK_WASH_ALPHA = 0.55f;
    private static final float NAVIGATOR_RIM_DP = 1.2f;
    private static final int DOCK_BLUR_DP = 6;
    private static final int SEARCH_BLUR_DP = 16;
    /** Close to the glass tone over a blurred backdrop. */
    private static final int FLAT_FILL = 0x2E000000;
    private static final int FALLBACK_FILL = 0x50000000;
    private final View owner;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private BackgroundBlurDrawable blur;
    private int lastBlurRadius = -1;
    private int alpha = 255;
    private float flatProgress;
    /** Frames the plain fill stays after the glass turns live. */
    private int liveWarmupFrames;
    private final boolean searchPanel;
    private boolean navigator;
    private LinearGradient navigatorRim;
    private float navigatorRimTop = Float.NaN;
    private float navigatorRimBottom = Float.NaN;
    private boolean navigatorRimDark;
    private boolean capsule;
    /** Fixed corner radius in px, or -1 for the dock's. */
    private float cornerRadius = -1f;
    /** Blur radius in dp, or -1 for the dock's / Spotlight's. */
    private int blurDp = -1;
    private float blurScale = 1f;
    private boolean plain;
    private boolean iosRim;
    /** Alpha of the owner and its parents, which the compositor blur does not see. */
    private float viewAlpha = 1f;
    private final ViewTreeObserver.OnPreDrawListener viewAlphaWatcher;
    public PenguinDockGlass(View owner) { this(owner, false); }
    public PenguinDockGlass(View owner, boolean searchPanel) {
        this.owner = owner;
        this.searchPanel = searchPanel;
        viewAlphaWatcher = () -> {
            float a = viewAlpha();
            if (a != viewAlpha) {
                viewAlpha = a;
                // A faded or hidden parent stops drawing the owner, so push the region's alpha
                // now; the compositor would otherwise keep showing the last blur.
                updateBlurNow();
                // The dock glass is drawn by hand rather than as a background, so redraw the owner.
                invalidateSelf();
                owner.invalidate();
            }
            return true;
        };
        // SurfaceFlinger draws the blur, so it has to fade with the views too
        owner.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                v.getViewTreeObserver().addOnPreDrawListener(viewAlphaWatcher);
            }
            @Override public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnPreDrawListener(viewAlphaWatcher);
            }
        });
        if (owner.isAttachedToWindow()) {
            owner.getViewTreeObserver().addOnPreDrawListener(viewAlphaWatcher);
        }
    }
    /** Draw from the blurred still wallpaper inside the view rather than the compositor. */
    private boolean wallpaperBackdrop;
    /** The backdrop was drawn last frame, so any compositor region is parked at alpha 0. */
    private boolean backdropActive;
    private final Paint backdropPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix backdropMatrix = new Matrix();
    private final PointF backdropOrigin = new PointF();
    private Bitmap backdropBitmap;
    private BitmapShader backdropShader;

    /**
     * Draws this glass from the blurred still wallpaper, so it follows its owner through
     * transitions. A live wallpaper keeps the compositor glass.
     */
    public void setWallpaperBackdrop(boolean enabled) {
        if (wallpaperBackdrop == enabled) return;
        wallpaperBackdrop = enabled;
        invalidateSelf();
        owner.invalidate();
    }

    private boolean drawBackdrop(Canvas canvas, float radius, float density) {
        View root = owner.getRootView();
        if (root == null || root == owner || root.getWidth() <= 0) return false;
        int dp = blurDp();
        Bitmap bitmap = com.android.launcher3.util.WallpaperBackdrop.get(owner.getContext())
                .getBitmap(owner, root.getWidth(), root.getHeight(), Math.max(1, Math.round(
                        dp * density * LiquidGlass.backdropBlur(owner.getContext()))));
        if (bitmap == null) return false;
        if (bitmap != backdropBitmap) {
            backdropBitmap = bitmap;
            backdropShader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            backdropPaint.setShader(backdropShader);
        }
        // Sample where the owner rests on the screen (layout and scroll, no transforms), so the
        // glass travels with it as a part of it.
        if (!com.android.launcher3.util.WallpaperBackdrop.get(owner.getContext())
                .getRestingOrigin(owner, backdropOrigin)) {
            return false;
        }
        backdropMatrix.setScale(root.getWidth() / (float) bitmap.getWidth(),
                root.getHeight() / (float) bitmap.getHeight());
        backdropMatrix.postTranslate(-backdropOrigin.x, -backdropOrigin.y);
        backdropShader.setLocalMatrix(backdropMatrix);
        backdropPaint.setAlpha(alpha);
        rect.set(getBounds());
        canvas.drawRoundRect(rect, radius, radius, backdropPaint);
        return true;
    }

    @Override public void draw(Canvas canvas) {
        if (getBounds().isEmpty()) return;
        float density = owner.getResources().getDisplayMetrics().density;
        float radius = radius(density);
        if (plain) {
            backdropActive = false;
            if (blur != null) {
                blur.setAlpha(0);
                blur.setBounds(getBounds());
                blur.draw(canvas);
            }
            rect.set(getBounds());
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(FALLBACK_FILL);
            paint.setAlpha(colorAlpha(FALLBACK_FILL, alpha));
            canvas.drawRoundRect(rect, radius, radius, paint);
            drawRim(canvas, radius, density, 1f);
            return;
        }
        if (wallpaperBackdrop && !LiquidGlass.isLens(owner.getContext())
                && drawBackdrop(canvas, radius, density)) {
            backdropActive = true;
            if (blur != null) {
                // A region made before the backdrop was ready keeps its last state until drawn.
                blur.setAlpha(0);
                blur.setBounds(getBounds());
                blur.draw(canvas);
            }
            drawWash(canvas, radius);
            drawRim(canvas, radius, density, 1f);
            return;
        }
        backdropActive = false;
        WindowManager wm = owner.getContext().getSystemService(WindowManager.class);
        // A software canvas, as Spotlight captures home with, cannot draw the blur region.
        boolean enabled = canvas.isHardwareAccelerated() && wm != null
                && wm.isCrossWindowBlurEnabled();
        float live = liveWarmupFrames > 0 ? 0f : 1f - flatProgress;
        if (enabled && owner.getViewRootImpl() != null) {
            if (blur == null) blur = owner.getViewRootImpl().createBackgroundBlurDrawable();
            viewAlpha = viewAlpha();
            boolean changed = updateBlur(density);
            blur.setCornerRadius(radius);
            blur.setMaterial(navigator ? NAVIGATOR_MATERIAL : MATERIAL);
            blur.setColor(0);
            blur.setBounds(getBounds());
            blur.draw(canvas);
            // The region goes to SurfaceFlinger on the next frame; changed inside a draw, a kept
            // region would wait for one that may never come, and stay hidden once flat.
            if (changed) owner.postInvalidateOnAnimation();
        }
        if (liveWarmupFrames > 0) {
            liveWarmupFrames--;
            owner.postInvalidateOnAnimation();
        }
        rect.set(getBounds());
        paint.setStyle(Paint.Style.FILL);
        // One shared home-dock material and radius for every glass surface. Without a live
        // blur, a plain fill stands in for the glass.
        boolean noGlass = !enabled || (blur == null && live > 0f);
        if (navigator && !LiquidGlass.isLens(owner.getContext())) {
            drawNavigator(canvas, radius, density, noGlass, live);
            return;
        }
        int fill = noGlass ? FALLBACK_FILL : FLAT_FILL;
        float fillAlpha = noGlass ? 1f : 1f - live;
        paint.setColor(fill);
        paint.setAlpha(Math.round(colorAlpha(fill, alpha) * fillAlpha));
        canvas.drawRoundRect(rect, radius, radius, paint);
        if (noGlass) drawWash(canvas, radius);
        // Live iOS glass gets its lit rim from SurfaceFlinger, so the flat one only shows as
        // much as the plain fill stands in for it.
        float rimAlpha = !noGlass && (LiquidGlass.isIosGlass(owner.getContext())
                || LiquidGlass.isLens(owner.getContext())) ? fillAlpha : 1f;
        drawRim(canvas, radius, density, rimAlpha);
    }

    /** The Lab tab bar's wash and rim over the navigator glass. */
    private void drawNavigator(Canvas canvas, float radius, float density, boolean noGlass,
            float live) {
        boolean dark = com.android.launcher3.Utilities.isDarkTheme(owner.getContext());
        int wash = dark ? withAlpha(owner.getContext().getColor(
                android.R.color.system_surface_container_high_dark), NAVIGATOR_DARK_WASH_ALPHA)
                : NAVIGATOR_LIGHT_WASH;
        // While flat (the dock is being blurred as a view), the plain fill stands in for the glass.
        float plain = noGlass ? 1f : 1f - live;
        if (plain > 0f) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(FALLBACK_FILL);
            paint.setAlpha(Math.round(colorAlpha(FALLBACK_FILL, alpha) * plain));
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(wash);
        paint.setAlpha(colorAlpha(wash, alpha));
        canvas.drawRoundRect(rect, radius, radius, paint);

        // Brightest along the top where the light falls, faint down the sides, a little back at
        // the bottom. Inset by half the stroke so all of it lies on the glass.
        float stroke = NAVIGATOR_RIM_DP * density;
        rect.inset(stroke / 2f, stroke / 2f);
        if (navigatorRim == null || navigatorRimTop != rect.top
                || navigatorRimBottom != rect.bottom || navigatorRimDark != dark) {
            navigatorRimTop = rect.top;
            navigatorRimBottom = rect.bottom;
            navigatorRimDark = dark;
            navigatorRim = new LinearGradient(0f, rect.top, 0f, rect.bottom,
                    new int[] {
                        white(dark ? 0.42f : 0.95f),
                        white(dark ? 0.08f : 0.25f),
                        white(dark ? 0.20f : 0.60f),
                    },
                    new float[] {0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(0xFFFFFFFF);
        paint.setShader(navigatorRim);
        paint.setAlpha(alpha);
        float inner = Math.max(0f, radius - stroke / 2f);
        canvas.drawRoundRect(rect, inner, inner, paint);
        paint.setShader(null);
    }

    private static int white(float a) { return (Math.round(a * 255f) << 24) | 0xFFFFFF; }

    private static int withAlpha(int color, float a) {
        return (Math.round(a * 255f) << 24) | (color & 0xFFFFFF);
    }

    /** Uses Penguin Laboratory's navigator glass for the home dock. */
    public void setNavigator(boolean navigator) {
        if (this.navigator == navigator) return;
        this.navigator = navigator;
        invalidateSelf();
        owner.invalidate();
    }

    private void drawWash(Canvas canvas, float radius) {
        int wash = LiquidGlass.washColor(owner.getContext());
        if (wash == 0) return;
        rect.set(getBounds());
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(wash);
        paint.setAlpha(colorAlpha(wash, alpha));
        canvas.drawRoundRect(rect, radius, radius, paint);
    }

    private void drawRim(Canvas canvas, float radius, float density, float rimAlpha) {
        rect.set(getBounds());
        // The blur tint, washed over the glass.
        int tint = LiquidGlass.tintColor(owner.getContext());
        if (tint != 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(tint);
            paint.setAlpha(colorAlpha(tint, alpha));
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
        if (iosRim || IosLayout.isActive(owner.getContext())) {
            LiquidGlass.lightIosRim(owner.getContext(), canvas, rect, radius, null,
                    alpha / 255f * rimAlpha);
            return;
        }
        if (LiquidGlass.drawEdgeHighlight(canvas, rect, radius, null, density, alpha / 255f)) {
            return;
        }
        rimAlpha *= LiquidGlass.highlight(owner.getContext());
        if (rimAlpha <= 0f) return;
        rect.inset(density * 0.25f, density * 0.25f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density * 0.5f);
        paint.setColor(0x33FFFFFF);
        paint.setAlpha(Math.round(colorAlpha(0x33FFFFFF, alpha) * rimAlpha));
        canvas.drawRoundRect(rect, radius, radius, paint);
    }
    /** Sets the region's blur radius and alpha; returns whether either changed. */
    private boolean updateBlur(float density) {
        if (backdropActive) {
            boolean changed = blur.getAlpha() != 0;
            blur.setAlpha(0);
            return changed;
        }
        float live = liveWarmupFrames > 0 ? 0f : 1f - flatProgress;
        // Keep a hidden region while flat, a re-added one is misplaced for a frame.
        boolean track = live == 0f && alpha > 0 && viewAlpha > 0f;
        // Spotlight is a large reading panel, so it needs a stronger frost than the dock.
        int dp = blurDp();
        // SurfaceFlinger skips a region with no blur, and the navigator glass's rim lens with it.
        int blurRadius = track ? 1 : Math.max(navigator ? 1 : 0, Math.round(dp * density));
        int blurAlpha = track ? 1 : Math.round(alpha * live * viewAlpha);
        boolean changed = blur.getAlpha() != blurAlpha || blurRadius != lastBlurRadius;
        lastBlurRadius = blurRadius;
        blur.setBlurRadius(blurRadius);
        blur.setAlpha(blurAlpha);
        return changed;
    }

    /** Apply changes at once, so a scaling dock does not move the live glass for a frame. */
    private void updateBlurNow() {
        // Made during a draw, the change ships with the next frame, so make sure one comes.
        if (blur != null && updateBlur(owner.getResources().getDisplayMetrics().density)) {
            owner.postInvalidateOnAnimation();
        }
    }

    private float viewAlpha() {
        float a = 1f;
        View v = owner;
        while (v != null) {
            if (v.getVisibility() != View.VISIBLE) return 0f;
            a *= v.getAlpha();
            ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return a;
    }

    /** Rounds the short sides fully, as iOS draws its small home pills. */
    public void setCapsule(boolean capsule) {
        if (this.capsule == capsule) return;
        this.capsule = capsule;
        invalidateSelf();
    }

    /** Uses a fixed corner radius in px, such as a folder's shape; -1 restores the dock's. */
    public void setCornerRadius(float radius) {
        if (cornerRadius == radius) return;
        cornerRadius = radius;
        invalidateSelf();
    }

    private int blurDp() {
        int dp = blurDp >= 0 ? blurDp : searchPanel ? SEARCH_BLUR_DP : DOCK_BLUR_DP;
        return blurScale == 1f ? dp : Math.max(1, Math.round(dp * blurScale));
    }

    /** Scales this surface's frost, as Penguin Laboratory's search pill setting does. */
    public void setBlurScale(float scale) {
        if (blurScale == scale) return;
        blurScale = scale;
        updateBlurNow();
        invalidateSelf();
    }

    /** A plain fill instead of glass. */
    public void setPlain(boolean plain) {
        if (this.plain == plain) return;
        this.plain = plain;
        invalidateSelf();
        owner.invalidate();
    }

    /** Lights the rim as in the iOS layout even while that is off. */
    public void setIosRim(boolean iosRim) {
        if (this.iosRim == iosRim) return;
        this.iosRim = iosRim;
        invalidateSelf();
    }

    /** Sets the frost in dp for this surface; -1 restores the dock's. */
    public void setBlurDp(int dp) {
        if (blurDp == dp) return;
        blurDp = dp;
        updateBlurNow();
    }

    private float radius(float density) {
        if (cornerRadius >= 0f) return cornerRadius;
        return capsule ? getBounds().height() / 2f
                : Math.min(28 * density, getBounds().height() * 0.4f);
    }

    private static int colorAlpha(int color, int alpha) { return (color >>> 24) * alpha / 255; }

    /** Replaces the live glass with a plain fill, from 0 (live) to 1 (plain). */
    public void setFlatProgress(float progress) {
        progress = Math.max(0f, Math.min(1f, progress));
        if (flatProgress == progress) return;
        if (flatProgress == 1f) liveWarmupFrames = 2;
        flatProgress = progress;
        updateBlurNow();
        invalidateSelf();
        owner.invalidate();
    }
    @Override public void getOutline(android.graphics.Outline outline) {
        float density = owner.getResources().getDisplayMetrics().density;
        float radius = radius(density);
        outline.setRoundRect(getBounds(), radius);
        outline.setAlpha(alpha / 255f);
    }
    @Override public void setAlpha(int alpha) {
        this.alpha = alpha;
        updateBlurNow();
        invalidateSelf();
    }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
