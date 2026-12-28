package com.roadtrack.hud.track;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A saved track: its start line, an optional finish line (A to B), the shape learned on the
 * first lap, and the records set on it.
 *
 * A line is a point and the direction you drive through it. It is crossed when you pass the
 * point within {@link LapTimer#GATE_HALF_M} metres to either side, going that way.
 */
public final class Track {

    public String id;
    public String name;

    /** Start line (in a circuit also the finish line). */
    public double startLat, startLon, startHdg;

    /** A to B: a separate finish line. */
    public boolean sprint;
    public boolean hasFinish;
    public double finishLat, finishLon, finishHdg;

    /** Shape from the first full lap, lat/lon pairs; null until a lap is done. */
    public double[] outline;
    /** Length of a lap (or run), metres; 0 until learned. */
    public double lengthM;

    /** Best lap, ms; 0 = none yet. */
    public long bestMs;
    /** The best lap as distance (m) → time (ms) pairs, for the live delta. */
    public float[] bestDist;
    public int[] bestTime;
    /** Best time for each third of the lap, ms; 0 = none yet. */
    public long[] bestSector = new long[3];
    /** Laps done here, all sessions. */
    public int lapCount;

    public boolean hasOutline() {
        return outline != null && outline.length >= 8;
    }

    /** Sum of the best sectors: the lap you could do on a perfect day; 0 if not known. */
    public long idealMs() {
        long s = 0;
        for (long b : bestSector) {
            if (b <= 0) return 0;
            s += b;
        }
        return s;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("sLat", startLat).put("sLon", startLon).put("sHdg", startHdg);
        o.put("sprint", sprint);
        if (hasFinish) o.put("fLat", finishLat).put("fLon", finishLon).put("fHdg", finishHdg);
        if (outline != null) o.put("outline", doubles(outline));
        o.put("length", lengthM);
        o.put("best", bestMs);
        if (bestDist != null && bestTime != null) {
            JSONArray d = new JSONArray(), t = new JSONArray();
            for (int i = 0; i < bestDist.length; i++) {
                d.put(Math.round(bestDist[i] * 10) / 10.0);
                t.put(bestTime[i]);
            }
            o.put("bestDist", d).put("bestTime", t);
        }
        JSONArray s = new JSONArray();
        for (long b : bestSector) s.put(b);
        o.put("bestSector", s);
        o.put("laps", lapCount);
        return o;
    }

    public static Track fromJson(JSONObject o) {
        Track t = new Track();
        t.id = o.optString("id");
        t.name = o.optString("name", "Track");
        t.startLat = o.optDouble("sLat");
        t.startLon = o.optDouble("sLon");
        t.startHdg = o.optDouble("sHdg");
        t.sprint = o.optBoolean("sprint");
        t.hasFinish = o.has("fLat");
        if (t.hasFinish) {
            t.finishLat = o.optDouble("fLat");
            t.finishLon = o.optDouble("fLon");
            t.finishHdg = o.optDouble("fHdg");
        }
        JSONArray ol = o.optJSONArray("outline");
        if (ol != null) {
            t.outline = new double[ol.length()];
            for (int i = 0; i < t.outline.length; i++) t.outline[i] = ol.optDouble(i);
        }
        t.lengthM = o.optDouble("length", 0);
        t.bestMs = o.optLong("best", 0);
        JSONArray d = o.optJSONArray("bestDist"), tm = o.optJSONArray("bestTime");
        if (d != null && tm != null && d.length() == tm.length()) {
            t.bestDist = new float[d.length()];
            t.bestTime = new int[d.length()];
            for (int i = 0; i < d.length(); i++) {
                t.bestDist[i] = (float) d.optDouble(i);
                t.bestTime[i] = tm.optInt(i);
            }
        }
        JSONArray s = o.optJSONArray("bestSector");
        if (s != null) for (int i = 0; i < 3 && i < s.length(); i++) t.bestSector[i] = s.optLong(i);
        t.lapCount = o.optInt("laps");
        return t;
    }

    private static JSONArray doubles(double[] a) throws JSONException {
        JSONArray j = new JSONArray();
        for (double v : a) j.put(Math.round(v * 1e6) / 1e6);
        return j;
    }
}
