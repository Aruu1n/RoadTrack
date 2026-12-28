package com.roadtrack.hud.track;

import android.content.SharedPreferences;

import com.roadtrack.hud.geo.Geo;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Track mode: your own circuit or A-to-B run, made from the road you drive.
 *
 * Set a start line where you are (sidebar, the button on the track screen, or "Hey Civvy, set
 * start line"). In a circuit every crossing of it ends a lap; the first lap teaches the track's
 * shape and length. In A to B, mark the finish line at the end of the first run. Tracks are
 * saved with their best lap and best sectors, and picked up again when you come back.
 */
public final class TrackMode implements LapTimer.Listener {

    public interface Host {
        /** Something on the track screen or in the sidebar changed. */
        void onTrackChanged();

        /** A lap callout for Civvy (if lap callouts are on). */
        void sayLap(String text);
    }

    public static final String PREF_ON = "track_on";
    public static final String PREF_TRACKS = "tracks";
    public static final String PREF_CURRENT = "track_current";
    public static final String PREF_SPRINT = "track_sprint";
    public static final String PREF_CALLOUTS = "track_callouts";
    /** Track mode muted: no lap callouts, directions or read-outs (answers to you still speak). */
    public static final String PREF_MUTE = "track_mute";

    private static final int MAX_TRACKS = 12;
    /** Coming back within this distance of a saved track's start line loads it. */
    private static final double MATCH_M = 400;
    /** Below this speed the GPS course is noise: a line set while stopped waits for you to drive off. */
    private static final double HEADING_KMH = 8;

    private final SharedPreferences prefs;
    private final Host host;
    private final LapTimer timer = new LapTimer();
    private final List<Track> tracks = new ArrayList<>();

    private boolean on;
    private boolean matched;      // auto-match tried for this session
    private boolean pendingStart; // start line placed while stopped: direction comes when moving
    private double pendLat, pendLon;
    private double lat = Double.NaN, lon = Double.NaN, kmh, bearing = Double.NaN;
    private long lastLapShownUntil;
    private java.util.function.LongSupplier clock = android.os.SystemClock::elapsedRealtime;

    /** The clock lap times use (the lap simulation runs its own). Null = real time. */
    public void setClock(java.util.function.LongSupplier c) {
        clock = c == null ? android.os.SystemClock::elapsedRealtime : c;
    }

    // ------------------------------------------------------------ timing by hand

    /** Starts the timer now, for when crossing the line didn't. */
    public String manualStart() {
        Track t = track();
        if (t == null || !hasStart()) return "Set the start line first.";
        if (timer.running()) return (t.sprint ? "Run " : "Lap ") + timer.lapNumber() + " is already running.";
        timer.manualStart(clock.getAsLong());
        host.onTrackChanged();
        return t.sprint ? "Run started." : "Lap started.";
    }

    /**
     * Ends the lap now and counts it, for when crossing the line didn't.
     * @param next a circuit: start the next lap straight away (you're at the line)
     */
    public String manualEnd(boolean next) {
        Track t = track();
        if (t == null || !timer.running()) return "No lap is running.";
        boolean go = next && !t.sprint;
        LapTimer.Lap lap = timer.manualEnd(clock.getAsLong(), go);
        if (lap == null) return "That lap only just started.";
        host.onTrackChanged();
        return null; // the lap callout says the time
    }

    /** Throws the lap in progress away. */
    public String cancelLap() {
        if (!timer.running()) return "No lap is running.";
        timer.abortLap();
        host.onTrackChanged();
        return "Lap cancelled.";
    }

    public TrackMode(SharedPreferences prefs, Host host) {
        this.prefs = prefs;
        this.host = host;
        timer.setListener(this);
        load();
        String cur = prefs.getString(PREF_CURRENT, null);
        for (Track t : tracks) if (t.id.equals(cur)) timer.setTrack(t);
    }

    // ------------------------------------------------------------ state

    public boolean isOn() {
        return on;
    }

    public LapTimer timer() {
        return timer;
    }

    public Track track() {
        return timer.track();
    }

    public List<Track> tracks() {
        return tracks;
    }

    public boolean sprint() {
        Track t = track();
        return t != null ? t.sprint : prefs.getBoolean(PREF_SPRINT, false);
    }

    public boolean pendingStart() {
        return pendingStart;
    }

    public boolean hasStart() {
        Track t = track();
        return t != null && !Double.isNaN(t.startHdg);
    }

    /** A to B with a start line but no finish yet. */
    public boolean needsFinish() {
        Track t = track();
        return t != null && t.sprint && hasStart() && !t.hasFinish;
    }

    public double lat() {
        return lat;
    }

    public double lon() {
        return lon;
    }

    public double kmh() {
        return kmh;
    }

    public boolean hasPosition() {
        return !Double.isNaN(lat);
    }

    /** Until when the just-finished lap stays big on the screen. */
    public long lastLapShownUntil() {
        return lastLapShownUntil;
    }

    // ------------------------------------------------------------ on / off

    public void setOn(boolean on) {
        if (this.on == on) return;
        this.on = on;
        prefs.edit().putBoolean(PREF_ON, on).apply();
        timer.resetSession();
        pendingStart = false;
        matched = false;
        if (on && hasPosition()) autoMatch();
        host.onTrackChanged();
    }

    /** Circuit or A to B for the next track you make (a saved track keeps its own). */
    public void setSprint(boolean sprint) {
        prefs.edit().putBoolean(PREF_SPRINT, sprint).apply();
        Track t = track();
        if (t != null && t.sprint != sprint) {
            // Switching type starts a fresh track at the same start line.
            if (hasStart()) startTrackAt(t.startLat, t.startLon, t.startHdg, sprint);
            else timer.setTrack(null);
        }
        host.onTrackChanged();
    }

    // ------------------------------------------------------------ positions

    /** A GPS position (or a simulated one). */
    public void update(double lat, double lon, double kmh, double bearing, long t) {
        this.lat = lat;
        this.lon = lon;
        this.kmh = kmh;
        this.bearing = bearing;
        if (!on) return;
        if (!matched) autoMatch();
        if (pendingStart && !Double.isNaN(bearing) && kmh >= HEADING_KMH) {
            pendingStart = false;
            startTrackAt(pendLat, pendLon, bearing, prefs.getBoolean(PREF_SPRINT, false));
        }
        timer.update(lat, lon, kmh, t);
        host.onTrackChanged();
    }

    private void autoMatch() {
        matched = true;
        Track best = null;
        double bestD = MATCH_M;
        for (Track t : tracks) {
            double d = Geo.distance(lat, lon, t.startLat, t.startLon);
            if (d < bestD) {
                bestD = d;
                best = t;
            }
        }
        if (best != null && best != track()) {
            select(best);
            host.sayLap("Welcome back to " + best.name + "." + (best.bestMs > 0 ? " Best lap " + speak(best.bestMs) + "." : ""));
        }
    }

    // ------------------------------------------------------------ lines

    /**
     * "Set start line here". Makes a new track with its start line at your position, in your
     * direction of travel. If you are stopped the direction is taken once you drive off.
     * Returns a short message for the screen.
     */
    public String setStartHere() {
        if (!hasPosition()) return "Waiting for GPS.";
        if (Double.isNaN(bearing) || kmh < HEADING_KMH) {
            pendingStart = true;
            pendLat = lat;
            pendLon = lon;
            timer.setTrack(null);
            host.onTrackChanged();
            return "Start line marked. Drive off through it to set its direction.";
        }
        startTrackAt(lat, lon, bearing, prefs.getBoolean(PREF_SPRINT, false));
        return "Start line set.";
    }

    /** A to B: "Set finish line here", which also ends the first run. */
    public String setFinishHere() {
        Track t = track();
        if (t == null || !hasStart()) return "Set the start line first.";
        if (!t.sprint) return "Finish lines are for A to B. In a circuit the start line is the finish.";
        if (!hasPosition()) return "Waiting for GPS.";
        double hdg = Double.isNaN(bearing) ? t.startHdg : bearing;
        LapTimer.Lap run = timer.finishHere(lat, lon, hdg, android.os.SystemClock.elapsedRealtime());
        save();
        host.onTrackChanged();
        String l = Track.letter(t.points.size() + 1);
        return run == null ? "Finish " + l + " set." : "Finish " + l + " set. Run " + format(run.ms) + ".";
    }

    /**
     * "Add point here": point B, C, … at your position, facing your way. Each point starts a new
     * sector, so A, B, C and back to A is a loop of three sectors.
     */
    public String addPointHere() {
        Track t = track();
        if (t == null || !hasStart()) return "Set the start line first.";
        if (!hasPosition()) return "Waiting for GPS.";
        if (t.sprint && t.hasFinish) return "The finish is set. Clear sectors to change them.";
        double hdg = Double.isNaN(bearing) || kmh < HEADING_KMH ? Double.NaN : bearing;
        if (Double.isNaN(hdg)) return "Drive through the spot to add the sector.";
        String l = timer.addPoint(lat, lon, hdg, android.os.SystemClock.elapsedRealtime());
        save();
        host.onTrackChanged();
        return l == null ? "That's the most sectors." : "Sector " + l + " set.";
    }

    /** How far from the track a pick on the map may be and still snap onto it. */
    private static final double PICK_SNAP_M = 60;

    /** Why a sector can't be picked on the map yet, or null when it can. */
    public String cantPickSector() {
        Track t = track();
        if (t == null || !hasStart()) return "Set the start line first.";
        if (!t.hasOutline()) return t.sprint ? "Finish one run first so the track is known. Or add sectors as you drive."
                : "Drive one lap first so the track is known. Or add sectors as you drive.";
        if (t.points.size() >= Track.MAX_POINTS) return "That's the most sectors.";
        return null;
    }

    /** Sectors shorter than this aren't worth timing. */
    private static final double MIN_SECTOR_M = 40;

    /**
     * The spot on the track nearest a pick on the map, or null if it's too far from the track
     * or too close to A, the finish or another sector.
     */
    public double[] snapToTrack(double lat, double lon) {
        double[] s = timer.snap(lat, lon);
        if (s == null || s[4] > PICK_SNAP_M) return null;
        Track t = track();
        if (s[3] < MIN_SECTOR_M || (t.lengthM > 0 && t.lengthM - s[3] < MIN_SECTOR_M)) return null;
        for (double[] p : t.points) if (Math.abs(p[3] - s[3]) < MIN_SECTOR_M) return null;
        return s;
    }

    /** A sector picked on the map (already snapped onto the track). */
    public String addSectorOnMap(double[] snapped) {
        String l = timer.addPointOnTrack(snapped);
        save();
        host.onTrackChanged();
        return l == null ? "That's the most sectors." : "Sector " + l + " set.";
    }

    /** Simulation: a point at a given place and time. */
    public void addPointAt(double lat, double lon, double hdg, long t) {
        if (track() == null) return;
        timer.addPoint(lat, lon, hdg, t);
        save();
        host.onTrackChanged();
    }

    /** Back to no points (the lap split in thirds). */
    public void clearPoints() {
        timer.clearPoints();
        save();
        host.onTrackChanged();
    }

    /** Finish line from a simulation, at a given time. */
    public void setFinishAt(double lat, double lon, double hdg, long t) {
        Track tr = track();
        if (tr == null) return;
        timer.finishHere(lat, lon, hdg, t);
        save();
        host.onTrackChanged();
    }

    /** Debug and simulation: a start line at a given place and heading. */
    public void setStartAt(double lat, double lon, double hdg, boolean sprint) {
        prefs.edit().putBoolean(PREF_SPRINT, sprint).apply();
        startTrackAt(lat, lon, hdg, sprint);
    }

    private void startTrackAt(double la, double lo, double hdg, boolean sprint) {
        Track t = new Track();
        t.id = "t" + System.currentTimeMillis();
        t.name = nextName();
        t.startLat = la;
        t.startLon = lo;
        t.startHdg = hdg;
        t.sprint = sprint;
        tracks.add(0, t);
        while (tracks.size() > MAX_TRACKS) tracks.remove(tracks.size() - 1);
        select(t);
        save();
    }

    private String nextName() {
        int n = 1;
        for (Track t : tracks) {
            if (t.name.startsWith("Track ")) {
                try {
                    n = Math.max(n, Integer.parseInt(t.name.substring(6).trim()) + 1);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return "Track " + n;
    }

    // ------------------------------------------------------------ saved tracks

    public void select(Track t) {
        timer.setTrack(t);
        pendingStart = false;
        prefs.edit().putString(PREF_CURRENT, t == null ? null : t.id).apply();
        host.onTrackChanged();
    }

    public void deleteCurrent() {
        Track t = track();
        if (t == null) return;
        tracks.remove(t);
        select(null);
        save();
    }

    /** New session on the same track: laps cleared, records kept. */
    public void resetLaps() {
        timer.resetSession();
        lastLapShownUntil = 0;
        host.onTrackChanged();
    }

    private void load() {
        tracks.clear();
        try {
            JSONArray a = new JSONArray(prefs.getString(PREF_TRACKS, "[]"));
            for (int i = 0; i < a.length(); i++) tracks.add(Track.fromJson(a.getJSONObject(i)));
        } catch (JSONException ignored) {
        }
    }

    private void save() {
        JSONArray a = new JSONArray();
        try {
            for (Track t : tracks) a.put(t.toJson());
        } catch (JSONException ignored) {
        }
        prefs.edit().putString(PREF_TRACKS, a.toString()).apply();
    }

    // ------------------------------------------------------------ laps

    @Override
    public void onLapStarted(int number) {
        Track t = track();
        if (number == 1 && t != null && t.lapCount == 0) host.sayLap(t.sprint ? "Go." : "Lap timer started.");
    }

    @Override
    public void onLap(LapTimer.Lap lap) {
        save();
        lastLapShownUntil = android.os.SystemClock.elapsedRealtime() + 5000;
        Track t = track();
        boolean sprint = t != null && t.sprint;
        StringBuilder s = new StringBuilder();
        s.append(sprint ? "Run " : "Lap ").append(lap.number).append(". ").append(speak(lap.ms)).append('.');
        if (lap.learned && !sprint) s.append(" Track learned.");
        if (lap.partial) s.append(" Part lap, not counted.");
        else if (lap.manual) s.append(" Timed by hand.");
        if (lap.best && lap.hasDelta) s.append(sprint ? " Best run, " : " Best lap, ").append(speakGap(-lap.deltaMs)).append(" faster.");
        else if (lap.hasDelta) s.append(' ').append(speakGap(lap.deltaMs)).append(" slower.");
        host.sayLap(s.toString());
        host.onTrackChanged();
    }

    // ------------------------------------------------------------ text

    /** 1:08.3, or 48.3 under a minute. */
    public static String format(long ms) {
        if (ms < 0) ms = 0;
        long tenths = (ms + 50) / 100;
        long min = tenths / 600;
        long sec = (tenths / 10) % 60;
        long t = tenths % 10;
        return min > 0 ? String.format(Locale.US, "%d:%02d.%d", min, sec, t) : String.format(Locale.US, "%d.%d", sec, t);
    }

    /** +0.42 / -1.30, for gaps. */
    public static String formatGap(double ms) {
        double s = ms / 1000.0;
        return (s < 0 ? "\u2212" : "+") + String.format(Locale.US, "%.2f", Math.abs(s));
    }

    /** For the voice: "1 minute 8.3" / "48.3 seconds". */
    static String speak(long ms) {
        long tenths = (ms + 50) / 100;
        long min = tenths / 600;
        double sec = (tenths % 600) / 10.0;
        String s = String.format(Locale.US, "%.1f", sec);
        if (min == 0) return s + " seconds";
        return min + (min == 1 ? " minute " : " minutes ") + s;
    }

    /** For the voice: "4 tenths" / "1.2 seconds". */
    static String speakGap(long ms) {
        ms = Math.abs(ms);
        if (ms < 1000) {
            long tenths = Math.max(1, Math.round(ms / 100.0));
            return tenths + (tenths == 1 ? " tenth" : " tenths");
        }
        return String.format(Locale.US, "%.1f seconds", ms / 1000.0);
    }
}
