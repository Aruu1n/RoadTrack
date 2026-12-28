package com.roadtrack.hud.route;

import android.content.SharedPreferences;

/**
 * Makes the ETA match how this car is really driven.
 *
 * The router's times assume free-flowing traffic. While driving, this compares
 * the time actually taken with the time the route predicted for the same
 * stretch (traffic jams, lights and slow traffic all count) and scales the
 * remaining time by that ratio. At arrival the ratio is folded into a learned
 * factor that is saved, so the next trip starts already calibrated.
 *
 * Long stops (fuel, food) are not driving: only the first 3 minutes of any stop count.
 */
public final class EtaCalibrator {

    private static final String PREF_FACTOR = "eta_learned_factor";
    private static final double MIN_F = 0.7, MAX_F = 2.5;
    private static final double MAX_STEP_S = 10;          // longer gaps between fixes are not trusted
    private static final double STOPPED_KMH = 3;
    private static final double STOP_COUNTED_S = 180;     // a stop longer than this is a break, not traffic
    private static final double LIVE_MIN_S = 300;         // trust the live ratio after 5 predicted minutes...
    private static final double LIVE_FULL_S = 1800;       // ...fully after 30
    private static final double LEARN_MIN_S = 600;        // learn only from trips with 10+ predicted minutes
    private static final double LEARN_RATE = 0.3;

    private final SharedPreferences prefs;
    private double learned;

    // Current trip
    private double actualS, predictedS;
    private double prevRemaining = Double.NaN;
    private long prevMs;
    private double stoppedRunS;

    public EtaCalibrator(SharedPreferences prefs) {
        this.prefs = prefs;
        learned = clamp(prefs.getFloat(PREF_FACTOR, 1f));
    }

    /** New destination: forget the previous trip's measurements (the learned factor stays). */
    public void startTrip() {
        actualS = predictedS = 0;
        prevRemaining = Double.NaN;
        stoppedRunS = 0;
    }

    /** New route for the same trip (reroute): remaining times are not comparable across routes. */
    public void routeChanged() {
        prevRemaining = Double.NaN;
    }

    /**
     * Feed every on-route fix.
     *
     * @param remainingRawS router's remaining time from the car's position
     * @param onRoute       false while off route (positions are not comparable then)
     */
    public void update(long nowMs, double remainingRawS, double speedKmh, boolean onRoute) {
        if (!onRoute) {
            prevRemaining = Double.NaN;
            return;
        }
        if (!Double.isNaN(prevRemaining)) {
            double dt = (nowMs - prevMs) / 1000.0;
            double dPred = prevRemaining - remainingRawS;
            if (dt > 0 && dt <= MAX_STEP_S && dPred >= 0) {
                if (speedKmh < STOPPED_KMH) {
                    stoppedRunS += dt;
                    if (stoppedRunS <= STOP_COUNTED_S) actualS += dt;
                } else {
                    stoppedRunS = 0;
                    actualS += dt;
                }
                predictedS += dPred;
            }
        }
        prevRemaining = remainingRawS;
        prevMs = nowMs;
    }

    /** Factor to multiply the router's remaining time by. */
    public double factor() {
        if (predictedS < LIVE_MIN_S) return learned;
        double live = clamp(actualS / predictedS);
        double w = Math.min(1, (predictedS - LIVE_MIN_S) / (LIVE_FULL_S - LIVE_MIN_S));
        return learned * (1 - w) + live * w;
    }

    /** Arrived: learn from this trip if it was long enough to mean something. */
    public void arrived() {
        if (predictedS >= LEARN_MIN_S) {
            double live = clamp(actualS / predictedS);
            learned = clamp(learned + LEARN_RATE * (live - learned));
            prefs.edit().putFloat(PREF_FACTOR, (float) learned).apply();
        }
        startTrip();
    }

    public double learnedFactor() {
        return learned;
    }

    public void resetLearning() {
        learned = 1.0;
        prefs.edit().remove(PREF_FACTOR).apply();
    }

    private static double clamp(double f) {
        if (Double.isNaN(f) || Double.isInfinite(f)) return 1.0;
        return Math.max(MIN_F, Math.min(MAX_F, f));
    }
}
