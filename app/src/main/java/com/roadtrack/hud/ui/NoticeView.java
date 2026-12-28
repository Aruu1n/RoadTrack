package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Message pop-up at the top of the map: who it is from and the app, then the words while Civvy
 * reads them. Same black chamfered card as the next-road notice, with a cyan mark for Civvy
 * instead of the route blue. Pops in, then fades away on its own.
 */
public class NoticeView extends View {

    private static final int WHITE = 0xFFF2F4F7, GREY = 0xFFAEB4BC, CYAN = 0xFF1AF0FF;
    private static final int AMBER = 0xFFFFB300, GREEN = 0xFF34C759;

    /** What the icon shows. */
    public static final int CHAT = 0, MAIL = 1, CALL = 2, HEAT = 3, RAIN = 4, FLAG = 5, DOWNLOAD = 6, MUSIC = 7;
    private static final long FADE_MS = 300;
    private static final int MAX_LINES = 2;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint whoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path card = new Path(), path = new Path();
    private final float d;

    private String who = "", line = "";
    private int kind = CHAT;
    private final List<String> lines = new ArrayList<>();
    private boolean shown;
    private int maxWidthPx = Integer.MAX_VALUE;

    public NoticeView(Context c) {
        this(c, null);
    }

    public NoticeView(Context c, AttributeSet a) {
        super(c, a);
        d = getResources().getDisplayMetrics().density;
        fill.setColor(0xF0000000);
        accent.setColor(CYAN);
        icon.setColor(WHITE);
        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeWidth(2.6f * d);
        icon.setStrokeCap(Paint.Cap.ROUND);
        icon.setStrokeJoin(Paint.Join.ROUND);
        whoPaint.setColor(WHITE);
        whoPaint.setTextSize(18 * d);
        whoPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        linePaint.setColor(GREY);
        linePaint.setTextSize(14 * d);
        linePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setAlpha(0f);
        setVisibility(INVISIBLE);
    }

    /** Widest the card may be (e.g. to fit inside the round map). */
    public void setMaxWidthPx(int px) {
        if (px == maxWidthPx) return;
        maxWidthPx = px;
        requestLayout();
    }

    private final Runnable autoHide = this::hide;

    /**
     * Shows "{@code who}" over "{@code text}" for {@code holdMs}, then fades away.
     * {@code kind}: the icon, {@link #CHAT}, {@link #MAIL}, {@link #CALL}, …
     */
    public void show(String who, String text, int kind, long holdMs) {
        this.who = who == null ? "" : who;
        this.line = text == null ? "" : text;
        this.kind = kind;
        accent.setColor(kind == HEAT ? AMBER : kind == CALL ? GREEN : CYAN);
        requestLayout();
        invalidate();
        removeCallbacks(autoHide);
        postDelayed(autoHide, holdMs);
        if (!shown) {
            shown = true;
            setVisibility(VISIBLE);
            animate().cancel();
            setTranslationY(-10 * d);
            animate().alpha(1f).translationY(0).setDuration(FADE_MS).withEndAction(null).start();
        }
    }

    public void hide() {
        removeCallbacks(autoHide);
        if (!shown) return;
        shown = false;
        animate().cancel();
        animate().alpha(0f).translationY(-10 * d).setDuration(FADE_MS)
                .withEndAction(() -> setVisibility(INVISIBLE)).start();
    }

    private float iconSize() {
        return 26 * d;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        float pad = 12 * d, gap = 12 * d;
        float textX = pad + 4 * d + iconSize() + gap;
        int max = Math.min(maxWidthPx, MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : MeasureSpec.getSize(wSpec));
        float room = max - textX - pad;
        wrap(Math.max(40 * d, room));
        float text = whoPaint.measureText(who);
        for (String l : lines) text = Math.max(text, linePaint.measureText(l));
        int width = (int) Math.min(Math.ceil(textX + text + pad), max);
        float lineH = linePaint.getFontSpacing();
        int height = (int) Math.ceil(14 * d + whoPaint.getFontSpacing() + lines.size() * lineH + 10 * d);
        setMeasuredDimension(width, Math.max(height, (int) (62 * d)));
    }

