package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import com.roadtrack.hud.geo.Geo;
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
 * Left: lap time (big), the gap to your best lap with a bar, speed, and the lap progress box
 * (share of the lap done).
 * Middle: the HUD's 3D map following you, with the track as the route.
 * Right: a mini box with the whole track in 2D (you, A, B, C…), then best, last and ideal lap,
 * the sectors in colour (purple = best ever, green = faster than last lap, yellow = slower) and
 * the last laps.
 *
 * Pure black like the rest of the HUD. Touches pass through to the HUD (long-press still opens
 * the sidebar), except on the buttons.
 */
public class TrackScreen extends FrameLayout {

    public interface Actions {
        void onSetStart();

        void onSetFinish();

        void onAddPoint();

        void onMute();

        void onManualStart();

        void onManualLap();

        void onManualStop();
    }

    private static final int ACT_START = 0, ACT_FINISH = 1, ACT_POINT = 2, ACT_MUTE = 3, ACT_GO = 4, ACT_LAP = 5, ACT_STOP = 6;
    private static final int WHITE = 0xFFF2F5F7, GREY = 0xFF8A9199, DIM = 0xFF5F666E, LINE = 0xFF262B31;
    private static final int BLUE = 0xFF2F80FF, GREEN = 0xFF30D158, RED = 0xFFFF453A;
    private static final int PURPLE = 0xFFBF5AF2, YELLOW = 0xFFFFD60A;
    private static final int BOX_FILL = 0xFF06080B, BOX_EDGE = 0xFF1E252C;
    private static final double GAP_FULL_MS = 2000; // the gap bar is full at 2 s
    private static final float ANCHOR = 0.74f;       // car position down the 3D map, like the HUD

    private final SevenSegmentView lapView, speedView;
    private final Paint cap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint val = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final RectF mapRect = new RectF(), miniRect = new RectF(), progRect = new RectF();
    private final RectF[] btn = {new RectF(), new RectF(), new RectF(), new RectF(), new RectF(), new RectF()};
    private final int[] btnAct = new int[6];
    private boolean muted;
    private int btnCount, btnDown = -1;

    private TrackMode mode;
    private Actions actions;
    private TrackMap trackMap;
    private LongSupplier clock = SystemClock::elapsedRealtime;
    private LongSupplier simClock; // the lap simulation's clock, or null
    private String message;
    private long messageUntil;
    private boolean dimmed;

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

