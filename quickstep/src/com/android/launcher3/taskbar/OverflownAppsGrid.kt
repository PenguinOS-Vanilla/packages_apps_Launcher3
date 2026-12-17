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
package com.android.launcher3.taskbar

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import kotlin.math.max
import kotlin.math.min

/**
 * The overflown apps laid out in rows no wider than [maxRowWidth]. The children keep one order,
 * so the drag helper's indices still hold.
 */
class OverflownAppsGrid
@JvmOverloads
constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    var maxRowWidth = Int.MAX_VALUE
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    private var columns = 1
    private var cellWidth = 0
    private var cellHeight = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val shown = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        cellWidth = 0
        cellHeight = 0
        for (child in shown) {
            measureChild(child, widthMeasureSpec, heightMeasureSpec)
            val lp = child.layoutParams as LayoutParams
            cellWidth = max(cellWidth, child.measuredWidth + lp.marginStart + lp.marginEnd)
            cellHeight = max(cellHeight, child.measuredHeight + lp.topMargin + lp.bottomMargin)
        }
        val horizontal = paddingLeft + paddingRight
        val fit = if (cellWidth > 0) (maxRowWidth - horizontal) / cellWidth else shown.size
        columns = max(1, min(shown.size, fit))
        val rows = if (shown.isEmpty()) 0 else (shown.size + columns - 1) / columns
        setMeasuredDimension(
            resolveSize(horizontal + columns * cellWidth, widthMeasureSpec),
            resolveSize(paddingTop + paddingBottom + rows * cellHeight, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        var index = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val lp = child.layoutParams as LayoutParams
            val column = index % columns
            val row = index / columns
            val cellLeft =
                if (rtl) width - paddingRight - (column + 1) * cellWidth
                else paddingLeft + column * cellWidth
            val left = cellLeft + if (rtl) lp.marginEnd else lp.marginStart
            val top = paddingTop + row * cellHeight + lp.topMargin
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
            index++
        }
    }
}
