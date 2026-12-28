package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.roadtrack.hud.R;

import java.util.ArrayList;
import java.util.List;

/** Segmented control: flat dark track, equal-width segments, selected one lit with a cyan underline. */
public class SegmentedControl extends LinearLayout {

    public interface OnSelectListener {
        void onSelect(int index);
    }

    private static final int TEXT_ON = 0xFFF2F5F7;
    private static final int TEXT_OFF = 0xFF7D848C;

    private final List<TextView> items = new ArrayList<>();
    private final float density;
    private int selected = -1;
    private OnSelectListener listener;

    public SegmentedControl(Context context) {
        this(context, null);
    }

    public SegmentedControl(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        setOrientation(HORIZONTAL);
        setBackgroundResource(R.drawable.seg_track);
        int p = dp(2);
        setPadding(p, p, p, p);
    }

    public void setOptions(String... labels) {
        removeAllViews();
        items.clear();
        for (int i = 0; i < labels.length; i++) {
            TextView t = new TextView(getContext());
            t.setText(labels[i]);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            t.setLetterSpacing(0.08f);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            t.setGravity(Gravity.CENTER);
            t.setMinWidth(dp(44));
            boolean many = labels.length > 4; // five short words in one row: tighter, never broken
            t.setPadding(dp(many ? 2 : 8), dp(9), dp(many ? 2 : 8), dp(9));
            t.setMaxLines(1);
            if (many) t.setLetterSpacing(0.02f);
            t.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, TypedValue.COMPLEX_UNIT_SP);
            final int index = i;
            t.setOnClickListener(v -> {
                if (index == selected) return;
                setSelectedIndex(index);
                if (listener != null) listener.onSelect(index);
            });
            addView(t, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)); // equal widths
            items.add(t);
        }
        applyState();
    }

    public void setOnSelectListener(OnSelectListener l) {
        listener = l;
    }

    public void setSelectedIndex(int index) {
        selected = index;
        applyState();
    }

    private void applyState() {
        for (int i = 0; i < items.size(); i++) {
            TextView t = items.get(i);
            boolean on = i == selected;
            t.setBackgroundResource(on ? R.drawable.seg_thumb : 0);
            t.setTextColor(on ? TEXT_ON : TEXT_OFF);
        }
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
