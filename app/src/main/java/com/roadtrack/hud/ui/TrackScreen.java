package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import com.roadtrack.hud.map.TrackMap;
import com.roadtrack.hud.track.LapTimer;
import com.roadtrack.hud.track.Track;
import com.roadtrack.hud.track.TrackMode;

import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * The track mode screen, over the whole HUD.
 *
 * Left: lap time (big), the gap to your best lap with a bar, and speed.
 * Middle: the track's shape with you on it, the start line and, in A to B, the finish line.
 * Right: best, last and ideal lap, the three sectors in colour (purple = best ever,
 * green = faster than last lap, yellow = slower) and the last laps.
 *
 * Pure black like the rest of the HUD, so only the numbers show in the windshield.
 * Touches pass through to the HUD (long-press still opens the sidebar), except on the
 * "set line" button.
 */
public class TrackScreen extends FrameLayout {

    public interface Actions {
        void onSetStart();

        void onSetFinish();

        void onAddPoint();
    }

    private static final int ACT_START = 0, ACT_FINISH = 1, ACT_POINT = 2;

    private static final int WHITE = 0xFFF2F5F7, GREY = 0xFF8A9199, DIM = 0xFF5F666E, LINE = 0xFF262B31;
    private static final int BLUE = 0xFF2F80FF, GREEN = 0xFF30D158, RED = 0xFFFF453A;
    private static final int PURPLE = 0xFFBF5AF2, YELLOW = 0xFFFFD60A;
    private static final double GAP_FULL_MS = 2000; // the gap bar is full at 2 s

    private final SevenSegmentView lapView, speedView;
    private final Paint cap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint val = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final RectF[] btn = {new RectF(), new RectF()};
    private final int[] btnAct = new int[2];
    private int btnCount, btnDown = -1;
    private TrackMap trackMap;
    private final RectF mapRect = new RectF();

