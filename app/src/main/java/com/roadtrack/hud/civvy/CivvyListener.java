package com.roadtrack.hud.civvy;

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
