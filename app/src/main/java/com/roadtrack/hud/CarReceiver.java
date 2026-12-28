package com.roadtrack.hud;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

/**
 * Opens RoadTrack when the phone connects to a car's Bluetooth (car audio or hands-free), if
 * "Open when the car connects" is on. Android only lets an app open itself from the background
 * with "Display over other apps"; without it a notification offers to open RoadTrack instead.
 */
public final class CarReceiver extends BroadcastReceiver {

    static final String PREF_AUTOSTART = "autostart_car";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction())) return;
        if (!ctx.getSharedPreferences("hud", Context.MODE_PRIVATE).getBoolean(PREF_AUTOSTART, false)) return;
        BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (dev == null || !isCar(ctx, dev)) return;

        Intent open = new Intent(ctx, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (Settings.canDrawOverlays(ctx)) {
            try {
                ctx.startActivity(open);
                return;
            } catch (RuntimeException ignored) {
                // Blocked (some phones need one more setting): fall back to the notification.
            }
        }
        NavService.channel(ctx);
        PendingIntent pi = PendingIntent.getActivity(ctx, 1, open, PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(ctx, NavService.CHANNEL)
                .setSmallIcon(R.drawable.ic_map)
                .setContentTitle("Car connected")
                .setContentText("Tap to open RoadTrack")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try {
            ctx.getSystemService(NotificationManager.class).notify(8, n);
        } catch (SecurityException ignored) {
        }
    }

    /** Car audio or hands-free. Without permission to read the device type, any device counts. */
    private static boolean isCar(Context ctx, BluetoothDevice dev) {
        if (Build.VERSION.SDK_INT >= 31
                && ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        try {
            BluetoothClass c = dev.getBluetoothClass();
            if (c == null) return true;
            int d = c.getDeviceClass();
            return d == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
                    || d == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE;
        } catch (SecurityException e) {
            return true;
        }
    }
}
