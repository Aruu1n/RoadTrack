package com.roadtrack.hud.map;

import android.content.Context;
import android.graphics.PointF;
import android.view.View;

import com.roadtrack.hud.route.Route;
import com.roadtrack.hud.route.RouteTracker;
import com.roadtrack.hud.track.Track;

import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapLibreMapOptions;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Track mode's map: the HUD's own 3D map (the original 3D mode), following the car with the
 * track as the route: driven part grey, the road ahead blue, the camera turning with the road.
 * The car dot and the point letters are drawn over it by the track screen.
 */
public final class TrackMap {

    private static final double SNAP_M = 25;

    private final MapView view;
    private MapLibreMap map;
    private HudMap hud;
    private Route route;
    private RouteTracker tracker;
    private String routeFor;
    private double lapLen;
    private int anchorY, anchorH;
    private LongSupplier clock;
    private boolean hadFix;
    private Track waitAt;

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
            hud = new HudMap(m, style);
            hud.setView3d(true);
            hud.setTilt3d(55);
            if (clock != null) hud.setClock(clock);
            if (anchorH > 0) hud.setVehicleAnchor(anchorY, anchorH);
            hud.start();
            if (waitAt != null) showStart(waitAt);
        }));
    }

    public View view() {
        return view;
    }

    public void destroy() {
        if (hud != null) hud.stop();
        view.onPause();
        view.onStop();
        view.onDestroy();
    }

    public boolean ready() {
        return map != null;
    }

    /** Where the car sits in the map view (like the HUD, low in the box so you see ahead). */
    public void setAnchor(int y, int height) {
        anchorY = y;
        anchorH = height;
        if (hud != null) hud.setVehicleAnchor(y, height);
    }

    /** The clock positions are timed with (the lap simulation runs faster). Null = real time. */
    public void setClock(LongSupplier c) {
        clock = c;
        if (hud != null) hud.setClock(c);
    }

    /** Screen position in the map view of (lat, lon), or null before the map is ready. */
    public PointF project(double lat, double lon) {
        if (map == null) return null;
        return map.getProjection().toScreenLocation(new LatLng(lat, lon));
    }

    /** Before any position: wait at the start line A, looking along the track. */
    public void showStart(Track t) {
        if (hadFix || t == null || Double.isNaN(t.startHdg)) return;
        waitAt = t;
        if (hud == null) return;
        buildRoute(t);
        hud.jumpTo(t.startLat, t.startLon, t.startHdg);
        if (tracker != null) hud.showRouteProgress(route, new RouteTracker(route).update(t.startLat, t.startLon));
    }

    /** A position: follow it, on the track when the car is on it. */
    public void onFix(Track t, double lat, double lon, double bearing, double kmh, long time) {
        if (hud == null) return;
        hadFix = true;
        buildRoute(t);
        Route snap = null;
        double along = Double.NaN;
        if (tracker != null) {
            RouteTracker.Progress p = tracker.update(lat, lon);
            // A circuit is drawn as two laps so the road ahead runs on past A; start over near the end.
            if (!t.sprint && p.remainingM < lapLen * 0.5) {
                tracker = new RouteTracker(route);
                p = tracker.update(lat, lon);
            }
            if (p.offRouteM <= SNAP_M) {
                snap = route;
                along = route.totalLength() - p.remainingM;
            } else {
                hud.showRouteProgress(route, p);
            }
        }
        hud.follow(lat, lon, bearing, kmh, snap, along, time);
    }

    private void buildRoute(Track t) {
        String key = t == null || !t.hasOutline() ? null : t.id + ":" + t.outline.length + ":" + t.sprint;
        if (key == null ? routeFor == null : key.equals(routeFor)) return;
        routeFor = key;
        if (key == null) {
            route = null;
            tracker = null;
            hud.clearRoute();
            return;
        }
        double[] o = t.outline;
        List<double[]> pts = new ArrayList<>();
        int laps = t.sprint ? 1 : 2;
        for (int k = 0; k < laps; k++) {
            for (int i = 0; i < o.length; i += 2) pts.add(new double[]{o[i], o[i + 1]});
        }
        if (!t.sprint) pts.add(new double[]{o[0], o[1]});
        route = new Route(pts, null, 60);
        lapLen = route.totalLength() / laps;
        tracker = new RouteTracker(route);
        hud.clearRoute();
    }
}