    /** The 3D map in the middle (null while track mode is off). */
    public void setTrackMap(TrackMap m) {
        if (trackMap != null) removeView(trackMap.view());
        trackMap = m;
        if (m != null) {
            View v = m.view();
            v.setClipToOutline(true);
            v.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline o) {
                    o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() * 0.03f);
                }
            });
            addView(v, 0);
            m.setClock(simClock);
        }
        requestLayout();
        invalidate();
    }

    public TrackMap trackMap() {
        return trackMap;
    }

    /** Debug/simulation: the clock lap times are read against (null = real time). */
    public void setClock(LongSupplier c) {
        simClock = c;
        clock = c == null ? SystemClock::elapsedRealtime : c;
        if (trackMap != null) trackMap.setClock(c);
    }

    public void setMuted(boolean on) {
        muted = on;
        invalidate();
    }

    /** Darkens the screen (it stays opaque) while the see-through sidebar is over it. */
    public void setDimmed(boolean on) {
        if (dimmed == on) return;
        dimmed = on;
        invalidate();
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
        place(lapView, w * 0.03f, h * 0.15f, w * 0.37f, h * 0.44f);
        place(speedView, w * 0.03f, h * 0.73f, w * 0.20f, h * 0.93f);
        progRect.set(w * 0.215f, h * 0.67f, w * 0.38f, h * 0.95f);
        mapRect.set(w * 0.395f, h * 0.04f, w * 0.735f, h * 0.96f);
        miniRect.set(w * 0.752f, h * 0.04f, w * 0.982f, h * 0.38f);
        if (trackMap != null) {
            place(trackMap.view(), mapRect.left, mapRect.top, mapRect.right, mapRect.bottom);
            trackMap.setAnchor(Math.round(mapRect.height() * ANCHOR), Math.round(mapRect.height()));
        }
    }

    private static void place(View v, float l, float t, float r, float b) {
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
        c.drawText(caption, w * 0.04f, h * 0.12f, cap);
        cap.setColor(GREY);

        drawGap(c, w, h, timer, flash);

        // Speed, with this lap's top speed.
        cap.setTextSize(h * 0.03f);
        c.drawText("SPEED", w * 0.04f, h * 0.71f, cap);
        LapTimer.Lap last = timer.lastLap();
        double top = timer.running() ? timer.topKmh() : last != null ? last.topKmh : 0;
        if (top > 0) {
            cap.setColor(DIM);
            c.drawText("TOP " + Math.round(top), w * 0.04f + cap.measureText("SPEED   "), h * 0.71f, cap);
            cap.setColor(GREY);
        }

        drawProgressBox(c, h, timer, track);
        box(c, mapRect, h);
        drawMiniBox(c, h, track, timer, sprint);
        drawRight(c, w, h, track, timer, sprint);
    }

    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c); // the 3D map
        if (mode != null) {
            drawOverMap(c, getHeight(), mode.track(), mode.timer());
            drawMute(c, getWidth(), getHeight());
        }
        if (dimmed) c.drawColor(0xD9000000);
    }

    /** A HUD container: near-black, rounded, with a faint edge. */
    private void box(Canvas c, RectF b, float h) {
        float rad = h * 0.03f;
        fill.setColor(BOX_FILL);
        c.drawRoundRect(b, rad, rad, fill);
        stroke.setColor(BOX_EDGE);
        stroke.setStrokeWidth(Math.max(2f, h * 0.003f));
        c.drawRoundRect(b, rad, rad, stroke);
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
        float x0 = w * 0.045f, x1 = w * 0.37f, y = h * 0.615f, cx = (x0 + x1) / 2;
        stroke.setColor(LINE);
        stroke.setStrokeWidth(h * 0.012f);
        c.drawLine(x0, y, x1, y, stroke);
        stroke.setColor(DIM);
        stroke.setStrokeWidth(h * 0.004f);
        c.drawLine(cx, y - h * 0.02f, cx, y + h * 0.02f, stroke);
        big.setTextSize(h * 0.075f);
        if (Double.isNaN(gap)) {
            if (timer.track() != null && timer.track().bestMs > 0) {
                big.setColor(DIM);
                c.drawText("\u00B10.00", x0, h * 0.57f, big);
            } else {
                cap.setTextSize(h * 0.03f);
                cap.setColor(DIM);
                c.drawText("NO BEST YET", x0, h * 0.565f, cap);
                cap.setColor(GREY);
            }
            return;
        }
        int col = gap <= 0 ? GREEN : RED;
        big.setColor(col);
        String g = TrackMode.formatGap(gap);
        c.drawText(g, x0, h * 0.57f, big);
        cap.setTextSize(h * 0.026f);
        cap.setColor(DIM);
        c.drawText("VS BEST", x0 + big.measureText(g) + h * 0.025f, h * 0.57f, cap);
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

    /** Its own box: how much of the lap is done, as a ring and a percentage. */
    private void drawProgressBox(Canvas c, float h, LapTimer timer, Track track) {
        box(c, progRect, h);
        float pad = h * 0.03f;
        cap.setTextSize(h * 0.026f);
        c.drawText(track != null && track.sprint ? "RUN" : "LAP", progRect.left + pad, progRect.top + pad + h * 0.02f, cap);
        double p = timer.progress();
        float rad = Math.min(progRect.height() * 0.30f, progRect.width() * 0.22f);
        float cx = progRect.left + pad + rad, cy = progRect.bottom - pad - rad;
        stroke.setStrokeWidth(h * 0.011f);
        stroke.setColor(LINE);
        c.drawCircle(cx, cy, rad, stroke);
        big.setTextSize(h * 0.085f);
        float tx = cx + rad + h * 0.035f;
        if (Double.isNaN(p)) {
            big.setColor(DIM);
            c.drawText("\u2013", tx, cy + h * 0.03f, big);
            cap.setTextSize(h * 0.022f);
            cap.setColor(DIM);
            String why = track == null || !mode.hasStart() ? "NO TRACK" : !track.hasOutline() ? "LEARNING" : "WAITING";
            c.drawText(why, tx, cy + h * 0.075f, cap);
            cap.setColor(GREY);
            return;
        }
        r.set(cx - rad, cy - rad, cx + rad, cy + rad);
        glow.setColor(BLUE);
        glow.setAlpha(110);
        glow.setStrokeWidth(h * 0.02f);
        glow.setMaskFilter(new BlurMaskFilter(h * 0.012f, BlurMaskFilter.Blur.NORMAL));
        c.drawArc(r, -90, (float) (360 * p), false, glow);
        stroke.setColor(BLUE);
        c.drawArc(r, -90, (float) (360 * p), false, stroke);
        big.setColor(WHITE);
        String s = String.valueOf(Math.round(p * 100));
        c.drawText(s, tx, cy + h * 0.03f, big);
        cap.setTextSize(h * 0.032f);
        cap.setLetterSpacing(0);
        c.drawText("%", tx + big.measureText(s) + h * 0.006f, cy + h * 0.03f, cap);
        cap.setLetterSpacing(0.18f);
        if (track != null && track.lengthM > 0) {
            String d = Math.round(timer.lapDistM()) + " / " + Math.round(track.lengthM) + " M";
            cap.setTextSize(h * 0.022f);
            cap.setLetterSpacing(0.06f);
            float room = progRect.right - h * 0.025f - tx;
            if (cap.measureText(d) > room) cap.setTextSize(h * 0.022f * room / cap.measureText(d));
            cap.setColor(DIM);
            c.drawText(d, tx, cy + h * 0.075f, cap);
            cap.setColor(GREY);
            cap.setLetterSpacing(0.18f);
        }
    }

    /** Its own mini box: the whole track in 2D, north up, with you and the points. */
    private void drawMiniBox(Canvas c, float h, Track track, LapTimer timer, boolean sprint) {
        box(c, miniRect, h);
        float pad = h * 0.03f;
        cap.setTextSize(h * 0.024f);
        String title = track == null ? "TRACK" : track.name.toUpperCase(Locale.US)
                + (track.lengthM > 0 ? "  \u00B7  " + distance(track.lengthM) : "");
        c.drawText(title, miniRect.left + pad, miniRect.top + pad + h * 0.015f, cap);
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
        if (pts == null) {
            cap.setTextSize(h * 0.022f);
            cap.setColor(DIM);
            String s = !mode.hasStart() ? "SET A START LINE" : sprint ? "DRIVE YOUR RUN" : "LAP 1 MAPS THE TRACK";
            c.drawText(s, miniRect.centerX() - cap.measureText(s) / 2, miniRect.centerY() + h * 0.02f, cap);
            cap.setColor(GREY);
            return;
        }
        drawShape(c, pts, miniRect.left + pad * 0.6f, miniRect.top + pad * 1.6f, miniRect.right - pad * 0.6f,
                miniRect.bottom - pad * 0.6f, h, track, timer);
    }

    /** Over the 3D map: the car, the point letters, the buttons and messages. */
    private void drawOverMap(Canvas c, float h, Track track, LapTimer timer) {
        btnCount = 0;
        c.save();
        c.clipRect(mapRect);
        if (trackMap != null && trackMap.ready()) {
            float ox = mapRect.left, oy = mapRect.top;
            if (track != null && !Double.isNaN(track.startHdg)) {
                pin(c, trackMap.project(track.startLat, track.startLon), ox, oy, "A", WHITE, h);
                for (int i = 0; i < track.points.size(); i++) {
                    double[] pt = track.points.get(i);
                    pin(c, trackMap.project(pt[0], pt[1]), ox, oy, Track.letter(i + 1), BLUE, h);
                }
                if (track.sprint && track.hasFinish) {
                    pin(c, trackMap.project(track.finishLat, track.finishLon), ox, oy, Track.letter(track.points.size() + 1), GREEN, h);
                }
            }
        }
        if (mode.hasPosition()) dot(c, mapRect.centerX(), mapRect.top + mapRect.height() * ANCHOR, h, 1f);
        c.restore();

        float cx = mapRect.centerX();
        if (!mode.hasStart() && !mode.pendingStart()) {
            drawButton(c, cx, mapRect.top + mapRect.height() * 0.45f, h, "SET START LINE A HERE", BLUE, ACT_START);
        } else if (track != null && timer.running()) {
            boolean learning = !track.hasOutline() && !track.sprint;
            boolean sprintOpen = track.sprint && !track.hasFinish;
            String next = Track.letter(track.points.size() + 1);
            boolean more = track.points.size() < Track.MAX_POINTS;
            float y = mapRect.top + mapRect.height() * 0.15f;
            if (sprintOpen) {
                float dx = mapRect.width() * 0.24f;
                if (more) drawButton(c, cx - dx, y, h, "SECTOR " + next, BLUE, ACT_POINT);
                drawButton(c, more ? cx + dx : cx, y, h, "FINISH " + next, GREEN, ACT_FINISH);
            } else if (learning && more) {
                drawButton(c, cx, y, h, "ADD SECTOR " + next + " HERE", BLUE, ACT_POINT);
            }
        } else if (mode.pendingStart()) {
            message(c, h, "Start line marked. Drive off through it.");
        }
        // Timing by hand, for when the line didn't start or stop the lap.
        if (track != null && mode.hasStart()) {
            float by = mapRect.bottom - mapRect.height() * 0.085f;
            String unit = track.sprint ? "RUN" : "LAP";
            if (!timer.running()) {
                drawButton(c, cx, by, h, "START " + unit, GREY, ACT_GO);
            } else if (track.sprint) {
                if (track.hasFinish) drawButton(c, cx, by, h, "STOP RUN", GREY, ACT_STOP);
            } else {
                float dx = mapRect.width() * 0.2f;
                drawButton(c, cx - dx, by, h, "NEXT LAP", GREY, ACT_LAP);
                drawButton(c, cx + dx, by, h, "STOP", GREY, ACT_STOP);
            }
        }
        if (message != null && SystemClock.elapsedRealtime() < messageUntil) message(c, h, message);
    }

    /** Speaker button by the lap time: tap to mute or unmute track mode. */
    private void drawMute(Canvas c, float w, float h) {
        if (btnCount >= btn.length) return;
        int i = btnCount++;
        btnAct[i] = ACT_MUTE;
        float cx = w * 0.352f, cy = h * 0.098f, rad = h * 0.05f;
        btn[i].set(cx - rad * 1.5f, cy - rad * 1.5f, cx + rad * 1.5f, cy + rad * 1.5f); // easy to hit
        int col = muted ? RED : GREY;
        fill.setColor(btnDown == i ? 0xFF1A1F25 : muted ? 0xFF1E0B0A : BOX_FILL);
        c.drawCircle(cx, cy, rad, fill);
        stroke.setColor(muted ? 0xFF5A2320 : BOX_EDGE);
        stroke.setStrokeWidth(Math.max(2f, h * 0.003f));
        c.drawCircle(cx, cy, rad, stroke);
        // Speaker.
        float s = rad * 0.42f, x0 = cx - rad * 0.38f;
        path.reset();
        path.moveTo(x0 - s * 0.55f, cy - s * 0.38f);
        path.lineTo(x0, cy - s * 0.38f);
        path.lineTo(x0 + s * 0.65f, cy - s);
        path.lineTo(x0 + s * 0.65f, cy + s);
        path.lineTo(x0, cy + s * 0.38f);
        path.lineTo(x0 - s * 0.55f, cy + s * 0.38f);
        path.close();
        fill.setColor(col);
        c.drawPath(path, fill);
        stroke.setColor(col);
        stroke.setStrokeWidth(h * 0.005f);
        float ax = x0 + s * 1.05f;
        if (muted) {
            float k = s * 0.42f, mx = ax + k * 1.1f;
            c.drawLine(mx - k, cy - k, mx + k, cy + k, stroke);
            c.drawLine(mx - k, cy + k, mx + k, cy - k, stroke);
        } else {
            r.set(ax - s * 0.55f, cy - s * 0.55f, ax + s * 0.55f, cy + s * 0.55f);
            c.drawArc(r, -45, 90, false, stroke);
            r.set(ax - s * 1.1f, cy - s * 1.1f, ax + s * 1.1f, cy + s * 1.1f);
            c.drawArc(r, -45, 90, false, stroke);
        }
    }

    private void message(Canvas c, float h, String text) {
        val.setTextSize(h * 0.034f);
        val.setColor(WHITE);
        float mw = val.measureText(text);
        float cx = mapRect.centerX(), y = mapRect.top + mapRect.height() * 0.30f;
        fill.setColor(0xE0101316);
        r.set(cx - mw / 2 - h * 0.03f, y - h * 0.05f, cx + mw / 2 + h * 0.03f, y + h * 0.022f);
        c.drawRoundRect(r, h * 0.015f, h * 0.015f, fill);
        c.drawText(text, cx - mw / 2, y, val);
    }

    private void drawButton(Canvas c, float cx, float cy, float h, String text, int color, int action) {
        if (btnCount >= btn.length) return;
        RectF b = btn[btnCount];
        btnAct[btnCount] = action;
        boolean down = btnDown == btnCount;
        btnCount++;
        val.setTextSize(h * 0.032f);
        val.setLetterSpacing(0.12f);
        float tw = val.measureText(text);
        float bw = tw + h * 0.10f, bh = h * 0.10f;
        b.set(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2);
        float k = bh * 0.25f;
        path.reset();
        path.moveTo(b.left + k, b.top);
        path.lineTo(b.right, b.top);
        path.lineTo(b.right, b.bottom - k);
        path.lineTo(b.right - k, b.bottom);
        path.lineTo(b.left, b.bottom);
        path.lineTo(b.left, b.top + k);
        path.close();
        fill.setColor(down ? (color & 0x00FFFFFF) | 0x77000000 : 0xE6080A0D);
        c.drawPath(path, fill);
        stroke.setColor(color);
        stroke.setStrokeWidth(h * 0.004f);
        c.drawPath(path, stroke);
        val.setColor(WHITE);
        c.drawText(text, cx - tw / 2, cy + h * 0.011f, val);
        val.setLetterSpacing(0);
    }

    /** A point on the 3D map: a lettered dot. */
    private void pin(Canvas c, PointF q, float ox, float oy, String letter, int color, float h) {
        if (q == null) return;
        marker(c, ox + q.x, oy + q.y, letter, color, h, 1f);
    }

    private void marker(Canvas c, float x, float y, String letter, int color, float h, float scale) {
        float rad = h * 0.026f * scale;
        fill.setColor(0xFF000000);
        c.drawCircle(x, y, rad, fill);
        stroke.setColor(color);
        stroke.setStrokeWidth(h * 0.005f * scale);
        c.drawCircle(x, y, rad, stroke);
        val.setTextSize(h * 0.03f * scale);
        val.setColor(color);
        c.drawText(letter, x - val.measureText(letter) / 2, y + h * 0.0105f * scale, val);
    }

    private void dot(Canvas c, float x, float y, float h, float scale) {
        fill.setColor(RED);
        fill.setMaskFilter(new BlurMaskFilter(h * 0.03f * scale, BlurMaskFilter.Blur.NORMAL));
        fill.setAlpha(150);
        c.drawCircle(x, y, h * 0.03f * scale, fill);
        fill.setMaskFilter(null);
        fill.setAlpha(255);
        c.drawCircle(x, y, h * 0.017f * scale, fill);
    }

    private interface Proj {
        void at(double la, double lo, float[] out);
    }

    /** The track, north up, fitted into the box; you as a red dot; the points lettered. */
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
        float pad = h * 0.035f;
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
        glow.setAlpha(80);
        glow.setStrokeWidth(h * 0.02f);
        glow.setMaskFilter(new BlurMaskFilter(h * 0.015f, BlurMaskFilter.Blur.NORMAL));
        c.drawPath(path, glow);
        stroke.setColor(0xFF1F4FA8);
        stroke.setStrokeWidth(h * 0.008f);
        c.drawPath(path, stroke);

        // The part of this lap already driven, brighter.
        double prog = timer.progress();
        if (!Double.isNaN(prog) && track != null && track.hasOutline()) {
            double total = 0;
            for (int i = 0; i + 3 < pts.length; i += 2) total += Geo.distance(pts[i], pts[i + 1], pts[i + 2], pts[i + 3]);
            double want = total * prog, acc = 0;
            path.reset();
            p.at(pts[0], pts[1], q);
            path.moveTo(q[0], q[1]);
            for (int i = 0; i + 3 < pts.length && acc < want; i += 2) {
                acc += Geo.distance(pts[i], pts[i + 1], pts[i + 2], pts[i + 3]);
                p.at(pts[i + 2], pts[i + 3], q);
                path.lineTo(q[0], q[1]);
            }
            stroke.setColor(0xFF8FC0FF);
            c.drawPath(path, stroke);
        } else if (track == null || !track.hasOutline()) {
            stroke.setColor(BLUE);
            path.reset();
            for (int i = 0; i < pts.length; i += 2) {
                p.at(pts[i], pts[i + 1], q);
                if (i == 0) path.moveTo(q[0], q[1]);
                else path.lineTo(q[0], q[1]);
            }
            c.drawPath(path, stroke);
        }
        float ms = 0.75f;
        if (track != null && !Double.isNaN(track.startHdg)) {
            p.at(track.startLat, track.startLon, q);
            marker(c, q[0], q[1], "A", WHITE, h, ms);
            for (int i = 0; i < track.points.size(); i++) {
                double[] pt = track.points.get(i);
                p.at(pt[0], pt[1], q);
                marker(c, q[0], q[1], Track.letter(i + 1), BLUE, h, ms);
            }
            if (track.sprint && track.hasFinish) {
                p.at(track.finishLat, track.finishLon, q);
                marker(c, q[0], q[1], Track.letter(track.points.size() + 1), GREEN, h, ms);
            }
        }
        if (mode.hasPosition()) {
            p.at(mode.lat(), mode.lon(), q);
            dot(c, q[0], q[1], h, 0.7f);
        }
    }

    private void drawRight(Canvas c, float w, float h, Track track, LapTimer timer, boolean sprint) {
        float x = miniRect.left + h * 0.01f, xr = miniRect.right - h * 0.01f;
        float y = miniRect.bottom + h * 0.025f;
        LapTimer.Lap last = timer.lastLap();
        long best = track == null ? 0 : track.bestMs;
        long ideal = track == null ? 0 : track.idealMs();
        y = row(c, x, xr, y, h, "BEST", best > 0 ? TrackMode.format(best) : "\u2013", best > 0 ? PURPLE : DIM);
        y = row(c, x, xr, y, h, "LAST", last != null ? TrackMode.format(last.ms) : "\u2013", last != null ? WHITE : DIM);
        if (!sprint) y = row(c, x, xr, y, h, "IDEAL", ideal > 0 ? TrackMode.format(ideal) : "\u2013", ideal > 0 ? WHITE : DIM);

        // Sectors.
        y += h * 0.035f;
        cap.setTextSize(h * 0.024f);
        c.drawText("SECTORS", x, y, cap);
        y += h * 0.018f;
        int n = track == null ? 3 : track.sectorCount();
        int perRow = n <= 4 ? n : (n + 1) / 2;
        int rows = (n + perRow - 1) / perRow;
        float gap = h * 0.012f, bw = (xr - x - (perRow - 1) * gap) / perRow, bh = rows > 1 ? h * 0.062f : h * 0.075f;
        long[] cur = timer.currentSectors();
        LapTimer.Lap prev = timer.lastLap();
        if (prev != null && prev.sectors.length != n) prev = null; // the sectors changed since
        boolean showLast = !timer.running() || timer.sectorIndex() == 0;
        float y0 = y;
        for (int k = 0; k < n; k++) {
            float by = y0 + (k / perRow) * (bh + gap);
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
            r.set(bx, by, bx + bw, by + bh);
            fill.setColor(v > 0 ? (col & 0x00FFFFFF) | 0x26000000 : 0xFF0D0F12);
            c.drawRoundRect(r, h * 0.01f, h * 0.01f, fill);
            fill.setColor(col);
            c.drawRect(bx, by + bh - h * 0.006f, bx + bw, by + bh, fill);
            val.setTextSize(rows > 1 ? h * 0.028f : h * 0.031f);
            val.setColor(v > 0 ? WHITE : DIM);
            String t = v > 0 ? TrackMode.format(v) : (track == null ? "S" + (k + 1) : track.sectorName(k));
            c.drawText(t, bx + (bw - val.measureText(t)) / 2, by + bh * 0.64f, val);
        }
        y = y0 + rows * (bh + gap) + h * 0.05f;

        // Last laps, newest first, as many as fit.
        List<LapTimer.Lap> laps = timer.laps();
        LapTimer.Lap sb = timer.sessionBest();
        cap.setTextSize(h * 0.024f);
        c.drawText(laps.isEmpty() ? (sprint ? "RUNS" : "LAPS") : (sprint ? "RUNS  \u00B7  " : "LAPS  \u00B7  ") + laps.size(), x, y, cap);
        y += h * 0.05f;
        val.setTextSize(h * 0.033f);
        for (int i = laps.size() - 1; i >= 0 && y < h * 0.97f; i--) {
            LapTimer.Lap lp = laps.get(i);
            val.setColor(GREY);
            c.drawText(String.valueOf(lp.number), x, y, val);
            val.setColor(lp == sb ? PURPLE : WHITE);
            c.drawText(TrackMode.format(lp.ms), x + h * 0.065f, y, val);
            if (lp.manual) { // timed by hand
                cap.setTextSize(h * 0.022f);
                cap.setColor(DIM);
                c.drawText(lp.partial ? "PART" : "HAND", x + h * 0.075f + val.measureText(TrackMode.format(lp.ms)), y, cap);
                cap.setColor(GREY);
            }
            if (lp.hasDelta) {
                val.setColor(lp.deltaMs <= 0 ? GREEN : RED);
                String d = TrackMode.formatGap(lp.deltaMs);
                c.drawText(d, xr - val.measureText(d), y, val);
            }
            y += h * 0.047f;
        }
    }

    private float row(Canvas c, float x, float xr, float y, float h, String label, String value, int color) {
        cap.setTextSize(h * 0.024f);
        c.drawText(label, x, y + h * 0.045f, cap);
        val.setTextSize(h * 0.05f);
        val.setColor(color);
        c.drawText(value, xr - val.measureText(value), y + h * 0.05f, val);
        return y + h * 0.07f;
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
                    else if (a == ACT_MUTE) actions.onMute();
                    else if (a == ACT_GO) actions.onManualStart();
                    else if (a == ACT_LAP) actions.onManualLap();
                    else if (a == ACT_STOP) actions.onManualStop();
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
