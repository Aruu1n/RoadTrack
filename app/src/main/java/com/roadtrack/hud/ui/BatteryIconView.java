package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Horizontal battery outline whose inside fills with the charge level.
 * While charging, the fill turns green and a lightning bolt is drawn on top.
 * Keeps its proportions and centres itself in whatever space it gets.
 */
public class BatteryIconView extends View {

    public static final int COLOR_NORMAL = 0xFFF2F5F7;
    public static final int COLOR_LOW = 0xFFFFB020;      // 11-20 %
    public static final int COLOR_CRITICAL = 0xFFFF3B30; // 10 % and below
    public static final int COLOR_CHARGING = 0xFF2BE36F;
    private static final int COLOR_BOLT = 0xFFFFD23F;

    // Bolt outline in a 1x1 box.
    private static final float[] BOLT = {
            0.60f, 0.00f, 0.16f, 0.58f, 0.46f, 0.58f, 0.38f, 1.00f,
            0.84f, 0.40f, 0.54f, 0.40f, 0.64f, 0.00f};

    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bolt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boltEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();

    private int level = 100;
    private boolean charging = false;
    private boolean chargeColor = true;

    public BatteryIconView(Context context) {
        this(context, null);
    }

    public BatteryIconView(Context context, AttributeSet attrs) {
        super(context, attrs);
        outline.setStyle(Paint.Style.STROKE);
        bolt.setColor(COLOR_BOLT);
        boltEdge.setStyle(Paint.Style.STROKE);
        boltEdge.setColor(0xFF000000);
        boltEdge.setStrokeJoin(Paint.Join.ROUND);
    }

    /** false = draw the charging state in plain white (black bolt) instead of green/yellow. */
    public void setChargingColor(boolean on) {
        chargeColor = on;
        invalidate();
    }

    public void setState(int levelPercent, boolean isCharging) {
        level = Math.max(0, Math.min(100, levelPercent));
        charging = isCharging;
        invalidate();
    }

    /** Colour for the current state, shared with the percentage digits. */
    public static int colorFor(int level, boolean charging, boolean chargeColor) {
        if (charging) return chargeColor ? COLOR_CHARGING : COLOR_NORMAL;
        if (level <= 10) return COLOR_CRITICAL;
        if (level <= 20) return COLOR_LOW;
        return COLOR_NORMAL;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth() - getPaddingLeft() - getPaddingRight();
        float h = getHeight() - getPaddingTop() - getPaddingBottom();
        if (w <= 0 || h <= 0) return;

        // Body is 2:1; the terminal nub adds a little on the right.
        float bodyH = Math.min(h * 0.40f, w / 2.25f);
        float bodyW = bodyH * 2f;
        float nubW = bodyH * 0.14f, nubH = bodyH * 0.40f, nubGap = bodyH * 0.05f;
        float x0 = getPaddingLeft() + (w - (bodyW + nubGap + nubW)) / 2f;
        float y0 = getPaddingTop() + (h - bodyH) / 2f;
        float stroke = Math.max(1.5f, bodyH * 0.085f);
        int color = colorFor(level, charging, chargeColor);

        // Outline
        outline.setStrokeWidth(stroke);
        outline.setColor(charging ? COLOR_NORMAL : (level <= 10 ? COLOR_CRITICAL : COLOR_NORMAL));
        float half = stroke / 2f;
        rect.set(x0 + half, y0 + half, x0 + bodyW - half, y0 + bodyH - half);
        float r = bodyH * 0.16f;
        canvas.drawRoundRect(rect, r, r, outline);

        // Terminal nub
        fill.setColor(outline.getColor());
        rect.set(x0 + bodyW + nubGap, y0 + (bodyH - nubH) / 2f, x0 + bodyW + nubGap + nubW, y0 + (bodyH + nubH) / 2f);
        canvas.drawRoundRect(rect, nubW * 0.35f, nubW * 0.35f, fill);

        // Level fill (always at least a sliver so 1 % is visible)
        float inset = stroke * 1.9f;
        float innerW = bodyW - 2 * inset;
        float fw = Math.max(innerW * 0.04f, innerW * level / 100f);
        fill.setColor(color);
        rect.set(x0 + inset, y0 + inset, x0 + inset + fw, y0 + bodyH - inset);
        canvas.drawRoundRect(rect, r * 0.4f, r * 0.4f, fill);

        // Lightning bolt while charging
        if (charging) {
            float bh = bodyH * 0.86f, bw = bh * 0.62f;
            float bx = x0 + (bodyW - bw) / 2f, by = y0 + (bodyH - bh) / 2f;
            path.reset();
            for (int i = 0; i < BOLT.length; i += 2) {
                float px = bx + BOLT[i] * bw, py = by + BOLT[i + 1] * bh;
                if (i == 0) path.moveTo(px, py);
                else path.lineTo(px, py);
            }
            path.close();
            boltEdge.setStrokeWidth(Math.max(2f, bodyH * 0.07f));
            if (chargeColor) {
                canvas.drawPath(path, boltEdge); // black edge keeps it readable over the fill
                bolt.setColor(COLOR_BOLT);
            } else {
                bolt.setColor(0xFF000000); // plain: black bolt cut out of the white fill
            }
            canvas.drawPath(path, bolt);
        }
    }
}
