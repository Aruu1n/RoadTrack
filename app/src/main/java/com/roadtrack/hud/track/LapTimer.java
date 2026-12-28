package com.roadtrack.hud.track;

import com.roadtrack.hud.geo.Geo;

import java.util.ArrayList;
import java.util.List;

/**
 * Times laps on a {@link Track} from GPS positions.
 *
 * A lap ends when the car crosses the start line in the driving direction. GPS gives one
 * position a second, so the moment of crossing is worked out between the two positions on
 * either side of the line: lap times are good to about a tenth of a second.
 *
 * Also keeps, for the lap in progress: the distance driven, the time for each third of the lap
 * (sectors), and the live gap to the best lap at the same point of the track.
 */
public final class LapTimer {

    public interface Listener {
        /** The timer started: the start line was crossed. */
        void onLapStarted(int number);

        void onLap(Lap lap);
    }

    public static final class Lap {
        public int number;
        public long ms;
        public double topKmh;
        public final long[] sectors = new long[3]; // 0 = not timed (first lap: track length not known yet)
        public boolean hasDelta;                   // false when there was no best lap to compare with
        public long deltaMs;                       // this lap minus the best lap before it
        public boolean best;
        public boolean learned;                    // this lap taught the track's shape
    }

    /** Half the width of a line: crossing it up to this far from its point counts. */
    public static final double GATE_HALF_M = 25;
    private static final double MIN_LAP_M = 150;     // a shorter "lap" is GPS jitter at the line
    private static final long MIN_LAP_MS = 10_000;
    private static final double MAX_STEP_M = 250;    // a bigger jump between fixes is a GPS glitch
    private static final double PATH_STEP_M = 6;
    private static final double TRACE_STEP_M = 5;
    private static final double MOVING_KMH = 3;

    private Track track;
    private Listener listener;

    private boolean running;
    private long lapStart;
    private double lapDist;
    private double top;
    private final ArrayList<Float> traceD = new ArrayList<>();
    private final ArrayList<Integer> traceT = new ArrayList<>();
    private final ArrayList<double[]> path = new ArrayList<>();
    private final long[] cur = new long[3];
    private int sector;
    private long sectorStart;
    private double liveDelta = Double.NaN;
    private final List<Lap> laps = new ArrayList<>();

    private boolean havePrev;
    private double prevLat, prevLon;
    private long prevT;
    private double lastKmh;

    public void setListener(Listener l) {
        listener = l;
    }

    public void setTrack(Track t) {
        track = t;
        resetSession();
    }

    public Track track() {
        return track;
    }

    /** Clears this session's laps (the track keeps its records). */
    public void resetSession() {
        running = false;
        laps.clear();
        havePrev = false;
        clearLap(0);
    }

    /** Stops the lap in progress without counting it (e.g. a line was moved). */
    public void abortLap() {
        running = false;
        clearLap(0);
    }

    // ------------------------------------------------------------ state for the screen

    public boolean running() {
        return running;
    }

    public long lapStartMs() {
        return lapStart;
    }

    public int lapNumber() {
        return laps.size() + 1;
    }

    public List<Lap> laps() {
        return laps;
    }

    /** Live gap to the best lap at this point, ms (minus = ahead); NaN if there is nothing to compare. */
    public double liveDeltaMs() {
        return running ? liveDelta : Double.NaN;
    }

    public double lapDistM() {
        return lapDist;
    }

    /** Sector times so far in this lap; entries after {@link #sectorIndex()} are 0. */
    public long[] currentSectors() {
        return cur;
    }

    public int sectorIndex() {
        return sector;
    }

    /** The path driven this lap (lat, lon), for drawing a track that isn't learned yet. */
    public List<double[]> path() {
        return path;
    }

    public double topKmh() {
        return top;
    }

    public Lap lastLap() {
        return laps.isEmpty() ? null : laps.get(laps.size() - 1);
    }

