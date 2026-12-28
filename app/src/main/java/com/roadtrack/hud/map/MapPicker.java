package com.roadtrack.hud.map;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.roadtrack.hud.R;
import com.roadtrack.hud.route.DestinationResolver;
import com.roadtrack.hud.route.DestinationResolver.Destination;

import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapLibreMapOptions;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.maps.UiSettings;
import org.maplibre.android.style.layers.CircleLayer;
import org.maplibre.android.style.sources.GeoJsonSource;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

import static org.maplibre.android.style.layers.PropertyFactory.circleBlur;
import static org.maplibre.android.style.layers.PropertyFactory.circleColor;
import static org.maplibre.android.style.layers.PropertyFactory.circleOpacity;
import static org.maplibre.android.style.layers.PropertyFactory.circleRadius;
import static org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor;
import static org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth;

/**
 * Full-screen destination picker: a normal map with street and place names that
 * can be dragged and pinch-zoomed. Press and hold drops a pin; the bottom panel
 * names the spot and GO HERE hands it back as the destination.
 *
 * The map is only created while the picker is open, so it costs nothing while driving.
 */
public final class MapPicker {

    public interface Listener {
        void onPicked(Destination destination);
    }

    /**
     * Track mode: pick a sector point on the track instead of a destination. The track is
     * drawn with its points; a hold anywhere near it snaps onto it.
     */
    public interface TrackPick {
        /** The track, lat/lon pairs. */
        double[] outline();

        boolean closed();

        /** Points already set: {lat, lon} with their letters. */
        java.util.List<double[]> marks();

        java.util.List<String> markLetters();

        /** The spot on the track nearest (lat, lon), or null if too far from it. */
        double[] snap(double lat, double lon);

        /** {title, line under it} for a snapped spot. */
        String[] describe(double[] snapped);

        String hint();

        String button();

        void picked(double[] snapped);
    }

