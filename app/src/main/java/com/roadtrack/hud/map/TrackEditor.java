package com.roadtrack.hud.map;

import android.app.Activity;
import android.graphics.PointF;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import com.roadtrack.hud.R;
import com.roadtrack.hud.route.LegRouter;
import com.roadtrack.hud.track.Track;
import com.roadtrack.hud.track.TrackDraft;

import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.geometry.LatLngBounds;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.Style;
import org.maplibre.android.style.expressions.Expression;
import org.maplibre.android.style.layers.CircleLayer;
import org.maplibre.android.style.layers.LineLayer;
import org.maplibre.android.style.layers.SymbolLayer;
import org.maplibre.android.style.sources.GeoJsonSource;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

import static org.maplibre.android.style.layers.PropertyFactory.circleColor;
import static org.maplibre.android.style.layers.PropertyFactory.circleRadius;
import static org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor;
import static org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth;
import static org.maplibre.android.style.layers.PropertyFactory.lineBlur;
import static org.maplibre.android.style.layers.PropertyFactory.lineCap;
import static org.maplibre.android.style.layers.PropertyFactory.lineColor;
import static org.maplibre.android.style.layers.PropertyFactory.lineDasharray;
import static org.maplibre.android.style.layers.PropertyFactory.lineJoin;
import static org.maplibre.android.style.layers.PropertyFactory.lineOpacity;
import static org.maplibre.android.style.layers.PropertyFactory.lineWidth;
import static org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap;
import static org.maplibre.android.style.layers.PropertyFactory.textColor;
import static org.maplibre.android.style.layers.PropertyFactory.textField;
import static org.maplibre.android.style.layers.PropertyFactory.textFont;
import static org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement;
import static org.maplibre.android.style.layers.PropertyFactory.textSize;

/**
 * Track mode's map editor, in the movable map: hold to place A, B, C…, drag a letter to move
 * it, tap a letter to select it (then DELETE), hold on the line to put a sector between two
 * others. The line follows the roads (or, for a track learned by driving, stays as driven and
 * the sectors snap onto it). UNDO, CIRCUIT / A TO B, SAVE.
 */
public final class TrackEditor implements MapPicker.Mode {

    public interface Listener {
        /** SAVE: {@code update} = change the current track rather than make a new one. */
        void onSave(TrackEditor editor, TrackDraft draft);
    }

