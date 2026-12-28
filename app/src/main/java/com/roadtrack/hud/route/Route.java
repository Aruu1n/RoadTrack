package com.roadtrack.hud.route;

import com.roadtrack.hud.geo.Geo;

import java.util.List;
import java.util.Locale;

/**
 * A driving route as a polyline, with the length and travel time of every
 * segment (segment i goes from point i to point i+1).
 */
public final class Route {

    public final double[] lat;
    public final double[] lon;
    public final double[] segLength;    // metres, size()-1 entries
    public final double[] segDuration;  // seconds, size()-1 entries
    /** Sum of lengths/durations of segments i..end, size() entries (last is 0). */
    final double[] lengthFrom;
    final double[] durationFrom;
    private final String[] json;

    /**
     * @param points        {lat, lon} pairs, at least 2
     * @param segDurations  per-segment seconds from the router, or null to spread
     *                      {@code totalDuration} over the segments by length
     */
    public Route(List<double[]> points, double[] segDurations, double totalDuration) {
        int n = points.size();
        if (n < 2) throw new IllegalArgumentException("route needs at least 2 points");
        lat = new double[n];
        lon = new double[n];
        json = new String[n];
        for (int i = 0; i < n; i++) {
            lat[i] = points.get(i)[0];
            lon[i] = points.get(i)[1];
        }
        segLength = new double[n - 1];
        double total = 0;
        for (int i = 0; i < n - 1; i++) {
            segLength[i] = Geo.distance(lat[i], lon[i], lat[i + 1], lon[i + 1]);
            total += segLength[i];
        }
        if (segDurations != null && segDurations.length == n - 1) {
            segDuration = segDurations;
        } else {
            segDuration = new double[n - 1];
            for (int i = 0; i < n - 1; i++) {
                segDuration[i] = total > 0 ? totalDuration * segLength[i] / total : 0;
            }
        }
        lengthFrom = new double[n];
        durationFrom = new double[n];
        for (int i = n - 2; i >= 0; i--) {
            lengthFrom[i] = lengthFrom[i + 1] + segLength[i];
            durationFrom[i] = durationFrom[i + 1] + segDuration[i];
        }
    }

    public int size() {
        return lat.length;
    }

    public double totalLength() {
        return lengthFrom[0];
    }

    /** "[lon,lat]" for point i, cached because the route is redrawn every second. */
    public String json(int i) {
        String s = json[i];
        if (s == null) {
            s = String.format(Locale.US, "[%.6f,%.6f]", lon[i], lat[i]);
            json[i] = s;
        }
        return s;
    }

    public double destLat() {
        return lat[lat.length - 1];
    }

    public double destLon() {
        return lon[lon.length - 1];
    }

    // ------------------------------------------------------------ turns

    /** A turn or other instruction on the route (from Valhalla), {@code along} metres from the start. */
    public static final class Maneuver {
        public final double along;
        public final int type;     // Valhalla maneuver type (10 = right, 15 = left, 4 = arrive, ...)
        public final String name;  // road to take, or "" when unknown
        public final int exit;     // roundabout exit number, 0 if none

        public Maneuver(double along, int type, String name, int exit) {
            this.along = along;
            this.type = type;
            this.name = name == null ? "" : name;
            this.exit = exit;
        }
    }

    private java.util.List<Maneuver> maneuvers = java.util.Collections.emptyList();

    public void setManeuvers(java.util.List<Maneuver> list) {
        maneuvers = list == null ? java.util.Collections.emptyList() : list;
    }

    public java.util.List<Maneuver> maneuvers() {
        return maneuvers;
    }

    /** The next instruction more than {@code passedM} metres ahead of {@code along}, or null. */
    public Maneuver nextManeuver(double along, double passedM) {
        for (Maneuver m : maneuvers) if (m.type != 1 && m.type != 2 && m.type != 3 && m.along > along + passedM) return m;
        return null;
    }

    // ------------------------------------------------------------ alternative route

    private Route alternate;
    private int altSplitIndex = -1;    // first point of the alternate that leaves this route
    private double altSplitAlong = Double.NaN; // where on this route it leaves

