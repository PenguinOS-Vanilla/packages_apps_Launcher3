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

import android.content.ComponentName;
import android.view.View;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.popup.SystemShortcut;
import com.android.launcher3.views.ActivityContext;

/** "Floating window" in an app's long-press menu: opens it as a small floating window. */
public class PenguinFloatShortcut extends SystemShortcut<ActivityContext> {

    public static final Factory<ActivityContext> FACTORY = (target, itemInfo, originalView) -> {
        final ComponentName component = itemInfo.getTargetComponent();
        if (component == null
                || !Utilities.isResizeableActivity(originalView.getContext(), component)) {
            return null;
        }
        return new PenguinFloatShortcut(target, itemInfo, originalView);
    };

    private PenguinFloatShortcut(ActivityContext target, ItemInfo itemInfo, View originalView) {
        super(R.drawable.picture_in_picture_mobile_24px, R.string.recent_task_option_freeform,
                target, itemInfo, originalView);
    }

    @Override
    public void onClick(View view) {
        final ComponentName component = mItemInfo.getTargetComponent();
        AbstractFloatingView.closeAllOpenViews(mTarget);
        if (component != null) {
            PenguinFloatTargets.launchApp(view.getContext(), component, mItemInfo.user);
        }
    }
}
