package com.roadtrack.hud.civvy;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An offline Piper voice (Alba or Cori, bundled in the app) run with sherpa-onnx.
 * Lines are made on a background thread and played through the navigation audio stream,
 * so they come out of car Bluetooth like directions do. Short fixed lines are cached.
 */
final class PiperVoice {

    interface Done {
        void done(boolean ok);
    }

    private static final String TAG = "Civvy";

    private final Context ctx;
    private final String name;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile OfflineTts tts;
    private volatile boolean failed;
    private volatile int generation; // bumps on stop(): anything older is dropped
    private AudioTrack track;
    private final Map<String, float[]> cache = new LinkedHashMap<String, float[]>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> e) {
            return size() > 40;
        }
    };

    PiperVoice(Context ctx, String name) {
        this.ctx = ctx.getApplicationContext();
        this.name = name;
        worker.execute(this::load);
    }

    String name() {
        return name;
    }

    boolean failed() {
        return failed;
    }

    boolean ready() {
        return tts != null;
    }

    private void load() {
        try {
            long t = System.currentTimeMillis();
            File espeak = Assets.unpack(ctx, "voices/espeak-ng-data");
            OfflineTtsConfig config = new OfflineTtsConfig();
            OfflineTtsModelConfig model = config.getModel();
            OfflineTtsVitsModelConfig vits = model.getVits();
            vits.setModel("voices/" + name + "/model.onnx");
            vits.setTokens("voices/" + name + "/tokens.txt");
            vits.setDataDir(espeak.getAbsolutePath());
            model.setNumThreads(2);
            tts = new OfflineTts(ctx.getAssets(), config);
            Log.i(TAG, "voice " + name + " ready in " + (System.currentTimeMillis() - t) + " ms");
        } catch (Throwable e) {
            failed = true;
            Log.e(TAG, "voice " + name + " failed to load", e);
        }
    }

    /** Says the line; {@code done} runs on the main thread when it has finished (or failed). */
    void speak(String text, boolean cacheIt, Done done) {
        final int gen = generation;
        worker.execute(() -> {
            boolean ok = false;
            try {
                if (tts == null || gen != generation) throw new IllegalStateException("not ready");
                float[] pcm;
                synchronized (cache) {
                    pcm = cache.get(text);
                }
                if (pcm == null) {
                    long t = System.currentTimeMillis();
                    pcm = make(text);
                    Log.i(TAG, "made " + Private.text(text) + " in " + (System.currentTimeMillis() - t) + " ms ("
                            + (pcm.length * 1000L / Math.max(1, tts.sampleRate())) + " ms of speech)");
                    if (cacheIt) synchronized (cache) {
                        cache.put(text, pcm);
                    }
                }
                if (gen == generation) ok = play(pcm, tts.sampleRate(), gen);
            } catch (Throwable e) {
                Log.w(TAG, "could not say " + Private.text(text), e);
            }
            final boolean result = ok;
            ui.post(() -> done.done(result));
        });
    }

    /** Makes a line ahead of time so it starts instantly later. */
    void warm(String text) {
        worker.execute(() -> {
            try {
                if (tts == null) return;
                synchronized (cache) {
                    if (cache.containsKey(text)) return;
                }
                float[] pcm = make(text);
                synchronized (cache) {
                    cache.put(text, pcm);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * Cori races through a line in one breath ("rapping"), so lines are spoken phrase by
     * phrase with real pauses: a short one after a comma, a longer one after a sentence or a
     * colon. Cori is also slowed down a little; Alba keeps her normal pace.
     */
    private float[] make(String text) {
        OfflineTts t = tts;
        float speed = "cori".equals(name) ? 0.86f : 1.0f;
        int rate = t.sampleRate();
        java.util.List<float[]> parts = new java.util.ArrayList<>();
        java.util.regex.Matcher m = PHRASE.matcher(text);
        while (m.find()) {
            String phrase = m.group(1).trim();
            String end = m.group(2);
            if (phrase.isEmpty() || !phrase.matches(".*[\\p{L}\\p{N}].*")) continue;
            parts.add(trim(t.generate(phrase + (end.isEmpty() ? "" : end.substring(0, 1)), 0, speed).getSamples()));
            int gapMs = end.isEmpty() ? 0 : end.startsWith(",") || end.startsWith(";") ? 230 : 420;
            parts.add(new float[rate * gapMs / 1000]);
        }
        if (parts.isEmpty()) return louder(t.generate(text, 0, speed).getSamples());
        int n = 0;
        for (float[] a : parts) n += a.length;
        float[] all = new float[n];
        int at = 0;
        for (float[] a : parts) {
            System.arraycopy(a, 0, all, at, a.length);
            at += a.length;
        }
        return louder(all);
    }

    /** A phrase and the punctuation that ends it (or nothing at the end of the line). */
    private static final java.util.regex.Pattern PHRASE =
            java.util.regex.Pattern.compile("([^,.;:!?]+(?:[.,:](?=\\d)[^,.;:!?]*)*)([,.;:!?]+|$)");

    /** Cuts the silence Piper leaves before and after a phrase, so the pauses are even. */
    private static float[] trim(float[] pcm) {
        int a = 0, b = pcm.length;
        while (a < b && Math.abs(pcm[a]) < 0.004f) a++;
        while (b > a && Math.abs(pcm[b - 1]) < 0.004f) b--;
        a = Math.max(0, a - 200);
        b = Math.min(pcm.length, b + 400);
        return java.util.Arrays.copyOfRange(pcm, a, b);
    }

    /**
     * Piper speaks at about -26 dB, too quiet for a car. Bring the loudest point to full scale,
     * then round off the peaks (a soft limiter) so the whole line is about 18 dB louder
     * without clipping.
     */
    static float[] louder(float[] pcm) {
        float peak = 0f;
        for (float v : pcm) peak = Math.max(peak, Math.abs(v));
        if (peak < 1e-4f) return pcm;
        final double drive = 3.0, norm = Math.tanh(drive);
        float gain = 0.98f / peak;
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (float) (Math.tanh(drive * pcm[i] * gain) / norm);
        }
        return pcm;
    }

    private boolean play(float[] pcm, int rate, int gen) throws InterruptedException {
        short[] s = new short[pcm.length];
        for (int i = 0; i < pcm.length; i++) {
            float v = Math.max(-1f, Math.min(1f, pcm[i]));
            s[i] = (short) (v * 32767);
        }
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(s.length * 2)
                .build();
        synchronized (this) {
            track = t;
        }
        try {
            t.write(s, 0, s.length);
            t.play();
            long end = System.currentTimeMillis() + s.length * 1000L / rate + 150;
            while (System.currentTimeMillis() < end) {
                if (gen != generation) return false;
                Thread.sleep(40);
            }
            return true;
        } finally {
            synchronized (this) {
                track = null;
            }
            try {
                t.stop();
            } catch (IllegalStateException ignored) {
            }
            t.release();
        }
    }

    /** Stops what is being said and drops anything waiting. */
    void stop() {
        generation++;
        synchronized (this) {
            if (track != null) {
                try {
                    track.pause();
                    track.flush();
                } catch (IllegalStateException ignored) {
                }
            }
        }
    }

    void release() {
        stop();
        worker.execute(() -> {
            if (tts != null) {
                try {
                    tts.release();
                } catch (Throwable ignored) {
                }
                tts = null;
            }
        });
        worker.shutdown();
    }
}
