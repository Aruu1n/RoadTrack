package com.roadtrack.hud.civvy;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Receives the phone's notifications (needs "Notification access" for RoadTrack) and hands
 * them to Civvy, which decides whether a message is worth announcing. Nothing is stored.
 */
public final class CivvyListener extends NotificationListenerService {

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        Civvy c = Civvy.get();
        if (c != null) c.onNotification(sbn);
    }
}