    /**
     * OpenFreeMap's dark style (free, no key, same tiles as the HUD map) plus layers it
     * leaves out: shops, schools and other places with icons, house numbers, and
     * clearer building outlines, so an exact spot can be found. Bundled in assets.
     */
    private static final String STYLE_ASSET = "picker_style.json";
    private static final double START_ZOOM = 16;
    private static final String EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}";

    private final Activity activity;
    private final ExecutorService io;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final View root;
    private final FrameLayout mapContainer;
    private final View panel;
    private final TextView title, sub, hint;

    private MapView mapView;
    private MapLibreMap map;
    private GeoJsonSource pinSource, meSource;
    private double meLat = Double.NaN, meLon = Double.NaN;
    private Destination picked;
    private TrackPick trackPick;
    private double[] trackPicked;
    private int lookup = 0;

    public MapPicker(Activity activity, ExecutorService io, Listener listener) {
        this.activity = activity;
        this.io = io;
        this.listener = listener;
        root = activity.findViewById(R.id.map_picker);
        mapContainer = activity.findViewById(R.id.picker_map_container);
        panel = activity.findViewById(R.id.picker_panel);
        title = activity.findViewById(R.id.picker_title);
        sub = activity.findViewById(R.id.picker_sub);
        hint = activity.findViewById(R.id.picker_hint);

        activity.findViewById(R.id.picker_close).setOnClickListener(v -> close());
        activity.findViewById(R.id.picker_recenter).setOnClickListener(v -> recenter());
        activity.findViewById(R.id.picker_go).setOnClickListener(v -> {
            if (trackPick != null) {
                if (trackPicked == null) return;
                TrackPick tp = trackPick;
                double[] sp = trackPicked;
                close();
                tp.picked(sp);
                return;
            }
            if (picked == null) return;
            Destination d = picked;
            close();
            listener.onPicked(d);
        });
    }

    public boolean isOpen() {
        return mapView != null;
    }

    /** Opens centred on the car (or the last known spot); NaN = world view until a position exists. */
    public void open(double lat, double lon) {
        if (isOpen()) return;
        trackPick = null;
        hint.setText("Press and hold on the map to drop a pin");
        ((TextView) activity.findViewById(R.id.picker_go)).setText("GO HERE");
        show(lat, lon);
    }

    /** Opens on the whole track to pick a sector point on it. */
    public void openTrack(double lat, double lon, TrackPick p) {
        if (isOpen()) return;
        trackPick = p;
        trackPicked = null;
        hint.setText(p.hint());
        ((TextView) activity.findViewById(R.id.picker_go)).setText(p.button());
        show(lat, lon); // the camera is fitted to the track once the map is up
    }

    private void show(double lat, double lon) {
        meLat = lat;
        meLon = lon;
        picked = null;
        panel.setVisibility(View.GONE);
        hint.setVisibility(View.VISIBLE);

        MapLibreMapOptions options = MapLibreMapOptions.createFromAttributes(activity)
                .textureMode(true)
                .compassEnabled(false)
                .logoEnabled(false)
                .attributionEnabled(true) // the (i) button: OpenStreetMap / OpenFreeMap credit
                .attributionTintColor(0xFF6C737B)
                .rotateGesturesEnabled(false) // north stays up: easier to find places
                .tiltGesturesEnabled(false);
        if (!Double.isNaN(lat)) {
            options.camera(new CameraPosition.Builder().target(new LatLng(lat, lon)).zoom(START_ZOOM).build());
        }
        mapView = new MapView(activity, options);
        mapContainer.addView(mapView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        mapView.onCreate(null);
        mapView.onStart();
        mapView.onResume();
        mapView.getMapAsync(m -> {
            map = m;
            UiSettings s = m.getUiSettings();
            s.setCompassEnabled(false);
            s.setLogoEnabled(false);
            s.setAttributionEnabled(false);
            m.setStyle(new Style.Builder().fromJson(readAsset(STYLE_ASSET)), this::onStyle);
            m.addOnMapLongClickListener(point -> {
                if (trackPick != null) {
                    pickOnTrack(point);
                    return true;
                }
                if (!pinOnPlace(point)) dropPin(point.getLatitude(), point.getLongitude(), null);
                return true;
            });
        });
        root.setVisibility(View.VISIBLE);
    }

    private void onStyle(Style style) {
        meSource = new GeoJsonSource("picker-me");
        meSource.setGeoJson(point(meLat, meLon));
        pinSource = new GeoJsonSource("picker-pin");
        pinSource.setGeoJson(EMPTY);
        style.addSource(meSource);
        style.addSource(pinSource);
        // The car: the HUD's red dot.
        style.addLayer(new CircleLayer("picker-me-dot", "picker-me").withProperties(
                circleRadius(7f), circleColor("#E3141C"), circleStrokeColor("#FF7070"), circleStrokeWidth(2f)));
        // The pin: blue like the route, with a soft halo.
        if (trackPick != null) addTrack(style);
        style.addLayer(new CircleLayer("picker-pin-halo", "picker-pin").withProperties(
                circleRadius(24f), circleColor("#2F80FF"), circleOpacity(0.25f), circleBlur(0.6f)));
        style.addLayer(new CircleLayer("picker-pin-dot", "picker-pin").withProperties(
                circleRadius(9f), circleColor("#2F80FF"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f)));
    }

    /** The track as a blue line with its lettered points, the camera fitted to it. */
    private void addTrack(Style style) {
        double[] o = trackPick.outline();
        StringBuilder line = new StringBuilder("{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        double minLa = 90, maxLa = -90, minLo = 180, maxLo = -180;
        for (int i = 0; i + 1 < o.length; i += 2) {
            if (i > 0) line.append(',');
            line.append(String.format(Locale.US, "[%.7f,%.7f]", o[i + 1], o[i]));
            minLa = Math.min(minLa, o[i]);
            maxLa = Math.max(maxLa, o[i]);
            minLo = Math.min(minLo, o[i + 1]);
            maxLo = Math.max(maxLo, o[i + 1]);
        }
        if (trackPick.closed() && o.length >= 2) line.append(String.format(Locale.US, ",[%.7f,%.7f]", o[1], o[0]));
        line.append("]}}");
        style.addSource(new GeoJsonSource("picker-track", line.toString()));
        style.addLayer(new org.maplibre.android.style.layers.LineLayer("picker-track-glow", "picker-track").withProperties(
                org.maplibre.android.style.layers.PropertyFactory.lineColor("#2F80FF"),
                org.maplibre.android.style.layers.PropertyFactory.lineWidth(14f),
                org.maplibre.android.style.layers.PropertyFactory.lineOpacity(0.25f),
                org.maplibre.android.style.layers.PropertyFactory.lineBlur(6f)));
        style.addLayer(new org.maplibre.android.style.layers.LineLayer("picker-track-line", "picker-track").withProperties(
                org.maplibre.android.style.layers.PropertyFactory.lineColor("#2F80FF"),
                org.maplibre.android.style.layers.PropertyFactory.lineWidth(5f),
                org.maplibre.android.style.layers.PropertyFactory.lineCap("round"),
                org.maplibre.android.style.layers.PropertyFactory.lineJoin("round")));
        StringBuilder marks = new StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[");
        java.util.List<double[]> ms = trackPick.marks();
        java.util.List<String> ls = trackPick.markLetters();
        for (int i = 0; i < ms.size(); i++) {
            if (i > 0) marks.append(',');
            marks.append(String.format(Locale.US,
                    "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[%.7f,%.7f]},\"properties\":{\"l\":\"%s\",\"a\":%s}}",
                    ms.get(i)[1], ms.get(i)[0], ls.get(i), "A".equals(ls.get(i))));
        }
        marks.append("]}");
        style.addSource(new GeoJsonSource("picker-marks", marks.toString()));
        style.addLayer(new CircleLayer("picker-marks-dot", "picker-marks").withProperties(
                circleRadius(13f), circleColor("#000000"), circleStrokeWidth(3f),
                circleStrokeColor(org.maplibre.android.style.expressions.Expression.switchCase(
                        org.maplibre.android.style.expressions.Expression.get("a"),
                        org.maplibre.android.style.expressions.Expression.literal("#F2F5F7"),
                        org.maplibre.android.style.expressions.Expression.literal("#2F80FF")))));
        style.addLayer(new org.maplibre.android.style.layers.SymbolLayer("picker-marks-letter", "picker-marks").withProperties(
                org.maplibre.android.style.layers.PropertyFactory.textField(org.maplibre.android.style.expressions.Expression.get("l")),
                org.maplibre.android.style.layers.PropertyFactory.textFont(new String[]{"Noto Sans Regular"}),
                org.maplibre.android.style.layers.PropertyFactory.textSize(14f),
                org.maplibre.android.style.layers.PropertyFactory.textColor("#F2F5F7"),
                org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap(true),
                org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement(true)));
        if (o.length >= 4 && map != null) {
            float d = activity.getResources().getDisplayMetrics().density;
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(new org.maplibre.android.geometry.LatLngBounds.Builder()
                    .include(new LatLng(minLa, minLo)).include(new LatLng(maxLa, maxLo)).build(), Math.round(70 * d)));
        }
    }

    /** Debug: as if the map was held at (lat, lon), then optionally the button pressed. */
    public void debugHold(double lat, double lon, boolean press) {
        if (map == null) return;
        LatLng at = new LatLng(lat, lon);
        if (trackPick != null) pickOnTrack(at);
        else dropPin(lat, lon, null);
        if (press) activity.findViewById(R.id.picker_go).performClick();
    }

    /** A hold on the track map: snap onto the track and name the sector point. */
    private void pickOnTrack(LatLng at) {
        double[] sp = trackPick.snap(at.getLatitude(), at.getLongitude());
        if (sp == null) {
            hint.setText("Hold on the blue track, away from the other letters");
            hint.setVisibility(View.VISIBLE);
            return;
        }
        trackPicked = sp;
        if (pinSource != null) pinSource.setGeoJson(point(sp[0], sp[1]));
        String[] t = trackPick.describe(sp);
        hint.setVisibility(View.GONE);
        title.setText(t[0]);
        sub.setText(t[1]);
        panel.setVisibility(View.VISIBLE);
    }

    /**
     * Held on (or right next to) a shop, school or other place icon: pin exactly on
     * that place and use its real name. Returns false when there is no place there.
     */
    private boolean pinOnPlace(LatLng at) {
        android.graphics.PointF p = map.getProjection().toScreenLocation(at);
        float r = 28 * activity.getResources().getDisplayMetrics().density;
        java.util.List<org.maplibre.geojson.Feature> hits = map.queryRenderedFeatures(
                new android.graphics.RectF(p.x - r, p.y - r, p.x + r, p.y + r), "poi_r1", "poi_r7", "poi_r20");
        org.maplibre.geojson.Feature best = null;
        double bestD = Double.MAX_VALUE;
        for (org.maplibre.geojson.Feature f : hits) {
            if (!(f.geometry() instanceof org.maplibre.geojson.Point) || !f.hasProperty("name")) continue;
            org.maplibre.geojson.Point pt = (org.maplibre.geojson.Point) f.geometry();
            android.graphics.PointF s = map.getProjection().toScreenLocation(new LatLng(pt.latitude(), pt.longitude()));
            double d = Math.hypot(s.x - p.x, s.y - p.y);
            if (d < bestD) {
                bestD = d;
                best = f;
            }
        }
        if (best == null) return false;
        org.maplibre.geojson.Point pt = (org.maplibre.geojson.Point) best.geometry();
        dropPin(pt.latitude(), pt.longitude(), best.getStringProperty("name"));
        return true;
    }

    /** @param placeName name of the place pinned, or null for a plain spot (looked up online). */
    private void dropPin(double lat, double lon, String placeName) {
        if (pinSource != null) pinSource.setGeoJson(point(lat, lon));
        String coords = String.format(Locale.US, "%.5f, %.5f", lat, lon);
        picked = new Destination(lat, lon, placeName != null ? placeName : "Pinned location \u00B7 " + coords);
        hint.setVisibility(View.GONE);
        title.setText(placeName != null ? placeName : "Pinned location");
        sub.setText(coords);
        panel.setVisibility(View.VISIBLE);

        // Name the spot (street address) in the background; GO HERE works right away regardless.
        final int gen = ++lookup;
        io.execute(() -> {
            String name = null;
            try {
                name = DestinationResolver.reverse(lat, lon);
            } catch (IOException ignored) {
                // offline: keep the coordinates
            }
            final String found = name;
            ui.post(() -> {
                if (gen != lookup || found == null || !isOpen()) return;
                if (placeName != null) {
                    // Keep the place's own name; the lookup only adds the address under it.
                    picked = new Destination(lat, lon, placeName + ", " + found);
                    sub.setText(found);
                    return;
                }
                picked = new Destination(lat, lon, found);
                int c = found.indexOf(',');
                title.setText(c > 0 ? found.substring(0, c) : found);
                sub.setText(c > 0 ? found.substring(c + 1).trim() : coords);
            });
        });
    }

    private void recenter() {
        if (map == null || Double.isNaN(meLat)) return;
        map.easeCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(meLat, meLon),
                Math.max(START_ZOOM, map.getCameraPosition().zoom)), 600);
    }

    public void close() {
        if (!isOpen()) return;
        lookup++;
        root.setVisibility(View.GONE);
        mapView.onPause();
        mapView.onStop();
        mapView.onDestroy();
        mapContainer.removeView(mapView);
        mapView = null;
        map = null;
        pinSource = null;
        meSource = null;
        trackPick = null;
        trackPicked = null;
    }

    // Forwarded from the activity while open.
    public void onStart() {
        if (mapView != null) mapView.onStart();
    }

    public void onResume() {
        if (mapView != null) mapView.onResume();
    }

    public void onPause() {
        if (mapView != null) mapView.onPause();
    }

    public void onStop() {
        if (mapView != null) mapView.onStop();
    }

    private String readAsset(String name) {
        try (java.io.InputStream in = activity.getAssets().open(name)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException("Missing asset " + name, e);
        }
    }

    private static String point(double lat, double lon) {
        if (Double.isNaN(lat)) return EMPTY;
        return String.format(Locale.US,
                "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[%.7f,%.7f]},\"properties\":{}}",
                lon, lat);
    }
}
