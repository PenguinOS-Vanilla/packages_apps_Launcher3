/*
 * Copyright (C) 2008 The Android Open Source Project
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

package com.android.launcher3.folder;

import static com.android.launcher3.UtilitiesKt.drawWorkspaceItemSelectionHighlight;
import static com.android.launcher3.folder.ClippedFolderIconLayoutRule.ICON_OVERLAP_FACTOR;
import static com.android.launcher3.folder.ClippedFolderIconLayoutRule.MAX_NUM_ITEMS_IN_PREVIEW;
import static com.android.launcher3.folder.FolderGridOrganizer.createFolderGridOrganizer;
import static com.android.launcher3.folder.PreviewItemManager.INITIAL_ITEM_ANIMATION_DURATION;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_AUTO_LABELED;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_AUTO_LABELING_SKIPPED_EMPTY_PRIMARY;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_AUTO_LABELING_SKIPPED_EMPTY_SUGGESTIONS;
import static com.android.launcher3.model.data.FolderInfo.willAcceptItemType;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.FloatProperty;
import android.util.Property;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewDebug;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.app.animation.Interpolators;
import com.android.launcher3.Alarm;
import com.android.launcher3.BubbleTextView;
import com.android.launcher3.CellLayout;
import com.android.launcher3.CheckLongPressHelper;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.DropTarget.DragObject;
import com.android.launcher3.Flags;
import com.android.launcher3.Launcher;
import com.android.launcher3.flowerpot.Flowerpot;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.LauncherSettings;
import com.android.launcher3.LauncherState;
import com.android.launcher3.OnAlarmListener;
import com.android.launcher3.R;
import com.android.launcher3.Reorderable;
import com.android.launcher3.Utilities;
import com.android.launcher3.Workspace;
import com.android.launcher3.allapps.ActivityAllAppsContainerView;
import com.android.launcher3.anim.AnimatedFloat;
import com.android.launcher3.celllayout.CellLayoutLayoutParams;
import com.android.launcher3.dot.FolderDotInfo;
import com.android.launcher3.dragndrop.BaseItemDragListener;
import com.android.launcher3.dragndrop.DragLayer;
import com.android.launcher3.dragndrop.DragView;
import com.android.launcher3.dragndrop.DraggableView;
import com.android.launcher3.graphics.ThemeManager;
import com.android.launcher3.homescreenfiles.HomeScreenFilesUtils;
import com.android.launcher3.icons.DotRenderer;
import com.android.launcher3.logger.LauncherAtom.FromState;
import com.android.launcher3.logger.LauncherAtom.ToState;
import com.android.launcher3.logging.InstanceId;
import com.android.launcher3.logging.StatsLogManager;
import com.android.launcher3.model.data.AppPairInfo;
import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.model.data.FolderInfo.LabelState;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.WorkspaceItemFactory;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.popup.IconViewController;
import com.android.launcher3.popup.Poppable;
import com.android.launcher3.popup.PoppableType;
import com.android.launcher3.touch.CustomActionsListener;
import com.android.launcher3.touch.CustomEventsTouchHandler;
import com.android.launcher3.touch.CustomTouchDelegate;
import com.android.launcher3.touch.ItemClickHandler;
import com.android.launcher3.touch.WorkspaceItemCustomActionsListener;
import com.android.launcher3.util.MultiPropertyFactory;
import com.android.launcher3.popup.PopupController;
import com.android.launcher3.util.MultiTranslateDelegate;
import com.android.launcher3.util.SafeCloseable;
import com.android.launcher3.util.Themes;
import com.android.launcher3.util.Thunk;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.FloatingIconViewCompanion;
import com.android.launcher3.widget.PendingAddShortcutInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * An icon that can appear on in the workspace representing an {@link Folder}.
 */
