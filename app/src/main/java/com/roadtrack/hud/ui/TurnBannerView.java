package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

/**
 * Next-road notice at the bottom left of the map: turn arrow, distance and road name, on a black
 * chamfered card. Slides in when a turn is coming up and fades away once it is passed.
 */
public class TurnBannerView extends View {

    private static final int WHITE = 0xFFF2F4F7, GREY = 0xFFAEB4BC, BLUE = 0xFF2F80FF;
    private static final long FADE_MS = 300;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconHead = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint distPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint namePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path card = new Path(), path = new Path();
    private final float d;

    private int type = -1, exit;
    private String dist = "", name = "";
    private boolean shown = false;
    private int maxWidthPx = Integer.MAX_VALUE;

    /** Widest the card may be (e.g. to fit inside the round map). */
    public void setMaxWidthPx(int px) {
        if (px == maxWidthPx) return;
        maxWidthPx = px;
        requestLayout();
    }

    public TurnBannerView(Context c) {
        this(c, null);
    }

    public TurnBannerView(Context c, AttributeSet a) {
        super(c, a);
        d = getResources().getDisplayMetrics().density;
        fill.setColor(0xF0000000);
        accent.setColor(BLUE);
        icon.setColor(WHITE);
        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeWidth(3.2f * d);
        icon.setStrokeCap(Paint.Cap.ROUND);
        icon.setStrokeJoin(Paint.Join.ROUND);
        iconHead.setColor(WHITE);
        distPaint.setColor(WHITE);
        distPaint.setTextSize(20 * d);
        distPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        namePaint.setColor(GREY);
        namePaint.setTextSize(15 * d);
        namePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setAlpha(0f);
        setVisibility(INVISIBLE);
    }

    private final Runnable autoHide = this::hide;

    /** Shows the notice for {@code holdMs}, then it fades away on its own. */
    public void show(int t, String road, int exitNo, double meters, long holdMs) {
        setContent(t, road, exitNo, meters);
        removeCallbacks(autoHide);
        postDelayed(autoHide, holdMs);
        if (!shown) {
            shown = true;
            setVisibility(VISIBLE);
            animate().cancel();
            setTranslationY(10 * d);
            animate().alpha(1f).translationY(0).setDuration(FADE_MS).withEndAction(null).start();
        }
    }

    /** Keeps the distance counting down while the notice is up; does not show it. */
    public void update(int t, String road, int exitNo, double meters) {
        if (shown) setContent(t, road, exitNo, meters);
    }

    private void setContent(int t, String road, int exitNo, double meters) {
        String ds = formatDistance(meters);
        String nm = road == null || road.isEmpty() ? action(t) : road;
        if (exitNo > 0 && (t == 26 || t == 27)) nm = ordinal(exitNo) + " exit · " + nm;
        boolean changed = t != type || !ds.equals(dist) || !nm.equals(name) || exitNo != exit;
        boolean resize = t != type || !nm.equals(name) || ds.length() != dist.length();
        type = t;
        exit = exitNo;
        dist = ds;
        name = nm;
        if (resize) requestLayout();
        if (changed) invalidate();
    }

    public void hide() {
        removeCallbacks(autoHide);
        if (!shown) return;
        shown = false;
        animate().cancel();
        animate().alpha(0f).translationY(10 * d).setDuration(FADE_MS)
                .withEndAction(() -> setVisibility(INVISIBLE)).start();
    }

    /** The turn as Civvy says it: "In 150 metres, turn left onto Summit Avenue." */
    public static String spoken(int t, String road, int exitNo, double meters) {
        String when;
        if (meters >= 950) when = String.format(Locale.US, "In %.1f kilometres, ", meters / 1000);
        else if (meters >= 100) when = "In " + (Math.round(meters / 50) * 50) + " metres, ";
        else if (meters >= 30) when = "In " + (Math.round(meters / 10) * 10) + " metres, ";
        else when = "Now, ";
        boolean named = road != null && !road.isEmpty();
        switch (t) {
            case 4: case 5: case 6:
                return when + "you arrive.";
            case 26: case 27:
                return when + (exitNo > 0 ? "at the roundabout, take the " + ordinal(exitNo) + " exit" : "enter the roundabout")
                        + (named ? " onto " + road : "") + ".";
            default:
                String a = action(t);
                return when + Character.toLowerCase(a.charAt(0)) + a.substring(1) + (named ? " onto " + road : "") + ".";
        }
    }

    static String formatDistance(double m) {
        if (m >= 950) return String.format(Locale.US, "%.1f km", m / 1000);
        if (m >= 100) return (Math.round(m / 50) * 50) + " m";
        return Math.max(0, Math.round(m / 10) * 10) + " m";
    }

    private static String ordinal(int n) {
        int m100 = n % 100;
        String s = (m100 >= 11 && m100 <= 13) ? "th" : n % 10 == 1 ? "st" : n % 10 == 2 ? "nd" : n % 10 == 3 ? "rd" : "th";
        return n + s;
    }

