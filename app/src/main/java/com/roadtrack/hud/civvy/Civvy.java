package com.roadtrack.hud.civvy;

import android.Manifest;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.KeyEvent;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Civvy, the HUD's voice. Kept short on purpose:
 * <ul>
 *   <li>Messages: "Maria, on Messenger." / "…A question." / "…Read it?" (answer "read" or "skip").</li>
 *   <li>Directions: "In 150 metres, turn left onto Summit Avenue."</li>
 *   <li>Commands: "Hey Civvy, next song / pause / volume up / map only / what time is it…"</li>
 * </ul>
 * Voices are Alba or Cori (offline Piper voices inside the app) or the phone's own voice.
 * Speaks only while RoadTrack is open; nothing is stored or sent anywhere.
 */
public final class Civvy {

    /** What Civvy needs from the HUD. */
    public interface Host {
        /** "12 minutes, 4.2 kilometres." or null with no route. */
        String etaPhrase();

        /** Switches the HUD preset: "focus", "all", "map", "speed", "mine", or "slot1".."slot3". */
        void applyPreset(String preset);

        /** Shows or hides one HUD box: "clock", "speed", "battery", "eta", "map" or "status". */
        void setBox(String box, boolean on);

        /** A Civvy setting was changed by voice: refresh the sidebar. */
        void civvyChanged();

        /** Message pop-up on the map: {@code who} over {@code text}, gone after {@code holdMs}. */
        void showNotice(String who, String text, int icon, long holdMs);

        /** Starts the route to the saved "home" or "work"; false if none is saved. */
        boolean goTo(String place);

        /** Shows or hides the small "listening" light. */
        void showListening(boolean on);

        /**
         * Track mode: "on", "off", "start" (start line here), "finish" (finish line here),
         * "reset" (clear laps) or "best". Returns what to say, or null for just the beep.
         */
        String track(String action);
    }

    private static final String TAG = "Civvy";

    public static final String PREF_VOICE_ON = "civvy_voice_on";  // Civvy may speak at all
    public static final String PREF_ON = "civvy_on";              // announce messages
    public static final String PREF_VOICE = "civvy_voice";        // 0 Alba, 1 Cori, 2 phone voice
    public static final String PREF_PRIVACY = "civvy_privacy";    // 0 sender, 1 hint, 2 ask first, 3 read it
    public static final String PREF_DIRECTIONS = "civvy_directions";
    public static final String PREF_COMMANDS = "civvy_commands";
    public static final String PREF_POPUP = "civvy_popup";        // message pop-up on the HUD
    public static final String PREF_CALLS = "civvy_calls";        // "Maria is calling", answer by voice
    public static final String PREF_PEOPLE = "civvy_people";      // comma separated, empty = everyone
    public static final String PREF_APP_PREFIX = "civvy_app_";    // + app key

    public static final int VOICE_ALBA = 0, VOICE_CORI = 1, VOICE_PHONE = 2;
    public static final int PRIVACY_SENDER = 0, PRIVACY_HINT = 1, PRIVACY_ASK = 2, PRIVACY_READ = 3;

    /** Chat apps Civvy knows. Key, label, package names. */
    public static final String[][] APPS = {
            {"messenger", "Messenger", "com.facebook.orca", "com.facebook.mlite"},
            {"whatsapp", "WhatsApp", "com.whatsapp", "com.whatsapp.w4b"},
            {"sms", "Messages", "com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging"},
            {"telegram", "Telegram", "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"},
            {"viber", "Viber", "com.viber.voip"},
            {"instagram", "Instagram", "com.instagram.android"},
            {"gmail", "Gmail", "com.google.android.gm"},
    };

    private static final long DEDUP_MS = 10 * 60_000L;     // same words again within 10 min: ignore
    private static final long GROUP_QUIET_MS = 5 * 60_000L; // a busy group chat: once per 5 min
    private static final long BUNDLE_MS = 3_000L;           // messages arriving together are said together
    private static final long ARMED_MS = 6_000L;            // after "Hey Civvy": time to say the command
    private static final long ANSWER_MS = 7_000L;           // after "Read it?": time to answer

    private static Civvy instance;

    public static Civvy get() {
        return instance;
    }