    private TrackMode mode;
    private Actions actions;
    private LongSupplier clock = SystemClock::elapsedRealtime;
    private String message;
    private long messageUntil;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (getVisibility() != VISIBLE) return;
            refresh();
            postDelayed(this, 100);
        }
    };

    public TrackScreen(Context context) {
        super(context);
        setWillNotDraw(false);
        setBackgroundColor(0xFF000000);
        lapView = new SevenSegmentView(context);
        speedView = new SevenSegmentView(context);
        speedView.setUnit("km/h");
        addView(lapView);
        addView(speedView);
        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        cap.setTypeface(medium);
        cap.setLetterSpacing(0.18f);
        cap.setColor(GREY);
        val.setTypeface(medium);
        val.setFontFeatureSettings("tnum");
        val.setColor(WHITE);
        big.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        big.setFontFeatureSettings("tnum");
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        glow.setStrokeJoin(Paint.Join.ROUND);
        // Hardware drawing (blur glows work on Android 9+), so the map's TextureView can render.
    }

    public void bind(TrackMode mode, Actions actions) {
        this.mode = mode;
        this.actions = actions;
    }

    /** Shows the real map in the middle (null: the track's shape on black). */
    public void setTrackMap(TrackMap m) {
        if (trackMap != null) removeView(trackMap.view());
        trackMap = m;
        if (m != null) {
            View v = m.view();
            v.setClipToOutline(true);
            v.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline o) {
                    o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() * 0.04f);
                }
            });
            addView(v, 0);
            m.setOnMove(this::invalidate);
        }
        requestLayout();
        invalidate();
    }

    public TrackMap trackMap() {
        return trackMap;
    }

    /** Debug/simulation: the clock lap times are read against. */
    public void setClock(LongSupplier c) {
        clock = c == null ? SystemClock::elapsedRealtime : c;
    }

    private boolean dimmed;

    /** Darkens the numbers (the screen stays opaque) while the see-through sidebar is over it. */
    public void setDimmed(boolean on) {
        if (dimmed == on) return;
        dimmed = on;
        invalidate();
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        if (mode != null) {
            LapTimer timer = mode.timer();
            drawMap(c, getWidth(), getHeight(), mode.track(), timer);
        }
        if (dimmed) c.drawColor(0xD9000000);
    }

    public void showMessage(String text, long holdMs) {
        message = text;
        messageUntil = SystemClock.elapsedRealtime() + holdMs;
        invalidate();
    }

    @Override
    public void setVisibility(int v) {
        super.setVisibility(v);
        removeCallbacks(tick);
        if (v == VISIBLE) post(tick);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(tick);
        if (getVisibility() == VISIBLE) post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int ri, int b) {
        int w = ri - l, h = b - t;
        place(lapView, w * 0.035f, h * 0.15f, w * 0.40f, h * 0.45f);
        place(speedView, w * 0.035f, h * 0.73f, w * 0.26f, h * 0.93f);
        mapRect.set(w * 0.44f, h * 0.07f, w * 0.71f, h * 0.88f);
        if (trackMap != null) place(trackMap.view(), mapRect.left, mapRect.top, mapRect.right, mapRect.bottom);
    }

    private static void place(android.view.View v, float l, float t, float r, float b) {
        v.measure(MeasureSpec.makeMeasureSpec((int) (r - l), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((int) (b - t), MeasureSpec.EXACTLY));
        v.layout((int) l, (int) t, (int) r, (int) b);
    }

    /** Updates the numbers; called every 100 ms and on every position. */
    public void refresh() {
        if (mode == null) return;
        LapTimer timer = mode.timer();
        long now = clock.getAsLong();
        boolean flash = SystemClock.elapsedRealtime() < mode.lastLapShownUntil() && timer.lastLap() != null;
        long ms;
        int color = WHITE;
        if (flash) {
            LapTimer.Lap last = timer.lastLap();
            ms = last.ms;
            color = last.best ? PURPLE : WHITE;
        } else {
            ms = timer.running() ? Math.max(0, now - timer.lapStartMs()) : 0;
        }
        lapView.setLitColor(color);
        long tenths = (ms + 50) / 100;
        String s = String.format(Locale.US, "%d:%02d.%d", tenths / 600, (tenths / 10) % 60, tenths % 10);
        lapView.setText(s, tenths < 600 ? 1 : 0);
        long kmh = Math.min(999, Math.round(mode.kmh()));
        speedView.setText(mode.hasPosition() ? String.format(Locale.US, "%03d", kmh) : "---",
                mode.hasPosition() ? (kmh < 10 ? 2 : kmh < 100 ? 1 : 0) : 0);
        invalidate();
    }

    // ------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (mode == null) return;
        float w = getWidth(), h = getHeight();
        LapTimer timer = mode.timer();
        Track track = mode.track();
        boolean sprint = mode.sprint();
        boolean flash = SystemClock.elapsedRealtime() < mode.lastLapShownUntil() && timer.lastLap() != null;
        String unit = sprint ? "RUN" : "LAP";

        // Caption over the lap time.
        String caption;
        if (flash) caption = unit + " " + timer.lastLap().number + (timer.lastLap().best ? "  \u00B7  BEST" : "");
        else if (timer.running()) caption = unit + " " + timer.lapNumber();
        else if (mode.pendingStart()) caption = "DRIVE THROUGH THE LINE";
        else if (!mode.hasStart()) caption = "NO START LINE";
        else caption = sprint ? "CROSS THE START LINE" : "OUT LAP";
        cap.setTextSize(h * 0.036f);
        cap.setColor(flash && timer.lastLap().best ? PURPLE : GREY);
        c.drawText(caption, w * 0.045f, h * 0.12f, cap);
        cap.setColor(GREY);

        drawGap(c, w, h, timer, flash);

        cap.setTextSize(h * 0.03f);
        c.drawText("SPEED", w * 0.045f, h * 0.71f, cap);

        drawRight(c, w, h, track, timer, sprint);

        // Status line.
        StringBuilder st = new StringBuilder("TRACK MODE");
        if (track != null) {
            st.append("  \u00B7  ").append(track.name.toUpperCase(Locale.US));
            st.append("  \u00B7  ").append(sprint ? "A TO B" : "CIRCUIT");
            if (track.lengthM > 0) st.append("  \u00B7  ").append(distance(track.lengthM));
        }
        cap.setTextSize(h * 0.028f);
        cap.setColor(DIM);
        float sw = cap.measureText(st.toString());
        c.drawText(st.toString(), w * 0.575f - sw / 2, h * 0.965f, cap);
        cap.setColor(GREY);

        if (message != null && SystemClock.elapsedRealtime() < messageUntil) {
            val.setTextSize(h * 0.034f);
            val.setColor(WHITE);
            float mw = val.measureText(message);
            float cx = w * 0.575f, y = h * 0.88f;
            fill.setColor(0xE0101316);
            r.set(cx - mw / 2 - h * 0.03f, y - h * 0.05f, cx + mw / 2 + h * 0.03f, y + h * 0.022f);
            c.drawRoundRect(r, h * 0.015f, h * 0.015f, fill);
            c.drawText(message, cx - mw / 2, y, val);
        }
    }

    /** Gap to the best lap: big number and a bar that fills left (ahead, green) or right (behind, red). */
    private void drawGap(Canvas c, float w, float h, LapTimer timer, boolean flash) {
        double gap = Double.NaN;
        if (flash) {
            LapTimer.Lap l = timer.lastLap();
            if (l.hasDelta) gap = l.deltaMs;
        } else {
            gap = timer.liveDeltaMs();
        }
        float x0 = w * 0.05f, x1 = w * 0.40f, y = h * 0.615f, cx = (x0 + x1) / 2;
        stroke.setColor(LINE);
        stroke.setStrokeWidth(h * 0.012f);
        c.drawLine(x0, y, x1, y, stroke);
        stroke.setColor(DIM);
        stroke.setStrokeWidth(h * 0.004f);
        c.drawLine(cx, y - h * 0.02f, cx, y + h * 0.02f, stroke);
        big.setTextSize(h * 0.075f);
        if (Double.isNaN(gap)) {
            big.setColor(DIM);
            String t = timer.track() != null && timer.track().bestMs > 0 ? "\u00B10.00" : "NO BEST YET";
            if (t.startsWith("N")) {
                cap.setTextSize(h * 0.03f);
                cap.setColor(DIM);
                c.drawText(t, x0, h * 0.565f, cap);
                cap.setColor(GREY);
            } else {
                c.drawText(t, x0, h * 0.57f, big);
            }
            return;
        }
        int col = gap <= 0 ? GREEN : RED;
        big.setColor(col);
        c.drawText(TrackMode.formatGap(gap), x0, h * 0.57f, big);
        cap.setTextSize(h * 0.026f);
        cap.setColor(DIM);
        c.drawText("VS BEST", x0 + big.measureText(TrackMode.formatGap(gap)) + h * 0.025f, h * 0.57f, cap);
        cap.setColor(GREY);
        float f = (float) Math.max(-1, Math.min(1, gap / GAP_FULL_MS));
        float end = cx + f * (x1 - cx);
        glow.setColor(col);
        glow.setAlpha(110);
        glow.setStrokeWidth(h * 0.03f);
        glow.setMaskFilter(new BlurMaskFilter(h * 0.02f, BlurMaskFilter.Blur.NORMAL));
        c.drawLine(cx, y, end, y, glow);
        stroke.setColor(col);
        stroke.setStrokeWidth(h * 0.012f);
        c.drawLine(cx, y, end, y, stroke);
    }

    private void drawMap(Canvas c, float w, float h, Track track, LapTimer timer) {
        float l = mapRect.left, t = mapRect.top, rr = mapRect.right, b = mapRect.bottom;
        btnCount = 0;
        boolean needStart0 = !mode.hasStart() && !mode.pendingStart();
        if (trackMap != null) {
            drawMapOverlay(c, h, track);
            drawProgress(c, rr, t, h, timer);
            drawButtons(c, l, rr, h, needStart0, timer, track);
            return;
        }
        double[] pts = null;
        if (track != null && track.hasOutline()) {
            pts = track.outline;
        } else {
            List<double[]> p = timer.path();
            if (p.size() >= 2) {
                pts = new double[p.size() * 2];
                for (int i = 0; i < p.size(); i++) {
                    pts[2 * i] = p.get(i)[0];
                    pts[2 * i + 1] = p.get(i)[1];
                }
            }
        }
        boolean needStart = needStart0;

        if (pts == null) {
            // Nothing driven yet: how to begin.
            val.setColor(WHITE);
            val.setTextSize(h * 0.05f);
            String title = mode.pendingStart() ? "Line marked" : needStart ? "Make a track" : (mode.sprint() ? "Ready for your run" : "Learning the track");
            float cx = (l + rr) / 2;
            c.drawText(title, cx - val.measureText(title) / 2, h * 0.27f, val);
            cap.setTextSize(h * 0.029f);
            cap.setColor(GREY);
            String[] lines = mode.pendingStart()
                    ? new String[]{"Drive off through it.", "Its direction is taken when you move."}
                    : needStart
                    ? new String[]{"Stop at your start line and tap below,", "or say \u201CHey Civvy, set start line\u201D."}
                    : mode.sprint()
                    ? new String[]{"Cross the start line to start the clock.", "Mark the finish at the end of the run."}
                    : new String[]{"Cross the start line to start lap 1.", "Lap 1 maps the track."};
            float y = h * 0.35f;
            cap.setLetterSpacing(0.02f);
            for (String s : lines) {
                c.drawText(s, cx - cap.measureText(s) / 2, y, cap);
                y += h * 0.045f;
            }
            cap.setLetterSpacing(0.18f);
        } else {
            drawShape(c, pts, l, t, rr, b, h, track, timer);
            drawProgress(c, rr, t, h, timer);
        }
        drawButtons(c, l, rr, h, needStart, timer, track);
    }

    /** The buttons that fit the moment: start line; or, while driving a new track, next point / finish. */
    private void drawButtons(Canvas c, float l, float rr, float h, boolean needStart, LapTimer timer, Track track) {
        float cx = (l + rr) / 2;
        if (needStart) {
            drawButton(c, cx, h * 0.62f, h, "SET START LINE A HERE", BLUE, ACT_START);
            return;
        }
        if (track == null || !timer.running()) return;
        boolean learning = !track.hasOutline() && !track.sprint;
        boolean sprintOpen = track.sprint && !track.hasFinish;
        if (!learning && !sprintOpen) return;
        String next = Track.letter(track.points.size() + 1);
        boolean morePoints = track.points.size() < Track.MAX_POINTS;
        if (sprintOpen) {
            if (morePoints) drawButton(c, cx - (rr - l) * 0.24f, h * 0.80f, h, "POINT " + next, BLUE, ACT_POINT);
            drawButton(c, morePoints ? cx + (rr - l) * 0.24f : cx, h * 0.80f, h, "FINISH " + next, GREEN, ACT_FINISH);
        } else if (morePoints) {
            drawButton(c, cx, h * 0.80f, h, "ADD POINT " + next + " HERE", BLUE, ACT_POINT);
        }
    }

    /** Lap progress: a small ring with the share of the lap done, in the map's top right corner. */
    private void drawProgress(Canvas c, float rr, float t, float h, LapTimer timer) {
        double p = timer.progress();
        if (Double.isNaN(p)) return;
        float rad = h * 0.055f, cx = rr - rad - h * 0.03f, cy = t + rad + h * 0.03f;
        fill.setColor(0xCC000000);
        c.drawCircle(cx, cy, rad + h * 0.012f, fill);
        stroke.setStrokeWidth(h * 0.009f);
        stroke.setColor(LINE);
        c.drawCircle(cx, cy, rad, stroke);
        stroke.setColor(BLUE);
        r.set(cx - rad, cy - rad, cx + rad, cy + rad);
        c.drawArc(r, -90, (float) (360 * p), false, stroke);
        val.setTextSize(h * 0.032f);
        val.setColor(WHITE);
        String s = Math.round(p * 100) + "%";
        c.drawText(s, cx - val.measureText(s) / 2, cy + h * 0.011f, val);
    }

    /** Map mode: start, points and finish as lettered dots, and you, over the real map. */
    private void drawMapOverlay(Canvas c, float h, Track track) {
        if (!trackMap.ready()) return;
        float ox = mapRect.left, oy = mapRect.top;
        c.save();
        c.clipRect(mapRect);
        if (track != null && !Double.isNaN(track.startHdg)) {
            marker(c, trackMap.project(track.startLat, track.startLon), ox, oy, "A", WHITE, h);
            for (int i = 0; i < track.points.size(); i++) {
                double[] pt = track.points.get(i);
                marker(c, trackMap.project(pt[0], pt[1]), ox, oy, Track.letter(i + 1), BLUE, h);
            }
            if (track.sprint && track.hasFinish) {
                marker(c, trackMap.project(track.finishLat, track.finishLon), ox, oy, Track.letter(track.points.size() + 1), GREEN, h);
            }
        }
        if (mode.hasPosition()) {
            PointF q = trackMap.project(mode.lat(), mode.lon());
            if (q != null) dot(c, ox + q.x, oy + q.y, h);
        }
        c.restore();
    }

    private void marker(Canvas c, PointF q, float ox, float oy, String letter, int color, float h) {
        if (q == null) return;
        marker(c, ox + q.x, oy + q.y, letter, color, h);
    }

    private void marker(Canvas c, float x, float y, String letter, int color, float h) {
        float rad = h * 0.026f;
        fill.setColor(0xFF000000);
        c.drawCircle(x, y, rad, fill);
        stroke.setColor(color);
        stroke.setStrokeWidth(h * 0.005f);
        c.drawCircle(x, y, rad, stroke);
        val.setTextSize(h * 0.03f);
        val.setColor(color);
        c.drawText(letter, x - val.measureText(letter) / 2, y + h * 0.0105f, val);
    }

    private void dot(Canvas c, float x, float y, float h) {
        fill.setColor(RED);
        fill.setMaskFilter(new BlurMaskFilter(h * 0.03f, BlurMaskFilter.Blur.NORMAL));
        fill.setAlpha(150);
        c.drawCircle(x, y, h * 0.03f, fill);
        fill.setMaskFilter(null);
        fill.setAlpha(255);
        c.drawCircle(x, y, h * 0.017f, fill);
    }

    private void drawButton(Canvas c, float cx, float cy, float h, String text, int color, int action) {
        if (btnCount >= btn.length) return;
        RectF button = btn[btnCount];
        btnAct[btnCount] = action;
        boolean down = btnDown == btnCount;
        btnCount++;
        val.setTextSize(h * 0.034f);
        val.setLetterSpacing(0.12f);
        float tw = val.measureText(text);
        float bw = tw + h * 0.12f, bh = h * 0.11f;
        button.set(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2);
        float k = bh * 0.25f;
        path.reset();
        path.moveTo(button.left + k, button.top);
        path.lineTo(button.right, button.top);
        path.lineTo(button.right, button.bottom - k);
        path.lineTo(button.right - k, button.bottom);
        path.lineTo(button.left, button.bottom);
        path.lineTo(button.left, button.top + k);
        path.close();
        fill.setColor(down ? (color & 0x00FFFFFF) | 0x55000000 : (color & 0x00FFFFFF) | 0x22000000);
        c.drawPath(path, fill);
        stroke.setColor(color);
        stroke.setStrokeWidth(h * 0.004f);
        c.drawPath(path, stroke);
        val.setColor(WHITE);
        c.drawText(text, cx - tw / 2, cy + h * 0.012f, val);
        val.setLetterSpacing(0);
    }

    /** The track, north up, fitted into the box; you as a red dot; lines as short bars. */
    private void drawShape(Canvas c, double[] pts, float l, float t, float rr, float b, float h, Track track, LapTimer timer) {
        double minLa = 90, maxLa = -90, minLo = 180, maxLo = -180;
        for (int i = 0; i < pts.length; i += 2) {
            minLa = Math.min(minLa, pts[i]);
            maxLa = Math.max(maxLa, pts[i]);
            minLo = Math.min(minLo, pts[i + 1]);
            maxLo = Math.max(maxLo, pts[i + 1]);
        }
        double kx = Math.cos(Math.toRadians((minLa + maxLa) / 2));
        double spanX = Math.max(1e-5, (maxLo - minLo) * kx), spanY = Math.max(1e-5, maxLa - minLa);
        float pad = h * 0.06f;
        double s = Math.min((rr - l - 2 * pad) / spanX, (b - t - 2 * pad) / spanY);
        float ox = (float) ((l + rr) / 2 - spanX * s / 2), oy = (float) ((t + b) / 2 + spanY * s / 2);
        final double fMinLa = minLa, fMinLo = minLo;
        Proj p = (la, lo, out) -> {
            out[0] = (float) (ox + (lo - fMinLo) * kx * s);
            out[1] = (float) (oy - (la - fMinLa) * s);
        };
        float[] q = new float[2];
        path.reset();
        for (int i = 0; i < pts.length; i += 2) {
            p.at(pts[i], pts[i + 1], q);
            if (i == 0) path.moveTo(q[0], q[1]);
            else path.lineTo(q[0], q[1]);
        }
        if (track != null && track.hasOutline() && !track.sprint) path.close();
        glow.setColor(BLUE);
        glow.setAlpha(90);
        glow.setStrokeWidth(h * 0.03f);
        glow.setMaskFilter(new BlurMaskFilter(h * 0.025f, BlurMaskFilter.Blur.NORMAL));
        c.drawPath(path, glow);
        stroke.setColor(BLUE);
        stroke.setStrokeWidth(h * 0.011f);
        c.drawPath(path, stroke);

        // The part of this lap already driven, brighter.
        double prog = timer.progress();
        if (!Double.isNaN(prog) && track != null && track.hasOutline()) {
            double total = 0;
            for (int i = 0; i + 3 < pts.length; i += 2) total += com.roadtrack.hud.geo.Geo.distance(pts[i], pts[i + 1], pts[i + 2], pts[i + 3]);
            double want = total * prog, acc = 0;
            path.reset();
            p.at(pts[0], pts[1], q);
            path.moveTo(q[0], q[1]);
            for (int i = 0; i + 3 < pts.length && acc < want; i += 2) {
                acc += com.roadtrack.hud.geo.Geo.distance(pts[i], pts[i + 1], pts[i + 2], pts[i + 3]);
                p.at(pts[i + 2], pts[i + 3], q);
                path.lineTo(q[0], q[1]);
            }
            stroke.setColor(0xFF8FC0FF);
            stroke.setStrokeWidth(h * 0.011f);
            c.drawPath(path, stroke);
        }
        if (track != null && !Double.isNaN(track.startHdg)) {
            p.at(track.startLat, track.startLon, q);
            marker(c, q[0], q[1], "A", WHITE, h);
            for (int i = 0; i < track.points.size(); i++) {
                double[] pt = track.points.get(i);
                p.at(pt[0], pt[1], q);
                marker(c, q[0], q[1], Track.letter(i + 1), BLUE, h);
            }
            if (track.sprint && track.hasFinish) {
                p.at(track.finishLat, track.finishLon, q);
                marker(c, q[0], q[1], Track.letter(track.points.size() + 1), GREEN, h);
            }
        }
        if (mode.hasPosition()) {
            p.at(mode.lat(), mode.lon(), q);
            dot(c, q[0], q[1], h);
        }
    }

    private interface Proj {
        void at(double la, double lo, float[] out);
    }

    private void drawLine(Canvas c, Proj p, double la, double lo, double hdg, float h, int color, float[] q) {
        p.at(la, lo, q);
        double a = Math.toRadians(hdg);
        float dx = (float) Math.sin(a), dy = (float) -Math.cos(a); // screen: y down
        float len = h * 0.045f;
        stroke.setColor(color);
        stroke.setStrokeWidth(h * 0.008f);
        // across the direction of travel
        c.drawLine(q[0] - dy * len, q[1] + dx * len, q[0] + dy * len, q[1] - dx * len, stroke);
    }

    private void drawRight(Canvas c, float w, float h, Track track, LapTimer timer, boolean sprint) {
        float x = w * 0.745f, xr = w * 0.97f;
        float y = h * 0.12f;
        LapTimer.Lap last = timer.lastLap();
        long best = track == null ? 0 : track.bestMs;
        long ideal = track == null ? 0 : track.idealMs();
        y = row(c, x, xr, y, h, "BEST", best > 0 ? TrackMode.format(best) : "\u2013", best > 0 ? PURPLE : DIM);
        y = row(c, x, xr, y, h, "LAST", last != null ? TrackMode.format(last.ms) : "\u2013", last != null ? WHITE : DIM);
        if (!sprint) y = row(c, x, xr, y, h, "IDEAL", ideal > 0 ? TrackMode.format(ideal) : "\u2013", ideal > 0 ? WHITE : DIM);
        y = row(c, x, xr, y, h, "TOP", timer.running() || last != null
                ? Math.round(timer.running() ? timer.topKmh() : last.topKmh) + " km/h" : "\u2013", WHITE);

        // Sectors.
        y += h * 0.02f;
        cap.setTextSize(h * 0.027f);
        c.drawText("SECTORS", x, y, cap);
        y += h * 0.02f;
        int n = track == null ? 3 : track.sectorCount();
        int perRow = n <= 4 ? n : (n + 1) / 2;
        int rows = (n + perRow - 1) / perRow;
        float gap = h * 0.015f, bw = (xr - x - (perRow - 1) * gap) / perRow, bh = rows > 1 ? h * 0.07f : h * 0.085f;
        long[] cur = timer.currentSectors();
        LapTimer.Lap prev = timer.lastLap();
        if (prev != null && prev.sectors.length != n) prev = null; // the sectors changed since
        boolean showLast = !timer.running() || timer.sectorIndex() == 0;
        float y0 = y;
        for (int k = 0; k < n; k++) {
            y = y0 + (k / perRow) * (bh + gap);
            long v = showLast ? (prev != null ? prev.sectors[k] : 0) : cur[k];
            long prevV = showLast ? 0 : (prev != null ? prev.sectors[k] : 0);
            long bestV = track == null || k >= track.bestSector.length ? 0 : track.bestSector[k];
            int col = DIM;
            if (v > 0) {
                if (bestV > 0 && v <= bestV) col = PURPLE;
                else if (prevV > 0 && v < prevV) col = GREEN;
                else col = showLast ? WHITE : YELLOW;
            }
            float bx = x + (k % perRow) * (bw + gap);
            r.set(bx, y, bx + bw, y + bh);
            fill.setColor(v > 0 ? (col & 0x00FFFFFF) | 0x26000000 : 0xFF0D0F12);
            c.drawRoundRect(r, h * 0.01f, h * 0.01f, fill);
            fill.setColor(col);
            c.drawRect(bx, y + bh - h * 0.007f, bx + bw, y + bh, fill);
            val.setTextSize(rows > 1 ? h * 0.03f : h * 0.034f);
            val.setColor(v > 0 ? WHITE : DIM);
            String t = v > 0 ? TrackMode.format(v) : (track == null ? "S" + (k + 1) : track.sectorName(k));
            c.drawText(t, bx + (bw - val.measureText(t)) / 2, y + bh * 0.64f, val);
        }
        y += bh + h * 0.07f;

        // Last laps, newest first.
        List<LapTimer.Lap> laps = timer.laps();
        LapTimer.Lap sb = timer.sessionBest();
        cap.setTextSize(h * 0.027f);
        c.drawText(laps.isEmpty() ? (sprint ? "RUNS" : "LAPS") : (sprint ? "RUNS  \u00B7  " : "LAPS  \u00B7  ") + laps.size(), x, y, cap);
        y += h * 0.055f;
        val.setTextSize(h * 0.036f);
        for (int i = laps.size() - 1; i >= 0 && i >= laps.size() - 4; i--) {
            LapTimer.Lap lp = laps.get(i);
            val.setColor(GREY);
            c.drawText(String.valueOf(lp.number), x, y, val);
            val.setColor(lp == sb ? PURPLE : WHITE);
            c.drawText(TrackMode.format(lp.ms), x + h * 0.07f, y, val);
            if (lp.hasDelta) {
                val.setColor(lp.deltaMs <= 0 ? GREEN : RED);
                String d = TrackMode.formatGap(lp.deltaMs);
                c.drawText(d, xr - val.measureText(d), y, val);
            }
            y += h * 0.052f;
        }
    }

    private float row(Canvas c, float x, float xr, float y, float h, String label, String value, int color) {
        cap.setTextSize(h * 0.027f);
        c.drawText(label, x, y + h * 0.045f, cap);
        val.setTextSize(h * 0.058f);
        val.setColor(color);
        c.drawText(value, xr - val.measureText(value), y + h * 0.05f, val);
        return y + h * 0.085f;
    }

    private static String distance(double m) {
        return m >= 1000 ? String.format(Locale.US, "%.2f KM", m / 1000) : Math.round(m) + " M";
    }

    // ------------------------------------------------------------ touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int hit = -1;
        for (int i = 0; i < btnCount; i++) if (btn[i].contains(e.getX(), e.getY())) hit = i;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (hit < 0) return false;
                btnDown = hit;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                if (btnDown >= 0 && hit == btnDown && actions != null) {
                    int a = btnAct[hit];
                    if (a == ACT_START) actions.onSetStart();
                    else if (a == ACT_FINISH) actions.onSetFinish();
                    else actions.onAddPoint();
                }
                btnDown = -1;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                btnDown = -1;
                invalidate();
                return true;
            default:
                return btnDown >= 0;
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        // The map underneath shouldn't take taps meant for a button.
        for (int i = 0; i < btnCount; i++) if (btn[i].contains(e.getX(), e.getY())) return true;
        return false;
    }
}
