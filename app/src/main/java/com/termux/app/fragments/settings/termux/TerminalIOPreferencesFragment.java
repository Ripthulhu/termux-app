package com.termux.app.fragments.settings.termux;

import android.content.Context;
import android.os.Bundle;
import android.os.Build;
import android.content.pm.PackageManager;

import androidx.annotation.Keep;
import androidx.preference.PreferenceDataStore;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;

import com.termux.R;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;

@Keep
public class TerminalIOPreferencesFragment extends PreferenceFragmentCompat {

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        Context context = getContext();
        if (context == null) return;

        PreferenceManager preferenceManager = getPreferenceManager();
        preferenceManager.setPreferenceDataStore(TerminalIOPreferencesDataStore.getInstance(context));

        setPreferencesFromResource(R.xml.termux_terminal_io_preferences, rootKey);
        findPreference("keep_terminal_visible").setVisible(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE));
    }

}

class TerminalIOPreferencesDataStore extends PreferenceDataStore {

    private final TermuxAppSharedPreferences mPreferences;

    private static TerminalIOPreferencesDataStore mInstance;

    private TerminalIOPreferencesDataStore(Context context) {
        mPreferences = TermuxAppSharedPreferences.build(context, true);
    }

    public static synchronized TerminalIOPreferencesDataStore getInstance(Context context) {
        if (mInstance == null) {
            mInstance = new TerminalIOPreferencesDataStore(context);
        }
        return mInstance;
    }



    @Override
    public void putBoolean(String key, boolean value) {
        if (mPreferences == null) return;
        if (key == null) return;

        switch (key) {
            case "soft_keyboard_enabled":
                    mPreferences.setSoftKeyboardEnabled(value);
                break;
            case "soft_keyboard_enabled_only_if_no_hardware":
                mPreferences.setSoftKeyboardEnabledOnlyIfNoHardware(value);
                break;
            case "soft_keyboard_text_input":
                mPreferences.setSoftKeyboardTextInputEnabled(value);
                break;
            case "show_extra_keys":
                mPreferences.setShowTerminalToolbar(value);
                break;
            case "compact_keyboard":
                mPreferences.setCompactKeyboard(value);
                break;
            case "screen_always_on":
                mPreferences.setKeepScreenOn(value);
                break;
            case "keep_terminal_visible":
                mPreferences.setKeepTerminalVisible(value);
                break;
            default:
                break;
        }
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        if (mPreferences == null) return false;

        switch (key) {
            case "soft_keyboard_enabled":
                return mPreferences.isSoftKeyboardEnabled();
            case "soft_keyboard_enabled_only_if_no_hardware":
                return mPreferences.isSoftKeyboardEnabledOnlyIfNoHardware();
            case "soft_keyboard_text_input":
                return mPreferences.isSoftKeyboardTextInputEnabled();
            case "show_extra_keys":
                return mPreferences.shouldShowTerminalToolbar();
            case "compact_keyboard":
                return mPreferences.shouldUseCompactKeyboard();
            case "screen_always_on":
                return mPreferences.shouldKeepScreenOn();
            case "keep_terminal_visible":
                return mPreferences.shouldKeepTerminalVisible();
            default:
                return defValue;
        }
    }

}