    /** Starts Civvy for the open HUD. Call {@link #release()} when it closes. */
    public static Civvy start(Context context, SharedPreferences prefs) {
        if (instance == null) instance = new Civvy(context.getApplicationContext(), prefs);
        return instance;
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AudioManager audio;
    private Host host;

    // voices
    private PiperVoice piper;
    private TextToSpeech phoneTts;
    private boolean phoneReady;
    private final Map<String, Runnable> phoneDone = new HashMap<>();
    private int lineId;

    // ears
    private Ears ears;
    private long armedUntil;
    private long answerUntil;
    private boolean simulating; // debug: a phrase given over USB instead of the microphone

    // messages
    private final Map<String, Long> seen = new HashMap<>();
    private final Map<String, Long> groupSaid = new HashMap<>();
    private final Map<String, Incoming> waiting = new HashMap<>();
    private final ArrayDeque<Line> queue = new ArrayDeque<>();
    private Incoming asking;
    private Incoming lastMessage;
    // "Hey Civvy, read notifications": recent messages, newest first, kept in memory only.
    private final ArrayDeque<Incoming> history = new ArrayDeque<>();
    private List<Incoming> choices;   // the numbered list just read out
    private long chooseUntil;         // time to say a number
    private int lastChosen = -1;
    private static final int HISTORY_MAX = 15;
    private static final int LIST_MAX = 6;
    private static final long HISTORY_MS = 3 * 3_600_000L;
    private boolean speaking;
    private AudioFocusRequest focus;
    private ToneGenerator tones;

    private static final class Incoming {
        String app, sender, group, text;
        int count = 1;
        long when = System.currentTimeMillis();
        Notification.Action reply; // the app's "Reply" button, for quick replies by voice
    }

    /** One thing to say. */
    private static final class Line {
        final String text;
        final boolean cache;
        final Runnable after;

        Line(String text, boolean cache, Runnable after) {
            this.text = text;
            this.cache = cache;
            this.after = after;
        }
    }

    private Civvy(Context ctx, SharedPreferences prefs) {
        this.ctx = ctx;
        this.prefs = prefs;
        Private.init(ctx);
        this.audio = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        try {
            tones = new ToneGenerator(AudioManager.STREAM_MUSIC, 55);
        } catch (RuntimeException e) {
            tones = null;
        }
        applyVoice();
        applyCommands();
    }

    public void setHost(Host h) {
        host = h;
    }

    public void release() {
        ui.removeCallbacksAndMessages(null);
        if (ears != null) ears.release();
        ears = null;
        if (piper != null) piper.release();
        piper = null;
        if (phoneTts != null) {
            phoneTts.stop();
            phoneTts.shutdown();
            phoneTts = null;
        }
        if (tones != null) tones.release();
        tones = null;
        releaseFocus();
        if (instance == this) instance = null;
    }

    // ------------------------------------------------------------ settings

    public boolean voiceOn() {
        return prefs.getBoolean(PREF_VOICE_ON, true);
    }

    public boolean isOn() {
        return voiceOn() && prefs.getBoolean(PREF_ON, false);
    }

    public static boolean appOn(SharedPreferences prefs, String key) {
        return prefs.getBoolean(PREF_APP_PREFIX + key, true);
    }

    /** True when RoadTrack has "Notification access" in the phone's settings. */
    public static boolean hasAccess(Context ctx) {
        String flat = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(new ComponentName(ctx, CivvyListener.class).flattenToString());
    }

    public static Intent accessSettings() {
        return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
    }

    public static boolean hasMic(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** Loads the chosen voice (Alba and Cori live in the app; the phone voice is Google's). */
    public void applyVoice() {
        int v = prefs.getInt(PREF_VOICE, VOICE_ALBA);
        String name = v == VOICE_CORI ? "cori" : v == VOICE_ALBA ? "alba" : null;
        if (piper != null && (name == null || !piper.name().equals(name))) {
            piper.release();
            piper = null;
        }
        if (name != null && piper == null) piper = new PiperVoice(ctx, name);
        if (phoneTts == null) initPhoneTts(); // also the fallback if a voice fails to load
    }

    /** Starts or stops listening for "Hey Civvy". */
    public void applyCommands() {
        if (commandsActive()) {
            if (ears == null) ears = new Ears(ctx, this::onHeard);
            ears.setPaused(speaking);
            ears.start();
        } else if (ears != null && answerUntil < SystemClock.elapsedRealtime()) {
            ears.stop();
        }
    }

    private boolean keepAlive; // navigating: keep talking and listening with the screen off

    /** While a route is active, Civvy keeps working when the screen turns off. */
    public void setKeepAlive(boolean on) {
        keepAlive = on;
    }

    /** Listens only while the HUD is on screen (or while navigating, see {@link #setKeepAlive}). */
    public void setForeground(boolean fg) {
        if (fg || keepAlive) {
            applyCommands();
        } else {
            hush();
            if (ears != null) ears.stop();
            if (host != null) host.showListening(false);
        }
    }

    public boolean commandsActive() {
        return prefs.getBoolean(PREF_COMMANDS, true) && hasMic(ctx);
    }

    // ------------------------------------------------------------ speaking

    private void initPhoneTts() {
        phoneTts = new TextToSpeech(ctx, status -> {
            if (status != TextToSpeech.SUCCESS || phoneTts == null) return;
            phoneReady = true;
            phoneTts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            Voice best = null;
            try {
                for (Voice vc : phoneTts.getVoices()) {
                    if ("en-gb-x-gba-local".equals(vc.getName())) best = vc;
                }
            } catch (Exception ignored) {
            }
            if (best != null) phoneTts.setVoice(best);
            else phoneTts.setLanguage(Locale.UK);
            phoneTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { ui.post(() -> phoneFinished(id)); }
                @Override public void onError(String id) { ui.post(() -> phoneFinished(id)); }
            });
        });
    }

    private void phoneFinished(String id) {
        Runnable r = phoneDone.remove(id);
        if (r != null) r.run();
    }

    private boolean quiet;
    private long spokenOkUntil;

    /**
     * Muted (track mode): nothing is said on its own (directions, read-outs, callouts), only
     * answers to what you just asked. Also stops what is being said now.
     */
    public void setQuiet(boolean on) {
        if (quiet == on) return;
        quiet = on;
        if (on) hush();
    }

    public boolean quiet() {
        return quiet;
    }

    private boolean muted(Runnable after) {
        if (!quiet || SystemClock.elapsedRealtime() < spokenOkUntil) return false;
        if (after != null) ui.post(after);
        return true;
    }

    /** Says a line after what is already queued. */
    private void say(String text, boolean cache, Runnable after) {
        if (muted(after)) return;
        String t = speakable(text);
        if (t.isEmpty()) { // nothing but emoji
            if (after != null) ui.post(after);
            return;
        }
        queue.add(new Line(t, cache, after));
        pump();
    }

    /** Says a line before anything else waiting (directions can't wait). */
    private void sayFirst(String text, Runnable after) {
        if (muted(after)) return;
        queue.addFirst(new Line(speakable(text), false, after));
        pump();
    }

    private void pump() {
        if (speaking || queue.isEmpty()) return;
        Line l = queue.poll();
        speaking = true;
        if (ears != null) ears.setPaused(true);
        takeFocus();
        Log.i(TAG, "say: " + Private.text(l.text));
        final boolean[] finished = {false};
        Runnable done = () -> {
            if (finished[0]) return;
            finished[0] = true;
            speaking = false;
            if (l.after != null) l.after.run();
            if (!speaking && queue.isEmpty()) {
                releaseFocus();
                // Let the speaker go quiet before listening again, so Civvy doesn't hear itself.
                ui.postDelayed(() -> {
                    if (!speaking && ears != null) ears.setPaused(false);
                }, 250);
            }
            pump();
        };
        if (piper != null && !piper.failed()) {
            piper.speak(l.text, l.cache, ok -> {
                if (ok) done.run();
                else if (piper.ready()) done.run(); // hushed (or a line it could not make)
                else phoneSay(l.text, done); // voice not loaded yet or failed: the phone's voice
            });
        } else {
            phoneSay(l.text, done);
        }
    }

    private void phoneSay(String text, Runnable done) {
        if (phoneTts == null || !phoneReady) {
            done.run();
            return;
        }
        String id = "l" + (++lineId);
        phoneDone.put(id, done);
        phoneTts.speak(text, TextToSpeech.QUEUE_ADD, null, id);
    }

    /** Stops talking and forgets anything waiting. */
    public void hush() {
        queue.clear();
        if (piper != null) piper.stop();
        if (phoneTts != null) phoneTts.stop();
        for (Runnable r : phoneDone.values()) ui.post(r);
        phoneDone.clear();
        asking = null;
        answerUntil = 0;
    }

    private void tone(int t) {
        if (tones != null) {
            try {
                tones.startTone(t, 120);
            } catch (RuntimeException ignored) {
            }
        }
    }

    // ------------------------------------------------------------ alerts

    /**
     * Something RoadTrack itself wants to say (heat, rain, arrival…): a pop-up on the map and,
     * if the voice is on, a short spoken line. Either may be null.
     */
    public void alert(String spoken, String title, String line, int icon, long holdMs) {
        if (title != null && host != null) host.showNotice(title, line, icon, holdMs);
        if (spoken != null && voiceOn()) say(spoken, true, null);
    }

    // ------------------------------------------------------------ quick replies

    private static final String[][] REPLIES = {
            {"driving", "I'm driving, I'll reply later."},
            {"on my way", "On my way."},
            {"call you", "I'll call you later."},
            {"okay", "Okay."},
            {"ok", "Okay."},
    };
    private Incoming replyTo;
    private String replyText;
    private long replyUntil;

    /** The app's reply button (one that takes typed text), or null. */
    private static Notification.Action replyAction(Notification n) {
        if (n.actions == null) return null;
        for (Notification.Action a : n.actions) {
            RemoteInput[] in = a.getRemoteInputs();
            if (in == null) continue;
            for (RemoteInput r : in) {
                if (r.getAllowFreeFormInput()) return a;
            }
        }
        return null;
    }

    /** "Reply on my way": asks "Send 'On my way.' to Maria?" first, then sends on "yes". */
    private boolean replyCommand(String c) {
        String text = null;
        for (String[] r : REPLIES) {
            if (has(c, r[0])) {
                text = r[1];
                break;
            }
        }
        Incoming m = lastMessage;
        if (m == null) {
            say("No message to reply to.", true, null);
            return true;
        }
        if (m.reply == null) {
            say("Can't reply to that one.", true, null);
            return true;
        }
        if (text == null) {
            say("Say: reply I'm driving, on my way, call you later, or okay.", true, null);
            return true;
        }
        replyTo = m;
        replyText = text;
        say("Reply to " + who(m) + ": " + text + " Send it?", false, () -> {
            replyUntil = SystemClock.elapsedRealtime() + ANSWER_MS;
            if (ears == null) ears = new Ears(ctx, this::onHeard);
            ears.start();
            if (host != null) host.showListening(true);
            final long until = replyUntil;
            ui.postDelayed(() -> {
                if (replyUntil == until) {
                    replyTo = null;
                    replyUntil = 0;
                    endListening();
                }
            }, ANSWER_MS + 50);
        });
        return true;
    }

    private void sendReply(Incoming m, String text) {
        try {
            Notification.Action a = m.reply;
            RemoteInput[] in = a.getRemoteInputs();
            Bundle results = new Bundle();
            for (RemoteInput r : in) results.putCharSequence(r.getResultKey(), text);
            Intent fill = new Intent();
            RemoteInput.addResultsToIntent(in, fill, results);
            a.actionIntent.send(ctx, 0, fill);
            Log.i(TAG, "reply sent: " + Private.text(text));
            say("Sent.", true, null);
        } catch (Exception e) {
            Log.w(TAG, "reply failed", e);
            say("Couldn't send it.", true, null);
        }
    }

    // ------------------------------------------------------------ calls

    private static final long CALL_MS = 20_000L; // time to say "answer" or "decline"
    private PendingIntent callAnswer, callDecline;
    private long callUntil;
    private String callKey;

    /** An incoming call: "Maria is calling." then listens for "answer" or "decline". */
    private void onCall(StatusBarNotification sbn) {
        if (!prefs.getBoolean(PREF_CALLS, true)) return;
        Notification n = sbn.getNotification();
        Bundle x = n.extras;
        // Android 12+ call notifications say if they are ringing (1) or already answered (2).
        int type = x != null ? x.getInt("android.callType", 0) : 0;
        PendingIntent answer = x != null ? x.getParcelable("android.answerIntent") : null;
        PendingIntent decline = x != null ? x.getParcelable("android.declineIntent") : null;
        if (n.actions != null) {
            for (Notification.Action a : n.actions) {
                String t = a.title == null ? "" : a.title.toString().toLowerCase(Locale.ROOT);
                if (answer == null && (t.contains("answer") || t.contains("accept"))) answer = a.actionIntent;
                if (decline == null && (t.contains("decline") || t.contains("reject") || t.contains("dismiss"))) decline = a.actionIntent;
            }
        }
        boolean ringing = type == 1 || (type == 0 && answer != null);
        if (!ringing) return;
        String key = sbn.getKey() + "@" + sbn.getPostTime();
        if (key.equals(callKey)) return; // the same call, updated
        callKey = key;
        CharSequence title = x != null ? x.getCharSequence(Notification.EXTRA_TITLE) : null;
        String who = title != null ? cleanName(title.toString()) : "Someone";
        final PendingIntent ans = answer, dec = decline;
        ui.post(() -> {
            callAnswer = ans;
            callDecline = dec;
            if (host != null) {
                host.showNotice(who, "Calling \u00B7 say answer or decline",
                        com.roadtrack.hud.ui.NoticeView.CALL, CALL_MS);
            }
            hush();
            Runnable listen = () -> {
                callUntil = SystemClock.elapsedRealtime() + CALL_MS;
                if (ears == null) ears = new Ears(ctx, this::onHeard);
                ears.start();
                if (host != null) host.showListening(true);
                final long until = callUntil;
                ui.postDelayed(() -> {
                    if (callUntil == until) endCall();
                }, CALL_MS + 50);
            };
            if (voiceOn()) say(who + " is calling.", false, listen);
            else listen.run();
        });
    }

    private void endCall() {
        callUntil = 0;
        callAnswer = null;
        callDecline = null;
        endListening();
    }

    private boolean callAnswerHeard(String p) {
        PendingIntent pi = null;
        if (has(p, "answer", "pick up", "accept")) pi = callAnswer;
        else if (has(p, "decline", "reject", "ignore", "hang up")) pi = callDecline;
        else return false;
        Log.i(TAG, "call: " + (has(p, "answer", "pick up", "accept") ? "answer" : "decline"));
        try {
            if (pi != null) pi.send();
        } catch (PendingIntent.CanceledException ignored) {
        }
        endCall();
        if (host != null) host.showNotice("", "", com.roadtrack.hud.ui.NoticeView.CALL, 1);
        return true;
    }

    private Notification.Action testReply;

    private Notification.Action testReplyAction() {
        if (testReply != null) return testReply;
        String act = ctx.getPackageName() + ".TEST_REPLY";
        android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                Bundle b = RemoteInput.getResultsFromIntent(i);
                Log.i(TAG, "test reply received: " + (b != null ? b.getCharSequence("text") : null));
            }
        };
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(r, new android.content.IntentFilter(act), Context.RECEIVER_NOT_EXPORTED);
        } else {
            ctx.registerReceiver(r, new android.content.IntentFilter(act));
        }
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 9, new Intent(act).setPackage(ctx.getPackageName()),
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        testReply = new Notification.Action.Builder(null, "Reply", pi)
                .addRemoteInput(new RemoteInput.Builder("text").setLabel("Reply").build()).build();
        return testReply;
    }

    /** Debug: pretend a call came in (with no real buttons to press). */
    public void testCall(String who) {
        callKey = null;
        ui.post(() -> {
            if (host != null) host.showNotice(who, "Calling \u00B7 say answer or decline", com.roadtrack.hud.ui.NoticeView.CALL, CALL_MS);
            say(who + " is calling.", false, () -> {
                callUntil = SystemClock.elapsedRealtime() + CALL_MS;
                if (ears == null) ears = new Ears(ctx, this::onHeard);
                ears.start();
            });
        });
    }

    // ------------------------------------------------------------ public actions

    /** Sidebar "Test": a pretend message, said with the current settings. */
    public void testMessage(String sender, String text) {
        Incoming m = new Incoming();
        m.app = sender.contains("@") ? "Gmail" : "Messenger";
        m.sender = cleanName(sender);
        m.text = text;
        if ((ctx.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            m.reply = testReplyAction(); // debug: a pretend "Reply" button that only logs
        }
        announce(m);
    }

    /** Debug: a group chat message, through the same path as a real one (bundling, busy-group rule). */
    public void testGroupMessage(String group, String sender, String text) {
        Incoming m = new Incoming();
        m.app = "Messenger";
        m.group = group;
        m.sender = cleanName(sender);
        m.text = text;
        m.when = System.currentTimeMillis();
        bundle(m);
    }

    /** A sample line in the chosen voice (after picking a voice). */
    public void preview() {
        hush();
        say("In 300 metres, turn left onto Summit Avenue.", true, null);
    }

    /** Spoken turn, if directions are on. */
    public void sayTurn(String text) {
        if (!voiceOn() || !prefs.getBoolean(PREF_DIRECTIONS, true)) return;
        sayFirst(text, null);
    }

    /** Debug: act as if this was heard. */
    public void simulateHeard(String phrase) {
        simulating = true;
        Log.i(TAG, "heard (test): " + phrase + (speaking ? " [busy speaking, " + queue.size() + " waiting]" : ""));
        try {
            onHeard(phrase);
        } finally {
            simulating = false;
        }
    }

    // ------------------------------------------------------------ notifications in

    /** Called by {@link CivvyListener} for every notification the phone posts. */
    void onNotification(StatusBarNotification sbn) {
        try {
            if (Notification.CATEGORY_CALL.equals(sbn.getNotification().category)) {
                onCall(sbn);
                return;
            }
            Incoming m = parse(sbn, true);
            if (m != null) ui.post(() -> bundle(m));
        } catch (Exception e) {
            Log.w(TAG, "could not read notification", e);
        }
    }

    /** A chat message or email from this notification, or null. {@code fresh}: a new one (skip repeats). */
    private Incoming parse(StatusBarNotification sbn, boolean fresh) {
        if (!isOn() || sbn.isOngoing()) return null;
        String appLabel = null;
        for (String[] a : APPS) {
            for (int i = 2; i < a.length; i++) {
                if (a[i].equals(sbn.getPackageName())) {
                    if (!appOn(prefs, a[0])) return null;
                    appLabel = a[1];
                }
            }
        }
        if (appLabel == null) return null;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return null; // the "3 new messages" bundle
        Bundle x = n.extras;
        if (x == null) return null;

        String sender = null, text = null;
        // Chat apps put the conversation in "messages"; the last one is the new message.
        Parcelable[] msgs = x.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (msgs != null && msgs.length > 0 && msgs[msgs.length - 1] instanceof Bundle) {
            Bundle last = (Bundle) msgs[msgs.length - 1];
            if (fromMe(x, last)) {
                if (fresh) Log.i(TAG, appLabel + ": skipped your own reply");
                return null;
            }
            CharSequence t = last.getCharSequence("text");
            if (t != null) text = t.toString();
            Object person = last.get("sender_person");
            if (person instanceof android.app.Person && ((android.app.Person) person).getName() != null) {
                sender = ((android.app.Person) person).getName().toString();
            } else if (last.getCharSequence("sender") != null) {
                sender = last.getCharSequence("sender").toString();
            }
        }
        CharSequence title = x.getCharSequence(Notification.EXTRA_TITLE);
        if (sender == null && title != null) sender = title.toString();
        if (text == null) {
            CharSequence t = x.getCharSequence(Notification.EXTRA_TEXT);
            if (t != null) text = t.toString();
        }
        if ("Gmail".equals(appLabel)) {
            // Gmail: title is the sender, text is the subject, big text is subject + first lines.
            CharSequence big = x.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (big != null && (text == null || big.length() > text.length())) text = big.toString();
        }
        if (sender == null || text == null || text.trim().isEmpty()) return null;

        Incoming m = new Incoming();
        m.app = appLabel;
        CharSequence conv = x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
        boolean group = x.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false);
        if (group && conv != null) m.group = conv.toString();
        m.sender = cleanName(sender);
        m.text = text;
        m.when = sbn.getPostTime();
        m.reply = replyAction(n);
        if (!allowed(m.sender)) return null;
        if (!fresh) return m;

        // Ignore repeats: apps post the same message again when the chat updates.
        String key = m.sender + "|" + m.text;
        long now = System.currentTimeMillis();
        synchronized (seen) {
            Long when = seen.get(key);
            if (when != null && now - when < DEDUP_MS) return null;
            if (seen.size() > 300) seen.clear();
            seen.put(key, now);
        }
        return m;
    }

    /** True when the newest message in the chat is one you sent (e.g. a reply typed in a chat head). */
    private static boolean fromMe(Bundle x, Bundle last) {
        Object person = last.get("sender_person");
        CharSequence name = person instanceof android.app.Person ? ((android.app.Person) person).getName() : null;
        if (name == null) name = last.getCharSequence("sender");
        if (name == null) return true; // Android's MessagingStyle: no sender means "you"
        Object me = x.get(Notification.EXTRA_MESSAGING_PERSON);
        CharSequence myName = me instanceof android.app.Person ? ((android.app.Person) me).getName()
                : x.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME);
        if (person instanceof android.app.Person && me instanceof android.app.Person) {
            String a = ((android.app.Person) person).getKey(), b = ((android.app.Person) me).getKey();
            if (a != null && a.equals(b)) return true;
        }
        return myName != null && myName.toString().trim().equalsIgnoreCase(name.toString().trim());
    }

    private static String cleanName(String s) {
        s = s.trim();
        // A bare address ("maria.santos@example.com") is said as "maria santos".
        if (s.matches("\\S+@\\S+")) s = s.substring(0, s.indexOf('@')).replaceAll("[._+-]+", " ").trim();
        int colon = s.indexOf(':');
        if (colon > 0 && colon < s.length() - 1) s = s.substring(0, colon).trim();
        s = s.replaceAll("\\s*\\(\\d+.*\\)$", ""); // "Maria (2 messages)" -> "Maria"
        return s;
    }

    private boolean allowed(String sender) {
        String list = prefs.getString(PREF_PEOPLE, "").trim();
        if (list.isEmpty()) return true;
        String s = sender.toLowerCase(Locale.ROOT);
        for (String p : list.split(",")) {
            String q = p.trim().toLowerCase(Locale.ROOT);
            if (!q.isEmpty() && s.contains(q)) return true;
        }
        return false;
    }

    /** Messages from the same person arriving together are announced once ("Three messages"). */
    private void bundle(Incoming m) {
        if (m.group != null) {
            Long last = groupSaid.get(m.group);
            long now = System.currentTimeMillis();
            if (last != null && now - last < GROUP_QUIET_MS) {
                // Busy group: still show it on the HUD, just don't speak it again for a while.
                Log.i(TAG, "group message: shown, not spoken (busy group)");
                lastMessage = m;
                remember(m);
                popUp(m, false);
                return;
            }
            groupSaid.put(m.group, now);
        }
        String key = m.group != null ? "g:" + m.group : "p:" + m.sender;
        Incoming w = waiting.get(key);
        if (w != null) {
            w.count++;
            w.text = w.text + "\n" + m.text;
            return;
        }
        waiting.put(key, m);
        ui.postDelayed(() -> {
            Incoming done = waiting.remove(key);
            if (done != null) announce(done);
        }, BUNDLE_MS);
    }

    // ------------------------------------------------------------ what Civvy says

    private void announce(Incoming m) {
        lastMessage = m; // "Hey Civvy, read the notification" works even if it wasn't announced
        remember(m);
        int privacy = prefs.getInt(PREF_PRIVACY, PRIVACY_HINT);
        String who = m.group != null ? m.group : m.sender;
        String words = privacy == PRIVACY_READ ? readable(m.text) : "";
        popUp(m, !words.isEmpty());
        if (!voiceOn()) return;
        if (!words.isEmpty()) {
            // Read it straight away: "Maria, on Messenger: are you on your way?"
            // In a group, who wrote it too: "Family, on Messenger. Maria: dinner's ready."
            String lead = m.group != null ? who + ", on " + m.app + ". " + m.sender + ": " : who + ", on " + m.app + ": ";
            if (m.count > 1) lead = who + ", on " + m.app + ". " + numberWord(m.count) + " messages. The last one: ";
            say(lead + words, false, null);
            return;
        }
        String head = who + ", on " + m.app + ".";
        if (privacy == PRIVACY_ASK && hasMic(ctx)) {
            say(head + " Read it?", false, () -> expectAnswer(m));
            return;
        }
        String tail = m.count > 1 ? " " + numberWord(m.count) + " messages." : "";
        if (privacy != PRIVACY_SENDER && m.group == null) {
            String h = hint(m);
            if (h != null) tail = " " + h;
        }
        say(head + tail, false, null);
    }

    private void expectAnswer(Incoming m) {
        asking = m;
        answerUntil = SystemClock.elapsedRealtime() + ANSWER_MS;
        if (ears == null) ears = new Ears(ctx, this::onHeard);
        ears.start();
        if (host != null) host.showListening(true);
        ui.postDelayed(() -> {
            if (asking == m && SystemClock.elapsedRealtime() >= answerUntil) {
                asking = null; // no answer: leave it ("Hey Civvy, read it" still works)
                endListening();
            }
        }, ANSWER_MS + 50);
    }

    private void endListening() {
        if (host != null) host.showListening(false);
        if (!commandsActive() && ears != null) ears.stop();
    }

    private static final Pattern URGENT = Pattern.compile(
            "\\b(urgent|asap|emergency|important|call me|pls call|please call|answer|now na|tawag|importante|sagot)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern QUESTION_START = Pattern.compile(
            "^(where|when|what|who|why|how|are you|r u|can you|could you|will you|did you|is it|do you|nasaan|saan|kailan|ano|sino|bakit|paano|pwede|puwede|asan)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TIME = Pattern.compile(
            "\\b(\\d{1,2}(:\\d{2})?\\s?(am|pm)|tonight|tomorrow|later|mamaya|bukas|mamayang)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LOCATION = Pattern.compile(
            "(maps\\.google|goo\\.gl/maps|maps\\.app|📍|shared a location|sent a location|live location)",
            Pattern.CASE_INSENSITIVE);

    /** What kind of message it is, without its words; null when there is nothing useful to say. */
    private static String hint(Incoming m) {
        String t = m.text.trim();
        String low = t.toLowerCase(Locale.ROOT);
        String many = m.count > 1 ? numberWord(m.count) + " messages. " : "";
        if (low.contains("photo") || low.contains("📷") || low.contains("image") || low.contains("sent an attachment")) {
            return many + (m.count > 1 ? "Photos." : "A photo.");
        }
        if (low.contains("voice message") || low.contains("audio") || low.contains("🎤")) return many + "A voice message.";
        if (low.contains("video") || low.contains("🎥")) return many + "A video.";
        if (low.contains("sticker") || low.contains("gif")) return many + "A sticker.";
        if (LOCATION.matcher(t).find()) return many + "A location.";
        if (URGENT.matcher(t).find() || t.contains("!!")) return many + "Urgent.";
        if (low.contains("http://") || low.contains("https://") || low.contains("www.")) return many + "A link.";
        boolean question = t.contains("?");
        for (String line : t.split("\n")) {
            if (QUESTION_START.matcher(line.trim()).find()) question = true;
        }
        if (question) return many + "A question.";
        if (TIME.matcher(t).find()) return many + "About plans.";
        return m.count > 1 ? numberWord(m.count) + " messages." : null;
    }

    private static String numberWord(int n) {
        String[] w = {"No", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten"};
        return n < w.length ? w[n] : "Several";
    }

    /** Emoji, symbols and smileys like :) or <3 are never spoken: in names, group names or text. */
    private static final java.util.regex.Pattern EMOJI = java.util.regex.Pattern.compile(
            "[\\p{So}\\p{Cs}\\p{Co}\\p{Cn}\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}"
                    + "\\x{FE00}-\\x{FE0F}\\x{200D}\\x{20E3}\\x{E0020}-\\x{E007F}\\x{3030}\\x{303D}\\x{3297}\\x{3299}]");
    private static final java.util.regex.Pattern SMILEY = java.util.regex.Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:[:;=][-'^o]?[)(\\]\\[DPpOo3*|/\\\\@$]+|<3+|</3|\\^_*\\^|T_T|-_-|xD+|XD+)(?![\\p{L}\\p{N}])");

    static String speakable(String s) {
        if (s == null) return "";
        String t = EMOJI.matcher(s).replaceAll(" ");
        t = SMILEY.matcher(t).replaceAll(" ");
        t = t.replaceAll("\\s+([,.!?:])", "$1").replaceAll("([,:])\\s*([,.:])", "$2")
                .replaceAll("^[\\s,.:]+", "").replaceAll("\\s+", " ").trim();
        return t;
    }

    /** The words, cleaned up for speaking: links and emoji left out, kept short. */
    private static String readable(String text) {
        String t = text.replaceAll("https?://\\S+|www\\.\\S+", "a link");
        t = t.replaceAll("[\\p{So}\\p{Cn}\\x{1F000}-\\x{1FFFF}\\x{FE0F}\\x{200D}]", " ");
        t = t.replace('\n', '.').replaceAll("\\s+", " ").replaceAll("\\.{2,}", ".").trim();
        if (t.length() > 240) t = t.substring(0, 240).replaceAll("\\s\\S*$", "") + ", and so on";
        return t;
    }

    private void read(Incoming m) {
        read(m, null);
    }

    private void read(Incoming m, Runnable after) {
        lastMessage = m; // "reply …" goes to the message just read
        popUp(m, true);
        say(m.sender + ": " + readable(m.text), false, after);
    }

    /**
     * The message pop-up on the HUD. On arrival: who and the app (plus the hint, unless the
     * privacy setting is "sender only"). While Civvy reads it: the words, held a bit longer.
     */
    private void popUp(Incoming m, boolean words) {
        if (host == null || !prefs.getBoolean(PREF_POPUP, true)) return;
        boolean mail = "Gmail".equals(m.app);
        String text;
        long hold;
        if (words) {
            text = readable(m.text);
            hold = 4_000L + 65L * Math.min(text.length(), 240);
        } else {
            text = m.app;
            int privacy = prefs.getInt(PREF_PRIVACY, PRIVACY_HINT);
            if (privacy != PRIVACY_SENDER) {
                String h = m.group == null ? hint(m) : (m.count > 1 ? numberWord(m.count) + " messages." : null);
                if (h != null) text += " · " + h.replaceAll("\\.$", "");
            }
            hold = 8_000L;
        }
        host.showNotice(who(m), text, mail ? com.roadtrack.hud.ui.NoticeView.MAIL : com.roadtrack.hud.ui.NoticeView.CHAT, hold);
    }

    // ------------------------------------------------------------ "read notifications"

    /** One entry per conversation: a person (or group) on an app. */
    private static String convo(Incoming m) {
        return m.app + "|" + (m.group != null ? m.group : m.sender);
    }

    private void remember(Incoming m) {
        String k = convo(m);
        history.removeIf(h -> convo(h).equals(k));
        history.addFirst(m);
        while (history.size() > HISTORY_MAX) history.removeLast();
    }

    /**
     * Recent messages, newest first: the ones Civvy saw while RoadTrack was open, plus any still
     * in the phone's notification shade from before.
     */
    private List<Incoming> recent() {
        Map<String, Incoming> byConvo = new LinkedHashMap<>();
        long cutoff = System.currentTimeMillis() - HISTORY_MS;
        for (Incoming m : history) {
            if (m.when >= cutoff) byConvo.put(convo(m), m);
        }
        for (StatusBarNotification s : CivvyListener.active()) {
            Incoming m = null;
            try {
                m = parse(s, false);
            } catch (Exception ignored) {
            }
            if (m != null && !byConvo.containsKey(convo(m))) byConvo.put(convo(m), m);
        }
        List<Incoming> l = new ArrayList<>(byConvo.values());
        l.sort((a, b) -> Long.compare(b.when, a.when));
        return l.size() > LIST_MAX ? new ArrayList<>(l.subList(0, LIST_MAX)) : l;
    }

    private static String who(Incoming m) {
        return m.group != null ? m.group : m.sender;
    }

    /** "Three messages. One, Maria on Messenger. Two, … Which one?" then waits for a number. */
    private void listNotifications() {
        List<Incoming> l = recent();
        if (l.isEmpty()) {
            say("No messages.", true, null);
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (l.size() == 1) {
            sb.append("One message. ").append(who(l.get(0))).append(", on ").append(l.get(0).app).append(". Read it?");
        } else {
            sb.append(numberWord(l.size())).append(" messages. ");
            for (int i = 0; i < l.size(); i++) {
                sb.append(numberWord(i + 1)).append(", ").append(who(l.get(i))).append(" on ").append(l.get(i).app).append(". ");
            }
            sb.append("Which one?");
        }
        choices = l;
        lastChosen = -1;
        say(sb.toString(), false, this::openChoosing);
    }

    private void readAll(List<Incoming> l) {
        if (l.isEmpty()) {
            say("No messages.", true, null);
            return;
        }
        for (Incoming m : l) read(m);
    }

    private void openChoosing() {
        if (choices == null) return;
        chooseUntil = SystemClock.elapsedRealtime() + ANSWER_MS;
        final long until = chooseUntil;
        if (ears == null) ears = new Ears(ctx, this::onHeard);
        ears.start();
        if (host != null) host.showListening(true);
        ui.postDelayed(() -> {
            if (chooseUntil == until) closeChoosing();
        }, ANSWER_MS + 50);
    }

    private void closeChoosing() {
        choices = null;
        chooseUntil = 0;
        endListening();
    }

    private static final String[][] NUMBERS = {
            {"one", "first", "newest", "latest"}, {"two", "second"}, {"three", "third"},
            {"four", "fourth"}, {"five", "fifth"}, {"six", "sixth"},
    };

    /** An answer to "Which one?": a number, "next", "all" or "stop". False if it wasn't one. */
    private boolean choose(String phrase) {
        if (choices == null) return false;
        String p = " " + phrase + " ";
        // A real command ("activate all", "map mode") is not an answer.
        if (has(p, "activate", "mode", "show", "disable", "enable", "hide", "volume", "song")) return false;
        if (has(p, "no", "skip", "cancel", "stop", "done", "never mind", "thank", "thanks")) {
            closeChoosing();
            tone(ToneGenerator.TONE_PROP_ACK);
            return true;
        }
        if (has(p, "all", "both", "everything")) {
            List<Incoming> l = choices;
            closeChoosing();
            readAll(l);
            return true;
        }
        int idx = -1;
        if (has(p, "next")) idx = lastChosen + 1;
        else if (has(p, "last")) idx = choices.size() - 1;
        else if (choices.size() == 1 && YES.matcher(phrase).find()) idx = 0;
        else {
            for (int i = 0; i < NUMBERS.length && idx < 0; i++) {
                if (has(p, NUMBERS[i])) idx = i;
            }
        }
        if (idx < 0) return false;
        if (idx >= choices.size()) {
            chooseUntil = 0;
            String only = numberWord(choices.size()).toLowerCase(Locale.ROOT);
            say("Only " + only + ".", true, this::openChoosing);
            return true;
        }
        lastChosen = idx;
        chooseUntil = 0; // the window opens again after reading
        if (host != null) host.showListening(false);
        Incoming m = choices.get(idx);
        boolean more = idx < choices.size() - 1;
        read(m, more ? this::openChoosing : this::closeChoosing);
        return true;
    }

    // ------------------------------------------------------------ hearing

    private static final Pattern YES = Pattern.compile("\\b(read|yes|sure|okay|ok|go)\\b");
    private static final Pattern NO = Pattern.compile("\\b(skip|no|later|never|cancel|stop)\\b");

    private void onHeard(String phrase) {
        long now = SystemClock.elapsedRealtime();
        String p = " " + phrase + " ";

        // Answer to "Read it?" (no name needed).
        if (asking != null && now < answerUntil) {
            Incoming m = asking;
            if (NO.matcher(phrase).find()) {
                asking = null;
                answerUntil = 0;
                endListening();
                tone(ToneGenerator.TONE_PROP_ACK);
                return;
            }
            if (YES.matcher(phrase).find()) {
                asking = null;
                answerUntil = 0;
                endListening();
                read(m);
                return;
            }
        }
        // A ringing call: "answer" or "decline" (no name needed).
        if (now < callUntil && callAnswerHeard(" " + phrase + " ")) return;
        // "Send 'On my way.' to Maria?": yes or no (no name needed).
        if (replyTo != null && now < replyUntil) {
            if (NO.matcher(phrase).find()) {
                replyTo = null;
                replyUntil = 0;
                endListening();
                tone(ToneGenerator.TONE_PROP_ACK);
                return;
            }
            if (YES.matcher(phrase).find() || phrase.contains("send")) {
                Incoming m = replyTo;
                replyTo = null;
                replyUntil = 0;
                endListening();
                sendReply(m, replyText);
                return;
            }
        }
        // Answer to "Which one?" (no name needed).
        if (choices != null && now < chooseUntil && choose(phrase)) return;
        if (!commandsActive() && !simulating) return;

        // "Hey Civvy …", "Civvy …", or anything right after "Hey Civvy".
        String rest = null;
        for (String n : Ears.NAME) {
            int i = p.indexOf(" " + n + " ");
            if (i >= 0) {
                String before = p.substring(0, i).trim();
                // "hey" sometimes comes through as "e" or "a".
                if (before.isEmpty() || before.matches("hey|ok|okay|e|a|the")) {
                    rest = p.substring(i + n.length() + 2).trim();
                    break;
                }
            }
        }
        if (rest == null && now < armedUntil) rest = phrase.trim();
        if (rest == null) return;

        if (rest.isEmpty()) {
            armedUntil = now + ARMED_MS;
            tone(ToneGenerator.TONE_PROP_BEEP);
            if (host != null) host.showListening(true);
            ui.postDelayed(() -> {
                if (SystemClock.elapsedRealtime() >= armedUntil && asking == null && host != null) {
                    host.showListening(false);
                }
            }, ARMED_MS + 50);
            return;
        }
        armedUntil = 0;
        if (asking == null && host != null) host.showListening(false);
        if (!command(" " + rest + " ")) tone(ToneGenerator.TONE_PROP_NACK);
    }

    /** Runs a command; false if it wasn't understood. */
    private boolean command(String c) {
        spokenOkUntil = SystemClock.elapsedRealtime() + 20_000; // answers to you speak even when muted
        if (has(c, "thank", "thanks", "cancel", "never mind")) return true;
        if (has(c, "unmute", "un mute", "sound on", "voice on")) return track("unmute");
        if (has(c, "mute")) return track("mute");
        // Track mode (before music, where "track" means a song).
        if (has(c, "i understand", "understood")) return track("accept");
        // Timing by hand, before "lap timer" below turns track mode on or off.
        if (has(c, "start lap", "start the lap", "start timer", "start the timer", "start run")) return track("lapstart");
        if (has(c, "next lap", "new lap")) return track("lapnext");
        if (has(c, "stop lap", "stop the lap", "end lap", "end the lap", "stop timer", "stop the timer",
                "finish lap", "end run", "stop run")) return track("lapstop");
        if (has(c, "cancel lap", "discard lap", "cancel the lap")) return track("lapcancel");
        if (has(c, "start line", "set start", "mark start", "set the start")) return track("start");
        if (has(c, "finish line", "set finish", "mark finish", "set the finish")) return track("finish");
        if (has(c, "track mode", "lap mode", "lap timer", "race mode")) {
            return track(has(c, "off", "stop", "exit", "end", "close", "disable") ? "off" : "on");
        }
        if (has(c, "exit track", "stop track", "end track", "close track", "track off")) return track("off");
        if (has(c, "reset laps", "clear laps", "new session")) return track("reset");
        if (has(c, "best lap", "fastest lap", "lap time", "last lap", "my best")) return track("best");
        if (has(c, "edit track", "edit the track", "track editor", "draw track", "draw a track", "edit sectors"))
            return track("edit");
        if (has(c, "clear sectors", "remove sectors", "delete sectors", "clear points", "delete points")) return track("clearpoints");
        if (has(c, "add sector", "set sector", "mark sector", "new sector", "next sector", "sector here",
                "add point", "mark point", "point here")) return track("point");
        if (has(c, "reply", "send")) return replyCommand(c);
        if (has(c, "go home", "take me home", "home")) return place("home");
        if (has(c, "go to work", "take me to work", "work")) return place("work");
        if (has(c, "quiet", "silence")) {
            hush();
            tone(ToneGenerator.TONE_PROP_ACK);
            return true;
        }
        // Whether new messages are read out in full ("read messages out loud") or not.
        if (has(c, "stop reading", "don't read", "dont read", "do not read", "just say who", "stop reading messages")) {
            return setPrivacy(PRIVACY_HINT, "Okay, I'll just say who it's from.");
        }
        if (has(c, "out loud", "aloud", "always read", "read full", "read the whole", "read whole")) {
            return setPrivacy(PRIVACY_READ, "Okay, I'll read new messages out loud.");
        }
        // Several: "read notifications", "any messages", "read all notifications".
        if (has(c, "notifications", "messages")) {
            if (has(c, "all")) readAll(recent());
            else listNotifications();
            return true;
        }
        if (has(c, "read", "repeat", "notification", "message", "texted")) {
            if (lastMessage != null) read(lastMessage);
            else say("No messages.", true, null);
            return true;
        }
        // "Preset one / two / three" (also "first preset", "preset 2").
        if (has(c, "preset")) {
            if (has(c, "one", "first", "1")) return preset("slot1");
            if (has(c, "two", "second", "2")) return preset("slot2");
            if (has(c, "three", "third", "3")) return preset("slot3");
        }
        // Presets: "focus mode", "map mode", "speed mode", "my preset", "all".
        if (has(c, "focus", "focused")) return preset("focus");
        if (has(c, "my preset", "my layout", "layout", "mine")) return preset("mine");
        if (has(c, "map mode", "map only")) return preset("map");
        if (has(c, "speed mode", "speed only", "speedometer mode", "speedometer only")) return preset("speed");
        if (has(c, "all", "everything")) return preset("all");
        // Boxes: "disable time", "hide the map", "enable charge and eta".
        Boolean on = has(c, "disable", "hide", "remove", "turn off", "close", "deactivate", "off") ? Boolean.FALSE
                : has(c, "enable", "show", "activate", "turn on", "open", "add", "on") ? Boolean.TRUE : null;
        if (on != null) {
            boolean any = false;
            for (String[] b : BOXES) {
                for (int i = 1; i < b.length; i++) {
                    if (has(c, b[i])) {
                        if (host != null) host.setBox(b[0], on);
                        any = true;
                        break;
                    }
                }
            }
            if (any) {
                tone(ToneGenerator.TONE_PROP_ACK);
                return true;
            }
        }
        if (has(c, "speed", "speedometer")) return preset("speed");
        if (has(c, "volume up", "louder")) return volume(AudioManager.ADJUST_RAISE);
        if (has(c, "volume down", "quieter", "softer")) return volume(AudioManager.ADJUST_LOWER);
        if (has(c, "next", "skip")) return media(KeyEvent.KEYCODE_MEDIA_NEXT);
        if (has(c, "previous", "last song", "go back", "back")) return media(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        if (has(c, "spotify")) return spotify();
        if (has(c, "pause", "stop")) return media(KeyEvent.KEYCODE_MEDIA_PAUSE);
        if (has(c, "play", "resume", "music")) return media(KeyEvent.KEYCODE_MEDIA_PLAY);
        if (has(c, "how long", "how far", "eta", "e t a", "arrival", "time left")) {
            String e = host != null ? host.etaPhrase() : null;
            say(e != null ? e : "No route.", e == null, null);
            return true;
        }
        if (has(c, "time")) {
            boolean h24 = DateFormat.is24HourFormat(ctx);
            say(new SimpleDateFormat(h24 ? "H:mm" : "h:mm a", Locale.US).format(new Date()) + ".", false, null);
            return true;
        }
        return false;
    }

    /** HUD boxes and the words for them. */
    private static final String[][] BOXES = {
            {"clock", "time", "clock"},
            {"speed", "speed", "speedometer"},
            {"battery", "charge", "charging", "battery"},
            {"eta", "eta", "e t a", "e t", "t a", "t hey", "arrival", "time left"},
            {"map", "map"},
            {"status", "status"},
    };

    /** True if the padded phrase contains any of these whole words / word groups. */
    private static boolean has(String c, String... words) {
        for (String w : words) {
            if (c.contains(" " + w + " ")) return true;
        }
        return false;
    }

    private boolean place(String which) {
        if (host == null || !host.goTo(which)) say("No " + which + " saved.", true, null);
        else tone(ToneGenerator.TONE_PROP_ACK);
        return true;
    }

    private boolean preset(String p) {
        if (host != null) host.applyPreset(p);
        tone(ToneGenerator.TONE_PROP_ACK);
        return true;
    }

    private boolean setPrivacy(int level, String reply) {
        prefs.edit().putInt(PREF_PRIVACY, level).apply();
        if (host != null) host.civvyChanged();
        tone(ToneGenerator.TONE_PROP_ACK);
        say(reply, false, null);
        return true;
    }

    private boolean track(String action) {
        String r = host == null ? null : host.track(action);
        tone(ToneGenerator.TONE_PROP_ACK);
        if (r != null) say(r, false, null);
        return true;
    }

    /** Track mode: lap time and gap after each lap. */
    public void sayLap(String text) {
        if (!voiceOn()) return;
        sayFirst(text, null);
    }

    /** "Play Spotify": resumes what Spotify played last. */
    private boolean spotify() {
        tone(ToneGenerator.TONE_PROP_ACK);
        Class<?> hud;
        try {
            hud = Class.forName("com.roadtrack.hud.MainActivity");
        } catch (ClassNotFoundException e) {
            return false;
        }
        com.roadtrack.hud.media.Spotify.play(ctx, hud, (installed, playing) -> {
            if (!installed) say("Spotify isn't installed.", true, null);
            else if (!playing) say("Couldn't start Spotify.", true, null);
            Log.i(TAG, "spotify: " + (playing ? "playing" : "not playing"));
        });
        return true;
    }

    private boolean media(int key) {
        long t = SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, key, 0));
        audio.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, key, 0));
        tone(ToneGenerator.TONE_PROP_ACK);
        return true;
    }

    private boolean volume(int dir) {
        for (int i = 0; i < 2; i++) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0);
        tone(ToneGenerator.TONE_PROP_ACK);
        return true;
    }

    // ------------------------------------------------------------ music dips

    private void takeFocus() {
        if (focus != null) return;
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .build();
        audio.requestAudioFocus(focus);
    }

    private void releaseFocus() {
        if (focus == null) return;
        audio.abandonAudioFocusRequest(focus);
        focus = null;
    }

    /** For the log while testing. */
    public String describeVoice() {
        return piper != null ? piper.name() + (piper.failed() ? " (failed)" : "") : "phone";
    }
}
