/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.android.launcher3.util

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import com.android.internal.graphics.drawable.BackgroundBlurDrawable
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.dagger.ActivityContextSingleton
import com.android.launcher3.folder.Folder
import com.android.launcher3.graphics.PathWrapper
import com.android.launcher3.util.WindowBlurState.WINDOW_BLUR_STATE
import com.android.launcher3.views.ActivityContext
import javax.inject.Inject
import javax.inject.Named

/**
 * Quickstep implementation of the helper class that creates and updates the blur drawable used
 * for folders and the homescreen popup.
 */
@ActivityContextSingleton
class QuickstepBackgroundBlurHelper
@Inject
constructor(
    private val activityContext: ActivityContext,
    @Named(WINDOW_BLUR_STATE) private val blurState: ListenableRef<Boolean>,
) : BlurBackgroundHelper() {

    private val context = activityContext.asContext()

    private val folderBlurRadius = context.resources.getDimension(R.dimen.folder_blur_radius)

    private val popupBlurRadius =
        context.resources.getDimensionPixelSize(R.dimen.popup_blur_radius)

    private val cornerRadius = Themes.getDialogCornerRadius(context)
    private val workspaceBlurRenderNode = RenderNode("workspaceBlur")
    private val workspaceBlurRenderNodeOutline = Outline()
    private val bounds = Rect()
    private val glassBounds = android.graphics.RectF()
    private var workspaceEffect: RenderEffect? = null
    private var workspaceEffectBlur = 0f
    private var workspaceEffectGlass = false
    private val workspaceEffectBounds = android.graphics.RectF()
    private var workspaceEffectRadius = 0f
    private val folderBlurDrawable: BackgroundBlurDrawable? by lazy {
        if (!isBlurEnabled()) null
        else
            activityContext.dragLayer.getViewRootImpl()
                .createBackgroundBlurDrawable()?.apply {
                    setBlurRadius(folderBlurRadius.toInt())
                    setVisible(false, false)
                }
    }

    override fun prepareToOpenFolder(folder: Folder) {
        if (!isBlurEnabled()) {
            return
        }

        val folderIcon = folder.folderIcon
        val folderName = folderIcon.folderName
        val folderNameVisibility = folderName.visibility
        val isIconVisible = folderIcon.iconVisible

        try {
            folderName.visibility = View.INVISIBLE
            folderIcon.setIconVisible(false)

            captureBackdrop()
        } finally {
            folderName.visibility = folderNameVisibility
            folderIcon.setIconVisible(isIconVisible)
        }
    }

    override fun prepareToOpenBlurSurface() {
        if (!isBlurEnabled()) {
            return
        }
        captureBackdrop()
    }

    /** Records the drag layer as it currently looks, to be blurred behind the opening surface. */
    private fun captureBackdrop() {
        val dragLayer = activityContext.dragLayer
        val width = dragLayer.width
        val height = dragLayer.height
        val capture = RenderNode("folderBackdropCapture")
        capture.setPosition(0, 0, width, height)
        dragLayer.draw(capture.beginRecording(width, height))
        capture.endRecording()
        // Replaying live view nodes inside the moving folder gives compositor blur nodes a
        // second screen position. Freeze the backdrop before applying the folder's transform.
        val bitmap = HardwareRenderer.createHardwareBitmap(capture, width, height)
        capture.discardDisplayList()
        val canvas = workspaceBlurRenderNode.beginRecording(width, height)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        workspaceBlurRenderNode.endRecording()
        workspaceBlurRenderNode.setPosition(0, 0, width, height)
    }

    override fun drawFolderBlur(canvas: Canvas, pathWrapper: PathWrapper?, view: View) {
        if (!isBlurEnabled()) {
            return
        }

        drawCrossWindowBlur(canvas, pathWrapper, view)
        if (!LiquidGlass.isFolderLens(context)) drawWorkspaceBlur(canvas, pathWrapper, view)
    }

    private fun drawWorkspaceBlur(canvas: Canvas, pathWrapper: PathWrapper?, view: View) {
        val path = pathWrapper?.path
        if (!workspaceBlurRenderNode.hasDisplayList()) {
            return
        }
        workspaceBlurRenderNode.translationX = -view.left.toFloat()
        workspaceBlurRenderNode.translationY = -view.top.toFloat()

        if (path != null && !path.isEmpty) {
            workspaceBlurRenderNodeOutline.setPath(path)
            workspaceBlurRenderNodeOutline.mPath.offset(view.left.toFloat(), view.top.toFloat())
        } else {
            workspaceBlurRenderNodeOutline.setRoundRect(
                view.left,
                view.top,
                view.right,
                view.bottom,
                cornerRadius,
            )
        }
        workspaceBlurRenderNode.setOutline(workspaceBlurRenderNodeOutline)
        workspaceBlurRenderNode.setClipToOutline(true)

        val blurRadius =
            (folderBlurRadius * LiquidGlass.backdropBlur(context) * LiquidGlass.homeBlur(context))
                .coerceAtLeast(1f)
        val glass = LiquidGlass.isEnabled(context)
        val lensRadius = pathWrapper?.cornerRadius ?: cornerRadius
        if (glass) {
            // The lens sits where the folder is, in the backdrop's own coordinates.
            if (pathWrapper != null) {
                glassBounds.set(pathWrapper.bounds)
                glassBounds.offset(view.left.toFloat(), view.top.toFloat())
            } else {
                glassBounds.set(
                    view.left.toFloat(),
                    view.top.toFloat(),
                    view.right.toFloat(),
                    view.bottom.toFloat(),
                )
            }
        }
        // A new effect has the whole backdrop blurred again, so one is only made when it differs.
        if (
            workspaceEffect == null ||
                blurRadius != workspaceEffectBlur ||
                glass != workspaceEffectGlass ||
                (glass &&
                    (glassBounds != workspaceEffectBounds || lensRadius != workspaceEffectRadius))
        ) {
            val blur =
                RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP)
            workspaceEffect =
                if (glass) {
                    LiquidGlass.lensEffect(
                        blur,
                        glassBounds,
                        lensRadius,
                        context.resources.displayMetrics.density,
                    )
                } else {
                    blur
                }
            workspaceEffectBlur = blurRadius
            workspaceEffectGlass = glass
            workspaceEffectBounds.set(glassBounds)
            workspaceEffectRadius = lensRadius
        }
        workspaceBlurRenderNode.setRenderEffect(workspaceEffect)
        canvas.drawRenderNode(workspaceBlurRenderNode)
    }

    private fun drawCrossWindowBlur(canvas: Canvas, pathWrapper: PathWrapper?, view: View) {
        val d = folderBlurDrawable ?: return

        d.setVisible(true, false)
        d.alpha = Math.round(view.alpha * 255f)
        if (pathWrapper != null) {
            pathWrapper.bounds.roundOut(bounds)
            d.bounds = bounds
            d.setCornerRadius(pathWrapper.cornerRadius)
        } else {
            d.setBounds(0, 0, view.width, view.height)
            d.setCornerRadius(cornerRadius)
        }
        d.draw(canvas)
    }

    override fun folderCloseComplete() {
        if (workspaceBlurRenderNode.hasDisplayList()) {
            workspaceBlurRenderNode.discardDisplayList()
        }
        folderBlurDrawable?.setVisible(false, false)
    }

    override fun isBlurEnabled(): Boolean = blurState.value

    override fun isPopupBlurEnabled(): Boolean = isBlurEnabled() && isHomescreen()

    private fun isHomescreen(): Boolean {
        (activityContext as? Launcher)?.let { launcher ->
            if (launcher.isInState(LauncherState.ALL_APPS)) {
                return false
            }
        }
        activityContext.appsView?.let { appsView ->
            if (appsView.isInAllApps) {
                return false
            }
        }
        return true
    }

    override fun applyPopupBlurBackground(view: View) {
        if (!isPopupBlurEnabled()) {
            return
        }
        val surfaceDrawable = view.background ?: return
        if (surfaceDrawable is LayerDrawable
            && surfaceDrawable.numberOfLayers > 1
            && surfaceDrawable.getDrawable(0) is BackgroundBlurDrawable) {
            return
        }

        val viewRoot = activityContext.dragLayer.viewRootImpl ?: return
        val surface = surfaceDrawable.mutate()
        val blurDrawable = viewRoot.createBackgroundBlurDrawable()?.apply {
            setBlurRadius(popupBlurRadius)
            // Menus are read, so they stay blurred where the Liquid lens makes other glass clear.
            setMaterial(PLAIN_BLUR)
            getPopupCornerRadii(surface, view).applyTo(this)
            setVisible(true, false)
        } ?: return
        view.background = LayerDrawable(arrayOf(blurDrawable, surface))
        view.invalidate()
    }

    // The blur region is drawn by SurfaceFlinger and ignores the view alpha, so without this the
    // blurred cards stay behind while the popup fades out.
    override fun updatePopupBlurAlpha(root: View) = updatePopupBlurAlpha(root, 1f)

    private fun updatePopupBlurAlpha(view: View, parentAlpha: Float) {
        val alpha = parentAlpha * view.alpha
        val background = view.background
        if (background is LayerDrawable && background.numberOfLayers > 1) {
            (background.getDrawable(0) as? BackgroundBlurDrawable)?.let {
                // At 0 the drawable stops drawing and drops its blur region, so keep it at 1.
                it.alpha = Math.round(alpha * 255f).coerceAtLeast(1)
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) updatePopupBlurAlpha(view.getChildAt(i), alpha)
        }
    }

    private companion object {
        /** A blur region that SurfaceFlinger does not draw as glass. */
        const val PLAIN_BLUR = -1
    }

    private data class PopupCornerRadii(
        val topLeft: Float,
        val topRight: Float,
        val bottomLeft: Float,
        val bottomRight: Float,
    ) {
        fun applyTo(blurDrawable: BackgroundBlurDrawable) {
            blurDrawable.setCornerRadius(topLeft, topRight, bottomLeft, bottomRight)
        }
    }

    private fun getPopupCornerRadii(drawable: Drawable, view: View): PopupCornerRadii {
        if (drawable is GradientDrawable) {
            drawable.cornerRadii?.let { radii ->
                if (radii.size >= 8) {
                    return PopupCornerRadii(
                        maxOf(radii[0], radii[1]),
                        maxOf(radii[2], radii[3]),
                        maxOf(radii[6], radii[7]),
                        maxOf(radii[4], radii[5]),
                    )
                }
            }
            val radius = drawable.cornerRadius
            if (radius > 0f) {
                return PopupCornerRadii(radius, radius, radius, radius)
            }
        }
        val fallback = Themes.getDialogCornerRadius(view.context)
        return PopupCornerRadii(fallback, fallback, fallback, fallback)
    }

    override fun getPopupBlurSurfaceColor(fallbackColor: Int): Int {
        if (!isPopupBlurEnabled() || fallbackColor == Color.TRANSPARENT) {
            return fallbackColor
        }
        return getPopupBlurSurfaceColor()
    }

    private fun getPopupBlurSurfaceColor(): Int {
        val alpha = if (Utilities.isDarkTheme(context)) 0.70f else 0.80f
        return ColorUtils.setAlphaComponent(
            context.getColor(R.color.materialColorSurfaceContainer),
            (alpha * 255).toInt(),
        )
    }
}
