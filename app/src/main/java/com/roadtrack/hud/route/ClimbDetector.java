package com.roadtrack.hud.route;

/**
 * Decides when the 3D road hologram is worth showing: only when the road within the
 * look-ahead distance has a real climb or descent. Level roads stay in plain 3D.
 *
 * "Significant" = some 200 m stretch ahead rises or falls at least 4% (8 m), a grade a
 * driver feels and long enough not to be a flyover or a glitch in the height data.
 * It switches off only once the road from 100 m behind the car to the look-ahead end is
 * all under 2.5% and it has been on for at least 8 s: it stays on over a crest between
 * a climb and a descent, and does not flicker on rolling roads.
 */
public final class ClimbDetector {

    private static final double ON_GRADE = 0.04;
    private static final double OFF_GRADE = 0.025;
    private static final double STRETCH_M = 200;
    private static final double STEP_M = 20;
    private static final long MIN_ON_MS = 8000;
    private static final double KEEP_BEHIND_M = 100;

    private boolean active = false;
    private long onSinceMs = 0;

    public boolean isActive() {
        return active;
    }

    public void reset() {
        active = false;
    }

    /** @return the new state */
    public boolean update(Route route, double alongM, double aheadM, long nowMs) {
        if (route == null || !route.hasElevation()) {
            active = false;
            return false;
        }
        if (!active && steepestAhead(route, alongM, aheadM) >= ON_GRADE) {
            active = true;
            onSinceMs = nowMs;
        } else if (active && nowMs - onSinceMs >= MIN_ON_MS) {
            double from = Math.max(0, alongM - KEEP_BEHIND_M);
            if (steepestAhead(route, from, alongM + aheadM - from) < OFF_GRADE) active = false;
        }
        return active;
    }

    /**
     * How far ahead the hilly stretch reaches: metres from the car to where the road has
     * been level (every 100 m under 2.5%) for 150 m, searching up to {@code maxM}. 0 if level.
     * Used to stretch the hologram over a whole climb or descent.
     */
    public static double hillyAhead(Route route, double alongM, double maxM) {
        if (route == null || !route.hasElevation()) return 0;
        double end = Math.min(route.totalLength(), alongM + maxM);
        double lastSteep = -1;
        for (double s = alongM; s + 100 <= end; s += STEP_M) {
            double g = Math.abs(route.elevationAt(s + 100) - route.elevationAt(s)) / 100;
            if (g >= OFF_GRADE) lastSteep = s + 100;
            else if (lastSteep >= 0 && s > lastSteep + 150) break;
        }
        return lastSteep < 0 ? 0 : lastSteep - alongM;
    }

    /** Steepest 200 m stretch (absolute grade, 0.05 = 5%) between the car and the look-ahead end. */
    static double steepestAhead(Route route, double alongM, double aheadM) {
        double end = Math.min(route.totalLength(), alongM + aheadM);
        double stretch = Math.min(STRETCH_M, end - alongM);
        if (stretch < 40) return 0;
        double max = 0;
        for (double s = alongM; s + stretch <= end + 1e-6; s += STEP_M) {
            double g = Math.abs(route.elevationAt(s + stretch) - route.elevationAt(s)) / stretch;
            if (g > max) max = g;
        }
        return max;
    }
}