    /**
     * Another way to the destination, drawn dimmer. Only the part after it leaves this
     * route is kept: where they share the road, the main route is drawn anyway.
     */
    public void setAlternate(Route alt) {
        alternate = null;
        altSplitIndex = -1;
        altSplitAlong = Double.NaN;
        if (alt == null) return;
        int j = 0; // main segment matched so far (both start at the car, so walk forwards)
        for (int i = 0; i < alt.size(); i++) {
            double best = Double.MAX_VALUE;
            int bestJ = j;
            for (int k = j; k < Math.min(size() - 1, j + 60); k++) {
                double d = Geo.distanceToSegment(alt.lat[i], alt.lon[i], lat[k], lon[k], lat[k + 1], lon[k + 1]);
                if (d < best) {
                    best = d;
                    bestJ = k;
                }
            }
            if (best > 15) {
                if (i == 0) return; // different start: not an alternative of this route
                alternate = alt;
                altSplitIndex = i - 1;
                altSplitAlong = alongAt(bestJ);
                return;
            }
            j = bestJ;
        }
        // never leaves this route: nothing to show
    }

    public Route alternate() {
        return alternate;
    }

    public int alternateSplitIndex() {
        return altSplitIndex;
    }

    /** Metres from the start of this route where the alternative turns off (NaN without one). */
    public double alternateSplitAlong() {
        return altSplitAlong;
    }

    // ------------------------------------------------------------ elevation

    private double[] elev;       // smoothed height (m) every elevStep metres from the start, or null
    private double elevStep;

    /**
     * Height along the route, sampled every {@code step} metres from the start (Valhalla).
     * Smoothed here: a median over ~270 m removes short dips and spikes from the ground
     * model (bridges, flyovers and cuttings show the ground, not the road), then a
     * moving average over ~150 m removes jitter.
     */
    public void setElevation(double[] heights, double step) {
        if (heights == null || heights.length < 2 || !(step > 0)) return;
        int n = heights.length;
        double[] filled = heights.clone();
        double last = Double.NaN;
        for (int i = 0; i < n; i++) {           // fill gaps with the last known height
            if (Double.isNaN(filled[i])) filled[i] = last;
            else last = filled[i];
        }
        for (int i = n - 1; i >= 0; i--) {      // leading gaps
            if (Double.isNaN(filled[i])) filled[i] = last;
            else last = filled[i];
        }
        if (Double.isNaN(filled[0])) return;
        double[] med = new double[n];
        double[] win = new double[9];
        for (int i = 0; i < n; i++) {
            int k = 0;
            for (int j = i - 4; j <= i + 4; j++) win[k++] = filled[Math.max(0, Math.min(n - 1, j))];
            java.util.Arrays.sort(win);
            med[i] = win[4];
        }
        double[] avg = new double[n];
        for (int i = 0; i < n; i++) {
            double s = 0;
            for (int j = i - 2; j <= i + 2; j++) s += med[Math.max(0, Math.min(n - 1, j))];
            avg[i] = s / 5;
        }
        elev = avg;
        elevStep = step;
    }

    public boolean hasElevation() {
        return elev != null;
    }

    /** Height in metres at {@code along} metres from the start, or NaN without elevation data. */
    public double elevationAt(double along) {
        if (elev == null) return Double.NaN;
        double x = Math.max(0, along) / elevStep;
        int i = (int) Math.floor(x);
        if (i >= elev.length - 1) return elev[elev.length - 1];
        double t = x - i;
        return elev[i] * (1 - t) + elev[i + 1] * t;
    }

    /** Distance from the start of the route to the start of segment i. */
    public double alongAt(int segment) {
        return lengthFrom[0] - lengthFrom[Math.max(0, Math.min(segment, lat.length - 1))];
    }

    /** Index of the segment {@code along} metres from the start lies on. */
    public int segmentAt(double along) {
        double total = lengthFrom[0];
        double d = Math.max(0, Math.min(total, along));
        int lo = 0, hi = lat.length - 2;           // last segment whose start <= d
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (total - lengthFrom[mid] <= d) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    /** Position {@code along} metres from the start, into out = {lat, lon}. */
    public void pointAt(double along, double[] out) {
        double total = lengthFrom[0];
        double d = Math.max(0, Math.min(total, along));
        int lo = segmentAt(d);
        double t = segLength[lo] > 0 ? (d - (total - lengthFrom[lo])) / segLength[lo] : 0;
        t = Math.max(0, Math.min(1, t));
        out[0] = lat[lo] + (lat[lo + 1] - lat[lo]) * t;
        out[1] = lon[lo] + (lon[lo + 1] - lon[lo]) * t;
    }
}
