package com.roadtrack.hud.media;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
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
        public Bitmap art;                         // the album cover, or null
        public int accent;                         // a bright colour from the cover (0 = none)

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
        return c != null && playingState(c.getPlaybackState());
    }

    /** Playing, or about to play again (loading or skipping to the next song): not "paused". */
    private static boolean playingState(PlaybackState s) {
        if (s == null) return false;
        switch (s.getState()) {
            case PlaybackState.STATE_PLAYING:
            case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_CONNECTING:
            case PlaybackState.STATE_SKIPPING_TO_NEXT:
            case PlaybackState.STATE_SKIPPING_TO_PREVIOUS:
            case PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM:
            case PlaybackState.STATE_FAST_FORWARDING:
            case PlaybackState.STATE_REWINDING:
                return true;
            default:
                return false;
        }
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
        boolean playing = playingState(s);
        long pos = s != null ? s.getPosition() : -1;
        long at = s != null ? s.getLastPositionUpdateTime() : 0;
        if (at <= 0) at = android.os.SystemClock.elapsedRealtime();
        Track t = new Track(title, artist, appName(c.getPackageName()), playing, pos, dur, at);
        if (m != null) {
            t.art = cover(m);
            t.accent = accentOf(t.art);
        }
        return t;
    }

    // ------------------------------------------------------------ album cover

    private Bitmap lastArt;
    private int lastAccent;
    private String uriWanted;   // a cover being loaded from a link
    private String uriLoaded;
    private Bitmap uriArt;
    private final java.util.concurrent.ExecutorService loader = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** The cover the player gives: a picture in the metadata, or a link to one (loaded once, in the background). */
    private Bitmap cover(MediaMetadata m) {
        for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON}) {
            Bitmap b = m.getBitmap(k);
            if (b != null && !b.isRecycled()) return b;
        }
        String uri = null;
        for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI}) {
            String u = m.getString(k);
            if (u != null && !u.isEmpty()) {
                uri = u;
                break;
            }
        }
        if (uri == null) return null;
        if (uri.equals(uriLoaded)) return uriArt;
        if (!uri.equals(uriWanted)) {
            uriWanted = uri;
            final String want = uri;
            loader.execute(() -> {
                Bitmap b = load(want);
                ui.post(() -> {
                    if (!want.equals(uriWanted)) return;
                    uriLoaded = want;
                    uriArt = b;
                    if (running) report();
                });
            });
        }
        return null;
    }

    private Bitmap load(String uri) {
        try {
            Uri u = Uri.parse(uri);
            String s = u.getScheme();
            java.io.InputStream in;
            if ("content".equals(s) || "file".equals(s) || "android.resource".equals(s)) {
                in = ctx.getContentResolver().openInputStream(u);
            } else if ("https".equals(s) || "http".equals(s)) {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(uri).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                in = c.getInputStream();
            } else {
                return null;
            }
            try (java.io.InputStream i = in) {
                Bitmap b = BitmapFactory.decodeStream(i);
                if (b != null && b.getWidth() > 400) {
                    b = Bitmap.createScaledBitmap(b, 400, Math.max(1, b.getHeight() * 400 / b.getWidth()), true);
                }
                return b;
            }
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /** The most colourful bright tone of the cover, made light enough to read on black. 0 if grey. */
    private int accentOf(Bitmap art) {
        if (art == null) return 0;
        if (art == lastArt) return lastAccent;
        int best = 0;
        float bestScore = 0;
        try {
            Bitmap small = Bitmap.createScaledBitmap(art.getConfig() == Bitmap.Config.HARDWARE
                    ? art.copy(Bitmap.Config.ARGB_8888, false) : art, 24, 24, true);
            float[] hsv = new float[3];
            for (int y = 0; y < 24; y++) {
                for (int x = 0; x < 24; x++) {
                    Color.colorToHSV(small.getPixel(x, y), hsv);
                    if (hsv[2] < 0.30f) continue;
                    float score = hsv[1] * (0.4f + hsv[2]);
                    if (score > bestScore) {
                        bestScore = score;
                        best = small.getPixel(x, y);
                    }
                }
            }
        } catch (RuntimeException e) {
            best = 0;
        }
        int out = 0;
        if (bestScore > 0.25f) {
            float[] hsv = new float[3];
            Color.colorToHSV(best, hsv);
            hsv[1] = Math.min(hsv[1], 0.75f);
            hsv[2] = Math.max(hsv[2], 0.92f);
            out = Color.HSVToColor(hsv);
        }
        lastArt = art;
        lastAccent = out;
        return out;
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
