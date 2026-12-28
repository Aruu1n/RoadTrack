package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** Small glowing green dot: shows the 3D road hologram is on. */
public final class IndicatorDot extends View {

    private static final int GREEN = 0xFF2BE36F;
    private static final long BLINK_MS = 3000, BLINK_HALF_MS = 250;
    private static final long FLASH_MS = 2000;

    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color = GREEN;
    private long blinkUntil = 0;
    private final Runnable blink = new Runnable() {
        @Override
        public void run() {
            long now = android.os.SystemClock.uptimeMillis();
            if (now >= blinkUntil) {
                setAlpha(1f);
                return;
            }
            setAlpha(((now / BLINK_HALF_MS) % 2 == 0) ? 1f : 0.1f);
            postDelayed(this, BLINK_HALF_MS / 2);
        }
    };

    public IndicatorDot(Context context) {
        this(context, null);
    }

    public IndicatorDot(Context context, AttributeSet attrs) {
        super(context, attrs);
        dot.setColor(GREEN);
    }

    /** Changes the colour (green by default). */
    public void setColor(int c) {
        color = c;
        dot.setColor(c);
        if (getWidth() > 0) onSizeChanged(getWidth(), getHeight(), 0, 0);
        invalidate();
    }

    /** Shows the dot, blinking for a few seconds first; or hides it. */
    public void show(boolean on) {
        removeCallbacks(blink);
        if (on) {
            setVisibility(VISIBLE);
            blinkUntil = android.os.SystemClock.uptimeMillis() + BLINK_MS;
            post(blink);
        } else {
            setAlpha(1f);
            setVisibility(GONE);
        }
    }

    /** Blinks for a couple of seconds (the dot stays visible); does nothing while hidden. */
    public void flash() {
        if (getVisibility() != VISIBLE) return;
        removeCallbacks(blink);
        blinkUntil = android.os.SystemClock.uptimeMillis() + FLASH_MS;
        post(blink);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float r = Math.min(w, h) / 2f;
        halo.setShader(new RadialGradient(w / 2f, h / 2f, r,
                new int[]{(color & 0xFFFFFF) | 0x99000000, (color & 0xFFFFFF) | 0x33000000, color & 0xFFFFFF}, new float[]{0.3f, 0.6f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy);
        c.drawCircle(cx, cy, r, halo);
        c.drawCircle(cx, cy, r * 0.36f, dot);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(blink);
        super.onDetachedFromWindow();
    }
}