    /** Breaks the grey text into at most two lines, the last one ending in "…" if cut. */
    private void wrap(float room) {
        lines.clear();
        String rest = line.trim();
        while (!rest.isEmpty() && lines.size() < MAX_LINES) {
            int n = linePaint.breakText(rest, true, room, null);
            if (n >= rest.length()) {
                lines.add(rest);
                break;
            }
            int space = rest.lastIndexOf(' ', n);
            int cut = space > 0 ? space : n;
            if (lines.size() == MAX_LINES - 1) {
                int m = linePaint.breakText(rest, true, room - linePaint.measureText("…"), null);
                int sp = rest.lastIndexOf(' ', m);
                lines.add(rest.substring(0, sp > 0 ? sp : m).trim() + "…");
                break;
            }
            lines.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        chamfer(w, h);
    }

    private void chamfer(int w, int h) {
        float c = 12 * d;
        card.reset();
        card.moveTo(c, 0);
        card.lineTo(w - c, 0);
        card.lineTo(w, c);
        card.lineTo(w, h - c);
        card.lineTo(w - c, h);
        card.lineTo(c, h);
        card.lineTo(0, h - c);
        card.lineTo(0, c);
        card.close();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        chamfer(w, h);
        canvas.drawPath(card, fill);
        canvas.drawRect(0, 12 * d, 3 * d, h - 12 * d, accent);

        float pad = 12 * d, gap = 12 * d, s = iconSize();
        float textX = pad + 4 * d + s + gap;
        float top = 14 * d;
        float whoBase = top - whoPaint.ascent();
        drawIcon(canvas, pad + 4 * d + s / 2, top + (whoPaint.getFontSpacing()) / 2 + 2 * d, s);

        String name = who;
        float room = w - pad - textX;
        if (whoPaint.measureText(name) > room) {
            int n = whoPaint.breakText(name, true, Math.max(0, room - whoPaint.measureText("…")), null);
            name = name.substring(0, Math.max(0, n)) + "…";
        }
        canvas.drawText(name, textX, whoBase, whoPaint);
        float y = top + whoPaint.getFontSpacing() - linePaint.ascent() + 1 * d;
        for (String l : lines) {
            canvas.drawText(l, textX, y, linePaint);
            y += linePaint.getFontSpacing();
        }
    }

    /** Outline icons, like the turn arrows. */
    private void drawIcon(Canvas c, float cx, float cy, float s) {
        float hw = s * 0.46f, hh = s * 0.34f;
        switch (kind) {
            case CALL: { // a phone
                RectF r = new RectF(cx - s * 0.24f, cy - s * 0.44f, cx + s * 0.24f, cy + s * 0.44f);
                c.drawRoundRect(r, 4 * d, 4 * d, icon);
                c.drawLine(cx - s * 0.07f, cy + s * 0.32f, cx + s * 0.07f, cy + s * 0.32f, icon);
                return;
            }
            case HEAT: { // a thermometer
                float bulb = s * 0.17f, by = cy + s * 0.26f;
                c.drawCircle(cx, by, bulb, icon);
                RectF stem = new RectF(cx - s * 0.09f, cy - s * 0.45f, cx + s * 0.09f, by - bulb * 0.8f);
                c.drawRoundRect(stem, s * 0.09f, s * 0.09f, icon);
                return;
            }
            case RAIN: { // a cloud with drops
                path.reset();
                path.addCircle(cx - s * 0.16f, cy - s * 0.08f, s * 0.17f, Path.Direction.CW);
                path.addCircle(cx + s * 0.1f, cy - s * 0.16f, s * 0.22f, Path.Direction.CW);
                c.drawArc(new RectF(cx - s * 0.33f, cy - s * 0.25f, cx + s * 0.01f, cy + s * 0.09f), 90, 180, false, icon);
                c.drawArc(new RectF(cx - s * 0.12f, cy - s * 0.38f, cx + s * 0.32f, cy + s * 0.06f), 180, 220, false, icon);
                c.drawLine(cx - s * 0.16f, cy + s * 0.09f, cx + s * 0.22f, cy + s * 0.09f, icon);
                for (int i = -1; i <= 1; i++) {
                    float x = cx + i * s * 0.16f;
                    c.drawLine(x, cy + s * 0.22f, x - s * 0.05f, cy + s * 0.4f, icon);
                }
                return;
            }
            case FLAG: { // finish flag
                c.drawLine(cx - s * 0.3f, cy - s * 0.45f, cx - s * 0.3f, cy + s * 0.45f, icon);
                path.reset();
                path.moveTo(cx - s * 0.3f, cy - s * 0.42f);
                path.lineTo(cx + s * 0.35f, cy - s * 0.42f);
                path.lineTo(cx + s * 0.2f, cy - s * 0.22f);
                path.lineTo(cx + s * 0.35f, cy - s * 0.02f);
                path.lineTo(cx - s * 0.3f, cy - s * 0.02f);
                c.drawPath(path, icon);
                return;
            }
            case MUSIC: { // two beamed notes
                float hw2 = s * 0.15f, hh2 = s * 0.11f;
                float lx = cx - s * 0.40f, rx = cx + s * 0.08f, ly = cy + s * 0.30f, ry = cy + s * 0.20f;
                c.drawOval(new RectF(lx, ly - hh2, lx + 2 * hw2, ly + hh2), icon);
                c.drawOval(new RectF(rx, ry - hh2, rx + 2 * hw2, ry + hh2), icon);
                float ls = lx + 2 * hw2, rs = rx + 2 * hw2;
                c.drawLine(ls, ly, ls, cy - s * 0.30f, icon);
                c.drawLine(rs, ry, rs, cy - s * 0.42f, icon);
                c.drawLine(ls, cy - s * 0.30f, rs, cy - s * 0.42f, icon);
                return;
            }
            case DOWNLOAD: { // arrow into a tray
                c.drawLine(cx, cy - s * 0.42f, cx, cy + s * 0.12f, icon);
                c.drawLine(cx - s * 0.2f, cy - s * 0.08f, cx, cy + s * 0.12f, icon);
                c.drawLine(cx + s * 0.2f, cy - s * 0.08f, cx, cy + s * 0.12f, icon);
                path.reset();
                path.moveTo(cx - s * 0.4f, cy + s * 0.1f);
                path.lineTo(cx - s * 0.4f, cy + s * 0.38f);
                path.lineTo(cx + s * 0.4f, cy + s * 0.38f);
                path.lineTo(cx + s * 0.4f, cy + s * 0.1f);
                c.drawPath(path, icon);
                return;
            }
            default:
                break;
        }
        if (kind == MAIL) {
            RectF r = new RectF(cx - hw, cy - hh, cx + hw, cy + hh);
            c.drawRoundRect(r, 2.5f * d, 2.5f * d, icon);
            path.reset();
            path.moveTo(cx - hw, cy - hh);
            path.lineTo(cx, cy + hh * 0.15f);
            path.lineTo(cx + hw, cy - hh);
            c.drawPath(path, icon);
            return;
        }
        float top = cy - hh - 2 * d, bottom = cy + hh * 0.7f;
        RectF r = new RectF(cx - hw, top, cx + hw, bottom);
        path.reset();
        path.addRoundRect(r, 6 * d, 6 * d, Path.Direction.CW);
        c.drawPath(path, icon);
        path.reset();
        path.moveTo(cx - hw * 0.45f, bottom);
        path.lineTo(cx - hw * 0.6f, bottom + s * 0.2f);
        path.lineTo(cx - hw * 0.05f, bottom);
        c.drawPath(path, icon);
    }
}
