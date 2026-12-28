package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewOutlineProvider;

/**
 * Sits between the HUD map and the car dot.
 *
 * - Shape: the map container is clipped to a rounded box or a circle
 *   (see {@link #outlineFor}).
 * - Edge fade: the map melts into black towards its edges, so on the windshield it
 *   seems to sink into the dark instead of ending at a hard line (a depth effect).
 *   The gradient eases out (fast at the rim, slow inwards) so no band is visible.
 */
public class MapFadeView extends View {

    // Fade width at strength 0..1: fraction of the radius (circle) or shorter side (box).
    private static final float CIRCLE_FADE_MIN = 0.10f, CIRCLE_FADE_MAX = 0.70f;
    private static final float BOX_FADE_MIN = 0.06f, BOX_FADE_MAX = 0.40f;

    // Eased black ramp from the edge (index 0) inwards: avoids a visible "band".
    private static final int[] RAMP = {0xFF000000, 0xD9000000, 0x8C000000, 0x40000000, 0x12000000, 0x00000000};
    private static final float[] RAMP_POS = {0f, 0.15f, 0.38f, 0.62f, 0.84f, 1f};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint black = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mask = new Path();
    private boolean circle;
    private boolean fade = true;
    private float strength = 0.4f; // 0..1, sidebar "Fade strength"

    public MapFadeView(Context context) {
        this(context, null);
    }

    public MapFadeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        setClickable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setCircle(boolean isCircle) {
        circle = isCircle;
        invalidate();
    }

    /** 0..1: how wide and deep the fade is (0 = thin rim, 1 = deep fade into the middle). */
    public void setStrength(float s) {
        strength = Math.max(0f, Math.min(1f, s));
        invalidate();
    }

    public void setFade(boolean on) {
        fade = on;
        invalidate();
    }

    /** Clip outline for the map container: a circle, or the rounded box. */
    public static ViewOutlineProvider outlineFor(boolean circle, float boxRadiusPx) {
        return new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                int w = v.getWidth(), h = v.getHeight();
                if (circle) {
                    int r = Math.min(w, h) / 2;
                    o.setOval(w / 2 - r, h / 2 - r, w / 2 + r, h / 2 + r);
                } else {
                    o.setRoundRect(0, 0, w, h, boxRadiusPx);
                }
            }
        };
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;

        if (circle) {
            float cx = w / 2f, cy = h / 2f, r = Math.min(w, h) / 2f;
            // Pure black outside the circle. The live map (a TextureView) is not reliably
            // clipped to an oval outline, and on the AMOLED black is the same as "nothing".
            mask.reset();
            mask.setFillType(Path.FillType.EVEN_ODD);
            mask.addRect(-1, -1, w + 1, h + 1, Path.Direction.CW);
            mask.addCircle(cx, cy, r, Path.Direction.CW);
            black.setColor(0xFF000000);
            canvas.drawPath(mask, black);
            if (!fade) return;
            final float CIRCLE_FADE = CIRCLE_FADE_MIN + (CIRCLE_FADE_MAX - CIRCLE_FADE_MIN) * strength;
            // Radial: transparent inside, ramp over the outer CIRCLE_FADE of the radius.
            int n = RAMP.length;
            int[] colors = new int[n + 1];
            float[] pos = new float[n + 1];
            colors[0] = 0x00000000;
            pos[0] = 0f;
            for (int i = 0; i < n; i++) {
                colors[i + 1] = RAMP[n - 1 - i];
                pos[i + 1] = 1f - CIRCLE_FADE * RAMP_POS[n - 1 - i];
            }
            paint.setShader(new RadialGradient(cx, cy, r, colors, pos, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r + 1, paint);
        } else {
            // Black outside the rounded corners, for the same reason as the circle.
            float cr = 22 * getResources().getDisplayMetrics().density;
            mask.reset();
            mask.setFillType(Path.FillType.EVEN_ODD);
            mask.addRect(-1, -1, w + 1, h + 1, Path.Direction.CW);
            mask.addRoundRect(0, 0, w, h, cr, cr, Path.Direction.CW);
            black.setColor(0xFF000000);
            canvas.drawPath(mask, black);
            if (!fade) return;
            float band = Math.min(w, h) * (BOX_FADE_MIN + (BOX_FADE_MAX - BOX_FADE_MIN) * strength);
            edge(canvas, 0, 0, 0, band, 0, 0, w, band);          // top
            edge(canvas, 0, h, 0, h - band, 0, h - band, w, h);  // bottom
            edge(canvas, 0, 0, band, 0, 0, 0, band, h);          // left
            edge(canvas, w, 0, w - band, 0, w - band, 0, w, h);  // right
        }
        paint.setShader(null);
    }

    /** One edge: gradient from (x0,y0) [black] to (x1,y1) [clear], drawn over a rect. */
    private void edge(Canvas c, float x0, float y0, float x1, float y1,
                      float l, float t, float r, float b) {
        paint.setShader(new LinearGradient(x0, y0, x1, y1, RAMP, RAMP_POS, Shader.TileMode.CLAMP));
        c.drawRect(l, t, r, b, paint);
    }
}
