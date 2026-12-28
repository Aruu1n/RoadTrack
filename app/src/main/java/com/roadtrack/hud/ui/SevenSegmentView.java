package com.roadtrack.hud.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.View;

import com.roadtrack.hud.R;

/**
 * Italic seven-segment display drawn with paths (no font file needed).
 *
 * Every digit cell first draws all seven segments in a faint "ghost" colour,
 * then the lit segments on top, like a real LCD. Leading characters can be
 * drawn in a dimmer colour (the "0" in "060 km/h"). An optional small unit
 * ("km/h", "MIN") is drawn after the digits.
 *
 * The digits always scale to fit the view, whatever its size, and are centred
 * in it, so the view can be used as a freely resizable container.
 *
 * Supported characters: 0-9, '-', ' ' (blank digit cell), ':' and '.'.
 */
public class SevenSegmentView extends View {

    // Segment bits: a=top, b=upper right, c=lower right, d=bottom, e=lower left, f=upper left, g=middle
    private static final int A = 1, B = 2, C = 4, D = 8, E = 16, F = 32, G = 64;
    private static final int[] DIGITS = {
            A | B | C | D | E | F,          // 0
            B | C,                          // 1
            A | B | G | E | D,              // 2
            A | B | G | C | D,              // 3
            F | G | B | C,                  // 4
            A | F | G | C | D,              // 5
            A | F | G | E | D | C,          // 6
            A | B | C,                      // 7
            A | B | C | D | E | F | G,      // 8
            A | B | C | D | F | G,          // 9
    };

    // Proportions relative to the digit height.
    private static final float DIGIT_W = 0.54f;
    private static final float COLON_W = 0.26f;
    private static final float DOT_W = 0.22f;
    private static final float CHAR_GAP = 0.13f;
    private static final float THICK = 0.115f;
    private static final float SEG_GAP = 0.018f;
    private static final float SKEW = 0.12f;        // italic slant (x shift per unit of height)
    private static final float UNIT_SIZE = 0.30f;   // unit text size
    private static final float UNIT_GAP = 0.12f;    // space between digits and unit
    // Fraction of the view the digits may fill (room for the glow).
    private static final float FIT_H = 0.86f;
    private static final float FIT_W = 0.94f;

    private final Paint litPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghostPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Faint "888" behind the digits, for every seven-segment display (sidebar switch). */
    private static boolean showGhost = true;

    /** Turns the unlit "888" background on or off for all displays; invalidate them afterwards. */
    public static void setShowGhost(boolean show) {
        showGhost = show;
    }

    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint unitPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private String text = "88";
    private int dimLeading = 0;
    private String unit = null;
    private float unitUnits = 0;     // unit width incl. gap, in digit heights
    private boolean glow = true;
    private int litColor;
    private float glowForHeight = -1;

    public SevenSegmentView(Context context) {
        this(context, null);
    }

