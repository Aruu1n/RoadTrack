package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Phone battery container: optional battery icon + percentage in seven-segment digits.
 *
 * - 20 % and below: amber; 10 % and below: red and flashing (unless charging).
 * - Plugged in: lightning bolt in the icon and a small CHARGING label (CHARGED when
 *   full), green unless the charging colour is switched off.
 */
public class BatteryView extends LinearLayout {

    private static final long FLASH_MS = 500;
    private static final float DIM_ALPHA = 0.12f;
    private static final int LABEL_PLAIN = 0xFF9BA1A8;

    private final BatteryIconView icon;
    private final SevenSegmentView percent;
    private final TextView label;

    private int level = -1;
    private boolean charging;
    private boolean full;
    private boolean chargeColor = true;
    private boolean flashing;
    private boolean flashOn = true;

    private final Runnable flashTick = new Runnable() {
        @Override
        public void run() {
            if (!flashing) return;
            flashOn = !flashOn;
            float a = flashOn ? 1f : DIM_ALPHA;
            icon.setAlpha(a);
            percent.setAlpha(a);
            postDelayed(this, FLASH_MS);
        }
    };

    public BatteryView(Context context) {
        this(context, null);
    }

    public BatteryView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER);
        setBackgroundColor(0xFF000000);

        icon = new BatteryIconView(context);
        addView(icon, new LayoutParams(0, LayoutParams.MATCH_PARENT, 0.6f));

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(VERTICAL);
        column.setGravity(Gravity.CENTER);

        percent = new SevenSegmentView(context);
        percent.setUnit("%");
        percent.setText("--");
        column.addView(percent, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        label = new TextView(context);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setLetterSpacing(0.16f);
        label.setGravity(Gravity.CENTER);
        label.setIncludeFontPadding(false);
        label.setVisibility(GONE);
        column.addView(label, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        addView(column, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1.4f));
    }

    /** Show or hide the battery icon; the percentage takes the whole box when hidden. */
    public void setShowIcon(boolean show) {
        icon.setVisibility(show ? VISIBLE : GONE);
    }

    /** false = charging shown in plain white instead of green/yellow. */
    public void setChargingColor(boolean on) {
        chargeColor = on;
        icon.setChargingColor(on);
        refresh();
    }

    /**
     * @param levelPercent 0-100
     * @param pluggedIn    connected to a charger
     * @param isFull       battery reports full
     */
    public void setBattery(int levelPercent, boolean pluggedIn, boolean isFull) {
        level = levelPercent;
        charging = pluggedIn;
        full = isFull;
        refresh();
    }

    private void refresh() {
        if (level < 0) return;
        icon.setState(level, charging);
        percent.setText(String.valueOf(level));
        percent.setLitColor(BatteryIconView.colorFor(level, charging, chargeColor));
        if (charging) {
            label.setText(full ? "CHARGED" : "CHARGING");
            label.setTextColor(chargeColor ? BatteryIconView.COLOR_CHARGING : LABEL_PLAIN);
            label.setVisibility(VISIBLE);
        } else {
            label.setVisibility(GONE);
        }
        setFlashing(!charging && level <= 10);
    }

    private void setFlashing(boolean on) {
        if (on == flashing) return;
        flashing = on;
        removeCallbacks(flashTick);
        flashOn = true;
        icon.setAlpha(1f);
        percent.setAlpha(1f);
        if (on && isAttachedToWindow()) postDelayed(flashTick, FLASH_MS);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // Size-dependent padding and label set here, before the children are measured,
        // so they are laid out with them (setting them later shifts content off the edge).
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        int pad = Math.round(Math.min(w, h) * 0.06f);
        if (getPaddingLeft() != pad || getPaddingTop() != pad) setPadding(pad, pad, pad, pad);
        // Small label: a tenth of the box height, capped so it never dominates.
        float cap = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, getResources().getDisplayMetrics());
        float px = Math.max(7f, Math.min(h * 0.10f, cap));
        if (Math.abs(label.getTextSize() - px) > 0.5f) label.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (flashing) postDelayed(flashTick, FLASH_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(flashTick);
        super.onDetachedFromWindow();
    }
}
