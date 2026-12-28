package com.roadtrack.hud.sim;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.roadtrack.hud.geo.Geo;
import com.roadtrack.hud.gps.LocationTracker;
import com.roadtrack.hud.route.Route;

import java.util.ArrayList;
import java.util.List;

/**
 * The sidebar's 20-second test drive: always the same made-up road and the same driving,
 * so every run looks the same and any change to the HUD can be compared.
 *
 * Road (about 1.9 km, starting where the car is, in its direction):
 *   LEVEL    450 m straight                      60 km/h (starts at 40, speeds up)
 *   CLIMB    450 m gentle right curve, +8%       50 km/h
 *   CORNER   120 m sharp left on the crest       25 km/h (brakes before it)
 *   DESCENT  400 m slight right curve, -8%       55 km/h
 *   LEVEL    500 m straight                      60 km/h
 * The drive is played back faster than real time so it fits in 20 s, while the
 * speed shown stays realistic. Positions arrive once per simulated second, like a
 * phone's GPS, so the map's smoothing between fixes is tested exactly as on the road. Battery: normal, then low (flashing), then charging.
 */
public final class TestDrive {

    public interface Host {
        /** A position on the test road (feed it to the HUD like a GPS fix). */
        void onTestFix(LocationTracker.Fix fix);

        void onTestBattery(int percent, boolean plugged);

        void onTestEnd();
    }

    public static final long DURATION_MS = 20_000;
    private static final double FIX_EVERY_S = 1.0;      // like phone GPS: one fix per (simulated) second
    private static final long LAUNCH_MS = 14_000;
    /** Launch demo: a dead-straight 5 km strip, full throttle from a standstill. */
    private static final Section[] LAUNCH_ROAD = {new Section("LAUNCH", 5200, 0, 0, 330)};
    private static final double[] SHIFTS_KMH = {64, 112, 160, 206, 250, 290}; // gear changes (a short lull)
    private static final double STEP_M = 5;
    private static final double ACCEL = 1.5, DECEL = 2.2; // m/s²
    private static final double START_KMH = 40;
    private static final double END_MARGIN_M = 60;        // stop before the end (no "arrived")

    private static final class Section {
        final String name;
        final double length, turnDeg, grade, kmh;

        Section(String name, double length, double turnDeg, double grade, double kmh) {
            this.name = name;
            this.length = length;
            this.turnDeg = turnDeg;
            this.grade = grade;
            this.kmh = kmh;
        }
    }

    private static final Section[] ROAD = {
            new Section("LEVEL", 450, 0, 0, 60),
            new Section("CLIMB", 450, 35, 0.08, 50),
            new Section("CORNER", 120, -90, 0, 25),
            new Section("DESCENT", 400, 20, -0.08, 55),
            new Section("LEVEL", 500, 0, 0, 60),
    };

    private final Host host;
    private Handler handler; // created on start(), so the road can be built (and tested) anywhere
    private final Route route;
    private final double[] lat, lon, speed, time; // per STEP_M along the road
    private final String[] phase;
    private final double timeScale;
    private long startMs;
    private boolean running;

    private final boolean launch;
    private final long durationMs;
    private final double fixEvery;

    public TestDrive(double lat0, double lon0, double heading0, Host host) {
        this(lat0, lon0, heading0, host, false);
    }

    /**
     * The launch demo (simulated, for showing off the speedometer): 0 to over 300 km/h on a
     * straight strip, with a lull at every gear change. Fixes come four times a (simulated)
     * second so the needle sweeps smoothly. Not a real road: nothing is said about limits.
     */
    public static TestDrive launch(double lat0, double lon0, double heading0, Host host) {
        return new TestDrive(lat0, lon0, heading0, host, true);
    }

    public boolean isLaunch() {
        return launch;
    }

