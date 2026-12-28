package com.roadtrack.hud.sim;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Debug: drives laps of a made-up 1 km circuit (two long straights, four right-hand corners)
 * faster than real time, one GPS position per simulated second like a phone. Each lap is driven
 * a little differently, so best laps, gaps and sector colours all show.
 */
public final class TrackSim {

    public interface Host {
        void onSimFix(double lat, double lon, double kmh, double bearing, long t);

        void onSimEnd();
    }

    private static final double RATE = 8;             // simulated seconds per real second
    private static final double ACCEL = 4.0, DECEL = 7.0; // m/s², sporty
    private static final double OUT_M = 150;          // from the pits to the start line
    private static final int LAPS = 5;
    // length (m), turn (deg, + = right), speed (km/h)
    private static final double[][] LAP = {
            {300, 0, 110}, {70, 90, 55}, {120, 0, 85}, {55, 90, 45},
            {300, 0, 110}, {70, 90, 55}, {120, 0, 85}, {55, 90, 45},
    };
    // How each lap differs: speed factor per corner group.
    private static final double[][] STYLE = {
            {0.97, 0.95, 0.98, 0.96}, {1.00, 1.02, 0.99, 1.00}, {1.03, 0.98, 1.04, 1.02},
            {0.99, 1.05, 1.01, 0.97}, {1.04, 1.03, 1.05, 1.04},
    };

    private final double lat0, lon0, hdg0;
    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private double[] xs, ys, hs, env; // per metre of the whole drive
    private double lapLen;
    private long base, realStart, lastFixReal, lastFixSim;
    private double s, v, simT;
    private boolean running;

    public TrackSim(double lat, double lon, double heading, Host host) {
        this.lat0 = lat;
        this.lon0 = lon;
        this.hdg0 = Double.isNaN(heading) ? 0 : heading;
        this.host = host;
        build();
    }

    private void build() {
        lapLen = 0;
        for (double[] sec : LAP) lapLen += sec[0];
        int n = (int) Math.ceil(OUT_M + LAPS * lapLen + 80) + 2;
        xs = new double[n];
        ys = new double[n];
        hs = new double[n];
        double[] target = new double[n];
        // The out lap runs along the end of the last straight: start OUT_M before the line.
        double x = 0, y = 0, h = Math.toRadians(hdg0);
        for (int i = 0; i < n; i++) {
            double d = i - OUT_M; // distance from the start line
            double inLap = ((d % lapLen) + lapLen) % lapLen;
            int lap = d < 0 ? 0 : (int) (d / lapLen);
            double acc = 0;
            double[] sec = LAP[0];
            int idx = 0;
            for (int k = 0; k < LAP.length; k++) {
                if (inLap < acc + LAP[k][0]) {
                    sec = LAP[k];
                    idx = k;
                    break;
                }
                acc += LAP[k][0];
            }
            double style = STYLE[Math.min(lap, STYLE.length - 1)][(idx / 2) % 4];
            target[i] = (d < 0 ? 70 : sec[2] * style) / 3.6;
            if (i >= n - 60) target[i] = Math.min(target[i], 30 / 3.6); // slow down after the last lap
            xs[i] = x;
            ys[i] = y;
            hs[i] = Math.toDegrees(h);
            h += Math.toRadians(sec[1] / sec[0]); // turn spread over the section
            x += Math.sin(h);
            y += Math.cos(h);
        }
        env = new double[n];
        env[n - 1] = target[n - 1];
        for (int i = n - 2; i >= 0; i--) env[i] = Math.min(target[i], Math.sqrt(env[i + 1] * env[i + 1] + 2 * DECEL));
    }

    /** Where the start line goes: lat, lon, heading. */
    public double[] startLine() {
        int i = (int) OUT_M;
        return new double[]{lat(i), lon(i), hs[i]};
    }

    private double lat(double i) {
        int k = (int) Math.min(xs.length - 1, i);
        return lat0 + Math.toDegrees(ys[k] / 6371008.8);
    }

    private double lon(double i) {
        int k = (int) Math.min(xs.length - 1, i);
        return lon0 + Math.toDegrees(xs[k] / (6371008.8 * Math.cos(Math.toRadians(lat0))));
    }

    /** The simulated clock, in the same units as GPS fix times. */
    public long now() {
        // From the last position, so a busy phone can't make the lap clock run ahead of the fixes.
        long since = (long) ((SystemClock.elapsedRealtime() - lastFixReal) * RATE);
        return lastFixSim + Math.min(1000, since);
    }

    public void start() {
        running = true;
        realStart = SystemClock.elapsedRealtime();
        base = realStart;
        lastFixReal = realStart;
        lastFixSim = base;
        s = 0;
        v = 70 / 3.6;
        simT = 0;
        ui.post(this::step);
    }

    public void stop() {
        if (!running) return;
        running = false;
        ui.removeCallbacksAndMessages(null);
        host.onSimEnd();
    }

    /** One simulated second, in 0.05 s steps. */
    private void step() {
        if (!running) return;
        for (int k = 0; k < 20; k++) {
            int i = (int) Math.min(env.length - 1, s);
            v = Math.min(v + ACCEL * 0.05, env[i]);
            s += v * 0.05;
        }
        simT += 1;
        if (s >= xs.length - 2) {
            stop();
            return;
        }
        // GPS noise: a metre or two.
        double nx = Math.sin(simT * 1.7) * 1.2, ny = Math.cos(simT * 2.3) * 1.2;
        double la = lat(s) + Math.toDegrees(ny / 6371008.8);
        double lo = lon(s) + Math.toDegrees(nx / (6371008.8 * Math.cos(Math.toRadians(lat0))));
        lastFixReal = SystemClock.elapsedRealtime();
        lastFixSim = base + (long) (simT * 1000);
        host.onSimFix(la, lo, v * 3.6, hs[(int) s], lastFixSim);
        ui.postDelayed(this::step, (long) (1000 / RATE));
    }
}
