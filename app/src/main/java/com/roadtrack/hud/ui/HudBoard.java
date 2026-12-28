package com.roadtrack.hud.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Lays out the HUD containers (clock, speed, map, status, ETA) at user-chosen
 * positions and sizes, stored as fractions of the screen so a layout keeps
 * its proportions.
 *
 * In edit mode every visible container gets an outline: drag inside it to
 * move it, drag an edge to change only its width or height, drag a corner to
 * change both. A move or resize that would make two containers overlap is
 * refused (the container slides along the free axis instead, if it can).
 * Containers can be hidden; hidden ones take no space.
 */
public class HudBoard extends ViewGroup {

    public interface OnLayoutEditedListener {
        void onLayoutEdited();
    }

    private static final class Slot {
        final String key;
        final String label;
        final View view;
        final RectF defaults;
        final RectF rect = new RectF(); // normalized 0..1
        boolean visible = true;

        Slot(String key, String label, View view, RectF defaults) {
            this.key = key;
            this.label = label;
            this.view = view;
            this.defaults = new RectF(defaults);
            this.rect.set(defaults);
        }
    }

    // Which edges a drag moves. 0 = move the whole box.
    private static final int LEFT = 1, TOP = 2, RIGHT = 4, BOTTOM = 8;

    private static final float GAP_DP = 4f;        // minimum space between containers
    private static final float HANDLE_DP = 14f;    // visible corner handles
    private static final float EDGE_GRAB_DP = 26f; // touch band along each edge
    private static final float MIN_W_DP = 64f;
    private static final float MIN_H_DP = 36f;
    private static final String HIDDEN_KEY = "_hidden";

    private final List<Slot> slots = new ArrayList<>();
    private final float density;
    private final Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint solid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tint = new Paint();
    private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmp = new RectF();

    private boolean editing = false;
    private OnLayoutEditedListener listener;

    // drag state
    private Slot active;
    private int dragEdges;
    private boolean changed;
    private float downX, downY;
    private final RectF startRect = new RectF();

    public HudBoard(Context context) {
        this(context, null);
    }

    public HudBoard(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        int accent = 0xFF1AF0FF;
        dashed.setStyle(Paint.Style.STROKE);
        dashed.setStrokeWidth(1.5f * density);
        dashed.setColor(0xB31AF0FF);
        dashed.setPathEffect(new DashPathEffect(new float[]{8 * density, 6 * density}, 0));
        solid.setStyle(Paint.Style.STROKE);
        solid.setStrokeWidth(2f * density);
        solid.setColor(accent);
        tint.setColor(0x1A1AF0FF);
        handle.setColor(accent);
        label.setColor(accent);
        label.setTextSize(13 * density);
        label.setFakeBoldText(true);
    }

    /** Registers a child view as a movable container with its default position (fractions of the screen). */
    public void addSlot(String key, String labelText, View view, RectF defaultRect) {
        if (view.getParent() != this) throw new IllegalArgumentException(key + " must be a child of HudBoard");
        slots.add(new Slot(key, labelText, view, defaultRect));
        requestLayout();
    }

    public void setOnLayoutEditedListener(OnLayoutEditedListener l) {
        listener = l;
    }

    public boolean isEditing() {
        return editing;
    }

    public void setEditing(boolean edit) {
        editing = edit;
        active = null;
        invalidate();
    }

    public boolean isSlotVisible(String key) {
        Slot s = find(key);
        return s != null && s.visible;
    }

    /** Shows or hides a container. A container shown again moves to free space if its old spot is taken. */
    public void setSlotVisible(String key, boolean visible) {
        Slot s = find(key);
        if (s == null || s.visible == visible) return;
        s.visible = visible;
        s.view.setVisibility(visible ? VISIBLE : GONE);
        if (visible && overlapsOthers(s, s.rect)) placeInFreeSpace(s);
        requestLayout();
        invalidate();
    }

    /**
     * Shows only the given containers at the given spots (fractions of the screen) and hides
     * the rest. Used by the presets; the saved layout is not touched.
     */
    public void applyPreset(java.util.Map<String, RectF> rects) {
        for (Slot s : slots) {
            RectF r = rects.get(s.key);
            s.visible = r != null;
            s.view.setVisibility(s.visible ? VISIBLE : GONE);
            if (r != null) s.rect.set(r);
        }
        requestLayout();
        invalidate();
    }

    /** Restores the default positions; containers stay shown or hidden as they are. */
    public void resetToDefaults() {
        for (Slot s : slots) s.rect.set(s.defaults);
        for (Slot s : slots) {
            if (s.visible && overlapsOthers(s, s.rect)) placeInFreeSpace(s);
        }
        requestLayout();
        invalidate();
    }

    private Slot find(String key) {
        for (Slot s : slots) if (s.key.equals(key)) return s;
        return null;
    }

    // ------------------------------------------------------------------ persistence

