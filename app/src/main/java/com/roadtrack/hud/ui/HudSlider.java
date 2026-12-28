package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * Flat, square-cornered slider (MIN..100 %) matching the sidebar: thin dark track,
 * filled part in the accent colour, small square knob. Reports while dragging.
 */
public class HudSlider extends View {

    public interface OnChangeListener {
        void onChange(int percent, boolean fromUser);
    }

    public static final int MIN = 10; // never fully invisible

    private static final int TRACK = 0xFF1E2328;
    private static final int KNOB = 0xFFF2F5F7;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;

    private int value = 100;
    private int min = MIN, max = 100;
    private OnChangeListener listener;

    public HudSlider(Context context) {
        this(context, null);
    }

    public HudSlider(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        track.setColor(TRACK);
        fill.setColor(0xFF1AF0FF);
        knob.setColor(KNOB);
        setFocusable(true);
    }

    /** Colour of the filled part (e.g. blue for the route, red for the car dot). */
    public void setAccent(int color) {
        fill.setColor(color);
        invalidate();
    }

    public void setOnChangeListener(OnChangeListener l) {
        listener = l;
    }

    /** Value range (default MIN..100). */
    public void setRange(int lo, int hi) {
        min = lo;
        max = Math.max(lo + 1, hi);
        value = Math.max(min, Math.min(max, value));
        invalidate();
    }

    public int getValue() {
        return value;
    }

    public void setValue(int percent) {
        value = Math.max(min, Math.min(max, percent));
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(resolveSize(Math.round(160 * density), widthMeasureSpec),
                resolveSize(Math.round(30 * density), heightMeasureSpec));
    }

    private float knobSize() {
        return 14 * density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float k = knobSize();
        float left = k / 2f, right = getWidth() - k / 2f;
        float cy = getHeight() / 2f;
        float th = 3 * density;
        float x = left + (right - left) * (value - min) / (float) (max - min);

        rect.set(left, cy - th / 2, right, cy + th / 2);
        canvas.drawRoundRect(rect, density, density, track);
        rect.set(left, cy - th / 2, x, cy + th / 2);
        canvas.drawRoundRect(rect, density, density, fill);
        rect.set(x - k / 2, cy - k / 2, x + k / 2, cy + k / 2);
        canvas.drawRoundRect(rect, 2 * density, 2 * density, knob);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true); // don't let the sidebar scroll
                // fall through
            case MotionEvent.ACTION_MOVE: {
                float k = knobSize();
                float t = (e.getX() - k / 2f) / (getWidth() - k);
                int v = Math.round(min + Math.max(0f, Math.min(1f, t)) * (max - min));
                if (v != value) {
                    value = v;
                    invalidate();
                    if (listener != null) listener.onChange(value, true);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
        }
        return super.onTouchEvent(e);
    }
}
