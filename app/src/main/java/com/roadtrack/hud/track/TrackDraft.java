package com.roadtrack.hud.track;

import com.roadtrack.hud.geo.Geo;

import java.util.ArrayList;
import java.util.List;

/**
 * A track being drawn on the map: A, then sector points B, C… (and in A to B the last one is
 * the finish). Two kinds:
 * <ul>
 * <li><b>Routed</b> (a new track, or one made on the map): the line between the points follows
 * the roads, worked out by the router. Points can be added, moved and deleted freely.</li>
 * <li><b>Driven</b> (a track learned by driving a lap): the driven line stays as it is (it may
 * be private land with no roads on the map). A stays put; sector points snap onto the line.</li>
 * </ul>
 */
public final class TrackDraft {

    /** A, the sectors and (A to B) the finish: at most this many points. */
    public static final int MAX = Track.MAX_POINTS + 2;
    /** Points closer than this along the line make a sector too short to time. */
    public static final double MIN_GAP_M = 40;

    /** {lat, lon} of each point, A first. */
    public final List<double[]> pts = new ArrayList<>();
    public boolean sprint;
    /** The driven line of a driven track, or null for a routed one. */
    public final double[] fixed;
    /** Routed: one road shape per leg (point i to i+1; a circuit ends back at A). Null until routed. */
    public List<List<double[]>> legs;
    /** Routed: the legs are straight lines (no route found, e.g. offline). */
    public boolean straight;
    /** Driven: the measured lap length (the drawn line adds the closing gap back to A). */
    private double drivenLen;

    public TrackDraft(double[] fixedOutline) {
        fixed = fixedOutline;
    }

    /** The draft for an existing track (null = a new one). */
    public static TrackDraft of(Track t, boolean sprintForNew) {
        if (t == null || Double.isNaN(t.startHdg)) {
            TrackDraft d = new TrackDraft(null);
            d.sprint = t != null ? t.sprint : sprintForNew;
            return d;
        }
        TrackDraft d = new TrackDraft(t.planned || !t.hasOutline() ? null : t.outline.clone());
        d.sprint = t.sprint;
        d.pts.add(new double[]{t.startLat, t.startLon});
        for (double[] p : t.points) d.pts.add(new double[]{p[0], p[1]});
        if (t.sprint && t.hasFinish) d.pts.add(new double[]{t.finishLat, t.finishLon});
        if (d.fixed != null) d.drivenLen = t.lengthM;
        if (d.fixed == null && t.planned && t.hasOutline()) d.legs = null; // re-routed when opened
        return d;
    }

    public TrackDraft copy() {
        TrackDraft d = new TrackDraft(fixed);
        for (double[] p : pts) d.pts.add(p.clone());
        d.sprint = sprint;
        d.legs = legs;
        d.straight = straight;
        d.drivenLen = drivenLen;
        return d;
    }

    public boolean driven() {
        return fixed != null;
    }

    /** The stops to route through: the points, and A again at the end of a circuit. */
    public List<double[]> stops() {
        List<double[]> s = new ArrayList<>(pts);
        if (!sprint && pts.size() >= 2) s.add(pts.get(0));
        return s;
    }

    /** The line to draw: the routed legs joined, or the driven line. */
    public List<double[]> line() {
        List<double[]> out = new ArrayList<>();
        if (fixed != null) {
            for (int i = 0; i + 1 < fixed.length; i += 2) out.add(new double[]{fixed[i], fixed[i + 1]});
            if (!sprint && !out.isEmpty()) out.add(out.get(0));
            return out;
        }
        if (legs == null) return out;
        for (List<double[]> leg : legs) {
            for (double[] p : leg) {
                if (!out.isEmpty()) {
                    double[] q = out.get(out.size() - 1);
                    if (Math.abs(q[0] - p[0]) < 1e-7 && Math.abs(q[1] - p[1]) < 1e-7) continue;
                }
                out.add(p);
            }
        }
        return out;
    }

    /** Length of the line, metres. */
    public double length() {
        if (fixed != null && drivenLen > 0) return drivenLen;
        return length(line());
    }

    public static double length(List<double[]> line) {
        double m = 0;
        for (int i = 0; i + 1 < line.size(); i++) m += Geo.distance(line.get(i)[0], line.get(i)[1], line.get(i + 1)[0], line.get(i + 1)[1]);
        return m;
    }

    /** Straight legs between the stops, for when no route can be found. */
    public void straightLegs() {
        List<double[]> s = stops();
        List<List<double[]>> l = new ArrayList<>();
        for (int i = 0; i + 1 < s.size(); i++) {
            List<double[]> leg = new ArrayList<>();
            leg.add(s.get(i));
            leg.add(s.get(i + 1));
            l.add(leg);
        }
        legs = l;
        straight = true;
    }

