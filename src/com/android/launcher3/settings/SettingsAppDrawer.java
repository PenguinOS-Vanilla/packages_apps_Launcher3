package com.android.launcher3.settings;

import static android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED;

import static androidx.preference.PreferenceFragmentCompat.ARG_PREFERENCE_ROOT;

import static com.android.launcher3.BuildConfig.IS_STUDIO_BUILD;
import static com.android.launcher3.InvariantDeviceProfile.TYPE_MULTI_DISPLAY;
import static com.android.launcher3.InvariantDeviceProfile.TYPE_TABLET;
import static com.android.launcher3.util.Executors.MAIN_EXECUTOR;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceFragmentCompat.OnPreferenceStartFragmentCallback;
import androidx.preference.PreferenceFragmentCompat.OnPreferenceStartScreenCallback;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceGroup.PreferencePositionCallback;
import androidx.preference.PreferenceScreen;
import androidx.preference.TwoStatePreference;
import androidx.recyclerview.widget.RecyclerView;

import com.android.launcher3.BuildConfig;
import com.android.launcher3.InvariantDeviceProfile;
import com.android.launcher3.LauncherAppState;
import com.android.launcher3.LauncherFiles;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.search.universal.CalendarProvider;
import com.android.launcher3.search.universal.ContactProvider;
import com.android.launcher3.search.universal.MediaProvider;
import com.android.launcher3.R;
import com.android.launcher3.display.DisplayController;
import com.android.launcher3.display.LauncherDisplayInfo;
import com.android.launcher3.util.SafeCloseable;
import com.android.launcher3.util.SettingsCache;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;
import com.android.settingslib.widget.SettingsBasePreferenceFragment;

