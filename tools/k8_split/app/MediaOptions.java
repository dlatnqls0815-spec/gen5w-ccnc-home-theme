package kr.blackr.split;

import android.content.SharedPreferences;

final class MediaOptions {
    static final String PAGE = "media-page-enabled";
    static final String KEEP_BAR = "keep-bottom-bar";

    private static String legacyMode(SharedPreferences prefs) {
        return prefs.getString("media-mode", prefs.getBoolean("media-bottom", false) ? "bottom" : "off");
    }

    static boolean page(SharedPreferences prefs) {
        return prefs.getBoolean(PAGE, "page".equals(legacyMode(prefs)));
    }

    /** K8: the home draws its own bottom bar, so the Blackr bar option is gone. */
    static boolean keepBar(SharedPreferences prefs) {
        return false;
    }

    private MediaOptions() {}
}
