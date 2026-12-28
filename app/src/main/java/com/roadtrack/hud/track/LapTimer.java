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
        public long[] sectors = new long[3];       // 0 = not timed (e.g. a point added mid-lap, or a missed point)
        public boolean hasDelta;                   // false when there was no best lap to compare with
        public long deltaMs;                       // this lap minus the best lap before it
        public boolean best;
        public boolean learned;                    // this lap taught the track's shape
        public boolean manual;                     // started or ended by hand (a button or voice), not at the line
        public boolean partial;                    // by hand and well short of (or past) a full lap: no records
    }

    /** Half the width of a line: crossing it up to this far from its point counts. */
    public static final double GATE_HALF_M = 25;
    private static final double MIN_LAP_M = 150;     // a shorter "lap" is GPS jitter at the line
    private static final long MIN_LAP_MS = 10_000;
    private static final double MAX_STEP_M = 250;    // a bigger jump between fixes is a GPS glitch
    private static final double PATH_STEP_M = 6;
    private static final double TRACE_STEP_M = 5;
    private static final double MOVING_KMH = 3;
    private static final double POINT_MISSED_M = 80; // passed a point's distance by this much: count it anyway

    private Track track;
    private Listener listener;

    private boolean running;
    private long lapStart;
    private double lapDist;
    private double top;
    private final ArrayList<Float> traceD = new ArrayList<>();
    private final ArrayList<Integer> traceT = new ArrayList<>();
    private final ArrayList<double[]> path = new ArrayList<>();
    private final long[] cur = new long[Track.MAX_POINTS + 2];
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

    /** A lap shorter than this can't be ended by hand (a double tap). */
    private static final long MIN_MANUAL_MS = 3000;
    private boolean byHand;

    /** Starts a lap now, by hand, when crossing the line didn't. False if one is already going. */
    public boolean manualStart(long t) {
        if (track == null || running) return false;
        startLap(t);
        byHand = true;
        return true;
    }

    /**
     * Ends the lap now, by hand, when crossing the line didn't, and counts it.
     * @param next start the next lap straight away (a circuit, at the line)
     * @return the lap, or null if none was going or it had only just started
     */
    public Lap manualEnd(long t, boolean next) {
        if (track == null || !running || t - lapStart < MIN_MANUAL_MS) return null;
        byHand = true;
        Lap lap = finishLap(t);
        if (next) {
            startLap(t);
            byHand = true;
        }
        return lap;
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
        for (Lap l : laps) if (!l.partial && (b == null || l.ms < b.ms)) b = l;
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

        // Points B, C…: crossing the next one ends a sector.
        if (running && sector < track.points.size()) {
            double[] pt = track.points.get(sector);
            double f = cross(pt[0], pt[1], pt[2], prevLat, prevLon, lat, lon);
            if (f >= 0) endSector(prevT + Math.round((t - prevT) * f));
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
        java.util.Arrays.fill(cur, 0);
        sector = 0;
        sectorStart = t;
        liveDelta = Double.NaN;
    }

    private void startLap(long t) {
        clearLap(t);
        byHand = false;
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
        if (track.points.isEmpty()) {
            // No points: sectors are thirds of the learned track length.
            while (track.lengthM > 0 && sector < 2 && lapDist >= track.lengthM * (sector + 1) / 3.0) endSector(t);
        } else {
            // A point the GPS jumped past: count it once well beyond it.
            while (sector < track.points.size() && track.points.get(sector)[3] > 0
                    && lapDist >= track.points.get(sector)[3] + POINT_MISSED_M) endSector(t);
        }
        liveDelta = bestAt(lapDist, el);
    }

    private void endSector(long t) {
        cur[sector] = sectorStart < 0 ? 0 : t - sectorStart;
        sectorStart = t;
        sector++;
    }

    /**
     * Adds a point (B, C, …) here: a new sector starts at it. While a lap is running the point
     * goes after the ones already passed and the sector so far is timed now; otherwise it is
     * placed by where it falls on the learned track. Sector records start again (the sectors
     * changed). Returns the point's letter, or null if there are already {@link Track#MAX_POINTS}.
     */
    public String addPoint(double lat, double lon, double hdg, long t) {
        if (track == null || track.points.size() >= Track.MAX_POINTS) return null;
        int at;
        double along;
        if (running) {
            if (track.points.isEmpty()) {
                // Thirds were in use until now: start the sectors again from A.
                java.util.Arrays.fill(cur, 0);
                sector = 0;
                sectorStart = lapStart;
            }
            along = lapDist;
            at = Math.min(sector, track.points.size());
        } else {
            along = alongOutline(lat, lon);
            at = 0;
            while (at < track.points.size() && track.points.get(at)[3] < along) at++;
        }
        track.points.add(at, new double[]{lat, lon, hdg, along});
        track.bestSector = new long[track.sectorCount()];
        if (running) {
            sector = at;
            endSector(t); // the sector up to this point ends here
        }
        return Track.letter(at + 1);
    }

    /**
     * The spot on the learned track nearest (lat, lon): {lat, lon, heading, metres from A,
     * metres away}, or null before the track is known.
     */
    public double[] snap(double lat, double lon) {
        double[] o = track == null ? null : track.outline;
        if (o == null || o.length < 4) return null;
        double best = Double.MAX_VALUE, acc = 0;
        double[] out = null;
        for (int i = 0; i + 3 < o.length; i += 2) {
            double seg = Geo.distance(o[i], o[i + 1], o[i + 2], o[i + 3]);
            double d = Geo.distanceToSegment(lat, lon, o[i], o[i + 1], o[i + 2], o[i + 3]);
            if (d < best && seg > 0.5) {
                best = d;
                double toA = Geo.distance(o[i], o[i + 1], lat, lon);
                double f = Math.max(0, Math.min(1, Math.sqrt(Math.max(0, toA * toA - d * d)) / seg));
                out = new double[]{o[i] + (o[i + 2] - o[i]) * f, o[i + 1] + (o[i + 3] - o[i + 1]) * f,
                        Geo.bearing(o[i], o[i + 1], o[i + 2], o[i + 3]), acc + seg * f, d};
            }
            acc += seg;
        }
        if (out != null && acc > 0 && track.lengthM > 0) out[3] *= track.lengthM / acc;
        return out;
    }

    /**
     * A sector point picked on the map, already on the track ({@link #snap}). It goes in order
     * along the lap; a lap in progress carries on with its sectors counted afresh.
     */
    public String addPointOnTrack(double[] s) {
        if (track == null || track.points.size() >= Track.MAX_POINTS) return null;
        int at = 0;
        while (at < track.points.size() && track.points.get(at)[3] < s[3]) at++;
        track.points.add(at, new double[]{s[0], s[1], s[2], s[3]});
        track.bestSector = new long[track.sectorCount()];
        if (running) {
            java.util.Arrays.fill(cur, 0);
            sector = 0;
            while (sector < track.points.size() && track.points.get(sector)[3] < lapDist) sector++;
            sectorStart = -1; // this sector's time is unknown: it started before the change
        }
        return Track.letter(at + 1);
    }

    /** Removes all points (back to thirds). */
    public void clearPoints() {
        if (track == null) return;
        track.points.clear();
        track.bestSector = new long[3];
        java.util.Arrays.fill(cur, 0);
        sector = 0;
        sectorStart = running ? lapStart : sectorStart;
    }

    /** Metres from the start along the learned track to the point nearest (lat, lon); 0 if unknown. */
    public double alongOutline(double lat, double lon) {
        double[] o = track == null ? null : track.outline;
        if (o == null || o.length < 4) return 0;
        double best = Double.MAX_VALUE, bestAlong = 0, acc = 0;
        for (int i = 0; i + 3 < o.length; i += 2) {
            double seg = Geo.distance(o[i], o[i + 1], o[i + 2], o[i + 3]);
            double d = Geo.distanceToSegment(lat, lon, o[i], o[i + 1], o[i + 2], o[i + 3]);
            if (d < best) {
                best = d;
                double toA = Geo.distance(o[i], o[i + 1], lat, lon);
                bestAlong = acc + Math.min(seg, Math.sqrt(Math.max(0, toA * toA - d * d)));
            }
            acc += seg;
        }
        // The outline was driven, so scale to the learned length.
        return acc > 0 && track.lengthM > 0 ? bestAlong * track.lengthM / acc : bestAlong;
    }

    /** Share of the lap done, 0..1; NaN when the track length isn't known yet. */
    public double progress() {
        if (track == null || track.lengthM <= 0 || !running) return Double.NaN;
        return Math.max(0, Math.min(0.999, lapDist / track.lengthM));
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
        int n = track.sectorCount();
        lap.sectors = new long[n];
        boolean timed = track.points.isEmpty() ? track.lengthM > 0 : true;
        if (timed && sector == n - 1) {
            cur[n - 1] = sectorStart < 0 ? 0 : t - sectorStart;
            System.arraycopy(cur, 0, lap.sectors, 0, n);
        } else if (!track.points.isEmpty()) {
            System.arraycopy(cur, 0, lap.sectors, 0, Math.min(sector, n)); // the ones timed
        }
        lap.manual = byHand;
        // A lap timed by hand only counts for records if it covered about the whole track.
        lap.partial = byHand && track.lengthM > 0
                && Math.abs(lapDist - track.lengthM) > Math.max(60, track.lengthM * 0.12);
        lap.hasDelta = track.bestMs > 0 && !lap.partial;
        lap.deltaMs = lap.hasDelta ? lap.ms - track.bestMs : 0;
        lap.best = !lap.partial && (track.bestMs <= 0 || lap.ms < track.bestMs);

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
        if (track.bestSector.length != n) track.bestSector = new long[n];
        for (int k = 0; k < n && !lap.partial; k++) {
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
