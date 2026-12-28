package com.roadtrack.hud.map;

import android.content.Context;
import android.graphics.PointF;
import android.view.View;

import com.roadtrack.hud.geo.Geo;
import com.roadtrack.hud.track.LapTimer;
import com.roadtrack.hud.track.Track;

import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.geometry.LatLngBounds;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapLibreMapOptions;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.maps.UiSettings;
import org.maplibre.android.style.layers.LineLayer;
import org.maplibre.android.style.layers.Property;
import org.maplibre.android.style.sources.GeoJsonSource;

import java.util.List;
import java.util.Locale;

import static org.maplibre.android.style.layers.PropertyFactory.lineBlur;
import static org.maplibre.android.style.layers.PropertyFactory.lineCap;
import static org.maplibre.android.style.layers.PropertyFactory.lineColor;
import static org.maplibre.android.style.layers.PropertyFactory.lineJoin;
import static org.maplibre.android.style.layers.PropertyFactory.lineOpacity;
import static org.maplibre.android.style.layers.PropertyFactory.lineWidth;

/**
 * Track mode's map view: the real streets under your track, the track in blue, the part of
 * this lap already driven brighter, north up and fitted so the whole track shows. The car dot,
 * the point letters and the progress badge are drawn over it by the track screen, using
 * {@link #project}.
 */
public final class TrackMap {

    private static final String EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}";

    private final MapView view;
    private MapLibreMap map;
    private GeoJsonSource track, done;
    private String fittedFor;           // the track the camera was fitted to
    private Runnable onMove;

    public TrackMap(Context ctx, String styleJson) {
        MapLibreMapOptions options = MapLibreMapOptions.createFromAttributes(ctx)
                .textureMode(true) // mirrored and clipped with the rest of the HUD
                .compassEnabled(false)
                .logoEnabled(false)
                .attributionEnabled(false);
        view = new MapView(ctx, options);
        view.onCreate(null);
        view.onStart();
        view.onResume();
        view.getMapAsync(m -> m.setStyle(new Style.Builder().fromJson(styleJson), style -> {
            map = m;
            UiSettings ui = m.getUiSettings();
            ui.setAllGesturesEnabled(false);
            ui.setCompassEnabled(false);
            ui.setLogoEnabled(false);
            ui.setAttributionEnabled(false);
            track = new GeoJsonSource("track-all");
            track.setGeoJson(EMPTY);
            done = new GeoJsonSource("track-done");
            done.setGeoJson(EMPTY);
            style.addSource(track);
            style.addSource(done);
            style.addLayer(new LineLayer("track-glow", "track-all").withProperties(
                    lineColor("#2F80FF"), lineWidth(14f), lineBlur(8f), lineOpacity(0.35f),
                    lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
            style.addLayer(new LineLayer("track-line", "track-all").withProperties(
                    lineColor("#1F4FA8"), lineWidth(6f),
                    lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
            style.addLayer(new LineLayer("track-done", "track-done").withProperties(
                    lineColor("#5FA2FF"), lineWidth(6f),
                    lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
            m.addOnCameraMoveListener(() -> {
                if (onMove != null) onMove.run();
            });
            m.addOnCameraIdleListener(() -> {
                if (onMove != null) onMove.run();
            });
        }));
    }

    public View view() {
        return view;
    }

    /** Called while the camera moves, so the overlay can follow. */
    public void setOnMove(Runnable r) {
        onMove = r;
    }

    public void destroy() {
        view.onPause();
        view.onStop();
        view.onDestroy();
    }

    public boolean ready() {
        return map != null;
    }

    /** Screen position in the map view of (lat, lon), or null before the map is ready. */
    public PointF project(double lat, double lon) {
        if (map == null) return null;
        return map.getProjection().toScreenLocation(new LatLng(lat, lon));
    }

    /** Draws the track and this lap's progress; frames the camera. */
    public void update(Track t, LapTimer timer, double lat, double lon, boolean hasPos) {
        if (map == null) return;
        double[] o = t != null && t.hasOutline() ? t.outline : null;
        List<double[]> path = timer.path();
        if (o != null) {
            track.setGeoJson(line(o, o.length / 2, t != null && !t.sprint));
            double p = timer.progress();
            done.setGeoJson(Double.isNaN(p) ? EMPTY : line(o, part(o, p), false));
            String key = t.id + ":" + o.length;
            if (!key.equals(fittedFor) && view.getWidth() > 0) {
                fittedFor = key;
                LatLngBounds.Builder b = new LatLngBounds.Builder();
                for (int i = 0; i < o.length; i += 2) b.include(new LatLng(o[i], o[i + 1]));
                int pad = Math.round(Math.min(view.getWidth(), view.getHeight()) * 0.12f);
                map.moveCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 0, 0, pad, pad, pad, pad));
            }
        } else {
            // Still learning the track: show the path so far and follow the car.
            fittedFor = null;
            double[] a = new double[path.size() * 2];
            for (int i = 0; i < path.size(); i++) {
                a[2 * i] = path.get(i)[0];
                a[2 * i + 1] = path.get(i)[1];
            }
            track.setGeoJson(a.length >= 4 ? line(a, path.size(), false) : EMPTY);
            done.setGeoJson(EMPTY);
            if (hasPos) {
                map.moveCamera(CameraUpdateFactory.newCameraPosition(new CameraPosition.Builder()
                        .target(new LatLng(lat, lon)).zoom(16).bearing(0).tilt(0).build()));
            }
        }
    }

    /** How many outline points cover the first {@code f} (0..1) of its length. */
    private static int part(double[] o, double f) {
        int n = o.length / 2;
        double total = 0;
        for (int i = 0; i + 3 < o.length; i += 2) total += Geo.distance(o[i], o[i + 1], o[i + 2], o[i + 3]);
        double want = total * f, acc = 0;
        for (int i = 0; i + 3 < o.length; i += 2) {
            acc += Geo.distance(o[i], o[i + 1], o[i + 2], o[i + 3]);
            if (acc >= want) return i / 2 + 2;
        }
        return n;
    }

    private static String line(double[] pts, int n, boolean close) {
        if (n < 2) return EMPTY;
        StringBuilder s = new StringBuilder("{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        for (int i = 0; i < n; i++) {
            if (i > 0) s.append(',');
            s.append(String.format(Locale.US, "[%.6f,%.6f]", pts[2 * i + 1], pts[2 * i]));
        }
        if (close) s.append(String.format(Locale.US, ",[%.6f,%.6f]", pts[1], pts[0]));
        return s.append("]}}").toString();
    }
}