    private static double launchAccel(double v) {
        double kmh = v * 3.6;
        for (double s : SHIFTS_KMH) if (Math.abs(kmh - s) < 2.5) return 0.4; // the shift
        return Math.max(0.8, 10.5 * (1 - v / 98.0)); // pulls hard, then less as drag builds
    }

    private TestDrive(double lat0, double lon0, double heading0, Host host, boolean launch) {
        this.host = host;
        this.launch = launch;
        this.durationMs = launch ? LAUNCH_MS : DURATION_MS;
        this.fixEvery = launch ? 0.25 : FIX_EVERY_S;
        final Section[] ROAD = launch ? LAUNCH_ROAD : TestDrive.ROAD;
        double total = 0;
        for (Section s : ROAD) total += s.length;
        int n = (int) Math.round(total / STEP_M) + 1;
        lat = new double[n];
        lon = new double[n];
        speed = new double[n];
        time = new double[n];
        phase = new String[n];
        double[] height = new double[n];

        // Geometry, height and target speed, every STEP_M.
        double heading = Double.isNaN(heading0) ? 0 : heading0;
        double y = 0, x = 0, h = 0; // metres north / east of the start
        int sec = 0;
        double secStart = 0;
        for (int i = 0; i < n; i++) {
            double s = i * STEP_M;
            while (sec < ROAD.length - 1 && s >= secStart + ROAD[sec].length) secStart += ROAD[sec++].length;
            Section c = ROAD[sec];
            lat[i] = lat0 + y / 111320.0;
            lon[i] = lon0 + x / (111320.0 * Math.cos(Math.toRadians(lat0)));
            height[i] = h;
            speed[i] = c.kmh / 3.6;
            phase[i] = c.name;
            heading += c.turnDeg * STEP_M / c.length;
            x += STEP_M * Math.sin(Math.toRadians(heading));
            y += STEP_M * Math.cos(Math.toRadians(heading));
            h += c.grade * STEP_M;
        }
        // Brake before slower parts, speed up gently after them.
        if (launch) {
            speed[0] = 0;
            for (int i = 1; i < n; i++) {
                double v = speed[i - 1];
                speed[i] = Math.min(speed[i], Math.sqrt(v * v + 2 * launchAccel(v) * STEP_M));
            }
        } else {
            speed[0] = START_KMH / 3.6;
            for (int i = n - 2; i >= 0; i--) speed[i] = Math.min(speed[i], Math.sqrt(speed[i + 1] * speed[i + 1] + 2 * DECEL * STEP_M));
            for (int i = 1; i < n; i++) speed[i] = Math.min(speed[i], Math.sqrt(speed[i - 1] * speed[i - 1] + 2 * ACCEL * STEP_M));
        }
        for (int i = 1; i < n; i++) time[i] = time[i - 1] + STEP_M / Math.max(0.5, (speed[i - 1] + speed[i]) / 2);

        int last = n - 1 - (int) (END_MARGIN_M / STEP_M);
        timeScale = time[last] * 1000 / durationMs;

        // The route the HUD follows: same points, real driving times, heights every 30 m.
        List<double[]> pts = new ArrayList<>(n);
        double[] segDur = new double[n - 1];
        for (int i = 0; i < n; i++) {
            pts.add(new double[]{lat[i], lon[i]});
            if (i > 0) segDur[i - 1] = time[i] - time[i - 1];
        }
        route = new Route(pts, segDur, time[n - 1]);
        int every = (int) (30 / STEP_M);
        double[] h30 = new double[(n - 1) / every + 1];
        for (int k = 0; k < h30.length; k++) h30[k] = height[k * every];
        route.setElevation(h30, 30);

        // Turn notices, like a real route: the climb bears right, the crest corner is a left turn.
        List<Route.Maneuver> turns = new ArrayList<>();
        if (launch) {
            turns.add(new Route.Maneuver(0, 1, "Launch Strip", 0));
            turns.add(new Route.Maneuver(route.totalLength(), 4, "", 0));
            route.setManeuvers(turns);
            return; // no other way to show on a strip
        }
        turns.add(new Route.Maneuver(0, 1, "Ridge Road", 0));
        turns.add(new Route.Maneuver(450, 9, "Hill Road", 0));
        turns.add(new Route.Maneuver(900, 15, "Summit Avenue", 0));
        turns.add(new Route.Maneuver(route.totalLength(), 4, "", 0));
        route.setManeuvers(turns);

        // A dimmer other way: leaves the road 300 m in, bearing right, so the split shows early.
        int k = (int) (300 / STEP_M);
        List<double[]> alt = new ArrayList<>();
        for (int i = 0; i <= k; i++) alt.add(new double[]{lat[i], lon[i]});
        double ah = Geo.bearing(lat[k - 1], lon[k - 1], lat[k], lon[k]);
        double ay = 0, ax = 0, cos0 = Math.cos(Math.toRadians(lat[k]));
        double[][] legs = {{60, 45}, {500, 0}, {250, -70}, {700, 0}}; // metres, degrees turned
        for (double[] leg : legs) {
            double turn = leg[1];
            for (double s = STEP_M; s <= leg[0]; s += STEP_M) {
                ah += turn * STEP_M / leg[0];
                ax += STEP_M * Math.sin(Math.toRadians(ah));
                ay += STEP_M * Math.cos(Math.toRadians(ah));
                alt.add(new double[]{lat[k] + ay / 111320.0, lon[k] + ax / (111320.0 * cos0)});
            }
        }
        route.setAlternate(new Route(alt, null, 150));
    }

