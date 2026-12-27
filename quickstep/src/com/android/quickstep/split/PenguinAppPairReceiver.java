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

package com.android.quickstep.split;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.UserHandle;
import android.widget.Toast;

import com.android.launcher3.R;
import com.android.launcher3.util.ComponentKey;

import java.util.ArrayList;
import java.util.List;

/** Saves the split screen apps as an app group when the split divider's menu asks to. */
public class PenguinAppPairReceiver extends BroadcastReceiver {

    private static final String ACTION_SAVE_APP_PAIR = "com.android.launcher3.action.SAVE_APP_PAIR";
    private static final String EXTRA_COMPONENTS = "components";
    private static final String EXTRA_USERS = "users";
    private static final String EXTRA_SNAP_POSITION = "snap_position";
    private static final String EXTRA_THIRD_LAYOUT = "third_layout";
    // Only the system UI's window manager may ask.
    private static final String SENDER_PERMISSION = "android.permission.MANAGE_ACTIVITY_TASKS";

    private final Context mContext;
    private final AppPairsController mController;

    public PenguinAppPairReceiver(Context context, AppPairsController controller) {
        mContext = context;
        mController = controller;
    }

    public void register() {
        mContext.registerReceiver(this, new IntentFilter(ACTION_SAVE_APP_PAIR),
                SENDER_PERMISSION, null /* scheduler */, Context.RECEIVER_EXPORTED);
    }

    public void unregister() {
        mContext.unregisterReceiver(this);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        final String[] components = intent.getStringArrayExtra(EXTRA_COMPONENTS);
        final int[] users = intent.getIntArrayExtra(EXTRA_USERS);
        if (components == null || users == null || components.length < 2
                || components.length > 3 || users.length != components.length) {
            return;
        }
        final List<ComponentKey> keys = new ArrayList<>();
        for (int i = 0; i < components.length; i++) {
            final ComponentName cn = ComponentName.unflattenFromString(components[i]);
            if (cn == null) return;
            keys.add(new ComponentKey(cn, UserHandle.of(users[i])));
        }
        mController.saveAppPair(keys, intent.getIntExtra(EXTRA_SNAP_POSITION, -1),
                intent.getIntExtra(EXTRA_THIRD_LAYOUT, 0),
                success -> Toast.makeText(mContext, success ? R.string.penguin_app_group_saved
                        : R.string.penguin_app_group_not_saved, Toast.LENGTH_SHORT).show());
    }
}
