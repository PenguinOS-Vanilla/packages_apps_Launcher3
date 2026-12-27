/*
 * Copyright (C) 2024 The Android Open Source Project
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
package com.android.quickstep.views

import android.app.ActivityTaskManager.INVALID_TASK_ID
import android.content.Context
import android.content.Intent
import android.graphics.PointF
import android.graphics.Rect
import android.util.AttributeSet
import android.util.Log
import android.view.View
import android.view.ViewStub
import com.android.internal.jank.Cuj
import com.android.launcher3.Flags.enableRefactorDigitalWellbeingToast
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.dagger.ActivityContextComponent
import com.android.launcher3.util.RunnableList
import com.android.launcher3.util.SplitConfigurationOptions.STAGE_POSITION_BOTTOM_OR_RIGHT
import com.android.launcher3.util.SplitConfigurationOptions.STAGE_POSITION_TOP_OR_LEFT
import com.android.launcher3.util.SplitConfigurationOptions.STAGE_POSITION_UNDEFINED
import com.android.quickstep.TaskOverlayFactory
import com.android.quickstep.recents.ui.viewmodel.GroupedTaskViewModel
import com.android.quickstep.split.SplitSelectStateController
import com.android.quickstep.util.RecentsOrientedState
import com.android.quickstep.util.SplitTask
import com.android.systemui.shared.system.InteractionJankMonitorWrapper
import com.android.wm.shell.Flags.enableFlexibleTwoAppSplit
import com.android.wm.shell.shared.split.SplitBounds
import com.android.wm.shell.shared.split.SplitScreenConstants.PersistentSnapPosition
import javax.inject.Inject

/**
 * TaskView that contains and shows thumbnails for not one, BUT TWO(!!) tasks
 *
 * That's right. If you call within the next 5 minutes we'll go ahead and double your order and send
 * you !! TWO !! Tasks along with their TaskThumbnailViews complimentary. On. The. House. And not
 * only that, we'll even clean up your thumbnail request if you don't like it. All the benefits of
 * one TaskView, except DOUBLED!
 *
 * (Icon loading sold separately, fees may apply. Shipping & Handling for Overlays not included).
 */
class GroupedTaskView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    TaskView(context, attrs, type = TaskViewType.GROUPED) {

    private val MINIMUM_RATIO_TO_SHOW_ICON = 0.25f

    val leftTopTaskContainer: TaskContainer
        get() = taskContainers[0]

    val rightBottomTaskContainer: TaskContainer
        get() = taskContainers[1]

    val thirdTaskContainer: TaskContainer?
        get() = taskContainers.getOrNull(2)

    /** Null unless this view shows a third app. */
    private val threeBounds: SplitBounds?
        get() = splitBoundsConfig?.takeIf { it.hasThird() && taskContainers.size > 2 }

    var splitBoundsConfig: SplitBounds? = null
        private set

    @get:PersistentSnapPosition
    val snapPosition: Int
        /** Returns the [PersistentSnapPosition] of this pair of tasks. */
        get() = splitBoundsConfig?.snapPosition ?: STAGE_POSITION_UNDEFINED

    @Inject lateinit var groupedTaskViewModel: GroupedTaskViewModel

    override fun initialiseInjectables(component: ActivityContextComponent) {
        component.inject(this)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(widthSize, heightSize)
        val splitBoundsConfig = splitBoundsConfig ?: return
        val inSplitSelection = getThisTaskCurrentlyInSplitSelection() != INVALID_TASK_ID
        threeBounds?.let {
            measureThree(it, widthSize, heightSize)
            return
        }
        pagedOrientationHandler.measureGroupedTaskViewThumbnailBounds(
            leftTopTaskContainer.taskContentView,
            rightBottomTaskContainer.taskContentView,
            widthSize,
            heightSize,
            splitBoundsConfig,
            container.deviceProfile,
            layoutDirection == LAYOUT_DIRECTION_RTL,
            inSplitSelection,
        )
    }

    override fun inflateViewStubs() {
        super.inflateViewStubs()
        findViewById<ViewStub>(R.id.bottomright_task_content_view)
            ?.apply { layoutResource = R.layout.task_content_view }
            ?.inflate()
        findViewById<ViewStub>(R.id.third_task_content_view)
            ?.apply { layoutResource = R.layout.task_content_view }
            ?.inflate()
        if (!enableRefactorDigitalWellbeingToast()) {
            findViewById<ViewStub>(R.id.bottomRight_digital_wellbeing_toast)
                ?.apply { layoutResource = R.layout.digital_wellbeing_toast }
                ?.inflate()
            findViewById<ViewStub>(R.id.third_digital_wellbeing_toast)
                ?.apply { layoutResource = R.layout.digital_wellbeing_toast }
                ?.inflate()
        }
    }

