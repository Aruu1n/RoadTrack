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
    private boolean mail;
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
     * {@code mail}: an envelope instead of a chat bubble.
     */
    public void show(String who, String text, boolean mail, long holdMs) {
        this.who = who == null ? "" : who;
        this.line = text == null ? "" : text;
        this.mail = mail;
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

    /** A chat bubble, or an envelope for email. Outline only, like the turn arrows. */
    private void drawIcon(Canvas c, float cx, float cy, float s) {
        float hw = s * 0.46f, hh = s * 0.34f;
        if (mail) {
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