    /**
     * The spot on {@code line} nearest (lat, lon): {lat, lon, metres along, metres away, segment}.
     * Null for an empty line.
     */
    public static double[] snap(List<double[]> line, double lat, double lon) {
        double best = Double.MAX_VALUE, acc = 0;
        double[] out = null;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double seg = Geo.distance(a[0], a[1], b[0], b[1]);
            if (seg < 0.3) continue;
            double d = Geo.distanceToSegment(lat, lon, a[0], a[1], b[0], b[1]);
            if (d < best) {
                best = d;
                double toA = Geo.distance(a[0], a[1], lat, lon);
                double f = Math.max(0, Math.min(1, Math.sqrt(Math.max(0, toA * toA - d * d)) / seg));
                out = new double[]{a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, acc + seg * f, d, i};
            }
            acc += seg;
        }
        return out;
    }

    /**
     * Like {@link #snap}, but where the line passes the same road twice (out and back), the
     * first pass within {@code tolM} metres of the nearest wins.
     */
    public static double[] snapFirst(List<double[]> line, double lat, double lon, double tolM) {
        double[] best = snap(line, lat, lon);
        if (best == null) return null;
        double acc = 0;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double seg = Geo.distance(a[0], a[1], b[0], b[1]);
            if (seg >= 0.3) {
                double dd = Geo.distanceToSegment(lat, lon, a[0], a[1], b[0], b[1]);
                if (dd <= best[3] + tolM) {
                    if (i == (int) best[4]) return best;
                    double toA = Geo.distance(a[0], a[1], lat, lon);
                    double f = Math.max(0, Math.min(1, Math.sqrt(Math.max(0, toA * toA - dd * dd)) / seg));
                    return new double[]{a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, acc + seg * f, dd, i};
                }
            }
            acc += seg;
        }
        return best;
    }

    /** Heading of {@code line} at {@code along} metres, looking ahead (or back at the very end). */
    public static double heading(List<double[]> line, double along) {
        double acc = 0;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double seg = Geo.distance(a[0], a[1], b[0], b[1]);
            if (acc + seg >= along && seg > 0.3) return Geo.bearing(a[0], a[1], b[0], b[1]);
            acc += seg;
        }
        for (int i = line.size() - 1; i > 0; i--) {
            double[] a = line.get(i - 1), b = line.get(i);
            if (Geo.distance(a[0], a[1], b[0], b[1]) > 0.3) return Geo.bearing(a[0], a[1], b[0], b[1]);
        }
        return 0;
    }

    /** Where each point sits along the line, metres (A = 0). Driven drafts snap; routed use the legs. */
    public double[] alongs() {
        double[] al = new double[pts.size()];
        if (fixed != null) {
            List<double[]> line = line();
            for (int i = 1; i < pts.size(); i++) {
                double[] s = snap(line, pts.get(i)[0], pts.get(i)[1]);
                al[i] = s == null ? 0 : s[2];
            }
            return al;
        }
        if (legs == null) return al;
        double acc = 0;
        for (int i = 0; i < pts.size(); i++) {
            al[i] = acc;
            if (i < legs.size()) acc += length(legs.get(i));
        }
        return al;
    }

    /** Why this can't be saved yet, or null. */
    public String problem() {
        if (pts.isEmpty()) return "Hold on the map to place A, the start.";
        if (fixed == null && pts.size() < 2) return sprint ? "Hold to place the finish." : "Hold to place B. A circuit needs at least A and B.";
        if (fixed == null && legs == null) return "Finding the route\u2026";
        double[] al = alongs();
        double len = length();
        for (int i = 1; i < al.length; i++) {
            if (al[i] - al[i - 1] < MIN_GAP_M) return Track.letter(i) + " is too close to " + Track.letter(i - 1) + ".";
        }
        if (!sprint && al.length > 1 && len - al[al.length - 1] < MIN_GAP_M) return Track.letter(al.length - 1) + " is too close to A.";
        return null;
    }

    /**
     * Writes this draft into {@code t}: start line, sector points, finish and the line.
     * The caller clears lap records when the shape changed.
     */
    public void writeTo(Track t) {
        List<double[]> line = line();
        double len = length(line);
        double[] al = alongs();
        t.sprint = sprint;
        if (fixed == null) {
            // Routed: A is where the road starts; each point where its leg starts.
            double[] a = line.get(0);
            t.startLat = a[0];
            t.startLon = a[1];
            t.outline = new double[(!sprint ? line.size() - 1 : line.size()) * 2];
            for (int i = 0; i < t.outline.length / 2; i++) {
                t.outline[2 * i] = line.get(i)[0];
                t.outline[2 * i + 1] = line.get(i)[1];
            }
            t.lengthM = len;
            t.planned = true;
        }
        t.startHdg = heading(line, 0);
        t.points.clear();
        int sectors = sprint ? pts.size() - 2 : pts.size() - 1;
        for (int i = 1; i <= sectors; i++) {
            double[] at = fixed == null ? legs.get(i).get(0) : snap(line, pts.get(i)[0], pts.get(i)[1]);
            t.points.add(new double[]{at[0], at[1], heading(line, al[i] + 1), al[i]});
        }
        if (sprint && pts.size() >= 2) {
            double[] f = fixed == null ? line.get(line.size() - 1) : snap(line, pts.get(pts.size() - 1)[0], pts.get(pts.size() - 1)[1]);
            t.hasFinish = true;
            t.finishLat = f[0];
            t.finishLon = f[1];
            t.finishHdg = heading(line, Math.max(0, (fixed == null ? len : al[al.length - 1]) - 1));
        } else {
            t.hasFinish = false;
        }
        t.bestSector = new long[t.sectorCount()];
    }
}
