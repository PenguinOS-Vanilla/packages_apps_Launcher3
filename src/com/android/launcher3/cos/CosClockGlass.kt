/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.cos

import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.util.TypedValue
import android.view.View
import com.android.systemui.shared.clocks.ClockGlassMaterial
import kotlin.math.ceil
import kotlin.math.floor

/** The lock clock's glass for the home screen's flux clock. SystemUI sends the material. */
class CosClockGlass(private val view: View) {
    private val node = RenderNode("CosClockGlass")
    private val location = IntArray(2)
    private var shader: RuntimeShader? = null
    private var lens = 0f
    private var drawnX = Int.MIN_VALUE
    private var drawnY = Int.MIN_VALUE
    private var drawnScale = Float.NaN

    var material: ClockGlassMaterial? = null
        private set

    var clockOnly = false
        private set

    val active: Boolean
        get() = shader != null

    fun set(material: ClockGlassMaterial?, clockOnly: Boolean, lens: Float) {
        if (material !== this.material) {
            this.material = material
            shader = material?.newShader()
        }
        this.clockOnly = clockOnly
        this.lens = lens
        drawnScale = Float.NaN
        view.invalidate()
    }

    fun copyFrom(other: CosClockGlass) = set(other.material, other.clockOnly, other.lens)

    fun moved(): Boolean {
        if (!active || !view.isAttachedToWindow) return false
        view.getLocationOnScreen(location)
        return location[0] != drawnX || location[1] != drawnY || screenScale() != drawnScale
    }

    /** Canvas point p is at view point p + (dx, dy). Falls back to plain content. */
    fun draw(canvas: Canvas, bounds: RectF, dx: Float, dy: Float, content: (Canvas) -> Unit) {
        val material = material
        val shader = shader
        if (material == null || shader == null || !canvas.isHardwareAccelerated || bounds.isEmpty) {
            content(canvas)
            return
        }
        val pad = dp(PAD_DP)
        val left = floor(bounds.left - pad)
        val top = floor(bounds.top - pad)
        val width = ceil(bounds.right + pad - left).toInt().coerceAtLeast(1)
        val height = ceil(bounds.bottom + pad - top).toInt().coerceAtLeast(1)
        node.setPosition(0, 0, width, height)
        val recording = node.beginRecording(width, height)
        try {
            recording.translate(-left, -top)
            content(recording)
        } finally {
            node.endRecording()
        }
        val scale = screenScale()
        view.getLocationOnScreen(location)
        drawnX = location[0]
        drawnY = location[1]
        drawnScale = scale
        val x = location[0] + (left + dx) * scale
        val y = location[1] + (top + dy) * scale
        // Node pixels to wallpaper pixels: the wallpaper picture is the screen at a smaller size.
        val k = material.scale
        shader.setFloatUniform("mapX", k * scale, 0f, k * x)
        shader.setFloatUniform("mapY", 0f, k * scale, k * y)
        shader.setFloatUniform("mapW", 0f, 0f, 1f)
        shader.setFloatUniform("glyphSize", width.toFloat(), height.toFloat())
        shader.setFloatUniform("glyphOrigin", 0f, 0f)
        shader.setFloatUniform("lens", lens)
        shader.setFloatUniform("shadowOffset", 0f, -3f / scale)
        shader.setFloatUniform("shadowRadius", 10f / scale, 10f / scale)
        val soften = dp(SOFTEN_DP)
        node.setRenderEffect(
            RenderEffect.createChainEffect(
                RenderEffect.createRuntimeShaderEffect(shader, "glyph"),
                RenderEffect.createBlurEffect(soften, soften, Shader.TileMode.DECAL),
            )
        )
        val save = canvas.save()
        canvas.translate(left, top)
        canvas.drawRenderNode(node)
        canvas.restoreToCount(save)
    }

    private fun screenScale(): Float {
        var scale = view.scaleX
        var parent = view.parent
        while (parent is View) {
            scale *= parent.scaleX
            parent = parent.parent
        }
        return if (scale > 0f) scale else 1f
    }

    private fun dp(value: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, view.resources.displayMetrics)

    private companion object {
        const val PAD_DP = 12f
        const val SOFTEN_DP = 1.2f
    }
}
