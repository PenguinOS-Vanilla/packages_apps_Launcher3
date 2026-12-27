/*
 * SPDX-FileCopyrightText: The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3.util

import android.content.Context
import com.android.launcher3.ConstantItem
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherPrefs
import org.json.JSONObject

/** The iOS home screen preset: the iPhone layout on phones and the iPad layout on tablets. */
object IosLayout {
    private const val PHONE_GRID = "ios_4_by_6"
    private const val TABLET_GRID = "ipad_6_by_5"
    private const val KEY_GRID = "grid"

    /** The grid and settings from before the preset, as JSON; empty when there are none. */
    private val RESTORE = LauncherPrefs.backedUpItem("pref_ios_layout_restore", "")

    private val COMMON_LOOK =
        listOf<Pair<ConstantItem<*>, Any>>(
            LauncherPrefs.SHOW_DESKTOP_LABELS to false,
            LauncherPrefs.ICON_SIZE to 100,
            LauncherPrefs.UNIVERSAL_SEARCH to true,
            LauncherPrefs.UNIVERSAL_SEARCH_PLACE to "home",
        )

    private val PHONE_LOOK =
        COMMON_LOOK +
            listOf<Pair<ConstantItem<*>, Any>>(
                LauncherPrefs.SHOW_HOTSEAT_QSB to false,
                LauncherPrefs.SHOW_HOTSEAT_BG to true,
                LauncherPrefs.HOTSEAT_GLASS to true,
                LauncherPrefs.HOTSEAT_OPACITY to 20,
            )

    // The large-screen dock always draws its glass, and its Search pill stands in the QSB slot.
    private val TABLET_LOOK =
        COMMON_LOOK + listOf<Pair<ConstantItem<*>, Any>>(LauncherPrefs.SHOW_HOTSEAT_QSB to true)

    @JvmStatic
    fun isIosGrid(gridName: String?) = gridName == PHONE_GRID || gridName == TABLET_GRID

    @JvmStatic
    fun isActive(context: Context) =
        isIosGrid(LauncherPrefs.get(context).get(LauncherPrefs.GRID_NAME))

    @JvmStatic
    fun setActive(context: Context, active: Boolean) {
        if (active == isActive(context)) return
        val prefs = LauncherPrefs.get(context)
        val idp = InvariantDeviceProfile.INSTANCE.get(context)
        val tablet = idp.deviceType == InvariantDeviceProfile.TYPE_TABLET
        val look = if (tablet) TABLET_LOOK else PHONE_LOOK
        val saved = prefs.get(RESTORE).let { if (it.isEmpty()) JSONObject() else JSONObject(it) }

        if (active) {
            // Already saved settings are the user's own.
            if (saved.length() == 0) {
                look.forEach { (item, _) -> saved.put(item.sharedPrefKey, prefs.get(item)) }
            }
            saved.put(KEY_GRID, prefs.get(LauncherPrefs.GRID_NAME))
            prefs.put(RESTORE, saved.toString())
            prefs.put(*look.toTypedArray())
            idp.setCurrentGrid(if (tablet) TABLET_GRID else PHONE_GRID)
        } else {
            // Settings changed since then stay as the user set them.
            val restored =
                look
                    .filter { (item, value) ->
                        saved.has(item.sharedPrefKey) && prefs.get(item) == value
                    }
                    .map { (item, _) -> item to saved.get(item.sharedPrefKey) }
            prefs.put(*restored.toTypedArray())
            prefs.remove(RESTORE)
            idp.setCurrentGrid(saved.optString(KEY_GRID, if (tablet) "6_by_5" else "4_by_6"))
        }
    }
}