public class FolderIcon extends FrameLayout implements FloatingIconViewCompanion,
        DraggableView, Reorderable, Poppable, IconViewController, CustomTouchDelegate {

    private final MultiTranslateDelegate mTranslateDelegate = new MultiTranslateDelegate(this);
    @Thunk ActivityContext mActivity;
    @Thunk Folder mFolder;
    public FolderInfo mInfo;

    private final CheckLongPressHelper mLongPressHelper;
    // TODO(b/465247812): Remove this and overridden functions in favor of Kotlin interface
    //  delegation, upon file conversion to Kotlin.
    private final CustomEventsTouchHandler mCustomEventsTouchHandler;

    static final int DROP_IN_ANIMATION_DURATION = 400;

    // Flag whether the folder should open itself when an item is dragged over is enabled.
    public static final boolean SPRING_LOADING_ENABLED = true;

    // Delay when drag enters until the folder opens, in miliseconds.
    private static final int ON_OPEN_DELAY = 800;

    @Thunk BubbleTextView mFolderName;

    PreviewBackground mBackground = new PreviewBackground(getContext());
    private boolean mBackgroundIsVisible = true;
    // Opacity of the big (2x2) preview only, so the open/close animation can cross-fade the tile
    // against the folder content instead of cutting between them. Ignored by normal folders.
    private float mBigPreviewAlpha = 1f;

    FolderGridOrganizer mPreviewVerifier;
    final ClippedFolderIconLayoutRule mPreviewLayoutRule;
    private final PreviewItemManager mPreviewItemManager;
    // Renders the "big" (2x2) folder preview and owns its per-quadrant tap hit-testing. Only used
    // while isBigFolder() is true; normal folders keep using mPreviewItemManager.
    private final LargeFolderPreview mLargeFolderPreview;
    private PreviewItemDrawingParams mTmpParams = new PreviewItemDrawingParams(0, 0, 0);
    private final List<ItemInfo> mCurrentPreviewItems = new ArrayList<>();

    // App picked out by an ACTION_DOWN on a big folder's large icon quadrant; if non-null when the
    // click fires, that app is launched directly instead of opening the folder.
    @Nullable private WorkspaceItemInfo mPendingLaunchTarget;

    boolean mAnimating = false;

    private static final Paint sThumbnailPaint =
            new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path mThumbnailClipPath = new Path();
    private final RectF mThumbnailBounds = new RectF();
    @Nullable private Bitmap mCustomThumbnail;
    private boolean mShowThumbnailWhileHidden = false;

    private static final int THUMBNAIL_FADE_DURATION_MS = 300;
    private boolean mThumbnailFading = false;
    @Nullable private Bitmap mFadeFromThumbnail;
    private float mThumbnailFadeProgress = 1f;
    @Nullable private ValueAnimator mThumbnailFadeAnimator;

    private final Alarm mOpenAlarm = new Alarm(getContext().getMainLooper());

    private boolean mForceHideDot;
    @ViewDebug.ExportedProperty(category = "launcher", deepExport = true)
    private final FolderDotInfo mDotInfo = new FolderDotInfo();
    private DotRenderer mDotRenderer;
    @ViewDebug.ExportedProperty(category = "launcher", deepExport = true)
    private final DotRenderer.DrawParams mDotParams;
    private float mDotScale;
    private Animator mDotScaleAnim;

    private Rect mTouchArea = new Rect();

    @Nullable
    private FolderPreviewLayout.ItemPlacement mPressedPreviewItem;

    private ValueAnimator mPressScaleAnimator;

    private int mDefaultLabelPaddingTop = -1;
    private int mDefaultLabelPaddingBottom = -1;

    private final FloatProperty<FolderIcon> mPressScaleProperty =
            new FloatProperty<FolderIcon>("pressScale") {
                @Override
                public void setValue(FolderIcon obj, float value) {
                    obj.setScaleX(value);
                    obj.setScaleY(value);
                }

                @Override
                public Float get(FolderIcon obj) {
                    return obj.getScaleX();
                }
            };

    @Nullable
    private PreviewItemLaunchSource mPreviewItemLaunchSource;

    private float mScaleForReorderBounce = 1f;

    private static final Property<FolderIcon, Float> DOT_SCALE_PROPERTY
            = new Property<FolderIcon, Float>(Float.TYPE, "dotScale") {
        @Override
        public Float get(FolderIcon folderIcon) {
            return folderIcon.mDotScale;
        }

        @Override
        public void set(FolderIcon folderIcon, Float value) {
            folderIcon.mDotScale = value;
            folderIcon.invalidate();
        }
    };

    /** Fades the big (2x2) preview panel in/out; see {@link #setBigPreviewAlpha}. */
    public static final FloatProperty<FolderIcon> BIG_PREVIEW_ALPHA
            = new FloatProperty<FolderIcon>("bigPreviewAlpha") {
        @Override
        public Float get(FolderIcon folderIcon) {
            return folderIcon.mBigPreviewAlpha;
        }

        @Override
        public void setValue(FolderIcon folderIcon, float value) {
            folderIcon.setBigPreviewAlpha(value);
        }
    };

    private boolean mRequestedTextVisible = true;
    // A big folder's name sits on its frosted panel, where the wallpaper's dark-text hint does
    // not apply, so it is always white there.
    private static final ColorStateList BIG_FOLDER_LABEL_COLOR = ColorStateList.valueOf(Color.WHITE);
    private ColorStateList mLabelColors;
    private boolean mFolderOpen;

    public boolean shouldShowFolderName() {
        return !mFolderOpen
                && shouldReserveFolderLabelSpace()
                && mInfo != null
                && !TextUtils.isEmpty(mInfo.title);
    }

    private boolean shouldReserveFolderLabelSpace() {
        return mRequestedTextVisible && mFolderName != null
                && mFolderName.shouldShowLabel();
    }

    public int getFolderLabelHeight() {
        if (shouldReserveFolderLabelSpace()) {
            Paint.FontMetrics fm = mFolderName.getPaint().getFontMetrics();
            int textHeight = (int) Math.ceil(fm.bottom - fm.top);
            return Math.max(mFolderName.getMeasuredHeight(), textHeight);
        }
        return 0;
    }

    int getCurrentSpanX() {
        if (!usesWorkspacePreviewLayout()) return 1;

        return Math.max(1, getLayoutParams() instanceof CellLayoutLayoutParams lp
                ? lp.cellHSpan
                : mInfo.spanX);
    }

    int getCurrentSpanY() {
        if (!usesWorkspacePreviewLayout()) return 1;

        return Math.max(1, getLayoutParams() instanceof CellLayoutLayoutParams lp
                ? lp.cellVSpan
                : mInfo.spanY);
    }

    boolean usesWorkspacePreviewLayout() {
        return mInfo != null
                && mInfo.container == LauncherSettings.Favorites.CONTAINER_DESKTOP;
    }

    private void updateTextVisibility() {
        if (mFolderName == null || mActivity == null || mInfo == null) return;
        mFolderName.setVisibility(shouldShowFolderName() ? VISIBLE : INVISIBLE);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mFolderName.getLayoutParams();
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
        mFolderName.setCompoundDrawables(null, null, null, null);

        if (isMultiSpanFolder()) {
            lp.height = FrameLayout.LayoutParams.WRAP_CONTENT;
            lp.topMargin = 0;
            mFolderName.setPadding(mFolderName.getPaddingLeft(), 0,
                    mFolderName.getPaddingRight(), 0);
        } else {
            DeviceProfile grid = mActivity.getDeviceProfile();
            boolean isAllAppsFolder = mInfo.container == ItemInfo.NO_ID;
            lp.height = isAllAppsFolder
                    ? FrameLayout.LayoutParams.WRAP_CONTENT : FrameLayout.LayoutParams.MATCH_PARENT;
            lp.topMargin = isAllAppsFolder
                    ? grid.getAllAppsProfile().getIconSizePx()
                            + grid.getAllAppsProfile().getIconDrawablePaddingPx()
                    : grid.getWorkspaceProfile().getIconSizePx()
                            + grid.getWorkspaceProfile().getIconDrawablePaddingPx();
            mFolderName.setPadding(mFolderName.getPaddingLeft(), mDefaultLabelPaddingTop,
                    mFolderName.getPaddingRight(), mDefaultLabelPaddingBottom);
        }
        mFolderName.setLayoutParams(lp);
    }

    public FolderIcon(Context context) {
        this(context, null);
    }

    public FolderIcon(Context context, AttributeSet attrs) {
        super(context, attrs);

        mLongPressHelper = new CheckLongPressHelper(this);
        mCustomEventsTouchHandler = new CustomEventsTouchHandler(this, (event) -> {
            // Call the superclass onTouchEvent first, because sometimes it changes the state to
            // isPressed() on an ACTION_UP
            super.onTouchEvent(event);
            mLongPressHelper.onTouchEvent(event);
            // Keep receiving the rest of the events
            return true;
        }, this::shouldIgnoreTouchDown);
        mPreviewLayoutRule = new ClippedFolderIconLayoutRule();
        mPreviewItemManager = new PreviewItemManager(this);
        mLargeFolderPreview = new LargeFolderPreview(this);
        mDotParams = new DotRenderer.DrawParams();
        mDotParams.setDotColor(Themes.getAttrColor(context, R.attr.notificationDotColor));
        mDotParams.shapeInfo = ThemeManager.INSTANCE.get(context).getIconState().getIconShapeInfo();
    }

    public static <T extends Context & ActivityContext> FolderIcon inflateFolderAndIcon(int resId,
            T activityContext, ViewGroup group, FolderInfo folderInfo) {
        Folder folder = Folder.fromXml(activityContext);

        FolderIcon icon = inflateIcon(resId, activityContext, group, folderInfo);
        folder.setFolderIcon(icon);
        folder.bind(folderInfo);

        icon.setFolder(folder);
        return icon;
    }

    /**
     * Builds a FolderIcon to be added to the activity.
     * This method doesn't add any listeners to the FolderInfo, and hence any changes to the info
     * will not be reflected in the folder.
     */
    public static FolderIcon inflateIcon(int resId, ActivityContext activity,
            @Nullable ViewGroup group, FolderInfo folderInfo) {
        @SuppressWarnings("all") // suppress dead code warning
        final boolean error = INITIAL_ITEM_ANIMATION_DURATION >= DROP_IN_ANIMATION_DURATION;
        if (error) {
            throw new IllegalStateException("DROP_IN_ANIMATION_DURATION must be greater than " +
                    "INITIAL_ITEM_ANIMATION_DURATION, as sequencing of adding first two items " +
                    "is dependent on this");
        }

        DeviceProfile grid = activity.getDeviceProfile();
        LayoutInflater inflater = (group != null)
                ? LayoutInflater.from(group.getContext())
                : activity.getLayoutInflater();
        FolderIcon icon = (FolderIcon) inflater.inflate(resId, group, false);

        icon.setClipToPadding(false);
        icon.mFolderName = icon.findViewById(R.id.folder_icon_name);
        // Like iOS, a folder is never left without a name.
        if (TextUtils.isEmpty(folderInfo.title)
                && folderInfo.getLabelState() == LabelState.UNLABELED
                && activity instanceof Launcher launcher) {
            CharSequence name = categoryName(launcher, folderInfo);
            if (name != null) folderInfo.setTitle(name, launcher.getModelWriter());
        }
        icon.mDefaultLabelPaddingTop = icon.mFolderName.getPaddingTop();
        icon.mDefaultLabelPaddingBottom = icon.mFolderName.getPaddingBottom();
        if (icon.mFolderName.shouldShowLabel()) {
            icon.mFolderName.applyLabel(folderInfo.title);
            if (group != null && LauncherPrefs.ENABLE_TWOLINE_ALLAPPS_TOGGLE.get(group.getContext())) {
                icon.mFolderName.setSingleLine(false);
                icon.mFolderName.setMaxLines(2);
            } else {
                icon.mFolderName.setSingleLine(true);
                icon.mFolderName.setMaxLines(1);
            }
        }
        icon.mFolderName.applyLabel(folderInfo.title);
        icon.mFolderName.setCompoundDrawablePadding(0);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) icon.mFolderName.getLayoutParams();
        lp.topMargin = grid.getWorkspaceProfile().getIconSizePx()
                + grid.getWorkspaceProfile().getIconDrawablePaddingPx();

        icon.setTag(folderInfo);
        if (folderInfo.forceBigPreview) {
            // Caddy drawer category tiles are inflated without a workspace Folder (see
            // BaseAllAppsAdapter), so the default item click handler -- which calls animateOpen()
            // on FolderIcon#getFolder() -- has nothing to open. Open the in-drawer category page.
            icon.setOnClickListener(v ->
                    com.android.launcher3.allapps.CaddyCategoryView.show((FolderIcon) v));
        } else {
            icon.setOnClickListener(icon::handleClick);
        }
        icon.setCustomActionsListener(WorkspaceItemCustomActionsListener.INSTANCE);
        icon.mInfo = folderInfo;
        icon.mActivity = activity;
        icon.mDotRenderer = new DotRenderer(
                grid.getWorkspaceProfile().getIconSizePx()
        );

        icon.updateDotInfo();
        icon.setContentDescription(icon.getAccessiblityTitle(folderInfo.title));

        icon.setAccessibilityDelegate(activity.getAccessibilityDelegate());

        icon.mPreviewVerifier = createFolderGridOrganizer(activity.getDeviceProfile());
        icon.mPreviewVerifier.setFolderInfo(folderInfo);
        icon.updatePreviewItems(false);
        icon.onCustomThumbnailChanged();

        return icon;
    }

    public void animateBgShadowAndStroke() {
        mBackground.fadeInBackgroundShadow();
        mBackground.animateBackgroundStroke();
    }

    public BubbleTextView getFolderName() {
        return mFolderName;
    }

    public LargeFolderPreview getLargeFolderPreview() {
        return mLargeFolderPreview;
    }

    public void getPreviewBounds(Rect outBounds) {
        if (isBigFolder()) {
            // Big folders occupy the whole 2x2 preview panel, not the small circular preview; using
            // its bounds keeps drag/animation geometry (and the open/close shrink) on the big area.
            mLargeFolderPreview.getPreviewRect(outBounds);
            return;
        }
        mPreviewItemManager.recomputePreviewDrawingParams();
        mBackground.getBounds(outBounds);
        // The preview items go outside of the bounds of the background.
        Utilities.scaleRectAboutCenter(outBounds, ICON_OVERLAP_FACTOR);
    }

    public void getPreviewBackgroundPath(Path outPath) {
        mPreviewItemManager.recomputePreviewDrawingParams();
        mBackground.getDrawnShapePath(outPath);
    }

    public boolean isPreviewBackgroundAnimating() {
        return mBackground.isBoundsAnimating();
    }

    public float getBackgroundStrokeWidth() {
        return mBackground.getStrokeWidth();
    }

    public float getPreviewBackgroundCornerRadius() {
        return mBackground.getDrawnCornerRadius();
    }

    public Folder getFolder() {
        return mFolder;
    }

    private void setFolder(Folder folder) {
        mFolder = folder;
    }

    /**
     * Lowest y, in this view, that a multi-cell folder's panel may reach so that it and its label
     * stay above the Search pill over the dock; -1 when nothing limits it.
     */
    int getPreviewMaxBottom() {
        if (!isMultiSpanFolder() || !(mActivity instanceof Launcher launcher)
                || launcher.getHotseat() == null || !isAttachedToWindow()) {
            return -1;
        }
        View pill = launcher.getHotseat().getVisibleSearchPill();
        if (pill == null || pill.getHeight() == 0) return -1;
        // Layout positions, not on-screen ones: the workspace and pill scale and move during
        // state and app animations, which would reshape the panel mid-animation.
        View root = launcher.getDragLayer();
        int ownTop = layoutTopIn(this, root);
        int pillTop = layoutTopIn(pill, root);
        if (ownTop == Integer.MIN_VALUE || pillTop == Integer.MIN_VALUE) return -1;
        int labelSpace = shouldShowFolderName() ? getFolderLabelHeight() : 0;
        int gap = Math.round(4 * getResources().getDisplayMetrics().density);
        int limit = pillTop - ownTop - labelSpace - gap;
        return limit < getHeight() - labelSpace ? limit : -1;
    }

    /** Top of {@code view} in {@code root} by layout alone, or MIN_VALUE when not under it. */
    private static int layoutTopIn(View view, View root) {
        int top = 0;
        for (View v = view; v != root; ) {
            top += v.getTop();
            if (!(v.getParent() instanceof View parent)) return Integer.MIN_VALUE;
            v = parent;
        }
        return top;
    }

    public boolean isMultiSpanFolder() {
        return getCurrentSpanX() > 1 || getCurrentSpanY() > 1;
    }

    private boolean willAcceptItem(ItemInfo item) {
        // Caddy drawer tiles are inflated without a Folder (see BaseAllAppsAdapter): they are not
        // drop targets, so refuse everything rather than dereference a null Folder.
        return mFolder != null
                && willAcceptItemType(item.itemType)
                && item.spanX <= 1 && item.spanY <= 1
                && item != mInfo && !mFolder.isOpen();
    }

    public boolean acceptDrop(ItemInfo dragInfo) {
        return mFolder != null && !mFolder.isDestroyed() && willAcceptItem(dragInfo);
    }

    public boolean isPointInBackground(float x, float y) {
        mBackground.getBounds(mTouchArea);
        return mTouchArea.contains((int) x, (int) y);
    }

    public void onDragEnter(ItemInfo dragInfo) {
        if (mFolder == null || mFolder.isDestroyed() || !willAcceptItem(dragInfo)) return;
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) getLayoutParams();
        CellLayout cl = (CellLayout) getParent().getParent();

        mBackground.animateToAccept(cl, lp.getCellX(), lp.getCellY());
        // Big folders don't draw mBackground, so light up the big panel instead for clear feedback.
        if (isBigFolder() && mLargeFolderPreview.setAccepting(true)) {
            invalidate();
        }
        mOpenAlarm.setOnAlarmListener(mOnOpenListener);
        if (SPRING_LOADING_ENABLED &&
                ((dragInfo instanceof WorkspaceItemFactory)
                        || (dragInfo instanceof PendingAddShortcutInfo)
                        || Folder.willAccept(dragInfo))) {
            mOpenAlarm.setAlarm(ON_OPEN_DELAY);
        }
    }

    OnAlarmListener mOnOpenListener = new OnAlarmListener() {
        public void onAlarm(Alarm alarm) {
            mFolder.beginExternalDrag();
        }
    };

    public Drawable prepareCreateAnimation(final View destView) {
        return mPreviewItemManager.prepareCreateAnimation(destView);
    }

    public void performCreateAnimation(final ItemInfo destInfo, final View destView,
            final ItemInfo srcInfo, final DragObject d, Rect dstRect,
            float scaleRelativeToDragLayer) {
        prepareCreateAnimation(destView);
        getFolder().addFolderContent(destInfo);

        if (!isMultiSpanFolder()) {
            mPreviewItemManager.createFirstItemAnimation(false /* reverse */, null)
                    .start();
        }

        // This will animate the dragView (srcView) into the new folder
        onDrop(srcInfo, d, dstRect, scaleRelativeToDragLayer, 1,
                false /* itemReturnedOnFailedDrop */);
    }

    public void performDestroyAnimation(Runnable onCompleteRunnable) {
        // This will animate the final item in the preview to be full size.
        mPreviewItemManager.createFirstItemAnimation(true /* reverse */, onCompleteRunnable)
                .start();
    }

    public void onDragExit() {
        mBackground.animateToRest();
        if (mLargeFolderPreview.setAccepting(false)) {
            invalidate();
        }
        mOpenAlarm.cancelAlarm();
    }

    private void onDrop(final ItemInfo item, DragObject d, Rect finalRect,
            float scaleRelativeToDragLayer, int index, boolean itemReturnedOnFailedDrop) {
        item.cellX = -1;
        item.cellY = -1;
        DragView animateView = d.dragView;

        // Typically, the animateView corresponds to the DragView; however, if this is being done
        // after a configuration activity (ie. for a Shortcut being dragged from AllApps) we
        // will not have a view to animate
        if (animateView != null && mActivity instanceof Launcher) {
            final Launcher launcher = (Launcher) mActivity;
            DragLayer dragLayer = launcher.getDragLayer();
            Rect to = finalRect;

            if (to == null) {
                to = new Rect();
                Workspace<?> workspace = launcher.getWorkspace();
                // Set cellLayout and this to it's final state to compute final animation locations
                workspace.setFinalTransitionTransform();
                float scaleX = getScaleX();
                float scaleY = getScaleY();
                setScaleX(1.0f);
                setScaleY(1.0f);
                scaleRelativeToDragLayer = dragLayer.getDescendantRectRelativeToSelf(this, to);
                // Finished computing final animation locations, restore current state
                setScaleX(scaleX);
                setScaleY(scaleY);
                workspace.resetTransitionTransform();
            }

            boolean usesWorkspacePreview = isMultiSpanFolder();
            PreviewDropAnimationTarget target = usesWorkspacePreview
                    ? prepareWorkspacePreviewDrop(item, index)
                    : prepareLegacyPreviewDrop(
                            item, index, itemReturnedOnFailedDrop);

            int centerX = Math.round(
                    scaleRelativeToDragLayer * target.centerX);
            int centerY = Math.round(
                    scaleRelativeToDragLayer * target.centerY);

            to.offset(centerX - animateView.getMeasuredWidth() / 2,
                    centerY - animateView.getMeasuredHeight() / 2);

            float finalScale =
                    target.scale * scaleRelativeToDragLayer;

            // Account for potentially different icon sizes with non-default grid settings
            if (d.dragSource instanceof ActivityAllAppsContainerView) {
                DeviceProfile grid = mActivity.getDeviceProfile();
                float containerScale = (1f * grid.getWorkspaceProfile().getIconSizePx()
                        / grid.getAllAppsProfile().getIconSizePx());
                finalScale *= containerScale;
            }

            dragLayer.animateView(animateView, to, target.alpha,
                    finalScale, finalScale, DROP_IN_ANIMATION_DURATION,
                    Interpolators.DECELERATE_2,
                    () -> completePreviewDropAnimation(
                            item, target.index, usesWorkspacePreview),
                    DragLayer.ANIMATION_END_DISAPPEAR, null);

            mFolder.hideItem(item);

            if (!target.itemAdded) {
                mPreviewItemManager.hidePreviewItem(target.index, true);
            }

            d.folderNameSuggestionLoader.getSuggestedFolderName(mInfo.getAppContents(),
                    folderNameInfos -> postDelayed(() -> {
                        setLabelSuggestion(folderNameInfos, d.logInstanceId);
                        invalidate();
                    }, DROP_IN_ANIMATION_DURATION));

        } else {
            getFolder().addFolderContent(item);
        }
    }

    private static final class PreviewDropAnimationTarget {
        final int centerX;
        final int centerY;
        final float scale;
        final float alpha;
        final int index;
        final boolean itemAdded;

        PreviewDropAnimationTarget(
                int centerX, int centerY, float scale, float alpha,
                int index, boolean itemAdded) {
            this.centerX = centerX;
            this.centerY = centerY;
            this.scale = scale;
            this.alpha = alpha;
            this.index = index;
            this.itemAdded = itemAdded;
        }
    }

    public void setBigFolderStyle(int style) {
        if (mInfo == null || mInfo.getBigFolderStyle() == style) {
            return;
        }
        mPreviewItemManager.recomputePreviewDrawingParams();
        boolean animate = isMultiSpanFolder() && isLaidOut()
                && mPreviewItemManager.getIntrinsicIconSize() > 0;
        FolderPreviewLayout.Snapshot oldSnapshot = animate
                ? mPreviewItemManager.calculateWorkspacePreviewSnapshot() : null;
        mInfo.setBigFolderStyle(style, mActivity.getModelWriter());
        if (animate) {
            FolderPreviewLayout.Snapshot newSnapshot =
                    mPreviewItemManager.calculateWorkspacePreviewSnapshot();
            mPreviewItemManager.animateWorkspacePreviewResize(oldSnapshot, newSnapshot);
        } else {
            updatePreviewItems(false);
        }
        invalidate();
    }

    private PreviewDropAnimationTarget prepareWorkspacePreviewDrop(
            ItemInfo item, int index) {
        FolderPreviewLayout.Snapshot oldSnapshot =
                mPreviewItemManager.calculateWorkspacePreviewSnapshot();

        getFolder().addFolderContent(item, index, false);

        FolderPreviewLayout.Snapshot newSnapshot =
                mPreviewItemManager.calculateWorkspacePreviewSnapshot();
        mPreviewItemManager.animateWorkspacePreviewSnapshot(
                oldSnapshot, newSnapshot, item);

        FolderPreviewLayout.ItemPlacement placement =
                mPreviewItemManager.findWorkspacePreviewPlacement(
                        newSnapshot, item);

        RectF targetBounds;
        float targetScale;
        float targetAlpha;

        if (placement != null) {
            targetBounds = placement.getBounds();
            targetScale = targetBounds.width()
                    / mPreviewItemManager.getIntrinsicIconSize();
            targetAlpha = 1f;
        } else {
            targetBounds = newSnapshot.getOverviewBounds();
            targetAlpha = 0f;
            targetScale = calculateTargetScale(newSnapshot);
            if (targetBounds == null) {
                targetBounds = newSnapshot.getBackgroundBounds();
            }
        }

        return new PreviewDropAnimationTarget(
                Math.round(targetBounds.centerX()),
                Math.round(targetBounds.centerY()),
                targetScale,
                targetAlpha,
                index,
                true);
    }

    private PreviewDropAnimationTarget prepareLegacyPreviewDrop(
            ItemInfo item, int index,
            boolean itemReturnedOnFailedDrop) {
        int numItemsInPreview =
                Math.min(MAX_NUM_ITEMS_IN_PREVIEW, index + 1);
        boolean itemAdded = false;

        if (itemReturnedOnFailedDrop
                || index >= MAX_NUM_ITEMS_IN_PREVIEW) {
            List<ItemInfo> oldPreviewItems =
                    new ArrayList<>(mCurrentPreviewItems);
            getFolder().addFolderContent(item, index, false);
            mCurrentPreviewItems.clear();
            mCurrentPreviewItems.addAll(getPreviewItemsOnPage(0));

            if (!oldPreviewItems.equals(mCurrentPreviewItems)) {
                int newIndex = mCurrentPreviewItems.indexOf(item);
                if (newIndex >= 0) {
                    index = newIndex;
                }

                mPreviewItemManager.hidePreviewItem(index, true);
                mPreviewItemManager.onDrop(
                        oldPreviewItems, mCurrentPreviewItems, item);
                itemAdded = true;
            } else {
                getFolder().removeFolderContent(false, item);
            }
        }

        if (!itemAdded) {
            getFolder().addFolderContent(item, index, true);
        }

        int[] center = new int[2];
        float scale = getLocalCenterForIndex(
                index, numItemsInPreview, center);
        float alpha =
                index < MAX_NUM_ITEMS_IN_PREVIEW ? 1f : 0f;
        return new PreviewDropAnimationTarget(
                center[0], center[1], scale, alpha, index, itemAdded);
    }

    private float calculateTargetScale(
            FolderPreviewLayout.Snapshot snapshot) {
        for (FolderPreviewLayout.ItemPlacement candidate
                : snapshot.getItems()) {
            if (candidate.getRole()
                    == FolderPreviewLayout.ItemRole.OVERVIEW) {
                return candidate.getBounds().width()
                        / mPreviewItemManager.getIntrinsicIconSize();
            }
        }
        return 0f;
    }

    private void completePreviewDropAnimation(
            ItemInfo item, int index,
            boolean usesWorkspacePreview) {
        if (usesWorkspacePreview) {
            mPreviewItemManager.setWorkspacePreviewItemHidden(
                    item, false);
        } else {
            mPreviewItemManager.hidePreviewItem(index, false);
        }

        mFolder.showItem(item);
    }

    private final class PreviewItemLaunchSource extends BubbleTextView {

        @Nullable
        private ItemInfo mItem;
        private boolean mIsAppCloseSource;

        PreviewItemLaunchSource(Context context) {
            super(context);
            setWillNotDraw(true);
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(
                    IMPORTANT_FOR_ACCESSIBILITY_NO);
            setVisibility(INVISIBLE);
        }

        void prepare(ItemInfo item, RectF bounds) {
            resetLaunchSource();

            mItem = item;
            applyFromWorkspaceItem((WorkspaceItemInfo) item);

            int left = Math.round(bounds.left);
            int top = Math.round(bounds.top);
            int width = Math.max(1, Math.round(bounds.right) - left);
            int height = Math.max(1, Math.round(bounds.bottom) - top);

            FrameLayout.LayoutParams lp =
                    (FrameLayout.LayoutParams) getLayoutParams();
            lp.width = width;
            lp.height = height;
            lp.leftMargin = left - FolderIcon.this.getPaddingLeft();
            lp.topMargin = top - FolderIcon.this.getPaddingTop();
            setLayoutParams(lp);

            layout(left, top, left + width, top + height);
            setVisibility(VISIBLE);
        }

        void prepare(FolderPreviewLayout.ItemPlacement placement) {
            prepare(placement.getItem(), placement.getBounds());
        }

        @Override
        public void setIconVisible(boolean visible) {
            if (mItem == null) return;

            if (!visible) {
                mPreviewItemManager.setWorkspacePreviewItemHidden(
                        mItem, true);
            } else if (mIsAppCloseSource) {
                resetLaunchSource();
            } else {
                mPreviewItemManager.setWorkspacePreviewItemHidden(
                        mItem, false);
            }
        }

        @Override
        public void setForceHideDot(boolean hide) {
        }

        @Override
        public void onDraw(Canvas canvas) {
        }

        @Override
        public void getIconBounds(Rect outBounds) {
            outBounds.set(0, 0, getWidth(), getHeight());
        }

        private void resetLaunchSource() {
            if (mItem != null) {
                mPreviewItemManager.setWorkspacePreviewItemHidden(
                        mItem, false);
            }

            mItem = null;
            mIsAppCloseSource = false;
            super.reset();
            setVisibility(INVISIBLE);
        }

        void prepareForAppClose(
                ItemInfo item, RectF bounds) {
            prepare(item, bounds);
            mIsAppCloseSource = true;
        }
    }

    private View preparePreviewItemLaunchSource(
            FolderPreviewLayout.ItemPlacement placement) {
        if (mPreviewItemLaunchSource == null) {
            mPreviewItemLaunchSource =
                    new PreviewItemLaunchSource(getContext());
            addView(mPreviewItemLaunchSource,
                    new FrameLayout.LayoutParams(0, 0));
        }

        mPreviewItemLaunchSource.prepare(placement);
        return mPreviewItemLaunchSource;
    }

    @Nullable
    public View getPreviewItemLaunchSourceForAppClose(
            Predicate<ItemInfo> matcher) {
        if (!canLaunchPreviewItems() || !isLaidOut()
                || mPreviewItemManager.getIntrinsicIconSize() <= 0) {
            return null;
        }
        mPreviewItemManager.recomputePreviewDrawingParams();
        ItemInfo item = null;
        for (ItemInfo candidate : mInfo.getContents()) {
            if (candidate instanceof WorkspaceItemInfo && matcher.test(candidate)) {
                item = candidate;
                break;
            }
        }

        if (item == null) return null;

        FolderPreviewLayout.Snapshot snapshot =
                mPreviewItemManager.calculateWorkspacePreviewSnapshot();
        FolderPreviewLayout.ItemPlacement placement =
                mPreviewItemManager.findWorkspacePreviewPlacement(
                        snapshot, item);

        RectF targetBounds;
        if (placement != null) {
            targetBounds = placement.getBounds();
        } else {
            RectF overviewBounds = snapshot.getOverviewBounds();
            if (overviewBounds == null) return null;

            targetBounds = new RectF(
                overviewBounds.centerX(),
                overviewBounds.centerY(),
                overviewBounds.centerX(),
                overviewBounds.centerY());
        }

        if (mPreviewItemLaunchSource == null) {
            mPreviewItemLaunchSource =
                    new PreviewItemLaunchSource(getContext());
            addView(mPreviewItemLaunchSource,
                    new FrameLayout.LayoutParams(0, 0));
        }

        mPreviewItemLaunchSource.prepareForAppClose(
                item, targetBounds);
        return mPreviewItemLaunchSource;
    }

    boolean canLaunchPreviewItems() {
        return mInfo != null
                && isMultiSpanFolder()
                && !mInfo.hasOption(FolderInfo.FLAG_CUSTOM_THUMBNAIL)
                && !hasCustomThumbnail() && !mThumbnailFading
                && mBackgroundIsVisible && !mAnimating;
    }

    private void handleClick(View view) {
        if (canLaunchPreviewItems() && mPressedPreviewItem != null
                && mPressedPreviewItem.getItem() instanceof WorkspaceItemInfo item
                && mActivity instanceof Launcher launcher
                && mFolder != null
                && !mFolder.isOpen()
                && !mFolder.isDestroyed()
                && launcher.getWorkspace().isFinishedSwitchingState()
                && !launcher.isInState(LauncherState.EDIT_MODE)
                && !launcher.getDragController().isDragging()) {
            View launchSource =
                    preparePreviewItemLaunchSource(mPressedPreviewItem);
            ItemClickHandler.onClickAppShortcut(launchSource, item, launcher);
            return;
        }
        mActivity.getItemOnClickListener().onClick(view);
    }

    /**
     * Set the suggested folder name.
     */
    public void setLabelSuggestion(FolderNameInfos nameInfos, InstanceId instanceId) {
        if (!mInfo.getLabelState().equals(LabelState.UNLABELED)) {
            return;
        }
        // Without a suggestion, fall back to the apps' category, as the App Library groups them.
        CharSequence newTitle = nameInfos != null && nameInfos.hasPrimary()
                ? nameInfos.getLabels()[0]
                : categoryName(getContext(), mInfo);
        if (newTitle == null) {
            StatsLogManager.newInstance(getContext()).logger()
                    .withInstanceId(instanceId)
                    .withItemInfo(mInfo)
                    .log(nameInfos == null || !nameInfos.hasSuggestions()
                            ? LAUNCHER_FOLDER_AUTO_LABELING_SKIPPED_EMPTY_SUGGESTIONS
                            : LAUNCHER_FOLDER_AUTO_LABELING_SKIPPED_EMPTY_PRIMARY);
            return;
        }
        FromState fromState = mInfo.getFromLabelState();

        mInfo.setTitle(newTitle, mActivity.getModelWriter());
        onTitleChanged(mInfo.title);
        if (mFolder != null) {
            mFolder.getFolderName().setText(mInfo.title);
        }

        // Logging for folder creation flow
        StatsLogManager.newInstance(getContext()).logger()
                .withInstanceId(instanceId)
                .withItemInfo(mInfo)
                .withFromState(fromState)
                .withToState(ToState.TO_SUGGESTION0)
                // When LAUNCHER_FOLDER_LABEL_UPDATED event.edit_text does not have delimiter,
                // event is assumed to be folder creation on the server side.
                .withEditText(newTitle.toString())
                .log(LAUNCHER_FOLDER_AUTO_LABELED);
    }


    public void onDrop(DragObject d, boolean itemReturnedOnFailedDrop) {
        ItemInfo item;
        if (d.dragInfo instanceof WorkspaceItemFactory) {
            // Came from all apps -- make a copy
            item = ((WorkspaceItemFactory) d.dragInfo).makeWorkspaceItem(getContext());
        } else if (d.dragSource instanceof BaseItemDragListener){
            // Came from a different window -- make a copy
            if (d.dragInfo instanceof AppPairInfo) {
                // dragged item is app pair
                item = new AppPairInfo((AppPairInfo) d.dragInfo);
            } else {
                // dragged item is WorkspaceItemInfo
                item = new WorkspaceItemInfo((WorkspaceItemInfo) d.dragInfo);
            }
        } else {
            item = d.dragInfo;
        }
        mFolder.notifyDrop();
        onDrop(item, d, null, 1.0f,
                itemReturnedOnFailedDrop ? item.rank : mInfo.getContents().size(),
                itemReturnedOnFailedDrop
        );
    }

    /** Keep the notification dot up to date with the sum of all the content's dots. */
    public void updateDotInfo() {
        boolean hadDot = mDotInfo.hasDot();
        mDotInfo.reset();
        for (ItemInfo si : mInfo.getContents()) {
            mDotInfo.addDotInfo(mActivity.getDotInfoForItem(si));
        }
        boolean isDotted = mDotInfo.hasDot();
        float newDotScale = isDotted ? 1f : 0f;
        // Animate when a dot is first added or when it is removed.
        if ((hadDot ^ isDotted) && isShown()) {
            animateDotScale(newDotScale);
        } else {
            cancelDotScaleAnim();
            mDotScale = newDotScale;
            invalidate();
        }
    }

    public ClippedFolderIconLayoutRule getLayoutRule() {
        if (Flags.enableExpressiveFolderExpansion() && mPreviewLayoutRule.getIconSize() == 0) {
            // Make sure the layout rule is initialized
            mPreviewItemManager.recomputePreviewDrawingParams();
        }
        return mPreviewLayoutRule;
    }

    @Override
    public void setForceHideDot(boolean forceHideDot) {
        if (mForceHideDot == forceHideDot) {
            return;
        }
        mForceHideDot = forceHideDot;

        if (forceHideDot) {
            invalidate();
        } else if (hasDot()) {
            animateDotScale(0, 1);
        }
    }

    private void cancelDotScaleAnim() {
        if (mDotScaleAnim != null) {
            mDotScaleAnim.cancel();
        }
    }

    public void animateDotScale(float... dotScales) {
        cancelDotScaleAnim();
        mDotScaleAnim = ObjectAnimator.ofFloat(this, DOT_SCALE_PROPERTY, dotScales);
        mDotScaleAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                mDotScaleAnim = null;
            }
        });
        mDotScaleAnim.start();
    }

    public boolean hasDot() {
        return mDotInfo != null && mDotInfo.hasDot();
    }

    private float getLocalCenterForIndex(int index, int curNumItems, int[] center) {
        mTmpParams = mPreviewItemManager.computePreviewItemDrawingParams(
                Math.min(MAX_NUM_ITEMS_IN_PREVIEW, index), curNumItems, mTmpParams);

        mTmpParams.transX += mBackground.getPreviewLeft();
        mTmpParams.transY += mBackground.getPreviewTop();

        float intrinsicIconSize = mPreviewItemManager.getIntrinsicIconSize();
        float offsetX = mTmpParams.transX + (mTmpParams.scale * intrinsicIconSize) / 2;
        float offsetY = mTmpParams.transY + (mTmpParams.scale * intrinsicIconSize) / 2;

        center[0] = Math.round(offsetX);
        center[1] = Math.round(offsetY);
        return mTmpParams.scale;
    }

    public void setFolderBackground(PreviewBackground bg) {
        mBackground = bg;
        mBackground.setInvalidateDelegate(this);
    }

    @Override
    public void setIconVisible(boolean visible) {
        mBackgroundIsVisible = visible;
        if (visible) {
            mShowThumbnailWhileHidden = false;
        }
        updateGlassVisibility();
        invalidate();
    }

    private boolean mGlassAllowedByState = true;

    /** Whether the launcher shows home, where the frosted tile may be drawn. */
    public void setGlassAllowedByState(boolean allowed) {
        if (mGlassAllowedByState == allowed) return;
        mGlassAllowedByState = allowed;
        updateGlassVisibility();
    }

    private void updateGlassVisibility() {
        if (mBackground != null) {
            mBackground.setGlassVisible(mBackgroundIsVisible && mGlassAllowedByState);
        }
    }

    public boolean getIconVisible() {
        return mBackgroundIsVisible;
    }

    /**
     * Sets the opacity of the big (2x2) preview panel. The open/close animation cross-fades this
     * against the folder's own content: while the folder is open the tile underneath it is fully
     * transparent, and it fades back in as the folder shrinks onto it. Without this the tile was
     * drawn at full opacity beneath the translucent folder panel for the whole animation, so both
     * were visible at once (double image).
     */
    public void setBigPreviewAlpha(float alpha) {
        if (mBigPreviewAlpha != alpha) {
            mBigPreviewAlpha = alpha;
            invalidate();
        }
    }

    public PreviewBackground getFolderBackground() {
        return mBackground;
    }

    public PreviewItemManager getPreviewItemManager() {
        return mPreviewItemManager;
    }

    public FolderPreviewLayout.GridUsage calculateWorkspacePreviewGridUsage(
            int availableSpaceX,
            int availableSpaceY,
            int spanX,
            int spanY) {
        return mPreviewItemManager.calculateWorkspacePreviewGridUsage(
                availableSpaceX,
                availableSpaceY,
                spanX,
                spanY);
    }

    public boolean isPreviewTightlyWrapped(
            int availableSpaceX,
            int availableSpaceY,
            int spanX,
            int spanY) {
        return mPreviewItemManager.isPreviewTightlyWrapped(
            availableSpaceX,
            availableSpaceY,
            spanX,
            spanY);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        // Draw selection highlight before super.dispatchDraw() so that it appears behind the title
        // text.
        if (isSelected()) {
            drawWorkspaceItemSelectionHighlight(canvas, this);
        }
        super.dispatchDraw(canvas);

        boolean thumbnailOnly = !mBackgroundIsVisible && mShowThumbnailWhileHidden
                && mCustomThumbnail != null;
        if (!mBackgroundIsVisible && !thumbnailOnly) return;

        if (isBigFolder()) {
            // Big folders draw 3 large launchable icons + a mini-cluster instead of the small
            // clipped 2x2 preview. (Notification dot is intentionally omitted here for now.)
            if (mBigPreviewAlpha <= 0f) {
                return;
            }
            if (mBigPreviewAlpha < 1f) {
                // One layer for the whole panel: fading the paints and the icon drawables
                // individually would let the icons show through the panel behind them.
                int layer = canvas.saveLayerAlpha(0, 0, getWidth(), getHeight(),
                        Math.round(mBigPreviewAlpha * 255));
                mLargeFolderPreview.draw(canvas);
                canvas.restoreToCount(layer);
            } else {
                mLargeFolderPreview.draw(canvas);
            }
            return;
        }

        mPreviewItemManager.recomputePreviewDrawingParams();

        if (!mBackground.drawingDelegated()) {
            mBackground.drawBackground(canvas);
        }

        if (mThumbnailFading && !thumbnailOnly) {
            drawIconContent(canvas, mFadeFromThumbnail, 255);
            drawIconContent(canvas, mCustomThumbnail,
                    Math.round(mThumbnailFadeProgress * 255));
        } else if (mCustomThumbnail != null && (thumbnailOnly || !mAnimating)) {
            drawCustomThumbnail(canvas, mCustomThumbnail);
        } else {
            if (mCurrentPreviewItems.isEmpty() && !mAnimating) return;
            mPreviewItemManager.draw(canvas);
        }

        if (!mBackground.drawingDelegated()) {
            mBackground.drawBackgroundStroke(canvas);
        }

        drawDot(canvas);
    }

    public void onCustomThumbnailChanged() {
        onCustomThumbnailChanged(false);
    }

    public void onCustomThumbnailChanged(boolean animate) {
        if (mInfo == null || !mInfo.hasOption(FolderInfo.FLAG_CUSTOM_THUMBNAIL)) {
            applyCustomThumbnail(null, animate);
            return;
        }
        FolderThumbnailManager.loadAsync(getContext(), mInfo.id,
                bitmap -> applyCustomThumbnail(bitmap, animate));
    }

    private void applyCustomThumbnail(@Nullable Bitmap next, boolean animate) {
        Bitmap previous = mCustomThumbnail;
        if (previous == next) {
            return;
        }
        mCustomThumbnail = next;
        if (animate && isShown() && mBackgroundIsVisible) {
            startThumbnailFade(previous);
        } else {
            endThumbnailFade();
            invalidate();
        }
    }

    private void startThumbnailFade(@Nullable Bitmap from) {
        if (mThumbnailFadeAnimator != null) {
            mThumbnailFadeAnimator.removeAllListeners();
            mThumbnailFadeAnimator.cancel();
        }
        mFadeFromThumbnail = from;
        mThumbnailFading = true;
        mThumbnailFadeProgress = 0f;
        ValueAnimator fade = ValueAnimator.ofFloat(0f, 1f);
        fade.setDuration(THUMBNAIL_FADE_DURATION_MS);
        fade.setInterpolator(Interpolators.STANDARD);
        fade.addUpdateListener(a -> {
            mThumbnailFadeProgress = (float) a.getAnimatedValue();
            invalidate();
        });
        fade.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                endThumbnailFade();
                invalidate();
            }
        });
        mThumbnailFadeAnimator = fade;
        fade.start();
    }

    private void endThumbnailFade() {
        if (mThumbnailFadeAnimator != null) {
            mThumbnailFadeAnimator.removeAllListeners();
            mThumbnailFadeAnimator.cancel();
            mThumbnailFadeAnimator = null;
        }
        mThumbnailFading = false;
        mFadeFromThumbnail = null;
        mThumbnailFadeProgress = 1f;
    }

    private void drawIconContent(Canvas canvas, @Nullable Bitmap thumbnail, int alpha) {
        int saveCount = alpha < 255
                ? canvas.saveLayerAlpha(0, 0, getWidth(), getHeight(), alpha)
                : canvas.save();
        if (thumbnail != null) {
            drawCustomThumbnail(canvas, thumbnail);
        } else if (!mCurrentPreviewItems.isEmpty() || mAnimating) {
            mPreviewItemManager.draw(canvas);
        }
        canvas.restoreToCount(saveCount);
    }


    public boolean hasCustomThumbnail() {
        return mCustomThumbnail != null;
    }

    public void setThumbnailShownDuringAnimation(boolean shown) {
        mShowThumbnailWhileHidden = shown;
        invalidate();
    }

    private void drawCustomThumbnail(Canvas canvas, Bitmap bitmap) {
        mBackground.getDrawnShapePath(mThumbnailClipPath);
        mThumbnailClipPath.computeBounds(mThumbnailBounds, true);
        int saveCount = canvas.save();
        canvas.clipPath(mThumbnailClipPath);
        canvas.drawBitmap(bitmap, null, mThumbnailBounds, sThumbnailPaint);
        canvas.restoreToCount(saveCount);
    }

    public void drawDot(Canvas canvas) {
        if (!mForceHideDot && ((mDotInfo != null && mDotInfo.hasDot()) || mDotScale > 0)) {
            Rect iconBounds = mDotParams.iconBounds;
            // FolderIcon draws the icon to be top-aligned (with padding) & horizontally-centered
            int iconSize = mActivity.getDeviceProfile().getWorkspaceProfile().getIconSizePx();
            iconBounds.left = (getWidth() - iconSize) / 2;
            iconBounds.right = iconBounds.left + iconSize;
            iconBounds.top = getPaddingTop();
            iconBounds.bottom = iconBounds.top + iconSize;

            float iconScale = (float) mBackground.previewSize / iconSize;
            Utilities.scaleRectAboutCenter(iconBounds, iconScale);
            if (isMultiSpanFolder()) {
                mBackground.getBounds(iconBounds);
            }

            // If we are animating to the accepting state, animate the dot out.
            mDotParams.scale = Math.max(0, mDotScale - mBackground.getAcceptScaleProgress());
            // Keep folder previews unobstructed; numeric counts are shown on individual app icons.
            mDotRenderer.draw(canvas, mDotParams);
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (isBigFolder() && mFolderName != null && mFolderName.getVisibility() != GONE
                && mFolderName.getLayoutParams() instanceof FrameLayout.LayoutParams lp) {
            // The label's margin was worked out while measuring, before the icon's final size and
            // label height were known, which can leave it past the bottom edge (clipped to a
            // sliver) in portrait. Place it just below the preview as drawn.
            int labelTop = mLargeFolderPreview.updateGeometry(right - left, bottom - top,
                    getPaddingTop(), getBigFolderLabelHeight()) + getBigFolderLabelGap();
            if (labelTop != mFolderName.getTop()) {
                lp.topMargin = labelTop;
                mFolderName.layout(mFolderName.getLeft(), labelTop, mFolderName.getRight(),
                        Math.max(labelTop, bottom - top - getPaddingBottom()));
            }
        } else if (shouldShowFolderName() && mFolderName != null && isMultiSpanFolder()) {
            mPreviewItemManager.recomputePreviewDrawingParams();
            Rect bgBounds = new Rect();
            mBackground.getTargetBounds(bgBounds);
            int textWidth = mFolderName.getMeasuredWidth();
            int textHeight = mFolderName.getMeasuredHeight();

            int textLeft = bgBounds.left + (bgBounds.width() - textWidth) / 2;
            int spanY = getCurrentSpanY();
            int targetRow = spanY - 1;
            DeviceProfile dp = mActivity.getDeviceProfile();
            Point borderSpace = dp.getWorkspaceProfile().getCellLayoutBorderSpacePx();
            Point cellSize = dp.getWorkspaceProfile().getCellSize();
            int availableHeight = getHeight() > 0 ? getHeight() : getMeasuredHeight();
            int cellHeight = availableHeight > 0
                    ? (spanY > 1 ? (availableHeight - (spanY - 1) * borderSpace.y) / spanY
                            : availableHeight)
                    : (cellSize.y > 0 ? cellSize.y : dp.getWorkspaceProfile().getCellHeightPx());
            int iconSize = dp.getWorkspaceProfile().getIconSizePx();
            int iconPadding = dp.getWorkspaceProfile().getIconDrawablePaddingPx();
            int cellPaddingY = getPaddingTop();
            if (cellPaddingY <= 0) {
                cellPaddingY = dp.getWorkspaceProfile().getCellYPaddingPx();
            }
            if (cellPaddingY < 0) {
                int cHeight = dp.getWorkspaceProfile().getCellHeightPx();
                cellPaddingY = Math.max(0, (cellHeight - cHeight) / 2);
            }
            int standardIconLabelTop = targetRow * (cellHeight + borderSpace.y)
                    + cellPaddingY + iconSize + iconPadding;
            // Line up with the row's labels, unless the panel is clearly shorter than its cells.
            int underPanel = bgBounds.bottom + Math.max(1, iconPadding / 2);
            int textTop = standardIconLabelTop - underPanel > textHeight
                    ? underPanel : Math.max(standardIconLabelTop, underPanel);

            mFolderName.layout(textLeft, textTop, textLeft + textWidth, textTop + textHeight);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (isBigFolder()) {
            // Big folders fill the 2x2 cell; skip the 1x1 vertical-centering and place the label
            // just below the enlarged preview instead. The label is positioned *before* measuring so
            // the child is measured with its final top margin (it is match_parent tall, so measuring
            // it with a stale margin left it overhanging the tile and clipped away).
            positionBigFolderLabel(MeasureSpec.getSize(widthMeasureSpec),
                    MeasureSpec.getSize(heightMeasureSpec));
            updateLabelColor(true);
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        updateLabelColor(false);
        if (mFolderName != null
                && mFolderName.getLayoutParams() instanceof FrameLayout.LayoutParams nameLp) {
            // Undo any edge shift left over from when this was a big folder.
            nameLp.leftMargin = 0;
            nameLp.rightMargin = 0;
        }
        updateTextVisibility();
        boolean shouldShowLabel = shouldReserveFolderLabelSpace();
        boolean shouldCenterIcon = mActivity.getDeviceProfile().getWorkspaceProfile()
                .getIconCenterVertically();
        if (shouldCenterIcon || !shouldShowLabel) {
            int iconSize = mActivity.getDeviceProfile().getWorkspaceProfile().getIconSizePx();
            int cellHeightPx = shouldShowLabel
                    ? mActivity.getDeviceProfile().getWorkspaceProfile().getCellHeightPx()
                    : iconSize;
            int availableHeight = MeasureSpec.getSize(heightMeasureSpec);
            if (isMultiSpanFolder()) {
                int rowGap = mActivity.getDeviceProfile().getWorkspaceProfile()
                        .getCellLayoutBorderSpacePx().y;
                availableHeight = (availableHeight - (getCurrentSpanY() - 1) * rowGap)
                        / getCurrentSpanY();
            }
            int cellYPadding = mActivity.getDeviceProfile().getWorkspaceProfile()
                    .getCellYPaddingPx();
            if (cellYPadding < 0 || !shouldShowLabel) {
                cellYPadding = Math.max(0, (availableHeight - cellHeightPx) / 2);
            }
            setPadding(getPaddingLeft(), cellYPadding, getPaddingRight(), getPaddingBottom());
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /**
     * Places the folder label just below the enlarged preview of a big folder. Only adjusts the
     * child's top margin in place (no requestLayout), so it is safe to call from onMeasure.
     */
    private void positionBigFolderLabel(int width, int height) {
        int previewBottom = mLargeFolderPreview.updateGeometry(
                width, height, getPaddingTop(), getBigFolderLabelHeight());
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mFolderName.getLayoutParams();
        lp.topMargin = previewBottom + getBigFolderLabelGap();
        // Keep the centred label under an edge-aligned preview.
        int shift = mLargeFolderPreview.getHorizontalShift();
        lp.leftMargin = Math.max(0, shift * 2);
        lp.rightMargin = Math.max(0, -shift * 2);
    }

    private void updateLabelColor(boolean bigFolder) {
        if (mFolderName == null) return;
        ColorStateList current = mFolderName.getTextColors();
        if (current != BIG_FOLDER_LABEL_COLOR) mLabelColors = current;
        // The drawer's category tiles sit on the apps sheet, so they keep the sheet's text color.
        boolean white = bigFolder
                && mFolderName.getIconDisplay() != BubbleTextView.DISPLAY_ALL_APPS;
        ColorStateList wanted = white ? BIG_FOLDER_LABEL_COLOR : mLabelColors;
        if (wanted != null && current != wanted) mFolderName.setTextColor(wanted);
    }

    /** Sets the visibility of the icon's title text */
    public void setTextVisible(boolean visible) {
        mRequestedTextVisible = visible;
        updateTextVisibility();
    }

    @Override
    public int getIconHeight() {
        Rect rect = new Rect();
        getPreviewBounds(rect);
        return rect.height();
    }

    /**
     * Updates the collapsed workspace-label state while the matching folder window is open.
     * Keeping this separate from {@link #setTextVisible(boolean)} preserves hotseat visibility
     * preferences and avoids changing the folder icon's workspace layout during the transition.
     */
    public void setFolderOpen(boolean open) {
        if (mFolderOpen == open) return;
        mFolderOpen = open;
        if (mFolderName != null) {
            // Hide the label's paint as well as its view so an open/close transition cannot flash
            // stale text for one frame when the child visibility is updated.
            mFolderName.getFloatingViewTextAlpha().setValue(open ? 0f : 1f);
        }
        updateTextVisibility();
    }

    public boolean getTextVisible() {
        return mFolderName.getVisibility() == VISIBLE;
    }

    /**
     * Returns the list of items which should be visible in the preview
     */
    public List<ItemInfo> getPreviewItemsOnPage(int page) {
        return mPreviewVerifier.setFolderInfo(mInfo).previewItemsForPage(page, mInfo.getContents());
    }

    @Override
    protected boolean verifyDrawable(@NonNull Drawable who) {
        return mPreviewItemManager.verifyDrawable(who) || super.verifyDrawable(who);
    }

    private void updatePreviewItems(boolean animate) {
        mPreviewItemManager.updatePreviewItems(animate);
        mCurrentPreviewItems.clear();
        mCurrentPreviewItems.addAll(getPreviewItemsOnPage(0));
        // Only maintain the big-preview drawables for folders that are (or are about to become)
        // big, so normal small folders don't build extra icons.
        if (mInfo != null
                && mInfo.forceBigPreview) {
            mLargeFolderPreview.onItemsChanged(getOrderedContents());
        }
    }

    /** Whether this folder draws the big tile: only the drawer's Caddy/App Library folders. */
    public boolean isBigFolder() {
        return mInfo != null && mInfo.forceBigPreview;
    }

    /** Folder contents in rank order, used to pick the big folder's large icons vs. cluster. */
    private List<ItemInfo> getOrderedContents() {
        List<ItemInfo> ordered = new ArrayList<>(mInfo.getContents());
        ordered.sort(Comparator.comparingInt(item -> item.rank));
        return ordered;
    }

    /**
     * Height reserved below a big folder's preview for its label, including the gap above the text
     * (0 if the label is hidden).
     *
     * <p>This is derived from the text's own line height on purpose. It must not use
     * {@code mFolderName.getMeasuredHeight()}: the label view is {@code layout_height="match_parent"}
     * (see folder_icon.xml), so its measured height is the whole tile below its top margin. Feeding
     * that back in as "label height" left almost no room for the preview, so the big tile drew as a
     * sliver until repeated layout passes crept it larger, and the label itself landed underneath the
     * frosted panel instead of below it.
     */
    int getBigFolderLabelHeight() {
        if (mFolderName == null || mFolderName.getVisibility() == GONE) {
            return 0;
        }
        Paint.FontMetrics fm = mFolderName.getPaint().getFontMetrics();
        return (int) Math.ceil(fm.bottom - fm.top) + mFolderName.getPaddingTop()
                + mFolderName.getPaddingBottom() + getBigFolderLabelGap()
                + Math.round(6 * getResources().getDisplayMetrics().density);
    }

    /** Gap between a big folder's preview and the label below it. */
    int getBigFolderLabelGap() {
        if (mInfo != null && mInfo.forceBigPreview) {
            return getResources().getDimensionPixelSize(R.dimen.app_library_tile_label_gap);
        }
        return Math.round(8 * getResources().getDisplayMetrics().density);
    }

    void syncPreviewItems() {
        updatePreviewItems(false);
    }

    /**
     * Updates the preview items which match the provided condition
     */
    public void updatePreviewItems(Predicate<ItemInfo> itemCheck) {
        mPreviewItemManager.updatePreviewItems(itemCheck);
    }

    public void onItemsChanged(boolean animate) {
        updatePreviewItems(false);
        updateDotInfo();
        setContentDescription(getAccessiblityTitle(mInfo.title));
        updatePreviewItems(animate);
        invalidate();
        requestLayout();
    }

    /** The category most of the folder's apps fall in, or null when none has one. */
    @Nullable
    private static CharSequence categoryName(Context context, FolderInfo info) {
        Flowerpot.Manager pots = Flowerpot.Manager.getInstance(context);
        Map<String, Integer> counts = new HashMap<>();
        String best = null;
        for (WorkspaceItemInfo item : info.getAppContents()) {
            String pkg = item.getTargetPackage();
            String category = pkg == null ? null : pots.categoryOf(pkg);
            if (category == null) continue;
            int count = counts.merge(category, 1, Integer::sum);
            if (best == null || count > counts.get(best)) best = category;
        }
        return best;
    }

    public void onTitleChanged(CharSequence title) {
        mFolderName.applyLabel(title);
        setContentDescription(getAccessiblityTitle(title));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                mPressedPreviewItem = null;
                // Remember whether the press landed on one of a big tile's large icons, so the
                // click (fired on ACTION_UP) can launch that app instead of opening the folder.
                mPendingLaunchTarget = isBigFolder()
                        ? mLargeFolderPreview.getLaunchTargetForPoint(event.getX(), event.getY())
                        : null;
                if (!isBigFolder() && !shouldIgnoreTouchDown(event.getX(), event.getY())) {
                    mPressedPreviewItem =
                            mPreviewItemManager.findDirectItemAt(event.getX(), event.getY());
                }
                break;

            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                if (mPressedPreviewItem != null
                        && !mPressedPreviewItem.getBounds().contains(
                                event.getX(), event.getY())) {
                    mPressedPreviewItem = null;
                }
                break;

            case MotionEvent.ACTION_CANCEL:
                mPressedPreviewItem = null;
                mPendingLaunchTarget = null;
                break;
        }
        boolean handled = onDelegateTouchEvent(event);
        if (action == MotionEvent.ACTION_UP) {
            post(() -> mPressedPreviewItem = null);
        }
        return handled;
    }

    @Override
    public boolean performClick() {
        WorkspaceItemInfo target = mPendingLaunchTarget;
        mPendingLaunchTarget = null;
        // A tap on a big folder's large icon launches that app directly. Everything else (the
        // mini-cluster quadrant, the label, or a non-touch/accessibility click) opens the folder.
        // Pass a null source view so the launch/return uses the default window transition instead of
        // a FloatingIconView, which for a FolderIcon renders the small folder preview -- that was the
        // "small folder" flashing when an app opened from / closed back to the big folder.
        if (target != null && isBigFolder() && mActivity instanceof Launcher launcher) {
            ItemClickHandler.onClickAppShortcut(null, target, launcher);
            return true;
        }
        if (target != null && isBigFolder() && mActivity != null
                && mActivity.getItemOnClickListener() != null) {
            // Taskbar/dock drawer: its click handler dispatches on the view's tag, so present the
            // tapped app as the tag for this one call instead of the folder.
            Object folderTag = getTag();
            setTag(target);
            try {
                mActivity.getItemOnClickListener().onClick(this);
            } finally {
                setTag(folderTag);
            }
            return true;
        }
        // Caddy drawer folders open an in-drawer category page (CaddyCategoryView) instead of the
        // workspace Folder; that is wired as this icon's OnClickListener in #inflateIcon, so just
        // fall through to super.performClick() to invoke it.
        return super.performClick();
    }

    /**
     * Returns true if the touch down at the provided position be ignored
     */
    protected boolean shouldIgnoreTouchDown(MotionEvent event) {
        return shouldIgnoreTouchDown(event.getX(), event.getY());
    }

    protected boolean shouldIgnoreTouchDown(float x, float y) {
        if (isMultiSpanFolder()) {
            return !isPointInBackground(x, y);
        }

        mTouchArea.set(
                getPaddingLeft(),
                getPaddingTop(),
                getWidth() - getPaddingRight(),
                getHeight() - getPaddingBottom());
        if (mFolderName != null) {
            // On large grids the cell is much wider (and, for big folders, taller) than the folder,
            // so only the preview and the label line below it count; taps in the rest of the cell
            // go to the workspace.
            Rect preview = new Rect();
            getPreviewBounds(preview);
            int bottom = preview.bottom + (mFolderName.getVisibility() == VISIBLE
                    ? getBigFolderLabelHeight() : 0);
            mTouchArea.intersect(preview.left, preview.top, preview.right, bottom);
        }
        return !mTouchArea.contains((int) x, (int) y);
    }

    @Override
    public void cancelLongPress() {
        super.cancelLongPress();
        mLongPressHelper.cancelLongPress();
    }

    private boolean isInHotseat() {
        return mInfo.container == LauncherSettings.Favorites.CONTAINER_HOTSEAT;
    }

    public void clearLeaveBehindIfExists() {
        if (getParent() instanceof FolderIconParent) {
            ((FolderIconParent) getParent()).clearFolderLeaveBehind(this);
        }
    }

    public void drawLeaveBehindIfExists() {
        if (getParent() instanceof FolderIconParent) {
            ((FolderIconParent) getParent()).drawFolderLeaveBehindForIcon(this);
        }
    }

    public void onFolderClose(int currentPage) {
        // Big folders don't use the small clipped preview, so skip its slide-in-first-page
        // animation on close - it's what caused a small folder to flash before the big one.
        if (isBigFolder()) {
            return;
        }
        mPreviewItemManager.onFolderClose(currentPage);
    }

    @Override
    public MultiTranslateDelegate getTranslateDelegate() {
        return mTranslateDelegate;
    }

    @Override
    public void setReorderBounceScale(float scale) {
        mScaleForReorderBounce = scale;
        super.setScaleX(scale);
        super.setScaleY(scale);
    }

    @Override
    public float getReorderBounceScale() {
        return mScaleForReorderBounce;
    }

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        if (mPressScaleAnimator != null) {
            mPressScaleAnimator.cancel();
        }

        float targetScale = pressed ? 0.95f : 1.0f;
        float stiffness = pressed ? 400f : 200f;
        float damping = pressed ? 0.85f : 0.65f;

        ValueAnimator animator = new com.android.launcher3.anim.SpringAnimationBuilder(getContext())
                .setStartValue(getScaleX())
                .setEndValue(targetScale * mScaleForReorderBounce)
                .setStiffness(stiffness)
                .setDampingRatio(damping)
                .setMinimumVisibleChange(0.001f)
                .build(this, mPressScaleProperty);

        animator.start();
        mPressScaleAnimator = animator;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mPressScaleAnimator != null) {
            mPressScaleAnimator.cancel();
        }
        endThumbnailFade();
        super.onDetachedFromWindow();
    }

    public void resetScale() {
        if (mPressScaleAnimator != null) {
            mPressScaleAnimator.cancel();
            mPressScaleAnimator = null;
        }
        setScaleX(mScaleForReorderBounce);
        setScaleY(mScaleForReorderBounce);
    }

    @Override
    public int getViewType() {
        return DRAGGABLE_ICON;
    }

    @NonNull
    @Override
    public SafeCloseable prepareDrawDragView() {
        resetScale();
        setForceHideDot(true);
        boolean wasFolderNameVisible = mFolderName != null
                && mFolderName.getVisibility() == VISIBLE;
        if (wasFolderNameVisible) {
            mFolderName.setVisibility(INVISIBLE);
        }
        return () -> {
            setForceHideDot(false);
            if (wasFolderNameVisible) {
                mFolderName.setVisibility(VISIBLE);
            }
        };
    }

    @Override
    public void getWorkspaceVisualDragBounds(Rect bounds) {
        getPreviewBounds(bounds);
    }

    /**
     * Returns a formatted accessibility title for folder
     */
    public String getAccessiblityTitle(CharSequence title) {
        if (title == null) {
            // Avoids "Talkback -> Folder: null" announcement.
            title = getContext().getString(R.string.unnamed_folder);
        }
        int size = mInfo.getContents().size();
        String folder_type = getContext().getString(
                HomeScreenFilesUtils.isFeatureEnabled() ? R.string.app_folder_type_name
                        : R.string.folder_type_name);
        if (size < MAX_NUM_ITEMS_IN_PREVIEW) {
            return getContext().getString(hasDot()
                            ? R.string.apps_folder_name_format_exact_with_dot
                            : R.string.apps_folder_name_format_exact,
                    folder_type, title, size);
        } else {
            return getContext().getString(hasDot()
                            ? R.string.apps_folder_name_format_overflow_with_dot
                            : R.string.apps_folder_name_format_overflow,
                    folder_type, title, MAX_NUM_ITEMS_IN_PREVIEW);
        }
    }

    @Override
    public void onHoverChanged(boolean hovered) {
        super.onHoverChanged(hovered);
        mBackground.setHovered(hovered);
    }

    @NonNull
    @Override
    public PoppableType getPoppableType() {
        return PoppableType.FOLDER;
    }

    @Override
    public MultiPropertyFactory<AnimatedFloat>.MultiProperty getFloatingViewTextAlpha() {
        return mFolderName.getFloatingViewTextAlpha();
    }

    @Override
    public boolean onDelegateTouchEvent(@NonNull MotionEvent event) {
        return mCustomEventsTouchHandler.onDelegateTouchEvent(event);
    }

    @Nullable
    @Override
    public CustomActionsListener getCustomActionsListener() {
        return mCustomEventsTouchHandler.getCustomActionsListener();
    }

    @Override
    public void setCustomActionsListener(@Nullable CustomActionsListener listener) {
        mCustomEventsTouchHandler.setCustomActionsListener(listener);
    }

    public boolean isInAppDrawer() {
        if (mInfo != null) {
            if (mInfo.container == ItemInfo.NO_ID || mInfo.forceBigPreview) {
                return true;
            }
        }
        if (mFolder != null) {
            return mFolder.isInAppDrawer();
        }
        return false;
    }

    /**
     * Interface that provides callbacks to a parent ViewGroup that hosts this FolderIcon.
     */
    public interface FolderIconParent {
        /**
         * Tells the FolderIconParent to draw a "leave-behind" when the Folder is open and leaving a
         * gap where the FolderIcon would be when the Folder is closed.
         */
        void drawFolderLeaveBehindForIcon(FolderIcon child);
        /**
         * Tells the FolderIconParent to stop drawing the "leave-behind" as the Folder is closed.
         */
        void clearFolderLeaveBehind(FolderIcon child);
    }
}