    public Route route() {
        return route;
    }

    public boolean isRunning() {
        return running;
    }

    /** Driving time on the test road, ms: runs faster than the clock (see class comment). */
    public long simMs() {
        return Math.round((SystemClock.elapsedRealtime() - startMs) * timeScale);
    }

    public void start() {
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        running = true;
        startMs = SystemClock.elapsedRealtime();
        handler.post(tick);
    }

    public void stop() {
        if (!running) return;
        running = false;
        handler.removeCallbacks(tick);
        host.onTestEnd();
    }

    /** The test drive's own clock (runs faster than real time); fixes are stamped with it. */
    public long clockMs() {
        return startMs + simMs();
    }

    /** Current part of the road, e.g. "CLIMB". */
    public String phase() {
        return phase[indexAt(simMs() / 1000.0)];
    }

    public int secondsLeft() {
        long left = durationMs - (SystemClock.elapsedRealtime() - startMs);
        return (int) Math.max(0, (left + 999) / 1000);
    }

    private int indexAt(double t) {
        int lo = 0, hi = time.length - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (time[mid] <= t) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long wall = SystemClock.elapsedRealtime() - startMs;
            if (wall >= durationMs) {
                stop();
                return;
            }
            double t = wall * timeScale / 1000.0;
            int i = Math.min(indexAt(t), time.length - 2);
            double f = (t - time[i]) / Math.max(1e-6, time[i + 1] - time[i]);
            f = Math.max(0, Math.min(1, f));
            double la = lat[i] + (lat[i + 1] - lat[i]) * f;
            double lo = lon[i] + (lon[i + 1] - lon[i]) * f;
            double v = speed[i] + (speed[i + 1] - speed[i]) * f;
            double brg = Geo.bearing(lat[i], lon[i], lat[i + 1], lon[i + 1]);
            host.onTestFix(new LocationTracker.Fix(la, lo, v * 3.6, brg, 4f, clockMs(), false));

            // Battery: normal, then low and flashing, then plugged in.
            if (launch) host.onTestBattery(64, false);
            else if (wall < 9000) host.onTestBattery(64, false);
            else if (wall < 15000) host.onTestBattery(8, false);
            else host.onTestBattery(9, true);

            handler.postDelayed(this, Math.round(fixEvery * 1000 / timeScale));
        }
    };
}
