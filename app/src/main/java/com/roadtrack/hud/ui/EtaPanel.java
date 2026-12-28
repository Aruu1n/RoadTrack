package com.roadtrack.hud.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ImageView;

import com.roadtrack.hud.R;

/**
 * The ETA container: [finish flag |] minutes left | kilometres left (flag optional).
 *
 * Lays itself out in a row when its box is wide and in a column when the box
 * is closer to square or tall, so the digits stay large at any size.
 */
public class EtaPanel extends ChamferPanelView {

    public final SevenSegmentView minutes;
    public final SevenSegmentView distance;
    private final ImageView flag;
    private final View divider1;
    private final View divider2;
    private final float density;

    public EtaPanel(Context context) {
        this(context, null);
    }

    public EtaPanel(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;

        flag = new ImageView(context);
        flag.setImageResource(R.drawable.ic_flag);
        flag.setScaleType(ImageView.ScaleType.FIT_CENTER);
        flag.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        minutes = new SevenSegmentView(context);
        minutes.setUnit("MIN");
        minutes.setText("--");
        distance = new SevenSegmentView(context);
        distance.setUnit("KM");
        distance.setText("--");

        divider1 = divider(context);
        divider2 = divider(context);

        addView(flag, new LayoutParams(0, 0));
        addView(divider1, new LayoutParams(0, 0));
        addView(minutes, new LayoutParams(0, 0));
        addView(divider2, new LayoutParams(0, 0));
        addView(distance, new LayoutParams(0, 0));
    }

    /** Show or hide the finish flag (and the divider next to it). */
    public void setShowFlag(boolean show) {
        int v = show ? VISIBLE : GONE;
        flag.setVisibility(v);
        divider1.setVisibility(v);
    }

    private static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(c.getColor(R.color.hud_divider));
        return v;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        boolean row = w >= h * 1.6f;
        if ((getOrientation() == HORIZONTAL) != row) setOrientation(row ? HORIZONTAL : VERTICAL);

        // Keep the content inside the cut corners.
        int pad = Math.round(Math.min(w, h) * 0.10f);
        if (getPaddingLeft() != pad || getPaddingTop() != pad) setPadding(pad, pad, pad, pad);

        int m = Math.round(3 * density);
        content(flag, row, row ? 0.6f : 0.5f, m);
        content(minutes, row, 1f, m);
        content(distance, row, 1f, m);

        int line = Math.max(1, Math.round(density));
        for (View d : new View[]{divider1, divider2}) {
            LayoutParams lp = (LayoutParams) d.getLayoutParams();
            lp.weight = 0;
            if (row) {
                lp.width = line;
                lp.height = LayoutParams.MATCH_PARENT;
                int v = Math.round(h * 0.18f);
                lp.setMargins(0, v, 0, v);
            } else {
                lp.width = LayoutParams.MATCH_PARENT;
                lp.height = line;
                int hm = Math.round(w * 0.15f);
                lp.setMargins(hm, 0, hm, 0);
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** Mutates the existing params (no setLayoutParams during measure). */
    private static void content(View v, boolean row, float weight, int margin) {
        LayoutParams lp = (LayoutParams) v.getLayoutParams();
        lp.weight = weight;
        lp.width = row ? 0 : LayoutParams.MATCH_PARENT;
        lp.height = row ? LayoutParams.MATCH_PARENT : 0;
        lp.setMargins(margin, margin, margin, margin);
    }
}
