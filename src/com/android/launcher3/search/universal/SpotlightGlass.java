/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.search.universal;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.util.LiquidGlass;
import com.android.launcher3.util.PenguinDockGlass;
import com.android.launcher3.util.WallpaperBackdrop;

/**
 * Glass over a capture of home, as the compositor's glass cannot see the launcher's icons. Falls
 * back to that glass over a live wallpaper or after a resize.
 */
final class SpotlightGlass extends Drawable {

    static final class Home {
        /** The icons and widgets on transparent; null where they could not be captured. */
        @Nullable final Bitmap views;
        final int width;
        final int height;
        float scale = 1f;
        float pivotX;
        float pivotY;

        Home(@Nullable Bitmap views, int width, int height) {
            this.views = views;
            this.width = width;
            this.height = height;
        }
    }

    // Same lens as the compositor's (BlurFilter, LensGlassEffect).
    private static final String LENS =
            """
            uniform shader content;
            uniform float4 rect;
            uniform float radius;
            uniform float bevel;
            uniform float refraction;
            uniform float chromatic;
            uniform half vibrancy;

            half3 disperse(float2 at, float2 split) {
                half3 p0 = content.eval(at + split).rgb;
                half3 p1 = content.eval(at + split * 0.5).rgb;
                half3 p2 = content.eval(at).rgb;
                half3 p3 = content.eval(at - split * 0.5).rgb;
                half3 p4 = content.eval(at - split).rgb;
                return half3((p0.r + p1.r + p2.r) / 3.0,
                             (p1.g + p2.g + p3.g) / 3.0,
                             (p2.b + p3.b + p4.b) / 3.0);
            }

            half4 main(float2 xy) {
                float2 hs = (rect.zw - rect.xy) * 0.5;
                float2 c = xy - rect.xy - hs;
                float minHalf = max(min(hs.x, hs.y), 0.0);
                float r = clamp(radius, 0.0, minHalf);
                float2 k = abs(c) - hs + r;
                float sd = length(max(k, 0.0)) + min(max(k.x, k.y), 0.0) - r;
                float cover = clamp(0.5 - sd, 0.0, 1.0);
                if (cover <= 0.0) return half4(0.0);
                half3 color;
                float h = min(bevel, minHalf * 0.5);
                if (h < 1.0 || -sd >= h) {
                    color = content.eval(xy).rgb;
                } else {
                    float x = clamp(1.0 + min(sd, 0.0) / h, 0.0, 1.0);
                    float bend = 1.0 - sqrt(max(1.0 - x * x, 0.0));
                    float2 q = abs(c) - hs + min(r * 1.5, minHalf);
                    float2 n = (q.x >= 0.0 || q.y >= 0.0)
                        ? normalize(max(q, 0.0) + 0.0001)
                        : (q.x >= q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
                    n *= float2(c.x < 0.0 ? -1.0 : 1.0, c.y < 0.0 ? -1.0 : 1.0);
                    float2 dir = normalize(n + c / max(length(c), 0.001));
                    float disp = min(bend * refraction * h / bevel, minHalf + min(sd, 0.0));
                    float2 at = xy - dir * disp;
                    float spread = bend * chromatic * 0.3 * h;
                    color = spread > 0.5 ? disperse(at, dir * spread) : content.eval(at).rgb;
                }
                half luma = dot(color, half3(0.2126, 0.7152, 0.0722));
                color = clamp(mix(half3(luma), color, vibrancy), half3(0.0), half3(1.0));
                return half4(color * half(cover), half(cover));
            }
            """;

    private static final String LENS_DEPTH = "penguin_liquid_glass_lens_depth";
    private static final String LENS_BEND = "penguin_liquid_glass_lens_bend";
    private static final String LENS_CHROMA = "penguin_liquid_glass_lens_chroma";
    private static final float LENS_SCALE = 1.6f;
    private static final float CAPSULE_BEND = 0.3f;
    private static final float VIBRANCY = 1.25f;
    private static final int WALLPAPER_BLUR_PX = 2;

    private final View mOwner;
    private final Home mHome;
    private final PenguinDockGlass mFallback;
    private final RenderNode mNode = new RenderNode("SpotlightGlass");
    private final RuntimeShader mLens = new RuntimeShader(LENS);
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF mShape = new RectF();
    private final RectF mScreen = new RectF();
    private final Matrix mToHome = new Matrix();
    private final Matrix mRootToGlobal = new Matrix();
    private final Matrix mFromHome = new Matrix();
    private boolean mCapsule;
    private float mCornerRadius = -1f;
    private float mBlurDp;
    private int mTint;
    private int mAlpha = 255;
    private boolean mFallbackShown;

    SpotlightGlass(View owner, Home home) {
        mOwner = owner;
        mHome = home;
        mFallback = new PenguinDockGlass(owner, true);
    }

    void setCapsule() {
        mCapsule = true;
        mFallback.setCapsule(true);
    }

    void setCornerRadius(float radius) {
        mCornerRadius = radius;
        mFallback.setCornerRadius(radius);
    }

