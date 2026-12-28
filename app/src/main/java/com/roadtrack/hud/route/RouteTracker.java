package com.roadtrack.hud.route;

import com.roadtrack.hud.geo.Geo;

/**
 * Matches GPS fixes to the active route ("snap to route"): finds the closest
 * point on the polyline, how far the car is from it, and what is left to drive.
 *
 * The search starts at the last matched segment and mostly looks forward, so
 * a route that passes the same road twice does not make the car jump back.
 */
public final class RouteTracker {

    public static final class Progress {
        public double lat, lon;          // snapped position on the route
        public int segment;              // index of the segment the car is on
        public double offRouteM;         // distance from the GPS fix to the route
        public double remainingM;
        public double remainingS;
        public double segmentBearing;    // direction of the road at the car
    }

    private static final int LOOK_BACK = 3;
    private static final int LOOK_AHEAD = 80;
    private static final double FULL_SEARCH_IF_FARTHER_M = 60;

    private final Route route;
    private int lastSegment = 0;
    private final Progress progress = new Progress();

    public RouteTracker(Route route) {
        this.route = route;
    }

    public Route route() {
        return route;
    }

    public Progress update(double lat, double lon) {
        int segs = route.size() - 1;
        int from = Math.max(0, lastSegment - LOOK_BACK);
        int to = Math.min(segs - 1, lastSegment + LOOK_AHEAD);
        Match m = bestMatch(lat, lon, from, to);
        if (m.dist > FULL_SEARCH_IF_FARTHER_M && (from > 0 || to < segs - 1)) {
            Match all = bestMatch(lat, lon, 0, segs - 1);
            if (all.dist < m.dist) m = all;
        }
        lastSegment = m.seg;

        int i = m.seg;
        Progress p = progress;
        p.segment = i;
        p.lat = route.lat[i] + (route.lat[i + 1] - route.lat[i]) * m.t;
        p.lon = route.lon[i] + (route.lon[i + 1] - route.lon[i]) * m.t;
        p.offRouteM = m.dist;
        p.remainingM = route.segLength[i] * (1 - m.t) + route.lengthFrom[i + 1];
        p.remainingS = route.segDuration[i] * (1 - m.t) + route.durationFrom[i + 1];
        p.segmentBearing = Geo.bearing(route.lat[i], route.lon[i], route.lat[i + 1], route.lon[i + 1]);
        return p;
    }

    private static final class Match {
        int seg;
        double t;
        double dist = Double.MAX_VALUE;
    }

    /** Projects the fix onto segments [from, to] in a local flat (equirectangular) frame. */
    private Match bestMatch(double lat, double lon, int from, int to) {
        Match best = new Match();
        double mPerDegLat = Math.toRadians(1) * Geo.EARTH_RADIUS_M;
        double mPerDegLon = mPerDegLat * Math.cos(Math.toRadians(lat));
        for (int i = from; i <= to; i++) {
            double ax = (route.lon[i] - lon) * mPerDegLon, ay = (route.lat[i] - lat) * mPerDegLat;
            double bx = (route.lon[i + 1] - lon) * mPerDegLon, by = (route.lat[i + 1] - lat) * mPerDegLat;
            double dx = bx - ax, dy = by - ay;
            double len2 = dx * dx + dy * dy;
            double t = len2 > 0 ? -(ax * dx + ay * dy) / len2 : 0;
            t = Math.max(0, Math.min(1, t));
            double px = ax + dx * t, py = ay + dy * t;
            double d = Math.sqrt(px * px + py * py);
            // Segments are scanned in order, so near-ties (within 0.5 m) resolve forward.
            if (d < best.dist + 0.5) {
                best.seg = i;
                best.t = t;
                best.dist = d;
            }
        }
        return best;
    }
}