    /** Best lap of this session, or null. */
    public Lap sessionBest() {
        Lap b = null;
        for (Lap l : laps) if (b == null || l.ms < b.ms) b = l;
        return b;
    }

    // ------------------------------------------------------------ positions

    /** A GPS position. {@code t} is SystemClock.elapsedRealtime of the fix (or the simulation's clock). */
    public void update(double lat, double lon, double kmh, long t) {
        lastKmh = kmh;
        if (track == null || Double.isNaN(track.startHdg)) {
            remember(lat, lon, t);
            return;
        }
        if (!havePrev) {
            remember(lat, lon, t);
            return;
        }
        double step = Geo.distance(prevLat, prevLon, lat, lon);
        if (step > MAX_STEP_M || t <= prevT) {
            remember(lat, lon, t);
            return;
        }

        // A to B: the finish line ends the run.
        if (track.sprint && track.hasFinish && running) {
            double f = cross(track.finishLat, track.finishLon, track.finishHdg, prevLat, prevLon, lat, lon);
            if (f >= 0) {
                long tc = prevT + Math.round((t - prevT) * f);
                advance(step * f, tc, lat, lon);
                finishLap(tc);
                remember(lat, lon, t);
                return;
            }
        }

        double f = cross(track.startLat, track.startLon, track.startHdg, prevLat, prevLon, lat, lon);
        if (f >= 0) {
            long tc = prevT + Math.round((t - prevT) * f);
            if (!running) {
                startLap(tc);
                advance(step * (1 - f), t, lat, lon);
            } else if (track.sprint) {
                startLap(tc); // back over the start line: the run starts again
                advance(step * (1 - f), t, lat, lon);
            } else if (lapDist + step * f >= MIN_LAP_M && tc - lapStart >= MIN_LAP_MS) {
                advance(step * f, tc, lat, lon);
                finishLap(tc);
                startLap(tc);
                advance(step * (1 - f), t, lat, lon);
            } else {
                advance(step, t, lat, lon);
            }
        } else if (running) {
            advance(step, t, lat, lon);
        }
        remember(lat, lon, t);
    }

    /**
     * A to B: makes the finish line here (heading {@code hdg}) and ends the run in progress
     * now, which teaches the track. Returns that run, or null if no run was going.
     */
    public Lap finishHere(double lat, double lon, double hdg, long t) {
        if (track == null) return null;
        track.hasFinish = true;
        track.finishLat = lat;
        track.finishLon = lon;
        track.finishHdg = hdg;
        if (!running) return null;
        if (havePrev) advance(Geo.distance(prevLat, prevLon, lat, lon), t, lat, lon);
        return finishLap(t);
    }

    private void remember(double lat, double lon, long t) {
        havePrev = true;
        prevLat = lat;
        prevLon = lon;
        prevT = t;
    }

    private void clearLap(long t) {
        lapStart = t;
        lapDist = 0;
        top = 0;
        traceD.clear();
        traceT.clear();
        path.clear();
        cur[0] = cur[1] = cur[2] = 0;
        sector = 0;
        sectorStart = t;
        liveDelta = Double.NaN;
    }

    private void startLap(long t) {
        clearLap(t);
        running = true;
        traceD.add(0f);
        traceT.add(0);
        if (havePrev) path.add(new double[]{prevLat, prevLon});
        if (listener != null) listener.onLapStarted(lapNumber());
    }

    /** Driven {@code d} metres more, reaching ({@code lat},{@code lon}) at {@code t}. */
    private void advance(double d, long t, double lat, double lon) {
        if (!running) return;
        if (lastKmh >= MOVING_KMH) lapDist += d; // standing still, GPS wanders
        top = Math.max(top, lastKmh);
        int el = (int) (t - lapStart);
        if (traceD.isEmpty() || lapDist - traceD.get(traceD.size() - 1) >= TRACE_STEP_M) {
            traceD.add((float) lapDist);
            traceT.add(el);
        }
        double[] last = path.isEmpty() ? null : path.get(path.size() - 1);
        if (last == null || Geo.distance(last[0], last[1], lat, lon) >= PATH_STEP_M) path.add(new double[]{lat, lon});
        // Sectors: thirds of the learned track length.
        while (track.lengthM > 0 && sector < 2 && lapDist >= track.lengthM * (sector + 1) / 3.0) {
            cur[sector] = t - sectorStart;
            sectorStart = t;
            sector++;
        }
        liveDelta = bestAt(lapDist, el);
    }