    void setFrost(float blurDp, int tint) {
        if (mBlurDp == blurDp && mTint == tint) return;
        mBlurDp = blurDp;
        mTint = tint;
        invalidateSelf();
    }

    boolean isLive() {
        return getWallpaper() != null;
    }

    @Nullable
    private Bitmap getWallpaper() {
        View root = mOwner.getRootView();
        if (!LiquidGlass.isEnabled(mOwner.getContext()) || root.getWidth() != mHome.width
                || root.getHeight() != mHome.height) {
            return null;
        }
        return WallpaperBackdrop.get(mOwner.getContext())
                .getBitmap(mOwner, mHome.width, mHome.height, WALLPAPER_BLUR_PX);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        int width = getBounds().width();
        int height = getBounds().height();
        if (width <= 0 || height <= 0) return;
        Bitmap wallpaper = canvas.isHardwareAccelerated() ? getWallpaper() : null;
        if (wallpaper == null || !updateFromHome()) {
            mFallbackShown = true;
            mFallback.setAlpha(mAlpha);
            mFallback.setBounds(getBounds());
            mFallback.draw(canvas);
            return;
        }
        if (mFallbackShown) {
            // The compositor keeps the last region until it is drawn hidden.
            mFallbackShown = false;
            mFallback.setAlpha(0);
            mFallback.draw(canvas);
        }
        if (mAlpha == 0) return;

        mNode.setPosition(0, 0, width, height);
        RecordingCanvas node = mNode.beginRecording(width, height);
        try {
            node.translate(-getBounds().left, -getBounds().top);
            node.concat(mFromHome);
            mScreen.set(0, 0, mHome.width, mHome.height);
            node.drawBitmap(wallpaper, null, mScreen, mPaint);
            if (mHome.views != null) {
                node.scale(mHome.scale, mHome.scale, mHome.pivotX, mHome.pivotY);
                node.drawBitmap(mHome.views, null, mScreen, mPaint);
            }
        } finally {
            mNode.endRecording();
        }
        // Tinted after the blur, inside the lens's outline.
        mNode.setRenderEffect(createEffect(width, height));
        mNode.setAlpha(mAlpha / 255f);
        int save = canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.drawRenderNode(mNode);
        canvas.restoreToCount(save);

        mShape.set(getBounds());
        float radius = radius(height);
        if (mTint != 0) {
            mPaint.setColor(mTint);
            mPaint.setAlpha((mTint >>> 24) * mAlpha / 255);
            canvas.drawRoundRect(mShape, radius, radius, mPaint);
            mPaint.setColor(0xFF000000);
        }
        // The field lights its own rim, over the black it lays on this.
        if (!mCapsule) {
            LiquidGlass.lightIosRim(mOwner.getContext(), canvas, mShape, radius, null,
                    mAlpha / 255f);
        }
    }

    /** The way from the home capture to the owner, which moves and scales as it opens. */
    private boolean updateFromHome() {
        mToHome.reset();
        mOwner.transformMatrixToGlobal(mToHome);
        mRootToGlobal.reset();
        mOwner.getRootView().transformMatrixToGlobal(mRootToGlobal);
        if (!mToHome.invert(mFromHome)) return false;
        mFromHome.preConcat(mRootToGlobal);
        return true;
    }

    private RenderEffect createEffect(int width, int height) {
        Context context = mOwner.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        // Percent, as the compositor reads them; its own defaults while the lens is off.
        boolean tuned = LiquidGlass.isLens(context);
        int depth = tuned ? LiquidGlass.setting(context, LENS_DEPTH, 50) : 50;
        int bend = tuned ? LiquidGlass.setting(context, LENS_BEND, 60) : 60;
        int chroma = tuned ? LiquidGlass.setting(context, LENS_CHROMA, 12) : 12;
        mLens.setFloatUniform("rect", 0f, 0f, width, height);
        mLens.setFloatUniform("radius", radius(height));
        mLens.setFloatUniform("bevel", (3f + depth * 0.13f) * LENS_SCALE * density);
        mLens.setFloatUniform("refraction",
                bend * 0.32f * LENS_SCALE * (mCapsule ? CAPSULE_BEND : 1f) * density);
        mLens.setFloatUniform("chromatic", chroma * 0.012f);
        mLens.setFloatUniform("vibrancy", VIBRANCY);
        RenderEffect lens = RenderEffect.createRuntimeShaderEffect(mLens, "content");
        float blur = mBlurDp * density;
        return blur < 0.5f ? lens : RenderEffect.createChainEffect(lens,
                RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP));
    }

    private float radius(int height) {
        return mCapsule || mCornerRadius < 0f ? height / 2f : Math.min(mCornerRadius, height / 2f);
    }

    @Override
    public void getOutline(@NonNull Outline outline) {
        outline.setRoundRect(getBounds(), radius(getBounds().height()));
        outline.setAlpha(mAlpha / 255f);
    }

    @Override
    public void setAlpha(int alpha) {
        mAlpha = alpha;
        if (mFallbackShown) mFallback.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter filter) {}

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