    public SevenSegmentView(Context context, AttributeSet attrs) {
        super(context, attrs);
        litColor = context.getColor(R.color.hud_lit);
        int ghost = context.getColor(R.color.hud_ghost);
        int dim = context.getColor(R.color.hud_dim);
        String unitText = null;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.SevenSegmentView);
            String t = a.getString(R.styleable.SevenSegmentView_segText);
            if (t != null) text = t;
            unitText = a.getString(R.styleable.SevenSegmentView_segUnit);
            litColor = a.getColor(R.styleable.SevenSegmentView_segLitColor, litColor);
            ghost = a.getColor(R.styleable.SevenSegmentView_segGhostColor, ghost);
            dim = a.getColor(R.styleable.SevenSegmentView_segDimColor, dim);
            glow = a.getBoolean(R.styleable.SevenSegmentView_segGlow, true);
            a.recycle();
        }
        litPaint.setColor(litColor);
        ghostPaint.setColor(ghost);
        dimPaint.setColor(dim);
        unitPaint.setColor(context.getColor(R.color.hud_label));
        unitPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        setUnit(unitText);
    }

    /** Sets the text; the first {@code dimLeading} characters are drawn dimmed. */
    public void setText(String newText, int newDimLeading) {
        if (newText == null) newText = "";
        if (newText.equals(text) && newDimLeading == dimLeading) return;
        boolean relayout = measureUnits(newText) != measureUnits(text);
        text = newText;
        dimLeading = newDimLeading;
        if (relayout) requestLayout();
        invalidate();
    }

    public void setText(String newText) {
        setText(newText, 0);
    }

    private int badge = 0;          // speed-limit sign value; 0 = none
    private boolean alert = false;  // over the limit: digits turn red
    private int normalLit = 0;
    private final Paint badgeRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeText = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** A round speed-limit sign above the unit ("km/h"); 0 hides it. */
    public void setBadge(int value) {
        if (value == badge) return;
        badge = value;
        invalidate();
    }

    /** Red digits while over the speed limit. */
    public void setAlert(boolean on) {
        if (on == alert) return;
        alert = on;
        if (on) {
            normalLit = litColor;
            setLitColor(0xFFFF453A);
        } else if (normalLit != 0) {
            setLitColor(normalLit);
        }
    }

    /** Colour of the lit segments (and their glow). */
    public void setLitColor(int color) {
        if (color == litColor) return;
        litColor = color;
        litPaint.setColor(color);
        glowForHeight = -1; // rebuild the glow in the new colour
        invalidate();
    }

    /** Small label after the digits, or null for none. */
    public void setUnit(String newUnit) {
        if (newUnit != null && newUnit.isEmpty()) newUnit = null;
        if (newUnit == null ? unit == null : newUnit.equals(unit)) return;
        unit = newUnit;
        if (unit == null) {
            unitUnits = 0;
        } else {
            unitPaint.setTextSize(100f);
            unitUnits = UNIT_GAP + unitPaint.measureText(unit) / 100f * UNIT_SIZE;
        }
        requestLayout();
        invalidate();
    }

    private static float charWidth(char c) {
        if (c == ':') return COLON_W;
        if (c == '.') return DOT_W;
        return DIGIT_W;
    }

    /** Digits width in units of digit height (including the italic overhang). */
    private static float measureUnits(String s) {
        float w = 0;
        for (int i = 0; i < s.length(); i++) {
            w += charWidth(s.charAt(i));
            if (i < s.length() - 1) w += CHAR_GAP;
        }
        return w + SKEW;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int h = MeasureSpec.getSize(heightMeasureSpec);
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || h == 0) {
            h = Math.round(40 * getResources().getDisplayMetrics().density);
        }
        int contentH = h - getPaddingTop() - getPaddingBottom();
        int w = Math.round((measureUnits(text) + unitUnits) * contentH) + getPaddingLeft() + getPaddingRight();
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float aw = getWidth() - getPaddingLeft() - getPaddingRight();
        float ah = getHeight() - getPaddingTop() - getPaddingBottom();
        float digitsUnits = measureUnits(text);
        float units = digitsUnits + unitUnits;
        float h = Math.min(ah * FIT_H, aw * FIT_W / units);
        if (h <= 0) return;

        if (glow && Math.abs(h - glowForHeight) > 0.5f) {
            int glowColor = (litColor & 0x00FFFFFF) | 0x90000000;
            litPaint.setShadowLayer(h * 0.07f, 0, 0, glowColor);
            glowForHeight = h;
        }

        // Centre the whole group (digits + unit) in the view.
        float x0 = getPaddingLeft() + (aw - units * h) / 2f;
        float y0 = getPaddingTop() + (ah - h) / 2f;

        canvas.save();
        // Italic: the bottom stays at x0, the top is shifted right by SKEW*h.
        canvas.translate(x0 + SKEW * h, y0);
        canvas.skew(-SKEW, 0);
        float x = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            Paint on = i < dimLeading ? dimPaint : litPaint;
            float cw = charWidth(c) * h;
            if (c == ':') {
                drawColon(canvas, x, cw, h, on);
            } else if (c == '.') {
                drawDot(canvas, x, cw, h, on);
            } else {
                int mask = 0;
                if (c >= '0' && c <= '9') mask = DIGITS[c - '0'];
                else if (c == '-') mask = G;
                drawDigit(canvas, x, cw, h, mask, on);
            }
            x += cw + CHAR_GAP * h;
        }
        canvas.restore();

        if (unit != null) {
            unitPaint.setTextSize(UNIT_SIZE * h);
            canvas.drawText(unit, x0 + (digitsUnits + UNIT_GAP) * h, y0 + h, unitPaint);
        }
        if (badge > 0) {
            // Speed-limit sign: red ring, black middle, white number, above the unit.
            float uw = unit != null ? unitPaint.measureText(unit) : 0.6f * h;
            float r = Math.min(uw * 0.55f, h * 0.27f);
            float cx = x0 + (digitsUnits + UNIT_GAP) * h + Math.max(uw, 2 * r) / 2f;
            float cy = y0 + h * 0.30f;
            badgeRing.setStyle(Paint.Style.STROKE);
            badgeRing.setStrokeWidth(r * 0.2f);
            badgeRing.setColor(0xFFE0262E);
            canvas.drawCircle(cx, cy, r - r * 0.1f, badgeRing);
            String s = String.valueOf(badge);
            badgeText.setColor(0xFFF2F5F7);
            badgeText.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            badgeText.setTextAlign(Paint.Align.CENTER);
            badgeText.setTextSize(r * (s.length() >= 3 ? 0.78f : 0.98f));
            canvas.drawText(s, cx, cy - (badgeText.ascent() + badgeText.descent()) / 2f, badgeText);
        }
    }

    private void drawDigit(Canvas canvas, float x0, float w, float h, int mask, Paint on) {
        for (int seg = 0; seg < 7; seg++) {
            int bit = 1 << seg;
            segmentPath(seg, x0, w, h);
            if (showGhost) canvas.drawPath(path, ghostPaint);
            if ((mask & bit) != 0) canvas.drawPath(path, on);
        }
    }

    private void drawColon(Canvas canvas, float x0, float w, float h, Paint on) {
        float s = THICK * h;
        float cx = x0 + w / 2f;
        canvas.drawRect(cx - s / 2, h * 0.30f - s / 2, cx + s / 2, h * 0.30f + s / 2, on);
        canvas.drawRect(cx - s / 2, h * 0.70f - s / 2, cx + s / 2, h * 0.70f + s / 2, on);
    }

    private void drawDot(Canvas canvas, float x0, float w, float h, Paint on) {
        float s = THICK * h;
        float cx = x0 + w / 2f;
        canvas.drawRect(cx - s / 2, h - s, cx + s / 2, h, on);
    }

    /** Builds the hexagonal outline of one segment into {@link #path}. */
    private void segmentPath(int seg, float x0, float w, float h) {
        float t = THICK * h;
        float g = SEG_GAP * h;
        float half = t / 2f;
        float left = x0 + half, right = x0 + w - half;
        float top = half, mid = h / 2f, bottom = h - half;
        path.reset();
        switch (seg) {
            case 0: horizontal(left + g, right - g, top, half); break;     // a
            case 1: vertical(right, top + g, mid - g, half); break;        // b
            case 2: vertical(right, mid + g, bottom - g, half); break;     // c
            case 3: horizontal(left + g, right - g, bottom, half); break;  // d
            case 4: vertical(left, mid + g, bottom - g, half); break;      // e
            case 5: vertical(left, top + g, mid - g, half); break;         // f
            case 6: horizontal(left + g, right - g, mid, half); break;     // g
        }
    }

    private void horizontal(float x0, float x1, float y, float half) {
        path.moveTo(x0, y);
        path.lineTo(x0 + half, y - half);
        path.lineTo(x1 - half, y - half);
        path.lineTo(x1, y);
        path.lineTo(x1 - half, y + half);
        path.lineTo(x0 + half, y + half);
        path.close();
    }

    private void vertical(float x, float y0, float y1, float half) {
        path.moveTo(x, y0);
        path.lineTo(x + half, y0 + half);
        path.lineTo(x + half, y1 - half);
        path.lineTo(x, y1);
        path.lineTo(x - half, y1 - half);
        path.lineTo(x - half, y0 + half);
        path.close();
    }
}
