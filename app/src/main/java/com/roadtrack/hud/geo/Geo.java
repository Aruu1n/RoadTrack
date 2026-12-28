package com.roadtrack.hud.geo;

import java.util.ArrayList;
import java.util.List;

/** Small geodesy helpers. Points are {lat, lon} in degrees. */
public final class Geo {

    public static final double EARTH_RADIUS_M = 6371008.8;

    private Geo() {
    }

    /** Great-circle distance in metres. */
    public static double distance(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Initial bearing from point 1 to point 2, degrees clockwise from north in [0, 360). */
    /** Metres from point p to the segment a-b (flat approximation, fine for short segments). */
    public static double distanceToSegment(double pLat, double pLon, double aLat, double aLon, double bLat, double bLon) {
        double k = Math.cos(Math.toRadians(pLat));
        double ax = (aLon - pLon) * k, ay = aLat - pLat, bx = (bLon - pLon) * k, by = bLat - pLat;
        double dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
        double t = len2 > 0 ? Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2)) : 0;
        double cx = ax + dx * t, cy = ay + dy * t;
        return Math.hypot(cx, cy) * 111320.0;
    }

    public static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return normalize(Math.toDegrees(Math.atan2(y, x)));
    }

    public static double normalize(double deg) {
        double d = deg % 360.0;
        return d < 0 ? d + 360.0 : d;
    }

    /** Signed smallest difference to - from, in [-180, 180). */
    public static double angleDiff(double from, double to) {
        return ((to - from) % 360.0 + 540.0) % 360.0 - 180.0;
    }

    /** Moves angle {@code current} toward {@code target} by {@code factor} (0..1) along the short way round. */
    public static double smoothAngle(double current, double target, double factor) {
        return normalize(current + angleDiff(current, target) * factor);
    }

    /** Decodes a Google encoded polyline (precision 5 or 6) into {lat, lon} pairs. */
    public static List<double[]> decodePolyline(String encoded, int precision) {
        double factor = Math.pow(10, precision);
        List<double[]> out = new ArrayList<>();
        int index = 0, lat = 0, lon = 0;
        while (index < encoded.length()) {
            int result = 0, shift = 0, b;
            do {
                b = encoded.charAt(index++) - 63;
                result |= (b & 0x1f) << shift;
                shift += 5;
            } while (b >= 0x20);
            lat += (result & 1) != 0 ? ~(result >> 1) : (result >> 1);

            result = 0;
            shift = 0;
            do {
                b = encoded.charAt(index++) - 63;
                result |= (b & 0x1f) << shift;
                shift += 5;
            } while (b >= 0x20);
            lon += (result & 1) != 0 ? ~(result >> 1) : (result >> 1);

            out.add(new double[]{lat / factor, lon / factor});
        }
        return out;
    }
}
