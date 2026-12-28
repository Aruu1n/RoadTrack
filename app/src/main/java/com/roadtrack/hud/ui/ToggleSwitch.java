package com.roadtrack.hud.ui;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Flat, square-cornered on/off switch: cyan track with a black block when on, grey when off. */
public class ToggleSwitch extends View {

    public interface OnCheckedChangeListener {
        void onCheckedChanged(boolean checked);
    }

    private static final int TRACK_OFF = 0xFF1E2328;
    private static final int TRACK_ON = 0xFF1AF0FF;
    private static final int BORDER_OFF = 0xFF2E353C;
    private static final int KNOB_OFF = 0xFF7D848C;
    private static final int KNOB_ON = 0xFF000000;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArgbEvaluator argb = new ArgbEvaluator();
    private final RectF rect = new RectF();
    private final float density;

    private boolean checked;
    private float pos; // 0 = off, 1 = on
    private ValueAnimator anim;
    private OnCheckedChangeListener listener;

    public ToggleSwitch(Context context) {
        this(context, null);
    }

    public ToggleSwitch(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(density);
        setClickable(true);
        setFocusable(true);
        setOnClickListener(v -> {
            setChecked(!checked, true);
            if (listener != null) listener.onCheckedChanged(checked);
        });
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        listener = l;
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean on, boolean animate) {
        if (anim != null) anim.cancel();
        checked = on;
        float target = on ? 1f : 0f;
        if (!animate) {
            pos = target;
            invalidate();
            return;
        }
        anim = ValueAnimator.ofFloat(pos, target);
        anim.setDuration(160);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            pos = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(resolveSize(Math.round(44 * density), widthMeasureSpec),
                resolveSize(Math.round(22 * density), heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float r = 2 * density;
        float half = density / 2f;
        rect.set(half, half, w - half, h - half);
        track.setColor((int) argb.evaluate(pos, TRACK_OFF, TRACK_ON));
        canvas.drawRoundRect(rect, r, r, track);
        border.setColor((int) argb.evaluate(pos, BORDER_OFF, TRACK_ON));
        canvas.drawRoundRect(rect, r, r, border);

        float inset = 3 * density;
        float size = h - 2 * inset;
        float x = inset + (w - 2 * inset - size) * pos;
        knob.setColor((int) argb.evaluate(pos, KNOB_OFF, KNOB_ON));
        rect.set(x, inset, x + size, inset + size);
        canvas.drawRoundRect(rect, density, density, knob);
    }
}
