package com.roadtrack.hud.media;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import com.roadtrack.hud.civvy.CivvyListener;

import java.util.List;

/**
 * What music is playing on the phone (Spotify, YouTube Music, any player with a media session).
 * Uses the "Notification access" RoadTrack already has for Civvy; without it nothing is known.
 * Nothing is stored or sent anywhere.
 */
public final class NowPlaying {

    public static final class Track {
        public final String title, artist, app;
        public final boolean playing;
        public final long positionMs, durationMs; // -1 when unknown
        public final long atElapsed;               // SystemClock.elapsedRealtime of positionMs

        Track(String title, String artist, String app, boolean playing, long positionMs, long durationMs, long atElapsed) {
            this.title = title;
            this.artist = artist;
            this.app = app;
            this.playing = playing;
            this.positionMs = positionMs;
            this.durationMs = durationMs;
            this.atElapsed = atElapsed;
        }

        /** Where the song is now, estimated from the last report. */
        public long positionNow() {
            if (positionMs < 0) return -1;
            long p = positionMs + (playing ? android.os.SystemClock.elapsedRealtime() - atElapsed : 0);
            return durationMs > 0 ? Math.min(p, durationMs) : p;
        }
    }

    public interface Listener {
        /** Anything changed (track, play/pause, position). {@code t} is null when nothing is playing. */
        void onUpdate(Track t);

        /** Music started: a new song, or playing again after a pause of 30 s or more. */
        void onNewSong(Track t);
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaSessionManager msm;
    private MediaController current;
    private static final long RESUME_MS = 30_000; // a shorter pause and resume shows nothing
    private String lastKey;        // title|artist of the last song seen
    private boolean wasPlaying;
    private long pausedSince;      // elapsedRealtime when the music stopped, 0 = never seen stopped
    private boolean running;

    public NowPlaying(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = this::pick;

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            report();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            List<MediaController> all = active();
            // Another player may have started; follow whichever is playing.
            if (!isPlaying(current) && all != null) pick(all);
            else report();
        }

        @Override
        public void onSessionDestroyed() {
            pick(active());
        }
    };

    /** False when RoadTrack has no notification access. */
    public boolean start() {
        if (running) return true;
        msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
        try {
            msm.addOnActiveSessionsChangedListener(sessions, component(), ui);
        } catch (SecurityException e) {
            return false;
        }
        running = true;
        pick(active());
        return true;
    }

    public void stop() {
        if (!running) return;
        running = false;
        try {
            msm.removeOnActiveSessionsChangedListener(sessions);
        } catch (RuntimeException ignored) {
        }
        if (current != null) current.unregisterCallback(callback);
        current = null;
    }

    /** The song now, or null. */
    public Track now() {
        return current == null ? null : track(current);
    }

    private ComponentName component() {
        return new ComponentName(ctx, CivvyListener.class);
    }

    private List<MediaController> active() {
        try {
            return msm.getActiveSessions(component());
        } catch (SecurityException e) {
            return null;
        }
    }

    private static boolean isPlaying(MediaController c) {
        if (c == null) return false;
        PlaybackState s = c.getPlaybackState();
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }

    /** Follows the playing session, or else the most recent one. */
    private void pick(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController c : list) {
                if (c.getPackageName().equals(ctx.getPackageName())) continue;
                if (isPlaying(c)) {
                    best = c;
                    break;
                }
                if (best == null) best = c;
            }
        }
        boolean same = best != null && current != null && best.getSessionToken().equals(current.getSessionToken());
        if (!same) {
            if (current != null) current.unregisterCallback(callback);
            current = best;
            if (current != null) current.registerCallback(callback, ui);
        }
        report();
    }

    private void report() {
        Track t = current == null ? null : track(current);
        if (t != null && t.title.isEmpty()) t = null;
        listener.onUpdate(t);
        long now = android.os.SystemClock.elapsedRealtime();
        if (t == null || !t.playing) {
            if (wasPlaying) pausedSince = now;
            wasPlaying = false;
            return;
        }
        String key = t.title + "|" + t.artist;
        boolean newSong = !key.equals(lastKey);
        boolean resumed = !wasPlaying && (pausedSince == 0 || now - pausedSince >= RESUME_MS);
        lastKey = key;
        wasPlaying = true;
        if (newSong || resumed) listener.onNewSong(t);
    }

    private Track track(MediaController c) {
        MediaMetadata m = c.getMetadata();
        String title = "", artist = "";
        long dur = -1;
        if (m != null) {
            title = str(m, MediaMetadata.METADATA_KEY_TITLE);
            if (title.isEmpty()) title = str(m, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            artist = str(m, MediaMetadata.METADATA_KEY_ARTIST);
            if (artist.isEmpty()) artist = str(m, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
            if (artist.isEmpty()) artist = str(m, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
            dur = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
            if (dur <= 0) dur = -1;
        }
        PlaybackState s = c.getPlaybackState();
        boolean playing = s != null && s.getState() == PlaybackState.STATE_PLAYING;
        long pos = s != null ? s.getPosition() : -1;
        long at = s != null ? s.getLastPositionUpdateTime() : 0;
        if (at <= 0) at = android.os.SystemClock.elapsedRealtime();
        return new Track(title, artist, appName(c.getPackageName()), playing, pos, dur, at);
    }

    private static String str(MediaMetadata m, String key) {
        CharSequence v = m.getText(key);
        return v == null ? "" : v.toString().trim();
    }

    private String appName(String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /** Debug builds: pretend a song changed. */
    public void pretend(String title, String artist) {
        Track t = new Track(title, artist, "Spotify", true, 0, 200_000, android.os.SystemClock.elapsedRealtime());
        listener.onUpdate(t);
        listener.onNewSong(t);
    }
}