    public String toJson() {
        JSONObject o = new JSONObject();
        try {
            JSONArray hidden = new JSONArray();
            for (Slot s : slots) {
                o.put(s.key, new JSONArray()
                        .put(s.rect.left).put(s.rect.top).put(s.rect.right).put(s.rect.bottom));
                if (!s.visible) hidden.put(s.key);
            }
            o.put(HIDDEN_KEY, hidden);
        } catch (JSONException ignored) {
        }
        return o.toString();
    }

    /**
     * Restores a saved layout. Containers missing from it (added in a newer
     * version) keep their default spot, or move to free space if that is taken.
     */
    public void fromJson(String json) {
        if (json == null) return;
        for (Slot s : slots) {
            s.visible = true;
            s.view.setVisibility(VISIBLE);
        }
        Set<Slot> loaded = new HashSet<>();
        try {
            JSONObject o = new JSONObject(json);
            for (Slot s : slots) {
                JSONArray a = o.optJSONArray(s.key);
                if (a == null || a.length() != 4) continue;
                float l = (float) a.getDouble(0), t = (float) a.getDouble(1);
                float r = (float) a.getDouble(2), b = (float) a.getDouble(3);
                if (l >= 0 && t >= 0 && r <= 1.0001f && b <= 1.0001f && r > l && b > t) {
                    s.rect.set(l, t, r, b);
                    loaded.add(s);
                }
            }
            JSONArray hidden = o.optJSONArray(HIDDEN_KEY);
            if (hidden != null) {
                for (int i = 0; i < hidden.length(); i++) {
                    Slot s = find(hidden.optString(i));
                    if (s != null) {
                        s.visible = false;
                        s.view.setVisibility(GONE);
                    }
                }
            }
        } catch (JSONException e) {
            resetToDefaults();
            return;
        }
        // Saved containers must not overlap each other; new ones get moved out of the way.
        for (Slot s : slots) {
            if (!s.visible || !loaded.contains(s)) continue;
            for (Slot o : slots) {
                if (o != s && o.visible && loaded.contains(o) && RectF.intersects(s.rect, o.rect)) {
                    resetToDefaults();
                    return;
                }
            }
        }
        for (Slot s : slots) {
            if (s.visible && !loaded.contains(s) && overlapsOthers(s, s.rect)) placeInFreeSpace(s);
        }
        requestLayout();
    }

    /** Puts a container in the free spot closest to where it is, shrinking it if nothing fits. */
    private void placeInFreeSpace(Slot s) {
        float w0 = s.rect.width(), h0 = s.rect.height();
        float cx = s.rect.left, cy = s.rect.top;
        for (float shrink = 1f; shrink > 0.3f; shrink *= 0.8f) {
            float w = w0 * shrink, h = h0 * shrink;
            RectF best = null;
            double bestD = Double.MAX_VALUE;
            for (float y = 0; y <= 1f - h + 1e-4f; y += 0.01f) {
                for (float x = 0; x <= 1f - w + 1e-4f; x += 0.01f) {
                    RectF c = new RectF(x, y, x + w, y + h);
                    if (overlapsOthers(s, c)) continue;
                    double d = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                    if (d < bestD) {
                        bestD = d;
                        best = c;
                    }
                }
            }
            if (best != null) {
                s.rect.set(best);
                return;
            }
        }
    }

    // ------------------------------------------------------------------ layout

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = getDefaultSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        int h = getDefaultSize(getSuggestedMinimumHeight(), heightMeasureSpec);
        setMeasuredDimension(w, h);
        for (Slot s : slots) {
            if (!s.visible) continue;
            int cw = Math.max(0, Math.round(s.rect.right * w) - Math.round(s.rect.left * w));
            int ch = Math.max(0, Math.round(s.rect.bottom * h) - Math.round(s.rect.top * h));
            s.view.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changedFrame, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        for (Slot s : slots) {
            if (!s.visible) continue;
            s.view.layout(Math.round(s.rect.left * w), Math.round(s.rect.top * h),
                    Math.round(s.rect.right * w), Math.round(s.rect.bottom * h));
        }
    }

