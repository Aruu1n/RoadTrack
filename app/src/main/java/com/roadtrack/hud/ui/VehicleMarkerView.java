package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * The car: a red puck with a soft glow. In 3D it lies back on the road with the camera tilt.
 * Always red; whether the position is GPS-accurate is shown by the status box.
 */
public class VehicleMarkerView extends View {

    private static final int RED = 0xFFE3141C;

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float tiltDeg = 0;

    public VehicleMarkerView(Context context) {
        this(context, null);
    }

    public VehicleMarkerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        discPaint.setColor(RED);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(0xFFFF8080);
    }

    /** Kept for the GPS / network position callers; the puck is always red. */
    public void setActive(boolean isActive) {
    }

    /** Camera tilt in degrees (0 = top-down), so the puck lies on the road in 3D. */
    public void setTilt(double degrees) {
        float t = (float) Math.max(0, Math.min(80, degrees));
        if (Math.abs(t - tiltDeg) < 0.5f) return;
        tiltDeg = t;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w == 0 || h == 0) return;
        float r = Math.min(w, h) / 2f;
        glowPaint.setShader(new RadialGradient(0, 0, r,
                new int[]{0x99FF1A1A, 0x33FF1A1A, 0x00000000},
                new float[]{0.3f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        ringPaint.setStrokeWidth(r * 0.06f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = Math.min(getWidth(), getHeight()) / 2f;
        float squash = (float) Math.cos(Math.toRadians(tiltDeg));

        // Disc and glow, flat on the map.
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(1f, 0.62f + 0.38f * squash); // lies back a little, stays round enough to read
        canvas.drawCircle(0, 0, r, glowPaint);
        canvas.drawCircle(0, 0, r * 0.40f, discPaint);
        canvas.drawCircle(0, 0, r * 0.40f, ringPaint);
        canvas.restore();

    }
}
