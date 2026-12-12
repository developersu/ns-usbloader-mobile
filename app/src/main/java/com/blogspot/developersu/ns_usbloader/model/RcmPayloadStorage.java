package com.blogspot.developersu.ns_usbloader.model;

import android.content.SharedPreferences;
import android.net.Uri;

import com.blogspot.developersu.ns_usbloader.view.NSPElement;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists the current RCM payload plus recently used ones (up to 5: RCM_01..RCM_05 pref. keys).
 * Recents store persistable SAF URIs; name/size get re-resolved from the provider on demand.
 */
public class RcmPayloadStorage {

    public static final int RECENTS_MAX = 5;

    private static final String KEY_CURRENT_URI = "RCM_CURRENT_URI";
    private static final String KEY_CURRENT_NAME = "RCM_CURRENT_NAME";
    private static final String KEY_CURRENT_SIZE = "RCM_CURRENT_SIZE";
    private static final String KEY_RECENT_PREFIX = "RCM_0"; // -> RCM_01 .. RCM_05

    private final SharedPreferences prefs;

    public RcmPayloadStorage(SharedPreferences prefs) {
        this.prefs = prefs;
    }

    public NSPElement loadCurrent() {
        String uri = prefs.getString(KEY_CURRENT_URI, null);
        if (uri == null)
            return null;
        return new NSPElement(
                Uri.parse(uri),
                prefs.getString(KEY_CURRENT_NAME, ""),
                prefs.getLong(KEY_CURRENT_SIZE, -1));
    }

    public void saveCurrent(NSPElement element) {
        prefs.edit()
                .putString(KEY_CURRENT_URI, element.getUri().toString())
                .putString(KEY_CURRENT_NAME, element.getFilename())
                .putLong(KEY_CURRENT_SIZE, element.getSize())
                .apply();
    }

    public List<String> loadRecents() {
        List<String> recents = new ArrayList<>();
        for (int i = 1; i <= RECENTS_MAX; i++) {
            String uri = prefs.getString(KEY_RECENT_PREFIX + i, null);
            if (uri != null && !uri.isEmpty())
                recents.add(uri);
        }
        return recents;
    }

    public void pushRecent(String uri) {
        List<String> recents = loadRecents();
        recents.remove(uri);
        recents.add(0, uri);

        SharedPreferences.Editor editor = prefs.edit();
        for (int i = 1; i <= RECENTS_MAX; i++) {
            if (i <= recents.size() && i <= RECENTS_MAX)
                editor.putString(KEY_RECENT_PREFIX + i, recents.get(i - 1));
            else
                editor.remove(KEY_RECENT_PREFIX + i);
        }
        editor.apply();
    }

    public void clearRecents() {
        SharedPreferences.Editor editor = prefs.edit();
        for (int i = 1; i <= RECENTS_MAX; i++)
            editor.remove(KEY_RECENT_PREFIX + i);
        editor.apply();
    }
}
