package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/**
 * One-line tracking status: a glowing dot, "READY" (green) or "NOT READY"
 * (red), and a short reason in grey ("GPS ±4 m", "NO GPS", "OFF ROUTE"...).
 * Scales to fit its container.
 */
public class StatusView extends View {

    private static final int GREEN = 0xFF2BE36F;
    private static final int RED = 0xFFFF3B30;
    private static final float DOT = 0.62f;        // dot diameter, in text sizes
    private static final float DOT_GAP = 0.40f;
    private static final float REASON_SIZE = 0.55f;
    private static final float REASON_GAP = 0.55f;

    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint main = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reasonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean ready = false;
    private String reason = "STARTING";

    public StatusView(Context context) {
        this(context, null);
    }

    public StatusView(Context context, AttributeSet attrs) {
        super(context, attrs);
        main.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        main.setLetterSpacing(0.08f);
        reasonPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        reasonPaint.setColor(0xFF9BA1A8);
        reasonPaint.setLetterSpacing(0.05f);
    }

    public void setStatus(boolean isReady, String why) {
        if (why == null) why = "";
        if (isReady == ready && why.equals(reason)) return;
        ready = isReady;
        reason = why;
        invalidate();
    }

    public boolean isReady() {
        return ready;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float aw = getWidth() - getPaddingLeft() - getPaddingRight();
        float ah = getHeight() - getPaddingTop() - getPaddingBottom();
        if (aw <= 0 || ah <= 0) return;

        int color = ready ? GREEN : RED;
        String label = ready ? "READY" : "NOT READY";

        // Measure at text size 100 and scale: everything is proportional to the text size.
        main.setTextSize(100f);
        reasonPaint.setTextSize(100f * REASON_SIZE);
        float mainW = main.measureText(label) / 100f;
        float reasonW = reason.isEmpty() ? 0 : reasonPaint.measureText(reason) / 100f;
        float units = DOT + DOT_GAP + mainW + (reason.isEmpty() ? 0 : REASON_GAP + reasonW);

        float size = Math.min(ah * 0.50f, aw * 0.92f / units);
        if (size <= 0) return;
        float x = getPaddingLeft() + (aw - units * size) / 2f;
        float cy = getPaddingTop() + ah / 2f;

        int glow = (color & 0x00FFFFFF) | 0x99000000;
        dot.setColor(color);
        dot.setShadowLayer(size * 0.35f, 0, 0, glow);
        canvas.drawCircle(x + DOT * size / 2f, cy, DOT * size / 2f, dot);
        x += (DOT + DOT_GAP) * size;

        main.setTextSize(size);
        main.setColor(color);
        main.setShadowLayer(size * 0.18f, 0, 0, glow);
        float baseline = cy - (main.descent() + main.ascent()) / 2f;
        canvas.drawText(label, x, baseline, main);
        x += (mainW + REASON_GAP) * size;

        if (!reason.isEmpty()) {
            reasonPaint.setTextSize(size * REASON_SIZE);
            canvas.drawText(reason, x, baseline, reasonPaint);
        }
    }
}
