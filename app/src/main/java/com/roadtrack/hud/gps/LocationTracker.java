package com.roadtrack.hud.gps;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;

import com.roadtrack.hud.geo.Geo;

/**
 * Raw GPS (no Google Play Services) with light smoothing:
 * - speed: Doppler speed from the GPS chip, exponential smoothing, zeroed when crawling;
 * - heading: GPS course while moving, held while stopped, smoothed on the circle;
 * - fixes with poor accuracy are dropped;
 * - while GPS has no fix (indoors, tunnels, parking garages) the phone's Wi-Fi/cell
 *   network position is passed on instead, flagged as {@link Fix#network}.
 */
public final class LocationTracker implements LocationListener {

    public interface Listener {
        void onFix(Fix fix);

        void onSignalLost();
    }

    /** A filtered position sample. */
    public static final class Fix {
        public final double lat, lon;
        public final double speedKmh;     // smoothed
        public final double bearing;      // smoothed, degrees; NaN until known
        public final float accuracyM;
        public final long elapsedMs;      // SystemClock.elapsedRealtime of the fix
        public final boolean network;     // approximate Wi-Fi/cell position (no GPS)

        public Fix(double lat, double lon, double speedKmh, double bearing, float accuracyM, long elapsedMs, boolean network) {
            this.network = network;
            this.lat = lat;
            this.lon = lon;
            this.speedKmh = speedKmh;
            this.bearing = bearing;
            this.accuracyM = accuracyM;
            this.elapsedMs = elapsedMs;
        }

        public boolean hasBearing() {
            return !Double.isNaN(bearing);
        }
    }

    private static final float MAX_ACCURACY_M = 50f;
    private static final double STOPPED_MS = 0.8;        // below this the car is considered stopped
    private static final double HEADING_MIN_MS = 2.0;    // GPS course is noise below ~7 km/h
    private static final long SIGNAL_TIMEOUT_MS = 5000;
    private static final float MAX_NETWORK_ACCURACY_M = 2000f; // cell-only fixes can be ~1 km

    private final LocationManager locationManager;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private double speedMs = 0;
    private double bearing = Double.NaN;
    private Location prev;
    private long lastFixElapsed = 0;
    private boolean running = false;
    private boolean signalLost = true;
    private int satsUsed = 0;
    private int satsVisible = 0;

    /** Satellite counts, so the HUD can show GPS acquiring even before the first fix. */
    private final GnssStatus.Callback gnssCallback = new GnssStatus.Callback() {
        @Override
        public void onSatelliteStatusChanged(@NonNull GnssStatus status) {
            int used = 0;
            for (int i = 0; i < status.getSatelliteCount(); i++) {
                if (status.usedInFix(i)) used++;
            }
            satsUsed = used;
            satsVisible = status.getSatelliteCount();
        }

        @Override
        public void onStopped() {
            satsUsed = 0;
            satsVisible = 0;
        }
    };

    public int satellitesUsed() {
        return satsUsed;
    }

    public int satellitesVisible() {
        return satsVisible;
    }

    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (!signalLost && SystemClock.elapsedRealtime() - lastFixElapsed > SIGNAL_TIMEOUT_MS) {
                signalLost = true;
                speedMs = 0;
                listener.onSignalLost();
            }
            handler.postDelayed(this, 1000);
        }
    };

    /** Wi-Fi/cell positions, used only while GPS has nothing. */
    private final LocationListener networkListener = new LocationListener() {
        @Override
        public void onLocationChanged(@NonNull Location loc) {
            if (!signalLost) return; // GPS is working: ignore the coarse network position
            if (loc.hasAccuracy() && loc.getAccuracy() > MAX_NETWORK_ACCURACY_M) return;
            listener.onFix(new Fix(loc.getLatitude(), loc.getLongitude(), 0, bearing,
                    loc.hasAccuracy() ? loc.getAccuracy() : MAX_NETWORK_ACCURACY_M,
                    SystemClock.elapsedRealtime(), true));
        }

        @Override
        public void onProviderEnabled(@NonNull String provider) {
        }

        @Override
        public void onProviderDisabled(@NonNull String provider) {
        }

        @Override
        @Deprecated
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }
    };

    public LocationTracker(Context context, Listener listener) {
        this.locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        this.listener = listener;
    }

    /** Caller must hold ACCESS_FINE_LOCATION. */
    @SuppressLint("MissingPermission")
    public void start() {
        if (running || locationManager == null) return;
        running = true;
        // Fastest rate the chip offers (1 Hz on most phones), no distance filter.
        locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0f, this, Looper.getMainLooper());
        locationManager.registerGnssStatusCallback(gnssCallback, handler);
        try {
            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000, 0f, networkListener, Looper.getMainLooper());
        } catch (IllegalArgumentException noNetworkProvider) {
            // Some ROMs have no network location provider: GPS only.
        }
        handler.postDelayed(watchdog, 1000);
    }

    public void stop() {
        if (!running) return;
        running = false;
        locationManager.removeUpdates(this);
        locationManager.removeUpdates(networkListener);
        locationManager.unregisterGnssStatusCallback(gnssCallback);
        satsUsed = 0;
        satsVisible = 0;
        handler.removeCallbacks(watchdog);
    }

    /** Last known position (possibly stale) for placing the map before the first fix. */
    @SuppressLint("MissingPermission")
    public Location lastKnown() {
        if (locationManager == null) return null;
        Location best = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
            try {
                Location l = locationManager.getLastKnownLocation(p);
                if (l != null && (best == null || l.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos())) best = l;
            } catch (IllegalArgumentException | SecurityException ignored) {
            }
        }
        return best;
    }

    @Override
    public void onLocationChanged(@NonNull Location loc) {
        if (loc.hasAccuracy() && loc.getAccuracy() > MAX_ACCURACY_M) return;

        // --- speed ---
        double rawSpeed;
        if (loc.hasSpeed()) {
            rawSpeed = loc.getSpeed();
        } else if (prev != null) {
            double dt = (loc.getElapsedRealtimeNanos() - prev.getElapsedRealtimeNanos()) / 1e9;
            rawSpeed = dt > 0 ? prev.distanceTo(loc) / dt : speedMs;
        } else {
            rawSpeed = 0;
        }
        speedMs = signalLost ? rawSpeed : speedMs + 0.6 * (rawSpeed - speedMs);
        if (speedMs < STOPPED_MS) speedMs = 0;

        // --- heading ---
        double target = Double.NaN;
        if (rawSpeed >= HEADING_MIN_MS) {
            if (loc.hasBearing()) {
                target = loc.getBearing();
            } else if (prev != null && prev.distanceTo(loc) > 3) {
                target = Geo.bearing(prev.getLatitude(), prev.getLongitude(), loc.getLatitude(), loc.getLongitude());
            }
        }
        if (!Double.isNaN(target)) {
            bearing = Double.isNaN(bearing) ? target : Geo.smoothAngle(bearing, target, 0.5);
        }

        prev = loc;
        signalLost = false;
        lastFixElapsed = SystemClock.elapsedRealtime();
        listener.onFix(new Fix(loc.getLatitude(), loc.getLongitude(), speedMs * 3.6, bearing,
                loc.hasAccuracy() ? loc.getAccuracy() : 0f, lastFixElapsed, false));
    }

    @Override
    public void onProviderDisabled(@NonNull String provider) {
        if (!signalLost) {
            signalLost = true;
            listener.onSignalLost();
        }
    }

    @Override
    public void onProviderEnabled(@NonNull String provider) {
    }

    /** Still abstract on Android 9/10, so it must be implemented. */
    @Override
    @Deprecated
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }
}
