/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.launcher3.cos

import android.app.KeyguardManager
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.view.ViewTreeObserver
import com.android.systemui.shared.clocks.FluidDate
import com.android.systemui.shared.clocks.FluidDigits

object CosClock {
    @JvmStatic
    fun isEnabled(context: Context): Boolean =
        Settings.Secure.getInt(
            context.contentResolver,
            "penguin_cos_clock",
            Settings.Secure.getInt(context.contentResolver, "penguin_cos_experience", 0),
        ) == 1

    fun time(context: Context): String =
        DateFormat.format(
                if (DateFormat.is24HourFormat(context)) "HH:mm" else "hh:mm",
                System.currentTimeMillis(),
            )
            .toString()

    fun colors(context: Context, which: Int = WallpaperManager.FLAG_SYSTEM): FluidDigits.Colors {
        val manager = WallpaperManager.getInstance(context)
        return FluidDigits.colors(
            runCatching {
                    manager.getWallpaperColors(which)
                        ?: manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                }
                .getOrNull()
        )
    }

    fun datePaint(context: Context) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            color = -1
            alpha = DATE_ALPHA
            textSize =
                TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    DATE_SP,
                    context.resources.displayMetrics,
                )
        }

    private val shadeListeners = ArrayList<(Boolean) -> Unit>()

    var shadeOpen = false
        set(value) {
            if (field == value) return
            field = value
            shadeListeners.toList().forEach { it(value) }
        }

    fun addShadeListener(listener: (Boolean) -> Unit) {
        shadeListeners += listener
    }

    fun removeShadeListener(listener: (Boolean) -> Unit) {
        shadeListeners -= listener
    }

    /** Canvas point p is at the glass view's point p + (dx, dy). */
    fun drawFace(
        canvas: Canvas,
        glass: CosClockGlass?,
        cells: List<FluidDigits.Cell>,
        digitPaint: Paint,
        colors: FluidDigits.Colors,
        date: String,
        weather: FluidDate.Weather?,
        datePaint: Paint,
        dx: Float = 0f,
        dy: Float = 0f,
    ) {
        val anchor = cells.last()
        val drawDate = { c: Canvas ->
            FluidDate.draw(c, date, weather, anchor.left, anchor.top, datePaint)
        }
        if (glass == null || !glass.active) {
            FluidDigits.draw(canvas, cells, digitPaint, colors, 1f)
            drawDate(canvas)
            return
        }
        val bounds = RectF()
        for (cell in cells) {
            if (cell.char != FluidDigits.DATE) {
                bounds.union(cell.left, cell.top, cell.left + cell.size, cell.bottom)
            }
        }
        if (!glass.clockOnly) {
            val half = FluidDate.width(date, weather, datePaint) / 2f
            val size = datePaint.textSize
            bounds.union(anchor.left - half, anchor.top - size, anchor.left + half, anchor.top + size * 0.3f)
        }
        glass.draw(canvas, bounds, dx, dy) {
            FluidDigits.draw(it, cells, digitPaint, colors, 1f)
            if (!glass.clockOnly) drawDate(it)
        }
        if (glass.clockOnly) drawDate(canvas)
    }

    private const val DATE_SP = 17f
    private const val DATE_ALPHA = 230
}

class CosClockView(context: Context) : View(context) {
    private val digitPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val datePaint = CosClock.datePaint(context)
    private var time = CosClock.time(context)

    var date = ""
        private set

    var colors = CosClock.colors(context)
        private set

    var weather: FluidDate.Weather? = null
        set(value) {
            field = value
            invalidate()
        }

    val glass = CosClockGlass(this)

    // The glass samples the wallpaper where the clock is: redraw when it moves without a redraw.
    private val moveWatch = ViewTreeObserver.OnPreDrawListener {
        if (shown && !asleep && glass.moved()) invalidate()
        true
    }

    /** Cleared by the next unlock, or once the launcher has the focus again. */
    var asleep = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var shown = true
        set(value) {
            field = value
            invalidate()
        }

    private val ticker =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }

    init {
        FluidDigits.prepare(context)
        refresh()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
        context.registerReceiver(ticker, filter, Context.RECEIVER_EXPORTED)
        viewTreeObserver.addOnPreDrawListener(moveWatch)
        colors = CosClock.colors(context)
        refresh()
    }

    override fun onDetachedFromWindow() {
        context.unregisterReceiver(ticker)
        viewTreeObserver.removeOnPreDrawListener(moveWatch)
        asleep = false
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // The launcher can get the focus back for a moment while the screen locks.
        if (hasWindowFocus && asleep && !locking()) asleep = false
    }

    private fun locking(): Boolean =
        !context.getSystemService(PowerManager::class.java)!!.isInteractive ||
            context.getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked

    private fun refresh() {
        time = CosClock.time(context)
        date = FluidDate.text(System.currentTimeMillis())
        invalidate()
    }

    val currentTime: String
        get() = time

    val dateGap: Float
        get() = dp(10f)

    fun pose(): FluidDigits.Pose {
        val stretch = FluidDigits.HOME_STRETCH
        val dateRow = datePaint.textSize + dateGap
        val size =
            minOf(
                dp(108f),
                width * 0.72f / FluidDigits.width(time, 1f, stretch),
                (height - dateRow).coerceAtLeast(0f) / FluidDigits.heightEm(stretch),
            )
        val block = dateRow + size * FluidDigits.heightEm(stretch)
        return FluidDigits.Pose(
            (width - FluidDigits.width(time, size, stretch)) / 2f,
            (height - block) / 2f + dateRow,
            size,
            stretch,
        )
    }

    fun digitsRect(): RectF {
        val pose = pose()
        return RectF(pose.left, pose.top, pose.left + pose.width(time), pose.top + pose.height)
    }

    override fun onDraw(canvas: Canvas) {
        if (!shown || asleep) return
        val cells = pose().cells(time, dateGap)
        CosClock.drawFace(canvas, glass, cells, digitPaint, colors, date, weather, datePaint)
    }

    private fun dp(v: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
}