public class SettingsAppDrawer extends CollapsingToolbarBaseActivity
        implements OnPreferenceStartFragmentCallback, OnPreferenceStartScreenCallback,
        SharedPreferences.OnSharedPreferenceChangeListener {

    @VisibleForTesting
    static final String DEVELOPER_OPTIONS_KEY = "pref_developer_options";

    public static final String FIXED_LANDSCAPE_MODE = "pref_fixed_landscape_mode";

    private static final String NOTIFICATION_DOTS_PREFERENCE_KEY = "pref_icon_badging";

    public static final String EXTRA_FRAGMENT_ARGS = ":settings:fragment_args";
    public static final String EXTRA_FRAGMENT_HIGHLIGHT_KEY = ":settings:fragment_args_key";
    public static final String EXTRA_FRAGMENT_ROOT_KEY = ARG_PREFERENCE_ROOT;

    private static final int DELAY_HIGHLIGHT_DURATION_MILLIS = 600;
    public static final String SAVE_HIGHLIGHTED_KEY = "android:preference_highlighted";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.settings_activity);


        Intent intent = getIntent();

        if (savedInstanceState == null) {
            Bundle args = intent.getBundleExtra(EXTRA_FRAGMENT_ARGS);
            if (args == null) {
                args = new Bundle();
            }

            String highlight = intent.getStringExtra(EXTRA_FRAGMENT_HIGHLIGHT_KEY);
            if (!TextUtils.isEmpty(highlight)) {
                args.putString(EXTRA_FRAGMENT_HIGHLIGHT_KEY, highlight);
            }
            String root = intent.getStringExtra(EXTRA_FRAGMENT_ROOT_KEY);
            if (!TextUtils.isEmpty(root)) {
                args.putString(EXTRA_FRAGMENT_ROOT_KEY, root);
            }

            final FragmentManager fm = getSupportFragmentManager();
            final Fragment f = fm.getFragmentFactory().instantiate(getClassLoader(),
                    getString(R.string.app_drawer_settings_fragment_name));
            f.setArguments(args);
            fm.beginTransaction().replace(com.android.settingslib.collapsingtoolbar.R.id.content_frame, f).commit();
        }
        LauncherPrefs.getPrefs(this).registerOnSharedPreferenceChangeListener(this);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        LauncherPrefs.getPrefs(this).unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if (LauncherPrefs.APP_DRAWER_OPACITY.getSharedPrefKey().equals(key) ||
                LauncherPrefs.DRAWER_SEARCH.getSharedPrefKey().equals(key) ||
                LauncherPrefs.DRAWER_SCROLLBAR.getSharedPrefKey().equals(key) ||
                LauncherPrefs.SEARCH_BAR_BOTTOM.getSharedPrefKey().equals(key) ||
                LauncherPrefs.ALL_APPS_DARK_TEXT.getSharedPrefKey().equals(key)
                // Drawer icons keep the bitmaps loaded for the old setting until they reload.
                || LauncherPrefs.ALLAPPS_THEMED_ICONS.getSharedPrefKey().equals(key)) {
            LauncherAppState.INSTANCE.executeIfCreated(app -> app.setNeedsRestart());
        }
        if (LauncherPrefs.DRAWER_LIST.getSharedPrefKey().equals(key)) {
            try {
                LauncherAppState appState = LauncherAppState.getInstance(this);
                appState.getModel().rebindCallbacks("drawer-list-changed");
            } catch (Exception e) {
                LauncherAppState.INSTANCE.get(this).setNeedsRestart();
            }
        }
    }

    private boolean startPreference(String fragment, Bundle args, String key) {
        if (getSupportFragmentManager().isStateSaved()) {
            return false;
        }
        final FragmentManager fm = getSupportFragmentManager();
        final Fragment f = fm.getFragmentFactory().instantiate(getClassLoader(), fragment);
        if (f instanceof DialogFragment) {
            f.setArguments(args);
            ((DialogFragment) f).show(fm, key);
        } else {
            startActivity(new Intent(this, SettingsAppDrawer.class)
                    .putExtra(EXTRA_FRAGMENT_ARGS, args));
        }
        return true;
    }

    @Override
    public boolean onPreferenceStartFragment(
            PreferenceFragmentCompat preferenceFragment, Preference pref) {
        return startPreference(pref.getFragment(), pref.getExtras(), pref.getKey());
    }

    @Override
    public boolean onPreferenceStartScreen(PreferenceFragmentCompat caller, PreferenceScreen pref) {
        Bundle args = new Bundle();
        args.putString(ARG_PREFERENCE_ROOT, pref.getKey());
        return startPreference(getString(R.string.app_drawer_settings_fragment_name), args, pref.getKey());
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public static class AppDrawerSettingsFragment extends SettingsBasePreferenceFragment {

        private @Nullable SafeCloseable mSettingCacheSafeCloseable;

        protected boolean mDeveloperOptionsEnabled = false;

        private boolean mRestartOnResume = false;

        private String mHighLightKey;

        private boolean mPreferenceHighlighted = false;

        @Override
        public void onCreate(@Nullable Bundle savedInstanceState) {
            if (BuildConfig.IS_DEBUG_DEVICE) {
                Uri devUri = Settings.Global.getUriFor(DEVELOPMENT_SETTINGS_ENABLED);
                SettingsCache settingsCache = SettingsCache.INSTANCE.get(getContext());
                mDeveloperOptionsEnabled = settingsCache.getValue(devUri);
                mSettingCacheSafeCloseable = settingsCache.getListenableRef(devUri).forEach(
                        MAIN_EXECUTOR, (v) -> {
                            if (v != mDeveloperOptionsEnabled) {
                                tryRecreateActivity();
                            }
                            return null;
                        });
            }
            super.onCreate(savedInstanceState);
        }

        private static final int REQUEST_READ_CONTACTS = 42;
        private static final int REQUEST_READ_CALENDAR = 43;
        private static final int REQUEST_READ_MEDIA = 44;
        private static final int REQUEST_READ_MEDIA_PHOTOS = 45;

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            final Bundle args = getArguments();
            mHighLightKey = args == null ? null : args.getString(EXTRA_FRAGMENT_HIGHLIGHT_KEY);

            if (savedInstanceState != null) {
                mPreferenceHighlighted = savedInstanceState.getBoolean(SAVE_HIGHLIGHTED_KEY);
            }

            getPreferenceManager().setSharedPreferencesName(LauncherFiles.SHARED_PREFERENCES_KEY);
            setPreferencesFromResource(R.xml.launcher_app_drawer_preferences, rootKey);

            PreferenceScreen screen = getPreferenceScreen();
            initPreferences(screen);
            wireAppLibraryToggle(screen);
            wireContactsToggle(screen);
            wireCalendarToggle(screen);
            wireFilesToggle(screen);
            wireMediaToggle(screen, LauncherPrefs.SEARCH_PHOTOS.getSharedPrefKey(),
                    REQUEST_READ_MEDIA_PHOTOS);

            if (mHighLightKey != null
                    && !isKeyInPreferenceGroup(mHighLightKey, screen)) {
                final PreferenceScreen parentPreferenceScreen =
                        findParentPreference(screen, mHighLightKey);
                if (parentPreferenceScreen != null && getActivity() != null) {
                    if (!TextUtils.isEmpty(parentPreferenceScreen.getTitle())) {
                        getActivity().setTitle(parentPreferenceScreen.getTitle());
                    }
                    setPreferenceScreen(parentPreferenceScreen);
                    return;
                }
            }

            if (getActivity() != null && !TextUtils.isEmpty(getPreferenceScreen().getTitle())) {
                getActivity().setTitle(getPreferenceScreen().getTitle());
            }
        }

        private void wireMediaToggle(PreferenceScreen screen, String key, int requestCode) {
            if (!(screen.findPreference(key) instanceof TwoStatePreference toggle)) {
                return;
            }
            if (toggle.isChecked() && !MediaProvider.hasPermission(requireContext())) {
                toggle.setChecked(false);
            }
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                if (!((Boolean) value) || MediaProvider.hasPermission(requireContext())) {
                    return true;
                }
                requestPermissions(MediaProvider.PERMISSIONS, requestCode);
                return false;
            });
        }

        private void wireFilesToggle(PreferenceScreen screen) {
            Preference pref = screen.findPreference(
                    LauncherPrefs.SEARCH_FILES.getSharedPrefKey());
            if (!(pref instanceof TwoStatePreference toggle)) {
                return;
            }
            if (toggle.isChecked() && !MediaProvider.hasPermission(requireContext())) {
                toggle.setChecked(false);
            }
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                if (!((Boolean) value) || MediaProvider.hasPermission(requireContext())) {
                    return true;
                }
                requestPermissions(MediaProvider.PERMISSIONS, REQUEST_READ_MEDIA);
                return false;
            });
        }

        private void wireCalendarToggle(PreferenceScreen screen) {
            Preference pref = screen.findPreference(
                    LauncherPrefs.SEARCH_EVENTS.getSharedPrefKey());
            if (!(pref instanceof TwoStatePreference toggle)) {
                return;
            }
            if (toggle.isChecked() && !CalendarProvider.hasPermission(requireContext())) {
                toggle.setChecked(false);
            }
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                if (!((Boolean) value) || CalendarProvider.hasPermission(requireContext())) {
                    return true;
                }
                requestPermissions(
                        new String[]{android.Manifest.permission.READ_CALENDAR},
                        REQUEST_READ_CALENDAR);
                return false;
            });
        }

        private void wireContactsToggle(PreferenceScreen screen) {
            Preference pref = screen.findPreference(
                    LauncherPrefs.SEARCH_CONTACTS.getSharedPrefKey());
            if (!(pref instanceof TwoStatePreference toggle)) {
                return;
            }
            if (toggle.isChecked() && !ContactProvider.hasPermission(requireContext())) {
                toggle.setChecked(false);
            }
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                if (!((Boolean) value) || ContactProvider.hasPermission(requireContext())) {
                    return true;
                }
                requestPermissions(
                        new String[]{android.Manifest.permission.READ_CONTACTS},
                        REQUEST_READ_CONTACTS);
                return false;
            });
        }

        @Override
        public void onRequestPermissionsResult(int requestCode, String[] permissions,
                int[] grantResults) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults);
            if (getPreferenceScreen() == null) {
                return;
            }
            String key;
            if (requestCode == REQUEST_READ_CONTACTS) {
                key = LauncherPrefs.SEARCH_CONTACTS.getSharedPrefKey();
            } else if (requestCode == REQUEST_READ_CALENDAR) {
                key = LauncherPrefs.SEARCH_EVENTS.getSharedPrefKey();
            } else if (requestCode == REQUEST_READ_MEDIA) {
                key = LauncherPrefs.SEARCH_FILES.getSharedPrefKey();
            } else if (requestCode == REQUEST_READ_MEDIA_PHOTOS) {
                key = LauncherPrefs.SEARCH_PHOTOS.getSharedPrefKey();
            } else {
                return;
            }
            boolean granted = false;
            for (int result : grantResults) {
                granted |= result == android.content.pm.PackageManager.PERMISSION_GRANTED;
            }
            Preference pref = getPreferenceScreen().findPreference(key);
            if (granted && pref instanceof TwoStatePreference toggle) {
                toggle.setChecked(true);
            }
        }

        private void wireAppLibraryToggle(PreferenceScreen screen) {
            Preference layout = screen.findPreference(
                    LauncherPrefs.DRAWER_LIST.getSharedPrefKey());
            Preference library = screen.findPreference(
                    LauncherPrefs.APP_LIBRARY.getSharedPrefKey());
            if (layout == null || !(library instanceof TwoStatePreference toggle)) {
                return;
            }
            applyAppLibraryState(layout, toggle.isChecked());
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                boolean enabled = (Boolean) value;
                applyAppLibraryState(layout, enabled);
                getPreferenceManager().getSharedPreferences().edit()
                        .putBoolean(LauncherPrefs.APP_LIBRARY.getSharedPrefKey(), enabled)
                        .commit();
                LauncherAppState.INSTANCE.executeIfCreated(app -> app.setNeedsRestart());
                return true;
            });
        }

        private void applyAppLibraryState(Preference layout, boolean libraryOn) {
            layout.setEnabled(!libraryOn);
            layout.setSummary(libraryOn
                    ? R.string.app_library_replaces_layout
                    : R.string.drawer_list_summary);
        }

        private void initPreferences(PreferenceGroup group) {
            for (int i = group.getPreferenceCount() - 1; i >= 0; i--) {
                Preference preference = group.getPreference(i);
                if (!initPreference(preference)) {
                    group.removePreference(preference);
                } else if (preference instanceof PreferenceGroup) {
                    initPreferences((PreferenceGroup) preference);
                }
            }
        }

        private boolean isKeyInPreferenceGroup(String targetKey, PreferenceGroup parent) {
            for (int i = 0; i < parent.getPreferenceCount(); i++) {
                Preference pref = parent.getPreference(i);
                if (pref.getKey() != null && pref.getKey().equals(targetKey)) {
                    return true;
                }
            }
            return false;
        }

        @Nullable
        private PreferenceScreen findParentPreference(PreferenceScreen parent, String targetKey) {
            for (int i = 0; i < parent.getPreferenceCount(); i++) {
                Preference pref = parent.getPreference(i);
                if (pref instanceof PreferenceScreen) {
                    PreferenceScreen foundKey = findParentPreference((PreferenceScreen) pref,
                            targetKey);
                    if (foundKey != null) {
                        return foundKey;
                    }
                } else if (pref.getKey() != null && pref.getKey().equals(targetKey)) {
                    return parent;
                }
            }
            return null;
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            View listView = getListView();
            final int bottomPadding = listView.getPaddingBottom();
            listView.setOnApplyWindowInsetsListener((v, insets) -> {
                v.setPadding(
                        v.getPaddingLeft(),
                        v.getPaddingTop(),
                        v.getPaddingRight(),
                        bottomPadding + insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            });

            view.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        }

        @Override
        public void onSaveInstanceState(Bundle outState) {
            super.onSaveInstanceState(outState);
            outState.putBoolean(SAVE_HIGHLIGHTED_KEY, mPreferenceHighlighted);
        }

        protected boolean initPreference(Preference preference) {
            return true;
        }

        @Override
        public void onResume() {
            super.onResume();

            if (isAdded() && !mPreferenceHighlighted) {
                PreferenceHighlighter highlighter = createHighlighter();
                if (highlighter != null) {
                    getView().postDelayed(highlighter, DELAY_HIGHLIGHT_DURATION_MILLIS);
                    mPreferenceHighlighted = true;
                }
            }

            if (mRestartOnResume) {
                recreateActivityNow();
            }
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            if (mSettingCacheSafeCloseable != null) {
                mSettingCacheSafeCloseable.close();
                mSettingCacheSafeCloseable = null;
            }
        }

        protected void tryRecreateActivity() {
            if (isResumed()) {
                recreateActivityNow();
            } else {
                mRestartOnResume = true;
            }
        }

        private void recreateActivityNow() {
            Activity activity = getActivity();
            if (activity != null) {
                activity.recreate();
            }
        }

        private PreferenceHighlighter createHighlighter() {
            if (TextUtils.isEmpty(mHighLightKey)) {
                return null;
            }

            PreferenceScreen screen = getPreferenceScreen();
            if (screen == null) {
                return null;
            }

            RecyclerView list = getListView();
            PreferencePositionCallback callback = (PreferencePositionCallback) list.getAdapter();
            int position = callback.getPreferenceAdapterPosition(mHighLightKey);
            return position >= 0 ? new PreferenceHighlighter(
                    list, position, screen.findPreference(mHighLightKey))
                    : null;
        }
    }
}