    private fun threePanes(bounds: SplitBounds, width: Int, height: Int): List<Rect> {
        val panes =
            listOf(bounds.leftTopPaneBounds!!, bounds.rightBottomPaneBounds!!, bounds.thirdPaneBounds!!)
        var right = panes.maxOf { it.right }.coerceAtLeast(1)
        var bottom = panes.maxOf { it.bottom }.coerceAtLeast(1)
        // Saved in the other orientation.
        val turned = (right > bottom) != (width > height)
        val placed =
            if (!turned) panes
            else {
                right = bottom.also { bottom = right }
                panes.map { Rect(it.top, it.left, it.bottom, it.right) }
            }
        val sx = width / right.toFloat()
        val sy = height / bottom.toFloat()
        return placed.map {
            Rect(
                Math.round(it.left * sx),
                Math.round(it.top * sy),
                Math.round(it.right * sx),
                Math.round(it.bottom * sy),
            )
        }
    }

    private fun startOffset(pane: Rect, width: Int): Float =
        if (layoutDirection == LAYOUT_DIRECTION_RTL) (pane.right - width).toFloat()
        else pane.left.toFloat()

    private fun measureThree(bounds: SplitBounds, width: Int, height: Int) {
        val panes = threePanes(bounds, width, height)
        taskContainers.take(3).forEachIndexed { i, container ->
            val pane = panes[i]
            val view = container.taskContentView
            view.translationX = startOffset(pane, width)
            view.translationY = pane.top.toFloat()
            view.measure(
                MeasureSpec.makeMeasureSpec(pane.width(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(pane.height(), MeasureSpec.EXACTLY),
            )
        }
    }

    private fun placeThreeIcons(bounds: SplitBounds) {
        val width = layoutParams.width
        val panes = threePanes(bounds, width, layoutParams.height)
        val first = leftTopTaskContainer.iconView.layoutParams as android.widget.FrameLayout.LayoutParams
        taskContainers.take(3).forEachIndexed { i, container ->
            val icon = container.iconView
            val params = icon.layoutParams as android.widget.FrameLayout.LayoutParams
            if (i > 0) {
                params.gravity = first.gravity
                params.topMargin = first.topMargin
                params.marginStart = first.marginStart
                icon.layoutParams = params
            }
            icon.setSplitTranslationX(startOffset(panes[i], width))
            icon.setSplitTranslationY(panes[i].top.toFloat())
        }
    }

    override fun onRecycle() {
        super.onRecycle()
        splitBoundsConfig = null
    }

    fun bind(
        splitTask: SplitTask,
        orientedState: RecentsOrientedState,
        taskOverlayFactory: TaskOverlayFactory,
    ) {
        this.groupTask = splitTask
        taskContainers =
            listOf(
                createTaskContainer(
                    splitTask.topLeftTask,
                    R.id.task_content_view,
                    R.id.snapshot,
                    R.id.icon,
                    R.id.digital_wellbeing_toast,
                    STAGE_POSITION_TOP_OR_LEFT,
                    taskOverlayFactory,
                ),
                createTaskContainer(
                    splitTask.bottomRightTask,
                    R.id.bottomright_task_content_view,
                    R.id.snapshot,
                    R.id.bottomRight_icon,
                    R.id.bottomRight_digital_wellbeing_toast,
                    STAGE_POSITION_BOTTOM_OR_RIGHT,
                    taskOverlayFactory,
                ),
            ) +
                listOfNotNull(
                    splitTask.thirdTask
                        ?.takeIf { splitTask.splitBounds?.hasThird() == true }
                        ?.let {
                            createTaskContainer(
                                it,
                                R.id.third_task_content_view,
                                R.id.snapshot,
                                R.id.third_icon,
                                R.id.third_digital_wellbeing_toast,
                                STAGE_POSITION_BOTTOM_OR_RIGHT,
                                taskOverlayFactory,
                            )
                        }
                )
        val third = if (taskContainers.size > 2) VISIBLE else GONE
        findViewById<View>(R.id.third_task_content_view)?.visibility = third
        findViewById<View>(R.id.third_icon)?.visibility = third
        if (!enableRefactorDigitalWellbeingToast()) {
            findViewById<View>(R.id.third_digital_wellbeing_toast)?.visibility = third
        }
        this.splitBoundsConfig = splitTask.splitBounds
        taskContainers.forEach { it.digitalWellBeingToast?.splitBounds = splitBoundsConfig }
        onBind(orientedState, taskOverlayFactory)
    }

    override fun setOrientationState(orientationState: RecentsOrientedState) {
        splitBoundsConfig?.let {
            val groupedTaskViewSizes =
                orientationState.orientationHandler.getGroupedTaskViewSizes(
                    container.deviceProfile,
                    it,
                    layoutParams.width,
                    layoutParams.height,
                )
            val iconViewMarginStart =
                resources.getDimensionPixelSize(
                    R.dimen.task_thumbnail_icon_menu_expanded_top_start_margin
                )
            val iconViewBackgroundMarginStart =
                resources.getDimensionPixelSize(
                    R.dimen.task_thumbnail_icon_menu_background_margin_top_start
                )
            val iconMargins = (iconViewMarginStart + iconViewBackgroundMarginStart) * 2
            val spaceForTaskDismissButton = calculateSpaceForTaskDismissButton()
            // setMaxWidth() needs to be called before mIconView.setIconOrientation which is
            // called in the super below.
            leftTopTaskContainer.iconView.maxWidth =
                groupedTaskViewSizes.first.x - iconMargins - spaceForTaskDismissButton
            rightBottomTaskContainer.iconView.maxWidth =
                groupedTaskViewSizes.second.x - iconMargins - spaceForTaskDismissButton
            threeBounds?.let { bounds ->
                val panes = threePanes(bounds, layoutParams.width, layoutParams.height)
                taskContainers.take(3).forEachIndexed { i, container ->
                    container.iconView.maxWidth =
                        (panes[i].width() - iconMargins - spaceForTaskDismissButton)
                            .coerceAtLeast(0)
                }
            }
        }
        super.setOrientationState(orientationState)
        updateIconPlacement()
    }

    private fun calculateSpaceForTaskDismissButton() =
        if (groupedTaskViewModel.showTaskDismissButton()) {
            val taskDismissBtnWidth =
                resources.getDimensionPixelSize(R.dimen.task_dismiss_button_width)
            val taskDismissBtnMargin =
                resources.getDimensionPixelSize(R.dimen.task_dismiss_button_margin)
            val taskDismissBtnPadding =
                resources.getDimensionPixelSize(R.dimen.task_dismiss_button_padding)

            taskDismissBtnWidth + taskDismissBtnMargin + taskDismissBtnPadding
        } else {
            0
        }

    private fun updateIconPlacement() {
        val splitBoundsConfig = splitBoundsConfig ?: return
        val deviceProfile = container.deviceProfile
        val inSplitSelection = getThisTaskCurrentlyInSplitSelection() != INVALID_TASK_ID

        if (enableFlexibleTwoAppSplit()) {
            // Update values for both icons' setFlexSplitAlpha. Mainly, we want to hide an icon if
            // its app tile is too small. But we also have to set the alphas back if we go to
            // split selection.
            val hideLeftTopIcon: Boolean
            val hideRightBottomIcon: Boolean
            if (inSplitSelection) {
                hideLeftTopIcon =
                    getThisTaskCurrentlyInSplitSelection() == splitBoundsConfig.leftTopTaskId
                hideRightBottomIcon =
                    getThisTaskCurrentlyInSplitSelection() == splitBoundsConfig.rightBottomTaskId
            } else {
                hideLeftTopIcon = splitBoundsConfig.leftTopTaskPercent < MINIMUM_RATIO_TO_SHOW_ICON
                hideRightBottomIcon =
                    splitBoundsConfig.rightBottomTaskPercent < MINIMUM_RATIO_TO_SHOW_ICON
            }

            leftTopTaskContainer.iconView.flexSplitAlpha = if (hideLeftTopIcon) 0f else 1f
            rightBottomTaskContainer.iconView.flexSplitAlpha = if (hideRightBottomIcon) 0f else 1f
        }

        val isDeviceRtl = Utilities.isRtl(resources)
        val groupedTaskViewSizes =
            pagedOrientationHandler.getGroupedTaskViewSizes(
                deviceProfile,
                splitBoundsConfig,
                layoutParams.width,
                layoutParams.height,
            )
        pagedOrientationHandler.setSplitIconParams(
            leftTopTaskContainer.iconView,
            rightBottomTaskContainer.iconView,
            groupedTaskViewSizes.first.x,
            groupedTaskViewSizes.first.y,
            layoutParams.height,
            layoutParams.width,
            isDeviceRtl,
            deviceProfile,
            splitBoundsConfig,
            inSplitSelection,
        )
        threeBounds?.let { placeThreeIcons(it) }
    }

    fun updateSplitBoundsConfig(splitBounds: SplitBounds?) {
        splitBoundsConfig = splitBounds
        taskContainers.forEach {
            it.digitalWellBeingToast?.splitBounds = splitBoundsConfig
            it.digitalWellBeingToast?.initialize()
            it.onTaskViewDisplayConfigChanged()
        }
        invalidate()
    }

    override fun launchAsStaticTile(): RunnableList? {
        val recentsView = recentsView ?: return null
        val endCallback = RunnableList()
        // Callbacks run from remote animation when recents animation not currently running
        InteractionJankMonitorWrapper.begin(
            this,
            Cuj.CUJ_SPLIT_SCREEN_ENTER,
            "Enter form GroupedTaskView",
        )
        launchTaskInternal(isQuickSwitch = false, launchingExistingTaskView = true) {
            endCallback.executeAllAndDestroy()
            InteractionJankMonitorWrapper.end(Cuj.CUJ_SPLIT_SCREEN_ENTER)
        }

        // Callbacks get run from recentsView for case when recents animation already running
        recentsView.addSideTaskLaunchCallback(endCallback)
        return endCallback
    }

    override fun launchWithoutAnimation(
        isQuickSwitch: Boolean,
        callback: (launched: Boolean) -> Unit,
    ) {
        launchTaskInternal(isQuickSwitch, launchingExistingTaskView = false, callback)
    }

    /**
     * @param launchingExistingTaskView [SplitSelectStateController.launchExistingSplitPair] uses
     *   existence of GroupedTaskView as control flow of how to animate in the incoming task. If
     *   we're launching from overview (from overview thumbnails) then pass in `true`, otherwise
     *   pass in `false` for case like quickswitching from home to task
     */
    private fun launchTaskInternal(
        isQuickSwitch: Boolean,
        launchingExistingTaskView: Boolean,
        callback: (launched: Boolean) -> Unit,
    ) {
        recentsView?.let {
            val third = thirdTaskContainer?.task
            val bounds = splitBoundsConfig
            val done: (Boolean) -> Unit =
                if (third == null || bounds == null) callback
                else { launched ->
                    if (launched) addThirdApp(third.key.id, third.key.userId, bounds.thirdLayout)
                    callback(launched)
                }
            it.splitSelectController.launchExistingSplitPair(
                if (launchingExistingTaskView) this else null,
                leftTopTaskContainer.task.key.id,
                rightBottomTaskContainer.task.key.id,
                STAGE_POSITION_TOP_OR_LEFT,
                done,
                isQuickSwitch,
                snapPosition,
            )
            Log.d(
                TAG,
                "launchTaskInternal - launchExistingSplitPair: ${taskIds.contentToString()}, launchingExistingTaskView: $launchingExistingTaskView",
            )
        }
    }

    private fun addThirdApp(taskId: Int, userId: Int, layout: Int) {
        context.sendBroadcast(
            Intent(ACTION_ADD_THIRD_APP)
                .setPackage(SYSTEMUI_PACKAGE)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("task_id", taskId)
                .putExtra("user", userId)
                .putExtra("third_layout", layout)
        )
    }

    /**
     * Returns taskId that split selection was initiated with, [INVALID_TASK_ID] if no tasks in this
     * TaskView are part of split selection
     */
    private fun getThisTaskCurrentlyInSplitSelection(): Int {
        val initialTaskId = recentsView?.splitSelectController?.initialTaskId
        return if (initialTaskId != null && containsTaskId(initialTaskId)) initialTaskId
        else INVALID_TASK_ID
    }

    override fun getLastSelectedChildTaskIndex(): Int {
        thirdTaskContainer?.let {
            if (
                it.iconView.containsPoint(lastTouchDownPosition) ||
                    it.snapshotView.containsPoint(lastTouchDownPosition)
            ) {
                return 2
            }
        }
        if (recentsView?.splitSelectController?.isDismissingFromSplitPair == true) {
            // return the container index of the task that wasn't initially selected to split
            // with because that is the only remaining app that can be selected. The coordinate
            // checks below aren't reliable since both of those views may be gone/transformed
            val initSplitTaskId = getThisTaskCurrentlyInSplitSelection()
            if (initSplitTaskId != INVALID_TASK_ID) {
                return if (initSplitTaskId == leftTopTaskContainer.task.key.id) 1 else 0
            }
        }

        // Check which of the two apps was selected
        if (
            rightBottomTaskContainer.iconView.containsPoint(lastTouchDownPosition) ||
                rightBottomTaskContainer.snapshotView.containsPoint(lastTouchDownPosition)
        ) {
            return 1
        }
        return super.getLastSelectedChildTaskIndex()
    }

    private fun View.containsPoint(position: PointF): Boolean {
        val localPos = floatArrayOf(position.x, position.y)
        Utilities.mapCoordInSelfToDescendant(this, this@GroupedTaskView, localPos)
        return Utilities.pointInView(this, localPos[0], localPos[1], 0f /* slop */)
    }

    companion object {
        private const val TAG = "GroupedTaskView"
        private const val ACTION_ADD_THIRD_APP = "com.android.wm.shell.action.ADD_THIRD_APP"
        private const val SYSTEMUI_PACKAGE = "com.android.systemui"
    }
}
