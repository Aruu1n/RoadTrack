package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** Container with chamfered (cut) corners and a pure-black fill (no outline): the ETA panel. */
public class ChamferPanelView extends LinearLayout {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;

    public ChamferPanelView(Context context) {
        this(context, null);
    }

    public ChamferPanelView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        density = getResources().getDisplayMetrics().density;
        fill.setColor(0xFF000000); // true black: AMOLED pixels off, no windshield glare
        stroke.setColor(0xFF80858C);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.3f * density);
        stroke.setStrokeJoin(Paint.Join.MITER);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float s = stroke.getStrokeWidth() / 2f;
        float c = Math.min(h * 0.32f, 18 * density);
        float l = s, t = s, r = w - s, b = h - s;
        path.reset();
        path.moveTo(l + c, t);
        path.lineTo(r - c, t);
        path.lineTo(r, t + c);
        path.lineTo(r, b - c);
        path.lineTo(r - c, b);
        path.lineTo(l + c, b);
        path.lineTo(l, b - c);
        path.lineTo(l, t + c);
        path.close();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawPath(path, fill); // no outline: a bright border glares on the windshield
        super.onDraw(canvas);
    }
}
