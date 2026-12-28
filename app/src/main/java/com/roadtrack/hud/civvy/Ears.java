package com.roadtrack.hud.civvy;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Civvy's ears: offline speech recognition (Vosk) limited to a small list of words, so it
 * listens all the time without internet and ignores ordinary talk. The small English model
 * doesn't know the word "Civvy"; it reliably hears it as "savvy" or "sylvie", so those count
 * as the name. Paused while Civvy itself is talking.
 */
final class Ears {

    interface Heard {
        /** A whole phrase that was understood (lower case, words from {@link #WORDS}). */
        void heard(String phrase);
    }

    private static final String TAG = "Civvy";

    /** What "Civvy" / "C.V." sounds like to the recognizer. */
    static final String[] NAME = {"savvy", "sylvie", "sylvia", "civic", "civil", "siva", "c v"};

    /** Every word Civvy listens for; anything else is heard as "[unk]" and ignored. */
    private static final String[] WORDS = {
            "hey", "ok", "okay",
            "next", "song", "track", "previous", "last", "back", "go", "pause", "stop", "play", "resume", "music",
            "volume", "up", "down", "louder", "quieter", "softer",
            "read", "it", "skip", "repeat", "message", "messages", "yes", "no", "later", "sure", "never", "mind",
            "quiet", "be", "silence", "talk",
            "what", "time", "is", "how", "long", "far", "left", "eta", "arrival",
            "map", "only", "speed", "speedometer", "focus", "mode", "show", "all", "everything", "my", "layout",
            "three", "two", "d", "beta", "normal", "thank", "you", "thanks", "cancel",
            "the", "a", "notification", "notifications", "new", "latest", "any", "who", "texted",
            "disable", "enable", "hide", "activate", "deactivate", "turn", "on", "off", "open", "close",
            "remove", "add", "and", "clock", "charge", "charging", "battery", "status", "focused",
            "preset", "mine", "e", "t", "time left",
            "one", "four", "five", "six", "first", "second", "third", "fourth", "fifth", "sixth",
            "number", "both", "done", "newest",
            "reply", "send", "i'm", "driving", "way", "call", "answer", "accept", "decline", "reject",
            "ignore", "pick", "hang", "home", "work", "take", "me", "to", "i", "am", "spotify",
            "start", "line", "set", "mark", "finish", "lap", "laps", "timer", "race", "best", "fastest",
            "exit", "end", "reset", "clear", "session", "point", "points", "here", "delete", "view", "shape", "mute", "unmute", "un", "sector", "sectors", "discard", "understand", "understood", "run", "edit", "editor", "draw",
            "out", "loud", "aloud", "always", "full", "whole", "reading", "don't", "dont", "do", "not", "just", "say",
    };

    private final Context ctx;
    private final Heard heard;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Model model;
    private SpeechService service;
    private boolean wanted;   // should be listening
    private boolean paused;   // Civvy is talking
    private boolean loading;

    Ears(Context ctx, Heard heard) {
        this.ctx = ctx.getApplicationContext();
        this.heard = heard;
    }

    boolean isListening() {
        return service != null && !paused;
    }

    /** Starts listening (loads the recognizer the first time, a few seconds). */
    void start() {
        wanted = true;
        if (service != null) {
            service.setPause(paused);
            return;
        }
        if (loading) return;
        loading = true;
        worker.execute(() -> {
            try {
                if (model == null) {
                    long t = System.currentTimeMillis();
                    File dir = Assets.unpack(ctx, "vosk");
                    model = new Model(dir.getAbsolutePath());
                    Log.i(TAG, "ears ready in " + (System.currentTimeMillis() - t) + " ms");
                }
                JSONArray g = new JSONArray();
                for (String w : NAME) g.put(w);
                for (String w : WORDS) g.put(w);
                g.put("[unk]");
                Recognizer rec = new Recognizer(model, 16000f, g.toString());
                ui.post(() -> {
                    loading = false;
                    if (!wanted) {
                        rec.close();
                        return;
                    }
                    try {
                        service = new SpeechService(rec, 16000f);
                        service.startListening(listener);
                        service.setPause(paused);
                    } catch (Exception e) {
                        Log.e(TAG, "microphone unavailable", e);
                        service = null;
                        rec.close();
                    }
                });
            } catch (Throwable e) {
                Log.e(TAG, "ears failed to load", e);
                ui.post(() -> loading = false);
            }
        });
    }

    void stop() {
        wanted = false;
        if (service != null) {
            service.stop();
            service.shutdown();
            service = null;
        }
    }

    /** Stops listening while Civvy talks, so it doesn't hear itself. */
    void setPaused(boolean p) {
        paused = p;
        if (service != null) service.setPause(p);
    }

    void release() {
        stop();
        worker.execute(() -> {
            if (model != null) model.close();
            model = null;
        });
        worker.shutdown();
    }

    private final RecognitionListener listener = new RecognitionListener() {
        @Override
        public void onPartialResult(String hypothesis) {
        }

        @Override
        public void onResult(String json) {
            deliver(json);
        }

        @Override
        public void onFinalResult(String json) {
            deliver(json);
        }

        @Override
        public void onError(Exception e) {
            Log.w(TAG, "listening error", e);
        }

        @Override
        public void onTimeout() {
        }
    };

    private void deliver(String json) {
        if (paused) return;
        try {
            String text = new JSONObject(json).optString("text", "").replace("[unk]", " ").trim()
                    .replaceAll("\\s+", " ");
            if (!text.isEmpty()) {
                Log.i(TAG, "heard: " + Private.text(text));
                heard.heard(text);
            }
        } catch (Exception ignored) {
        }
    }
}
