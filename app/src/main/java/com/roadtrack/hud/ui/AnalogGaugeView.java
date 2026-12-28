package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.FrameLayout;

import java.util.Locale;

/**
 * The analog speed style: a round gauge with a needle, drawn in the HUD's black theme,
 * with the same seven-segment digits in the middle. The needle glides between GPS fixes
 * (they arrive about once a second) instead of jumping. The scale runs to 180 km/h and
 * widens to 320 km/h when you go past 165, so everyday speeds still use most of the dial.
 */
public class AnalogGaugeView extends FrameLayout {

    private static final float START = 135f, SWEEP = 270f;
    private static final int BLUE = 0xFF3D8BFF, CYAN = 0xFF3EE6FF, RED = 0xFFFF3B30, GREY = 0xFF6B7280;

    private final SevenSegmentView digits;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needleGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint limitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private final Path path = new Path();

    private float target, shown, scale = 180f;
    private int limit;
    private boolean alert, hasSpeed;
    private long lastFrame;
    private float cx, cy, radius;

    public AnalogGaugeView(Context context) {
        this(context, null);
    }

    public AnalogGaugeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        setBackgroundColor(Color.BLACK);
        digits = new SevenSegmentView(context, null);
        digits.setUnit("km/h");
        digits.setText("000", 2);
        addView(digits, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        track.setStyle(Paint.Style.STROKE);
        track.setColor(0xFF1A1D24);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeCap(Paint.Cap.ROUND);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        tick.setStrokeCap(Paint.Cap.ROUND);
        label.setColor(0xFFB8BEC9);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        needle.setColor(RED);
        needleGlow.setColor(0x55FF3B30);
        cap.setStyle(Paint.Style.FILL);
        limitPaint.setStyle(Paint.Style.STROKE);
        limitPaint.setColor(RED);
        limitPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    /** km/h; NaN when there is no speed (no GPS). */
    public void setSpeed(double kmh) {
        hasSpeed = !Double.isNaN(kmh);
        target = hasSpeed ? (float) Math.max(0, kmh) : 0f;
        if (getVisibility() == VISIBLE) postInvalidateOnAnimation();
    }

    public void setLimit(int kmh) {
        if (limit == kmh) return;
        limit = kmh;
        invalidate();
    }

    public void setAlert(boolean on) {
        if (alert == on) return;
        alert = on;
        digits.setAlert(on);
        invalidate();
    }

    public void setGhost(boolean show) {
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec), h = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(w, h);
        geometry(w, h);
        digits.measure(MeasureSpec.makeMeasureSpec(Math.round(radius * 1.25f), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.round(radius * 0.6f), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        // The digits sit in the dial's open lower half, sized from the dial (not the box).
        int dw = digits.getMeasuredWidth(), dh = digits.getMeasuredHeight();
        int x = Math.round(cx - dw / 2f), y = Math.round(cy + radius * 0.14f);
        digits.layout(x, y, x + dw, y + dh);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        geometry(w, h);
    }

    private void geometry(int w, int h) {
        // The dial (open at the bottom) is about 1.86 radii tall; fit it in any box shape, centred.
        float pad = Math.min(w, h) * 0.05f;
        radius = Math.max(1f, Math.min((w - 2 * pad) / 2f, (h - 2 * pad) / 1.86f));
        cx = w / 2f;
        cy = pad + radius + (h - 2 * pad - 1.86f * radius) / 2f;
        arc.set(cx - radius, cy - radius, cx + radius, cy + radius);
        float stroke = radius * 0.075f;
        track.setStrokeWidth(stroke);
        fill.setStrokeWidth(stroke);
        glow.setStrokeWidth(stroke * 3.2f);
        limitPaint.setStrokeWidth(stroke * 0.55f);
        label.setTextSize(radius * 0.13f);
    }

    private float angleOf(float kmh) {
        return START + SWEEP * Math.max(0, Math.min(1, kmh / scale));
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        // Glide toward the latest fix (fixes come about once a second).
        float k = 1f - (float) Math.exp(-dt / 0.28f);
        shown += (target - shown) * k;
        float wantScale = shown > 165 || target > 175 ? 320f : 180f;
        scale += (wantScale - scale) * (1f - (float) Math.exp(-dt / 0.35f));
        boolean moving = Math.abs(target - shown) > 0.05f || Math.abs(wantScale - scale) > 0.2f;

        int v = Math.round(shown);
        digits.setText(hasSpeed ? String.format(Locale.US, "%03d", Math.min(999, v)) : "   ", v < 10 ? 2 : v < 100 ? 1 : 0);

        // Background ring and ticks.
        c.drawArc(arc, START, SWEEP, false, track);
        float major = scale > 250 ? 40 : 20;
        float redFrom = scale * 0.875f;
        for (float s = 0; s <= scale + 0.1f; s += major / 2) {
            boolean big = Math.abs(s % major) < 0.1f;
            double a = Math.toRadians(angleOf(s));
            float r1 = radius * (big ? 0.80f : 0.84f), r2 = radius * 0.90f;
            tick.setColor(s >= redFrom ? RED : big ? 0xFFE5E7EB : GREY);
            tick.setStrokeWidth(radius * (big ? 0.028f : 0.016f));
            c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                    cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, tick);
            if (big) {
                float rl = radius * 0.66f;
                label.setColor(s >= redFrom ? RED : 0xFFB8BEC9);
                c.drawText(String.valueOf(Math.round(s)), cx + (float) Math.cos(a) * rl,
                        cy + (float) Math.sin(a) * rl + label.getTextSize() * 0.36f, label);
            }
        }

        // Lit arc up to the speed: blue to cyan, red when over the limit.
        float end = angleOf(shown);
        if (end > START + 0.5f) {
            int a0 = alert ? 0xFFB3261E : BLUE, a1 = alert ? RED : CYAN;
            float frac = Math.max(0.01f, Math.min(0.99f, (end - START) / 360f));
            SweepGradient g = new SweepGradient(cx, cy, new int[]{a0, a1, a1}, new float[]{0f, frac, 1f});
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setRotate(START, cx, cy); // the gradient starts where the dial starts
            g.setLocalMatrix(m);
            fill.setShader(g);
            glow.setShader(g);
            glow.setAlpha(60);
            c.drawArc(arc, START, end - START, false, glow);
            c.drawArc(arc, START, end - START, false, fill);
        }

        // Speed limit: a red notch on the ring.
        if (limit > 0 && limit <= scale) {
            float la = angleOf(limit);
            c.drawArc(arc, la - 1.2f, 2.4f, false, limitPaint);
        }

        // Needle with a soft glow, and the centre cap.
        double na = Math.toRadians(end);
        float tip = radius * 0.86f, tail = radius * 0.12f, half = radius * 0.03f;
        float dx = (float) Math.cos(na), dy = (float) Math.sin(na);
        path.reset();
        path.moveTo(cx + dx * tip, cy + dy * tip);
        path.lineTo(cx - dy * half - dx * tail, cy + dx * half - dy * tail);
        path.lineTo(cx + dy * half - dx * tail, cy - dx * half - dy * tail);
        path.close();
        needleGlow.setStrokeWidth(half * 5);
        needleGlow.setStyle(Paint.Style.STROKE);
        needleGlow.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(cx, cy, cx + dx * tip * 0.95f, cy + dy * tip * 0.95f, needleGlow);
        c.drawPath(path, needle);
        cap.setShader(new LinearGradient(cx, cy - radius * 0.1f, cx, cy + radius * 0.1f, 0xFF2A2E37, 0xFF0B0C10, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, radius * 0.09f, cap);
        cap.setShader(null);
        cap.setColor(RED);
        c.drawCircle(cx, cy, radius * 0.025f, cap);

        if (moving) postInvalidateOnAnimation();
        else lastFrame = 0;
    }
}