    // ------------------------------------------------------------------ edit overlay

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!editing) return;
        float hs = HANDLE_DP * density;
        float bar = 4 * density;
        for (Slot s : slots) {
            if (!s.visible) continue;
            toPx(s.rect, tmp);
            canvas.drawRect(tmp, tint);
            canvas.drawRect(tmp, s == active ? solid : dashed);
            canvas.drawText(s.label, tmp.left + 8 * density, tmp.top + 18 * density, label);
            // corner squares
            canvas.drawRect(tmp.left, tmp.top, tmp.left + hs, tmp.top + hs, handle);
            canvas.drawRect(tmp.right - hs, tmp.top, tmp.right, tmp.top + hs, handle);
            canvas.drawRect(tmp.left, tmp.bottom - hs, tmp.left + hs, tmp.bottom, handle);
            canvas.drawRect(tmp.right - hs, tmp.bottom - hs, tmp.right, tmp.bottom, handle);
            // edge bars (drag to change only width or only height)
            float mx = tmp.centerX(), my = tmp.centerY(), half = Math.min(hs * 1.5f, tmp.width() / 4);
            float halfV = Math.min(hs * 1.5f, tmp.height() / 4);
            canvas.drawRect(mx - half, tmp.top, mx + half, tmp.top + bar, handle);
            canvas.drawRect(mx - half, tmp.bottom - bar, mx + half, tmp.bottom, handle);
            canvas.drawRect(tmp.left, my - halfV, tmp.left + bar, my + halfV, handle);
            canvas.drawRect(tmp.right - bar, my - halfV, tmp.right, my + halfV, handle);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return editing;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!editing) return super.onTouchEvent(ev);
        float x = ev.getX(), y = ev.getY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                active = hit(x, y);
                if (active != null) {
                    downX = x;
                    downY = y;
                    startRect.set(active.rect);
                    changed = false;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (active != null) drag((x - downX) / getWidth(), (y - downY) / getHeight());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (changed && listener != null) listener.onLayoutEdited();
                active = null;
                invalidate();
                return true;
            default:
                return true;
        }
    }

    /** Finds the container under the finger and which of its edges the finger is on. */
    private Slot hit(float x, float y) {
        float outside = 10 * density; // edges can be grabbed slightly outside the box too
        for (int i = slots.size() - 1; i >= 0; i--) {
            Slot s = slots.get(i);
            if (!s.visible) continue;
            toPx(s.rect, tmp);
            if (x < tmp.left - outside || x > tmp.right + outside || y < tmp.top - outside || y > tmp.bottom + outside) {
                continue;
            }
            // Edge band, but never more than a quarter of the box so there is room to move it.
            float bandX = Math.min(EDGE_GRAB_DP * density, tmp.width() / 4);
            float bandY = Math.min(EDGE_GRAB_DP * density, tmp.height() / 4);
            int edges = 0;
            if (x < tmp.left + bandX) edges |= LEFT;
            else if (x > tmp.right - bandX) edges |= RIGHT;
            if (y < tmp.top + bandY) edges |= TOP;
            else if (y > tmp.bottom - bandY) edges |= BOTTOM;
            boolean inside = tmp.contains(x, y);
            if (edges == 0 && !inside) continue;
            dragEdges = edges;
            return s;
        }
        return null;
    }

    private void drag(float dx, float dy) {
        RectF cur = active.rect;
        RectF cand;
        if (dragEdges == 0) {
            float w = startRect.width(), h = startRect.height();
            float l = clamp(startRect.left + dx, 0f, 1f - w);
            float t = clamp(startRect.top + dy, 0f, 1f - h);
            cand = new RectF(l, t, l + w, t + h);
        } else {
            float minW = MIN_W_DP * density / getWidth(), minH = MIN_H_DP * density / getHeight();
            float l = startRect.left, t = startRect.top, r = startRect.right, b = startRect.bottom;
            if ((dragEdges & LEFT) != 0) l = clamp(l + dx, 0f, r - minW);
            if ((dragEdges & RIGHT) != 0) r = clamp(r + dx, l + minW, 1f);
            if ((dragEdges & TOP) != 0) t = clamp(t + dy, 0f, b - minH);
            if ((dragEdges & BOTTOM) != 0) b = clamp(b + dy, t + minH, 1f);
            cand = new RectF(l, t, r, b);
        }
        // Full change first; if that overlaps, try only the horizontal part, then only the vertical part.
        apply(cand,
                new RectF(cand.left, cur.top, cand.right, cur.bottom),
                new RectF(cur.left, cand.top, cur.right, cand.bottom));
    }

    /** Takes the first candidate that does not overlap another container. */
    private void apply(RectF... candidates) {
        for (RectF c : candidates) {
            if (overlapsOthers(active, c)) continue;
            if (!c.equals(active.rect)) {
                active.rect.set(c);
                changed = true;
                requestLayout();
                invalidate();
            }
            return;
        }
    }

    private boolean overlapsOthers(Slot self, RectF c) {
        float gx = getWidth() > 0 ? GAP_DP * density / getWidth() : 0.002f;
        float gy = getHeight() > 0 ? GAP_DP * density / getHeight() : 0.004f;
        for (Slot o : slots) {
            if (o == self || !o.visible) continue;
            RectF r = o.rect;
            if (c.left < r.right + gx && c.right > r.left - gx && c.top < r.bottom + gy && c.bottom > r.top - gy) {
                return true;
            }
        }
        return false;
    }

    private void toPx(RectF norm, RectF out) {
        out.set(norm.left * getWidth(), norm.top * getHeight(), norm.right * getWidth(), norm.bottom * getHeight());
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