    private static String action(int t) {
        switch (t) {
            case 4: case 5: case 6: return "Destination";
            case 9: case 23: return "Keep right";
            case 16: case 24: return "Keep left";
            case 10: return "Turn right";
            case 15: return "Turn left";
            case 11: return "Sharp right";
            case 14: return "Sharp left";
            case 12: case 13: return "Make a U-turn";
            case 18: case 20: return "Exit right";
            case 19: case 21: return "Exit left";
            case 26: case 27: return "Roundabout";
            case 25: case 37: case 38: return "Merge";
            default: return "Continue";
        }
    }

    /** Turn angle for the arrow: 0 straight, + right, - left; NaN for special icons. */
    private static float angle(int t) {
        switch (t) {
            case 9: case 18: case 20: case 23: case 37: return 45;
            case 10: return 90;
            case 11: return 135;
            case 16: case 19: case 21: case 24: case 38: return -45;
            case 15: return -90;
            case 14: return -135;
            default: return 0;
        }
    }

    private float iconSize() {
        return 30 * d;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        // Two lines (distance over road name) keep the card narrow beside the car.
        float pad = 12 * d, gap = 10 * d;
        float text = Math.max(distPaint.measureText(dist), namePaint.measureText(name));
        float w = pad + 4 * d + iconSize() + gap + text + pad;
        int max = MeasureSpec.getSize(wSpec);
        int width = (int) Math.min(Math.ceil(w), maxWidthPx);
        if (MeasureSpec.getMode(wSpec) != MeasureSpec.UNSPECIFIED) width = Math.min(width, max);
        setMeasuredDimension(width, (int) (62 * d));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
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
        canvas.drawPath(card, fill);
        // Thin route-blue mark on the left: ties the notice to the blue route line.
        canvas.drawRect(0, 12 * d, 3 * d, h - 12 * d, accent);

        float pad = 12 * d, gap = 10 * d, s = iconSize();
        float cx = pad + 4 * d + s / 2, cy = h / 2f;
        drawIcon(canvas, cx, cy, s);

        float x = pad + 4 * d + s + gap;
        canvas.drawText(dist, x, cy - 3 * d, distPaint);
        float room = w - pad - x;
        String nm = name;
        if (namePaint.measureText(nm) > room) {
            int n = namePaint.breakText(nm, true, Math.max(0, room - namePaint.measureText("…")), null);
            nm = nm.substring(0, Math.max(0, n)) + "…";
        }
        canvas.drawText(nm, x, cy - 3 * d - namePaint.ascent() + 2 * d, namePaint);
    }

    private void drawIcon(Canvas c, float cx, float cy, float s) {
        float hs = s / 2;
        path.reset();
        if (type == 4 || type == 5 || type == 6) { // destination: map pin
            float r = s * 0.26f;
            c.drawCircle(cx, cy - s * 0.12f, r, icon);
            path.moveTo(cx - r * 0.9f, cy - s * 0.02f);
            path.lineTo(cx, cy + hs * 0.95f);
            path.lineTo(cx + r * 0.9f, cy - s * 0.02f);
            c.drawPath(path, icon);
            return;
        }
        if (type == 12 || type == 13) { // U-turn
            float dir = type == 12 ? 1 : -1, r = s * 0.22f;
            path.moveTo(cx - dir * r, cy + hs);
            path.lineTo(cx - dir * r, cy - hs * 0.25f);
            RectF arc = new RectF(cx - r, cy - hs * 0.25f - r, cx + r, cy - hs * 0.25f + r);
            path.arcTo(arc, dir > 0 ? 180 : 0, 180 * dir);
            path.lineTo(cx + dir * r, cy + hs * 0.2f);
            c.drawPath(path, icon);
            head(c, cx + dir * r, cy + hs * 0.35f, 180);
            return;
        }
        if (type == 26 || type == 27) { // roundabout: ring with the way out at the top right
            float r = s * 0.2f;
            c.drawCircle(cx, cy, r, icon);
            c.drawLine(cx, cy + hs, cx, cy + r, icon);
            float ox = cx + r * 0.7071f, oy = cy - r * 0.7071f;
            float ex = cx + hs * 0.72f, ey = cy - hs * 0.72f;
            c.drawLine(ox, oy, ex, ey, icon);
            head(c, ex, ey, 45);
            return;
        }
        float a = angle(type);
        float kx = cx, ky = cy + hs * 0.15f; // the bend
        path.moveTo(cx, cy + hs);
        path.lineTo(kx, ky);
        double rad = Math.toRadians(a);
        float len = hs * (Math.abs(a) > 100 ? 0.75f : 0.95f);
        float ex = kx + (float) Math.sin(rad) * len, ey = ky - (float) Math.cos(rad) * len;
        path.lineTo(ex, ey);
        c.drawPath(path, icon);
        head(c, ex, ey, a);
    }

    /** Filled arrow head with its tip at (x, y), pointing {@code deg} clockwise from up. */
    private void head(Canvas c, float x, float y, float deg) {
        float L = 9 * d, W = 7.5f * d;
        c.save();
        c.rotate(deg, x, y);
        Path p = new Path();
        p.moveTo(x, y - L * 0.35f);
        p.lineTo(x + W, y + L * 0.65f);
        p.lineTo(x - W, y + L * 0.65f);
        p.close();
        c.drawPath(p, iconHead);
        c.restore();
    }
}
