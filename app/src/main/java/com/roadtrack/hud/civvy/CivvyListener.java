package com.roadtrack.hud.civvy;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Receives the phone's notifications (needs "Notification access" for RoadTrack) and hands
 * them to Civvy, which decides whether a message is worth announcing. Nothing is written to
 * storage: Civvy keeps the last few messages in memory only, for "Hey Civvy, read notifications".
 */
public final class CivvyListener extends NotificationListenerService {

    private static volatile CivvyListener live;

    @Override
    public void onListenerConnected() {
        live = this;
    }

    @Override
    public void onListenerDisconnected() {
        live = null;
        // Android can drop the connection (memory, MIUI battery saving): ask for it back.
        try {
            requestRebind(new ComponentName(this, CivvyListener.class));
        } catch (RuntimeException ignored) {
            // access was turned off
        }
    }

    /** True while Android is actually sending notifications to RoadTrack. */
    public static boolean connected() {
        return live != null;
    }

    /**
     * After an app update (and sometimes after a while on MIUI) Android leaves the listener
     * unbound even though "Notification access" is still on, so no notification arrives until
     * access is toggled or the phone restarts. If that's the case, ask Android to reconnect;
     * if it still hasn't a few seconds later, briefly disable and re-enable the listener,
     * which makes the system bind it again.
     */
    public static void ensureConnected(Context ctx) {
        final Context app = ctx.getApplicationContext();
        if (live != null || !Civvy.hasAccess(app)) return;
        final ComponentName me = new ComponentName(app, CivvyListener.class);
        try {
            requestRebind(me);
        } catch (RuntimeException ignored) {
            // not allowed right now; the toggle below still works
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (live != null || !Civvy.hasAccess(app)) return;
            PackageManager pm = app.getPackageManager();
            pm.setComponentEnabledSetting(me, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            pm.setComponentEnabledSetting(me, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
        }, 4000);
    }

    @Override
    public void onDestroy() {
        live = null;
        super.onDestroy();
    }

    /** The notifications still in the phone's shade, including ones from before RoadTrack opened. */
    static StatusBarNotification[] active() {
        CivvyListener l = live;
        if (l == null) return new StatusBarNotification[0];
        try {
            StatusBarNotification[] a = l.getActiveNotifications();
            return a != null ? a : new StatusBarNotification[0];
        } catch (Exception e) {
            return new StatusBarNotification[0];
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        Civvy c = Civvy.get();
        if (c != null) c.onNotification(sbn);
    }
}