    /** This lap's time minus the best lap's time at the same distance; NaN if not comparable. */
    private double bestAt(double dist, int el) {
        float[] d = track.bestDist;
        int[] tm = track.bestTime;
        if (d == null || tm == null || d.length < 2 || dist > d[d.length - 1]) return Double.NaN;
        int lo = 0, hi = d.length - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (d[mid] <= dist) lo = mid;
            else hi = mid;
        }
        double span = d[hi] - d[lo];
        double f = span <= 0 ? 0 : (dist - d[lo]) / span;
        return el - (tm[lo] + (tm[hi] - tm[lo]) * f);
    }

    private Lap finishLap(long t) {
        Lap lap = new Lap();
        lap.number = lapNumber();
        lap.ms = t - lapStart;
        lap.topKmh = top;
        if (track.lengthM > 0 && sector == 2) {
            cur[2] = t - sectorStart;
            System.arraycopy(cur, 0, lap.sectors, 0, 3);
        }
        lap.hasDelta = track.bestMs > 0;
        lap.deltaMs = lap.hasDelta ? lap.ms - track.bestMs : 0;
        lap.best = track.bestMs <= 0 || lap.ms < track.bestMs;

        if (!track.hasOutline() && path.size() >= 4) {
            double[] o = new double[path.size() * 2];
            for (int i = 0; i < path.size(); i++) {
                o[2 * i] = path.get(i)[0];
                o[2 * i + 1] = path.get(i)[1];
            }
            track.outline = o;
            track.lengthM = lapDist;
            lap.learned = true;
        }
        if (lap.best) {
            track.bestMs = lap.ms;
            traceD.add((float) lapDist);
            traceT.add((int) lap.ms);
            track.bestDist = new float[traceD.size()];
            track.bestTime = new int[traceT.size()];
            for (int i = 0; i < traceD.size(); i++) {
                track.bestDist[i] = traceD.get(i);
                track.bestTime[i] = traceT.get(i);
            }
        }
        for (int k = 0; k < 3; k++) {
            if (lap.sectors[k] > 0 && (track.bestSector[k] <= 0 || lap.sectors[k] < track.bestSector[k])) {
                track.bestSector[k] = lap.sectors[k];
            }
        }
        track.lapCount++;
        laps.add(lap);
        running = false;
        if (listener != null) listener.onLap(lap);
        return lap;
    }

    /**
     * Where along A→B the line (point, heading) is crossed going forward: 0..1, or -1 if it isn't.
     * Flat-earth maths around the line's point, fine over a few hundred metres.
     */
    static double cross(double lLat, double lLon, double hdg, double aLat, double aLon, double bLat, double bLon) {
        double k = Math.toRadians(1) * Geo.EARTH_RADIUS_M;
        double c = Math.cos(Math.toRadians(lLat));
        double ax = (aLon - lLon) * k * c, ay = (aLat - lLat) * k;
        double bx = (bLon - lLon) * k * c, by = (bLat - lLat) * k;
        double h = Math.toRadians(hdg);
        double dx = Math.sin(h), dy = Math.cos(h);
        double sa = ax * dx + ay * dy, sb = bx * dx + by * dy;
        if (!(sa < 0 && sb >= 0)) return -1;
        double f = -sa / (sb - sa);
        double px = ax + (bx - ax) * f, py = ay + (by - ay) * f;
        double side = px * dy - py * dx;
        return Math.abs(side) <= GATE_HALF_M ? f : -1;
    }
}
