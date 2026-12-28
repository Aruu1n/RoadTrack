package com.roadtrack.hud;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps RoadTrack running while a route is active and the screen is off or another app is in
 * front: GPS, spoken directions and Civvy carry on. Shows the "Navigating" notification Android
 * requires. Started and stopped by {@link MainActivity} with the route.
 */
public final class NavService extends Service {

    static final String CHANNEL = "nav";
    private static final int ID = 7;

    static void start(Context ctx, String to) {
        Intent i = new Intent(ctx, NavService.class).putExtra("to", to);
        try {
            ctx.startForegroundService(i);
        } catch (RuntimeException ignored) {
            // Not allowed right now (e.g. started from the background): navigation simply
            // pauses with the screen, as before.
        }
    }

    static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, NavService.class));
    }

    static void channel(Context ctx) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel c = new NotificationChannel(CHANNEL, "Navigation", NotificationManager.IMPORTANCE_LOW);
            c.setShowBadge(false);
            nm.createNotificationChannel(c);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        channel(this);
        String to = intent != null ? intent.getStringExtra("to") : null;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_map)
                .setContentTitle("RoadTrack is navigating")
                .setContentText(to != null && !to.isEmpty() ? "To " + to : "Directions keep going with the screen off")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE; // "Hey Civvy" with the screen off
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, type);
            else startForeground(ID, n);
        } catch (RuntimeException e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
