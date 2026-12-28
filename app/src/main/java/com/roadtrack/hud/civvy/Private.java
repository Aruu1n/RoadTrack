package com.roadtrack.hud.civvy;

import android.content.Context;
import android.content.pm.ApplicationInfo;

/**
 * Keeps message words out of the phone's log: debug builds (for testing over USB) log what
 * Civvy says and hears; release builds log only how long it was.
 */
final class Private {

    private static boolean debug;

    private Private() {
    }

    static void init(Context ctx) {
        debug = (ctx.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /** The text in debug builds; "(12 chars)" otherwise. */
    static String text(String s) {
        if (s == null) return "null";
        return debug ? "\"" + s + "\"" : "(" + s.length() + " chars)";
    }
}