    private static final String EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}";

    private final Activity activity;
    private final ExecutorService io;
    private final LegRouter[] routers;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float dp;

    private TrackDraft draft;
    private final ArrayDeque<TrackDraft> undo = new ArrayDeque<>();
    private int selected = -1;
    private volatile int routeGen;
    private boolean routing;
    private String note; // a short message in place of the hint, e.g. "That's the most sectors."

    private MapLibreMap map;
    private GeoJsonSource lineSrc, markSrc;
    private TextView hint, title, sub, btnDelete, btnType, btnUndo, btnSave;
    private View panel;

    // dragging a letter
    private int dragIdx = -1;
    private float downX, downY;
    private boolean moved;

    public TrackEditor(Activity activity, ExecutorService io, LegRouter[] routers, TrackDraft draft, Listener listener) {
        this.activity = activity;
        this.io = io;
        this.routers = routers;
        this.draft = draft;
        this.listener = listener;
        dp = activity.getResources().getDisplayMetrics().density;
    }

    public TrackDraft draft() {
        return draft;
    }

    // ------------------------------------------------------------ MapPicker.Mode

    @Override
    public void onOpen() {
        hint = activity.findViewById(R.id.picker_hint);
        panel = activity.findViewById(R.id.editor_panel);
        title = activity.findViewById(R.id.editor_title);
        sub = activity.findViewById(R.id.editor_sub);
        btnDelete = activity.findViewById(R.id.editor_delete);
        btnType = activity.findViewById(R.id.editor_type);
        btnUndo = activity.findViewById(R.id.editor_undo);
        btnSave = activity.findViewById(R.id.editor_save);
        btnDelete.setOnClickListener(v -> deleteSelected());
        btnType.setOnClickListener(v -> toggleType());
        btnUndo.setOnClickListener(v -> undo());
        btnSave.setOnClickListener(v -> {
            if (draft.problem() == null) listener.onSave(this, draft);
        });
        panel.setVisibility(View.VISIBLE);
        refreshPanel();
    }

    @Override
    public void onStyle(MapLibreMap m, Style style) {
        map = m;
        lineSrc = new GeoJsonSource("ed-line", EMPTY);
        markSrc = new GeoJsonSource("ed-marks", EMPTY);
        style.addSource(lineSrc);
        style.addSource(markSrc);
        style.addLayer(new LineLayer("ed-line-glow", "ed-line").withProperties(
                lineColor("#2F80FF"), lineWidth(14f), lineOpacity(0.25f), lineBlur(6f)));
        style.addLayer(new LineLayer("ed-line", "ed-line").withProperties(
                lineColor(Expression.switchCase(Expression.get("straight"), Expression.literal("#8A9199"), Expression.literal("#2F80FF"))),
                lineWidth(5f), lineCap("round"), lineJoin("round")));
        style.addLayer(new LineLayer("ed-line-dash", "ed-line").withProperties(
                lineColor("#000000"), lineWidth(2f), lineDasharray(new Float[]{2f, 3f}),
                lineOpacity(Expression.switchCase(Expression.get("straight"), Expression.literal(0.8f), Expression.literal(0f)))));
        style.addLayer(new CircleLayer("ed-marks-dot", "ed-marks").withProperties(
                circleRadius(Expression.switchCase(Expression.get("sel"), Expression.literal(19f), Expression.literal(14f))),
                circleColor("#000000"),
                circleStrokeWidth(Expression.switchCase(Expression.get("sel"), Expression.literal(4f), Expression.literal(3f))),
                circleStrokeColor(Expression.switchCase(
                        Expression.get("sel"), Expression.literal("#FFD60A"),
                        Expression.eq(Expression.get("k"), 0), Expression.literal("#F2F5F7"),
                        Expression.eq(Expression.get("k"), 2), Expression.literal("#30D158"),
                        Expression.literal("#2F80FF")))));
        style.addLayer(new SymbolLayer("ed-marks-letter", "ed-marks").withProperties(
                textField(Expression.get("l")), textFont(new String[]{"Noto Sans Regular"}),
                textSize(15f), textColor("#F2F5F7"), textAllowOverlap(true), textIgnorePlacement(true)));
        redraw();
        fit();
        if (!draft.driven() && draft.pts.size() >= 2) reroute();
    }

    @Override
    public boolean onLongClick(LatLng at) {
        if (dragIdx >= 0) return true;
        if (draft.pts.size() >= TrackDraft.MAX) {
            say("That's the most: A and " + (TrackDraft.MAX - 1) + " more.");
            return true;
        }
        List<double[]> line = draft.line();
        double[] s = line.size() >= 2 ? TrackDraft.snapFirst(line, at.getLatitude(), at.getLongitude(), 12) : null;
        boolean onLine = s != null && screenDist(at, s[0], s[1]) < 26 * dp;
        if (draft.driven()) {
            if (s == null || s[3] > 80) {
                say("Hold on the blue line: this track's line is the one you drove.");
                return true;
            }
            push();
            draft.pts.add(indexFor(s[2]), new double[]{s[0], s[1]});
        } else if (onLine && draft.pts.size() >= 2) {
            push();
            draft.pts.add(indexFor(s[2]), new double[]{at.getLatitude(), at.getLongitude()});
        } else {
            push();
            draft.pts.add(new double[]{at.getLatitude(), at.getLongitude()});
        }
        selected = -1;
        changed();
        return true;
    }

    @Override
    public boolean onClick(LatLng at) {
        if (selected >= 0) {
            selected = -1;
            redraw();
            refreshPanel();
        }
        return true;
    }

    @Override
    public boolean onTouch(MotionEvent e) {
        if (map == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                dragIdx = markerAt(e.getX(), e.getY());
                if (dragIdx < 0) return false;
                downX = e.getX();
                downY = e.getY();
                moved = false;
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (dragIdx < 0) return false;
                if (!moved && Math.hypot(e.getX() - downX, e.getY() - downY) < 12 * dp) return true;
                if (draft.driven() && dragIdx == 0) return true; // A of a driven lap stays put
                if (!moved) {
                    push();
                    moved = true;
                    selected = dragIdx;
                }
                LatLng ll = map.getProjection().fromScreenLocation(new PointF(e.getX(), e.getY()));
                double[] p = {ll.getLatitude(), ll.getLongitude()};
                if (draft.driven()) {
                    double[] s = TrackDraft.snap(draft.line(), p[0], p[1]);
                    if (s != null) p = new double[]{s[0], s[1]};
                }
                draft.pts.set(dragIdx, p);
                drawMarks();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (dragIdx < 0) return false;
                int i = dragIdx;
                dragIdx = -1;
                if (moved) {
                    if (draft.driven()) resort();
                    changed();
                } else {
                    selected = selected == i ? -1 : i;
                    redraw();
                    refreshPanel();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                dragIdx = -1;
                return true;
            default:
                return dragIdx >= 0;
        }
    }

    @Override
    public void onClose() {
        routeGen++;
        if (panel != null) panel.setVisibility(View.GONE);
        map = null;
    }

    // ------------------------------------------------------------ editing

    private void push() {
        undo.push(draft.copy());
        while (undo.size() > 40) undo.removeLast();
    }

    private void undo() {
        if (undo.isEmpty()) return;
        draft = undo.pop();
        selected = -1;
        changed();
    }

    private void deleteSelected() {
        if (selected < 0 || selected >= draft.pts.size()) return;
        if (draft.driven() && selected == 0) return;
        push();
        draft.pts.remove(selected);
        selected = -1;
        changed();
    }

    private void toggleType() {
        if (draft.driven()) return;
        push();
        draft.sprint = !draft.sprint;
        changed();
    }

    /** Index for a new point at {@code along} metres on the line: after the ones before it. */
    private int indexFor(double along) {
        double[] al = draft.alongs();
        int i = 1;
        while (i < al.length && al[i] < along) i++;
        if (draft.sprint && !draft.driven() && i >= draft.pts.size()) i = draft.pts.size() - 1; // before the finish
        return Math.max(1, i);
    }

    /** Driven line: keep the points in order along it after a move. */
    private void resort() {
        List<double[]> line = draft.line();
        double[] a = draft.pts.get(0);
        List<double[]> rest = new java.util.ArrayList<>(draft.pts.subList(1, draft.pts.size()));
        rest.sort((p, q) -> Double.compare(
                TrackDraft.snap(line, p[0], p[1])[2], TrackDraft.snap(line, q[0], q[1])[2]));
        draft.pts.clear();
        draft.pts.add(a);
        draft.pts.addAll(rest);
    }

    private void changed() {
        if (!draft.driven()) {
            draft.legs = null;
            if (draft.pts.size() >= 2) reroute();
        }
        redraw();
        refreshPanel();
    }

    /** Asks the router for the roads through the points (in the background). */
    private void reroute() {
        final int gen = ++routeGen;
        final List<double[]> stops = draft.stops();
        routing = true;
        refreshPanel();
        io.execute(() -> {
            List<List<double[]>> legs = null;
            for (LegRouter r : routers) { // Valhalla, then OSRM if it's busy
                if (gen != routeGen) return;
                try {
                    legs = r.legs(stops);
                    if (legs != null && legs.size() == stops.size() - 1 && valid(legs)) break;
                } catch (Exception ignored) {
                    // try the next one; straight lines if none answers
                }
                legs = null;
            }
            final List<List<double[]>> got = legs;
            ui.post(() -> {
                if (gen != routeGen || map == null) return;
                routing = false;
                if (got != null && got.size() == stops.size() - 1 && valid(got)) {
                    draft.legs = got;
                    draft.straight = false;
                    // Put the letters where they meet the road.
                    for (int i = 0; i < draft.pts.size(); i++) {
                        if (i < got.size()) draft.pts.set(i, got.get(i).get(0).clone());
                        else {
                            List<double[]> last = got.get(got.size() - 1);
                            draft.pts.set(i, last.get(last.size() - 1).clone());
                        }
                    }
                } else {
                    draft.straightLegs();
                }
                redraw();
                refreshPanel();
            });
        });
    }

    private static boolean valid(List<List<double[]>> legs) {
        for (List<double[]> l : legs) if (l.size() < 2) return false;
        return true;
    }

    // ------------------------------------------------------------ drawing

    private void redraw() {
        drawLine();
        drawMarks();
    }

    private void drawLine() {
        if (lineSrc == null) return;
        List<double[]> line = draft.line();
        if (line.size() < 2) {
            lineSrc.setGeoJson(EMPTY);
            return;
        }
        StringBuilder b = new StringBuilder("{\"type\":\"Feature\",\"properties\":{\"straight\":")
                .append(draft.straight && !draft.driven()).append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        for (int i = 0; i < line.size(); i++) {
            if (i > 0) b.append(',');
            b.append(String.format(Locale.US, "[%.7f,%.7f]", line.get(i)[1], line.get(i)[0]));
        }
        lineSrc.setGeoJson(b.append("]}}").toString());
    }

    private void drawMarks() {
        if (markSrc == null) return;
        StringBuilder b = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        int n = draft.pts.size();
        for (int i = 0; i < n; i++) {
            double[] p = draft.pts.get(i);
            int kind = i == 0 ? 0 : draft.sprint && i == n - 1 && n >= 2 ? 2 : 1;
            if (i > 0) b.append(',');
            b.append(String.format(Locale.US,
                    "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[%.7f,%.7f]},"
                            + "\"properties\":{\"l\":\"%s\",\"k\":%d,\"sel\":%s}}",
                    p[1], p[0], Track.letter(i), kind, i == selected || i == dragIdx));
        }
        markSrc.setGeoJson(b.append("]}").toString());
    }

    private void fit() {
        if (map == null) return;
        List<double[]> all = new java.util.ArrayList<>(draft.line());
        all.addAll(draft.pts);
        if (all.size() < 2) {
            if (all.size() == 1) map.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(all.get(0)[0], all.get(0)[1]), 16));
            return;
        }
        LatLngBounds.Builder bb = new LatLngBounds.Builder();
        for (double[] p : all) bb.include(new LatLng(p[0], p[1]));
        try {
            int pad = Math.round(60 * dp);
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(bb.build(), pad, Math.round(90 * dp), pad, Math.round(130 * dp))); // clear of the hint and the panel
        } catch (RuntimeException ignored) {
            // all points in one spot
        }
    }

    private void refreshPanel() {
        if (title == null) return;
        int n = draft.pts.size();
        String kindNow = draft.sprint ? "A TO B" : "CIRCUIT";
        btnType.setText(kindNow);
        btnType.setVisibility(draft.driven() ? View.GONE : View.VISIBLE);
        btnUndo.setEnabled(!undo.isEmpty());
        btnUndo.setAlpha(undo.isEmpty() ? 0.35f : 1f);
        boolean canDelete = selected >= 0 && !(draft.driven() && selected == 0);
        btnDelete.setVisibility(selected >= 0 ? View.VISIBLE : View.GONE);
        btnDelete.setEnabled(canDelete);
        btnDelete.setAlpha(canDelete ? 1f : 0.35f);
        String problem = draft.problem();
        boolean ok = problem == null && !routing;
        btnSave.setEnabled(ok);
        btnSave.setAlpha(ok ? 1f : 0.35f);

        if (selected >= 0 && selected < n) {
            boolean finish = draft.sprint && selected == n - 1 && n >= 2;
            String l = Track.letter(selected);
            title.setText(selected == 0 ? "A  \u00B7  start line" : finish ? l + "  \u00B7  finish" : "Sector " + l);
            sub.setText(draft.driven() && selected == 0
                    ? "The start of the lap you drove. It stays put."
                    : "Drag it to move it, or delete it.");
        } else {
            StringBuilder t = new StringBuilder();
            for (int i = 0; i < n; i++) t.append(i == 0 ? "" : " \u2192 ").append(Track.letter(i));
            if (!draft.sprint && n >= 2) t.append(" \u2192 A");
            if (n == 0) t.append("New track");
            double len = draft.length();
            if (len > 0) t.append(String.format(Locale.US, "  \u00B7  %.2f km", len / 1000));
            title.setText(t.toString());
            String s;
            if (routing) s = "Finding the route along the roads\u2026";
            else if (problem != null) s = problem;
            else if (draft.driven()) s = "Your driven line. Hold on it to add a sector, drag a letter to move it.";
            else if (draft.straight) s = "No road route found (offline?): straight lines between the letters.";
            else s = "Follows the roads. Hold on the line to add a sector between two letters.";
            sub.setText(s);
        }
        String h;
        if (note != null) h = note;
        else if (n == 0) h = "Press and hold on the map to place A, the start line";
        else if (draft.sprint) h = "Hold to add the next letter: the last one is the finish";
        else h = "Hold to add " + Track.letter(n) + "  \u00B7  drag a letter to move  \u00B7  tap one to select";
        hint.setText(h);
        hint.setVisibility(View.VISIBLE);
    }

    private void say(String text) {
        note = text;
        refreshPanel();
        ui.postDelayed(() -> {
            if (text.equals(note)) {
                note = null;
                refreshPanel();
            }
        }, 3000);
    }

    // ------------------------------------------------------------ helpers

    private int markerAt(float x, float y) {
        int best = -1;
        double bestD = 28 * dp;
        for (int i = 0; i < draft.pts.size(); i++) {
            PointF s = map.getProjection().toScreenLocation(new LatLng(draft.pts.get(i)[0], draft.pts.get(i)[1]));
            double d = Math.hypot(s.x - x, s.y - y);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private double screenDist(LatLng at, double lat, double lon) {
        PointF a = map.getProjection().toScreenLocation(at);
        PointF b = map.getProjection().toScreenLocation(new LatLng(lat, lon));
        return Math.hypot(a.x - b.x, a.y - b.y);
    }

    /** Debug over USB, where taps are blocked: "add:lat,lon", "sel:i", "del", "move:i,lat,lon", "type", "undo", "save". */
    public void debug(String c) {
        if (map == null) return;
        String[] a = c.split("[:,]");
        switch (a[0]) {
            case "add":
                onLongClick(new LatLng(Double.parseDouble(a[1]), Double.parseDouble(a[2])));
                break;
            case "sel":
                selected = Integer.parseInt(a[1]);
                redraw();
                refreshPanel();
                break;
            case "del":
                deleteSelected();
                break;
            case "move": {
                int i = Integer.parseInt(a[1]);
                push();
                draft.pts.set(i, new double[]{Double.parseDouble(a[2]), Double.parseDouble(a[3])});
                if (draft.driven()) resort();
                changed();
                break;
            }
            case "type":
                toggleType();
                break;
            case "undo":
                undo();
                break;
            case "save":
                btnSave.performClick();
                break;
            case "fit":
                fit();
                break;
            default:
                break;
        }
    }
}
