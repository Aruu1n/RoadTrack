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

    /** Something else done on this map (the track editor): gets the map, holds, taps and touches. */
    public interface Mode {
        void onOpen();

        void onStyle(MapLibreMap map, Style style);

        boolean onLongClick(LatLng at);

        boolean onClick(LatLng at);

        /** Touches before the map sees them; true = handled (e.g. dragging a marker). */
        boolean onTouch(android.view.MotionEvent e);

        void onClose();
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
    private Mode mode;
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
        mode = null;
        hint.setText("Press and hold on the map to drop a pin");
        ((TextView) activity.findViewById(R.id.picker_go)).setText("GO HERE");
        show(lat, lon);
    }

    /** Opens with another mode in charge (the track editor), centred on (lat, lon) until it moves the camera. */
    public void openMode(double lat, double lon, Mode m) {
        if (isOpen()) return;
        mode = m;
        show(lat, lon);
        m.onOpen();
    }

    public Mode mode() {
        return mode;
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
            m.addOnMapClickListener(point -> mode != null && mode.onClick(point));
            mapView.setOnTouchListener((v, ev) -> mode != null && mode.onTouch(ev));
            m.addOnMapLongClickListener(point -> {
                if (mode != null) return mode.onLongClick(point);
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
        if (mode != null) mode.onStyle(map, style);
        style.addLayer(new CircleLayer("picker-pin-halo", "picker-pin").withProperties(
                circleRadius(24f), circleColor("#2F80FF"), circleOpacity(0.25f), circleBlur(0.6f)));
        style.addLayer(new CircleLayer("picker-pin-dot", "picker-pin").withProperties(
                circleRadius(9f), circleColor("#2F80FF"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f)));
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
        if (mode != null) {
            mode.onClose();
            mode = null;
        }
        root.setVisibility(View.GONE);
        mapView.onPause();
        mapView.onStop();
        mapView.onDestroy();
        mapContainer.removeView(mapView);
        mapView = null;
        map = null;
        pinSource = null;
        meSource = null;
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
