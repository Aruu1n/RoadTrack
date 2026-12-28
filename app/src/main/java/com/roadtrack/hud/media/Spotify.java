package com.roadtrack.hud.media;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.roadtrack.hud.civvy.CivvyListener;

import java.util.List;

/**
 * "Play Spotify": resumes whatever Spotify played last, without leaving the HUD when possible.
 * <ol>
 *   <li>Spotify open in the background: press play on its media session.</li>
 *   <li>Spotify closed: connect to its media service (Android Auto style) and press play.</li>
 *   <li>Still silent: open Spotify, press play once its player is up, and bring the HUD back.</li>
 * </ol>
 */
public final class Spotify {

    public static final String PACKAGE = "com.spotify.music";
    private static final String TAG = "Civvy";

    public interface Result {
        /** {@code installed} false when Spotify isn't on the phone. */
        void done(boolean installed, boolean playing);
    }

    private Spotify() {
    }

    public static boolean installed(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** {@code ctx} should be the HUD activity, so it may open Spotify and come back. */
    public static void play(Context ctx, Class<?> hudActivity, Result result) {
        Context app = ctx.getApplicationContext();
        Handler ui = new Handler(Looper.getMainLooper());
        if (!installed(app)) {
            result.done(false, false);
            return;
        }
        MediaController c = session(app);
        if (c != null) {
            Log.i(TAG, "spotify: play on its session");
            c.getTransportControls().play();
            ui.postDelayed(() -> pressUntilPlaying(app, ui, SystemClock.elapsedRealtime() + 6_000, result), 1200);
            return;
        }
        Log.i(TAG, "spotify: connecting to its media service");
        browse(app, ok -> {
            if (ok) {
                result.done(true, true);
                return;
            }
            // Last resort: open it, press play once its player is up, then back to the HUD.
            Log.i(TAG, "spotify: opening the app");
            Intent open = app.getPackageManager().getLaunchIntentForPackage(PACKAGE);
            if (open == null) {
                result.done(true, false);
                return;
            }
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(open);
            // Back to the HUD almost at once: Android allows coming back only for a moment.
            // Spotify keeps starting up behind it; then keep pressing play until it plays.
            ui.postDelayed(() -> {
                ctx.startActivity(new Intent(ctx, hudActivity)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                pressUntilPlaying(app, ui, SystemClock.elapsedRealtime() + 15_000, result);
            }, 700);
        });
    }

    private static void pressUntilPlaying(Context app, Handler ui, long until, Result result) {
        if (playing(app)) {
            result.done(true, true);
            return;
        }
        if (SystemClock.elapsedRealtime() > until) {
            result.done(true, false);
            return;
        }
        MediaController s = session(app);
        if (s != null) s.getTransportControls().play();
        ui.postDelayed(() -> pressUntilPlaying(app, ui, until, result), 1500);
    }

    interface Ok {
        void done(boolean ok);
    }

    /** Connects to Spotify's media browser service, presses play, and waits to hear it playing. */
    private static void browse(Context app, Ok done) {
        Handler ui = new Handler(Looper.getMainLooper());
        ComponentName svc = browserService(app);
        if (svc == null) {
            done.done(false);
            return;
        }
        final boolean[] finished = {false};
        final android.media.browse.MediaBrowser[] holder = new android.media.browse.MediaBrowser[1];
        Runnable fail = () -> {
            if (finished[0]) return;
            finished[0] = true;
            try {
                holder[0].disconnect();
            } catch (RuntimeException ignored) {
            }
            done.done(false);
        };
        holder[0] = new android.media.browse.MediaBrowser(app, svc, new android.media.browse.MediaBrowser.ConnectionCallback() {
            @Override
            public void onConnected() {
                if (finished[0]) return;
                Log.i(TAG, "spotify: media service connected");
                MediaController c = new MediaController(app, holder[0].getSessionToken());
                c.getTransportControls().play();
                final long until = SystemClock.elapsedRealtime() + 6_000;
                ui.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (finished[0]) return;
                        PlaybackState s = c.getPlaybackState();
                        if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
                            finished[0] = true;
                            done.done(true);
                            // Stay connected a little; Spotify keeps playing on its own after.
                            ui.postDelayed(holder[0]::disconnect, 30_000);
                        } else if (SystemClock.elapsedRealtime() < until) {
                            ui.postDelayed(this, 500);
                        } else {
                            Log.i(TAG, "spotify: connected but not playing");
                            fail.run();
                        }
                    }
                }, 500);
            }

            @Override
            public void onConnectionFailed() {
                Log.i(TAG, "spotify: media service refused");
                fail.run();
            }

            @Override
            public void onConnectionSuspended() {
                fail.run();
            }
        }, null);
        holder[0].connect();
        ui.postDelayed(fail, 10_000); // no answer (e.g. the phone wouldn't start it)
    }

    private static ComponentName browserService(Context app) {
        Intent i = new Intent("android.media.browse.MediaBrowserService").setPackage(PACKAGE);
        List<android.content.pm.ResolveInfo> r = app.getPackageManager().queryIntentServices(i, 0);
        if (r == null || r.isEmpty()) return null;
        return new ComponentName(PACKAGE, r.get(0).serviceInfo.name);
    }

    private static MediaController session(Context app) {
        try {
            MediaSessionManager m = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> list = m.getActiveSessions(new ComponentName(app, CivvyListener.class));
            for (MediaController c : list) {
                if (PACKAGE.equals(c.getPackageName())) return c;
            }
        } catch (SecurityException ignored) {
            // No notification access: the media button route still works.
        }
        return null;
    }

    private static boolean playing(Context app) {
        MediaController c = session(app);
        PlaybackState s = c != null ? c.getPlaybackState() : null;
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }
}
