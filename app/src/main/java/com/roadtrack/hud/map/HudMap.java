package com.roadtrack.hud.map;

import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.Style;
import org.maplibre.android.maps.UiSettings;
import org.maplibre.android.style.layers.LineLayer;
import org.maplibre.android.style.layers.Property;
import org.maplibre.android.style.sources.GeoJsonSource;

import com.roadtrack.hud.geo.Geo;
import com.roadtrack.hud.route.Route;
import com.roadtrack.hud.route.RouteTracker;

import java.util.Locale;

import static org.maplibre.android.style.layers.PropertyFactory.lineBlur;
import static org.maplibre.android.style.layers.PropertyFactory.lineCap;
import static org.maplibre.android.style.layers.PropertyFactory.lineColor;
import static org.maplibre.android.style.layers.PropertyFactory.lineDasharray;
import static org.maplibre.android.style.layers.PropertyFactory.lineJoin;
import static org.maplibre.android.style.layers.PropertyFactory.lineOpacity;
import static org.maplibre.android.style.layers.PropertyFactory.lineWidth;

/**
 * Owns the MapLibre map: route layers and the follow camera.
 *
 * The vehicle marker is a plain Android view at a fixed spot; the camera's
 * top padding puts the camera target (the car) exactly under it, and the
 * camera bearing turns the map so the direction of travel points up.
 */
public final class HudMap {

    private static final String SRC_AHEAD = "route-ahead";
    private static final String SRC_BEHIND = "route-behind";
    private static final String SRC_ALT = "route-alt";
    private static final String SRC_LINK = "route-link";
    private static final String EMPTY = "{\"type\":\"FeatureCollection\",\"features\":[]}";

    // Flat: top-down view of the approved design. 3D: tilted "driver's view" like Google Maps navigation.
    private static final double TILT_FLAT = 0;
    private static final double TILT_3D = 55;
    private static final double ZOOM_SLOW = 16.8;  // city speeds
    private static final double ZOOM_FAST = 15.2;  // motorway speeds
    private static final double ZOOM_3D_EXTRA = 0.6; // a tilted camera sees farther, so zoom in a bit

    // Route to the destination: blue line with a soft glow.
    private static final String ROUTE_CORE = "#2F80FF";
    private static final String ROUTE_GLOW = "#1F5BFF";
    private static final float GLOW_OPACITY = 0.45f;
    private static final String ROUTE_EDGE = "#0D3B99";
    private static final String ROUTE_SHINE = "#A9CCFF";
    private static final float SHINE_OPACITY = 0.55f;
    // Line widths grow as the map zooms in, like a real road.
    private static final org.maplibre.android.style.expressions.Expression WIDTH_CORE = zoomWidth(4f, 7f, 12f);
    private static final org.maplibre.android.style.expressions.Expression WIDTH_EDGE = zoomWidth(6.5f, 10.5f, 17f);
    private static final org.maplibre.android.style.expressions.Expression WIDTH_GLOW = zoomWidth(12f, 18f, 28f);
    private static final org.maplibre.android.style.expressions.Expression WIDTH_SHINE = zoomWidth(1f, 1.8f, 3f);
    private static final org.maplibre.android.style.expressions.Expression WIDTH_ALT = zoomWidth(3f, 5f, 9f);
    // The other way: same blue family, darker and see-through, so it never competes.
    private static final String ALT_COLOR = "#2A5DB8";
    private static final float ALT_OPACITY = 0.55f;

    private static org.maplibre.android.style.expressions.Expression zoomWidth(float z13, float z16, float z18) {
        return org.maplibre.android.style.expressions.Expression.interpolate(
                org.maplibre.android.style.expressions.Expression.exponential(1.5f),
                org.maplibre.android.style.expressions.Expression.zoom(),
                org.maplibre.android.style.expressions.Expression.stop(13, z13),
                org.maplibre.android.style.expressions.Expression.stop(16, z16),
                org.maplibre.android.style.expressions.Expression.stop(18, z18));
    }

    private final MapLibreMap map;
    private final Style style;
    private final GeoJsonSource ahead;
    private final GeoJsonSource behind;
    private final GeoJsonSource alt;
    private final GeoJsonSource link;
    private Route altShownFor;
    private boolean altVisible;

    private double topPaddingPx = 0;
    private double zoom = ZOOM_SLOW;
    private double cameraBearing = 0;
    private boolean placed = false;
    private boolean view3d = false;
    private float routeBrightness = 1f, aheadVisibility = 1f;
    // User view settings (sidebar): extra zoom levels per mode, and the 3D camera tilt.
    private double zoomOffset2d = 0, zoomOffset3d = 0;
    private double tilt3d = TILT_3D;
    private double lastLat, lastLon;

    public HudMap(MapLibreMap map, Style style) {
        this.map = map;
        this.style = style;

        UiSettings ui = map.getUiSettings();
        ui.setAllGesturesEnabled(false);
        ui.setCompassEnabled(false);
        ui.setLogoEnabled(false);
        ui.setAttributionEnabled(false);

        behind = new GeoJsonSource(SRC_BEHIND);
        behind.setGeoJson(EMPTY);
        ahead = new GeoJsonSource(SRC_AHEAD);
        ahead.setGeoJson(EMPTY);
        alt = new GeoJsonSource(SRC_ALT);
        alt.setGeoJson(EMPTY);
        link = new GeoJsonSource(SRC_LINK);
        link.setGeoJson(EMPTY);
        style.addSource(alt);
        style.addSource(link);
        style.addSource(behind);
        style.addSource(ahead);

        // Other way to the destination: a dimmer, thinner blue under the main route.
        style.addLayer(new LineLayer("route-alt", SRC_ALT).withProperties(
                lineColor(ALT_COLOR), lineWidth(WIDTH_ALT), lineOpacity(ALT_OPACITY),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
        // Off the route: dots from the car to the nearest point of the route.
        style.addLayer(new LineLayer("route-link", SRC_LINK).withProperties(
                lineColor("#C9CED6"), lineWidth(3.5f), lineOpacity(0.8f),
                lineDasharray(new Float[]{0f, 2.2f}),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));

        // Already-driven part: grey, like the stub below the marker in the design.
        style.addLayer(new LineLayer("route-behind", SRC_BEHIND).withProperties(
                lineColor("#4E535B"), lineWidth(WIDTH_CORE),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
        // Glow under the blue line.
        style.addLayer(new LineLayer("route-glow", SRC_AHEAD).withProperties(
                lineColor(ROUTE_GLOW), lineWidth(WIDTH_GLOW), lineBlur(8f), lineOpacity(GLOW_OPACITY),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
        // Dark blue edge, then the bright line, then a light centre streak: a solid,
        // glassy road ribbon that reads at a glance, still mostly black around it.
        style.addLayer(new LineLayer("route-edge", SRC_AHEAD).withProperties(
                lineColor(ROUTE_EDGE), lineWidth(WIDTH_EDGE),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
        style.addLayer(new LineLayer("route-core", SRC_AHEAD).withProperties(
                lineColor(ROUTE_CORE), lineWidth(WIDTH_CORE),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
        style.addLayer(new LineLayer("route-shine", SRC_AHEAD).withProperties(
                lineColor(ROUTE_SHINE), lineWidth(WIDTH_SHINE), lineOpacity(SHINE_OPACITY),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)));
    }

    /**
     * Route line brightness, 0..1 (1 = full). Dims the blue line, its glow and the
     * grey driven part together, so the route never outshines the road at night.
     */
    public void setRouteBrightness(float b) {
        routeBrightness = Math.max(0f, Math.min(1f, b));
        applyRouteOpacity();
    }

    /**
     * 1 = route ahead drawn normally, 0 = hidden (the 3D road hologram draws it instead).
     * In between while the hologram fades in or out.
     */
    public void setAheadVisibility(float v) {
        aheadVisibility = Math.max(0f, Math.min(1f, v));
        applyRouteOpacity();
    }

    private void applyRouteOpacity() {
        float b = routeBrightness, a = b * aheadVisibility;
        setOpacity("route-core", a);
        setOpacity("route-edge", a);
        setOpacity("route-shine", SHINE_OPACITY * a);
        setOpacity("route-alt", ALT_OPACITY * b);
        setOpacity("route-link", 0.8f * b);
        setOpacity("route-glow", GLOW_OPACITY * a);
        setOpacity("route-behind", b);
    }

    public MapLibreMap map() {
        return map;
    }

    private void setOpacity(String layerId, float opacity) {
        org.maplibre.android.style.layers.Layer l = style.getLayer(layerId);
        if (l != null) l.setProperties(lineOpacity(opacity));
    }

    /** Sets where the car sits: {@code markerY} px from the top of a map that is {@code mapHeight} px tall. */
    public void setVehicleAnchor(int markerY, int mapHeight) {
        topPaddingPx = Math.max(0, 2.0 * markerY - mapHeight);
    }

    /** Switches between the flat top-down view and the tilted 3D follow view (animated by the frame loop). */
    public void setView3d(boolean enabled) {
        if (view3d == enabled) return;
        view3d = enabled;
        refresh();
    }

    /**
     * How close the map is, in zoom levels added to the automatic speed-based zoom
     * (+1 = twice as close, -1 = twice as wide). Separate for 2D and 3D.
     */
    public void setZoomOffset(boolean for3d, double levels) {
        if (for3d) zoomOffset3d = levels;
        else zoomOffset2d = levels;
        refresh();
    }

    /** 3D camera tilt in degrees (0 = straight down, 70 = near the horizon). */
    public void setTilt3d(double degrees) {
        tilt3d = Math.max(0, Math.min(70, degrees));
        refresh();
    }

    /** Re-applies the camera after the car anchor or a view setting changed. */
    public void refresh() {
        dirty = true;
    }

    // ------------------------------------------------------------ smooth follow
    //
    // GPS gives a position about once a second, and it is already a moment old. Gliding
    // from fix to fix keeps the map a second behind the car and stutters at every fix.
    // Instead the car is predicted every frame: it keeps moving along the route (or its
    // heading) at its speed; when a new fix arrives, the difference between where it was
    // drawn and where it should be is blended away over ~0.5 s instead of jumping.

    /** Called every frame with the car's drawn position along the route (NaN off route). */
    public interface FrameListener {
        void onCarFrame(double alongM);
    }

    private static final double PREDICT_MAX_S = 1.6;  // stop guessing if fixes stop coming
    private static final double CORRECT_TAU_S = 0.45; // how fast a fix correction is blended in
    private static final double TURN_TAU_S = 0.30;    // how fast the map turns with the road
    private static final double ZOOM_TAU_S = 0.6;
    private static final double TILT_TAU_S = 0.25;
    private static final double MAX_CORRECTION_M = 120; // larger errors jump instead
    private static final long SPLIT_EVERY_MS = 400;     // grey/blue route split refresh

    private FrameListener frameListener;
    // Hologram auto-zoom: extra zoom levels (<= 0) so a long hill or curve fits on screen;
    // eases back to 0 (your zoom setting) when the hologram no longer needs it.
    private static final double AUTO_ZOOM_MIN = -2.5;
    private static final double AUTO_ZOOM_OUT_PER_S = 0.9, AUTO_ZOOM_IN_PER_S = 0.45;
    private double autoZoom = 0;
    private int autoZoomDemand = 1;
    private java.util.function.LongSupplier clock = android.os.SystemClock::elapsedRealtime;

    // Latest fix ("model"): on the route (route != null, along) or free (lat/lon/bearing).
    private Route fRoute;
    private double fAlong = Double.NaN, fLat, fLon, fBearing = Double.NaN, fSpeed;
    private long fTime;
    private boolean hasModel = false;
    // Blended-away corrections, metres: along the route, and north/east.
    private double errAlong, errN, errE;
    // What is on screen now.
    private double shownAlong = Double.NaN, shownLat, shownLon, tilt = TILT_FLAT;
    private boolean dirty = true;
    private boolean running = false;
    private long lastFrameNs = 0, lastSplitMs = 0;
    private double lastSplitAlong = Double.NaN;
    private final RouteTracker.Progress splitTmp = new RouteTracker.Progress();
    private final double[] tmp = new double[2];

    /** -1 zoom out a little more, +1 ease back towards the normal zoom, 0 hold. */
    public void setAutoZoomDemand(int demand) {
        autoZoomDemand = demand;
    }

    public void setFrameListener(FrameListener l) {
        frameListener = l;
    }

    /** The clock fixes are stamped with (the test drive runs its own, faster clock). */
    public void setClock(java.util.function.LongSupplier clock) {
        this.clock = clock != null ? clock : android.os.SystemClock::elapsedRealtime;
    }

    public void start() {
        if (running) return;
        running = true;
        lastFrameNs = 0;
        android.view.Choreographer.getInstance().postFrameCallback(frame);
    }

    public void stop() {
        running = false;
        android.view.Choreographer.getInstance().removeFrameCallback(frame);
    }

    /** Places the camera without animation (first fix / last known position). */
    public void jumpTo(double lat, double lon, double bearing) {
        fRoute = null;
        fAlong = Double.NaN;
        fLat = lat;
        fLon = lon;
        fBearing = bearing;
        fSpeed = 0;
        fTime = clock.getAsLong();
        hasModel = true;
        errAlong = errN = errE = 0;
        if (!Double.isNaN(bearing)) cameraBearing = bearing;
        tilt = targetTilt();
        zoom = ZOOM_SLOW;
        placed = true;
        dirty = true;
        predict(fTime);
        applyCamera(fTime);
    }

    /**
     * A new position. With a route (car within a few metres of it) the car is predicted
     * along the road, so it follows curves; otherwise along its GPS heading.
     *
     * @param route   the route the car is snapped to, or null
     * @param alongM  metres from the route start (ignored without a route)
     * @param timeMs  when the fix was taken, on {@link #setClock the clock}
     */
    public void follow(double lat, double lon, double bearing, double speedKmh, Route route, double alongM, long timeMs) {
        long now = clock.getAsLong();
        boolean wasPlaced = placed && hasModel;
        double oldAlong = Double.NaN, oldLat = 0, oldLon = 0;
        Route oldRoute = fRoute;
        if (wasPlaced) {
            predict(now);
            oldAlong = shownAlong;
            oldLat = shownLat;
            oldLon = shownLon;
        }
        fRoute = route;
        fAlong = route != null ? alongM : Double.NaN;
        fLat = lat;
        fLon = lon;
        if (!Double.isNaN(bearing)) fBearing = bearing;
        fSpeed = speedKmh > 3 ? speedKmh / 3.6 : 0;
        fTime = Math.min(timeMs, now);
        hasModel = true;
        if (!wasPlaced) {
            jumpTo(lat, lon, bearing);
            fRoute = route;
            fAlong = route != null ? alongM : Double.NaN;
            fSpeed = speedKmh > 3 ? speedKmh / 3.6 : 0;
            return;
        }
        // Where the new fix says the car is now, vs where it is drawn: keep the difference
        // as a correction that fades out, so the car never jumps.
        errAlong = errN = errE = 0;
        predict(now);
        if (route != null && route == oldRoute && !Double.isNaN(oldAlong)) {
            errAlong = oldAlong - shownAlong;
            if (Math.abs(errAlong) > MAX_CORRECTION_M) errAlong = 0;
        } else {
            errN = (oldLat - shownLat) * 111320.0;
            errE = (oldLon - shownLon) * 111320.0 * Math.cos(Math.toRadians(shownLat));
            if (Math.hypot(errN, errE) > MAX_CORRECTION_M) errN = errE = 0;
        }
        dirty = true;
    }

    /** Computes the car's drawn position at {@code now} into shownAlong / shownLat / shownLon. */
    private void predict(long now) {
        double dt = Math.max(0, Math.min(PREDICT_MAX_S, (now - fTime) / 1000.0));
        if (fRoute != null && !Double.isNaN(fAlong)) {
            double a = fAlong + fSpeed * dt + errAlong;
            shownAlong = Math.max(0, Math.min(fRoute.totalLength(), a));
            fRoute.pointAt(shownAlong, tmp);
            shownLat = tmp[0];
            shownLon = tmp[1];
        } else {
            shownAlong = Double.NaN;
            double d = Double.isNaN(fBearing) ? 0 : fSpeed * dt;
            double b = Math.toRadians(Double.isNaN(fBearing) ? 0 : fBearing);
            shownLat = fLat + d * Math.cos(b) / 111320.0;
            shownLon = fLon + d * Math.sin(b) / (111320.0 * Math.cos(Math.toRadians(fLat)));
        }
        shownLat += errN / 111320.0;
        shownLon += errE / (111320.0 * Math.cos(Math.toRadians(shownLat)));
    }

    /** Direction the map should face: along the road a little ahead of the car, or the GPS heading. */
    private double targetBearing() {
        if (fSpeed < 1.5) return cameraBearing; // stopped: don't spin the map
        if (fRoute != null && !Double.isNaN(shownAlong)) {
            double look = Math.max(12, Math.min(45, fSpeed * 1.2));
            double end = Math.min(fRoute.totalLength(), shownAlong + look);
            if (end - shownAlong > 3) {
                fRoute.pointAt(end, tmp);
                return Geo.bearing(shownLat, shownLon, tmp[0], tmp[1]);
            }
        }
        return Double.isNaN(fBearing) ? cameraBearing : fBearing;
    }

    private double targetTilt() {
        return view3d ? tilt3d : TILT_FLAT;
    }

    private double targetZoom() {
        double t = Math.max(0, Math.min(1, (fSpeed * 3.6 - 30) / 90.0));
        return ZOOM_SLOW + (ZOOM_FAST - ZOOM_SLOW) * t;
    }

    private final android.view.Choreographer.FrameCallback frame = new android.view.Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameNs) {
            if (!running) return;
            double dt = lastFrameNs == 0 ? 0.016 : Math.min(0.1, (frameNs - lastFrameNs) / 1e9);
            lastFrameNs = frameNs;
            if (placed && hasModel) step(dt);
            android.view.Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private void step(double dt) {
        long now = clock.getAsLong();
        double decay = Math.exp(-dt / CORRECT_TAU_S);
        errAlong *= decay;
        errN *= decay;
        errE *= decay;
        double prevLat = shownLat, prevLon = shownLon, prevBearing = cameraBearing, prevZoom = zoom, prevTilt = tilt;
        predict(now);
        cameraBearing = Geo.smoothAngle(cameraBearing, targetBearing(), 1 - Math.exp(-dt / TURN_TAU_S));
        zoom += (targetZoom() - zoom) * (1 - Math.exp(-dt / ZOOM_TAU_S));
        tilt += (targetTilt() - tilt) * (1 - Math.exp(-dt / TILT_TAU_S));
        double prevAuto = autoZoom;
        if (autoZoomDemand < 0) autoZoom = Math.max(AUTO_ZOOM_MIN, autoZoom - AUTO_ZOOM_OUT_PER_S * dt);
        else if (autoZoomDemand > 0) autoZoom = Math.min(0, autoZoom + AUTO_ZOOM_IN_PER_S * dt);
        boolean moved = dirty
                || Math.abs(shownLat - prevLat) > 1e-8 || Math.abs(shownLon - prevLon) > 1e-8
                || Math.abs(Geo.angleDiff(prevBearing, cameraBearing)) > 0.01
                || Math.abs(zoom - prevZoom) > 1e-4 || Math.abs(tilt - prevTilt) > 0.01
                || autoZoom != prevAuto;
        if (!moved) return; // parked: no redraws, saves battery
        dirty = false;
        applyCamera(now);
        if (frameListener != null) frameListener.onCarFrame(shownAlong);
    }

    private void applyCamera(long now) {
        map.moveCamera(CameraUpdateFactory.newCameraPosition(position(shownLat, shownLon)));
        // Keep the grey/blue split under the car as it moves between fixes.
        if (fRoute != null && !Double.isNaN(shownAlong) && now - lastSplitMs >= SPLIT_EVERY_MS
                && !(Math.abs(shownAlong - lastSplitAlong) < 2)) {
            lastSplitMs = now;
            lastSplitAlong = shownAlong;
            splitTmp.segment = fRoute.segmentAt(shownAlong);
            splitTmp.lat = shownLat;
            splitTmp.lon = shownLon;
            showRouteProgress(fRoute, splitTmp);
        }
    }

    private CameraPosition position(double lat, double lon) {
        lastLat = lat;
        lastLon = lon;
        return new CameraPosition.Builder()
                .target(new LatLng(lat, lon))
                .zoom(zoom + (view3d ? ZOOM_3D_EXTRA : 0) + (view3d ? zoomOffset3d : zoomOffset2d) + autoZoom)
                .bearing(cameraBearing)
                .tilt(tilt)
                .padding(0, topPaddingPx, 0, 0)
                .build();
    }

    /** Draws the route split at the car's snapped position: grey behind, blue ahead. */
    public void showRouteProgress(Route route, RouteTracker.Progress p) {
        StringBuilder back = new StringBuilder(64 + 40 * (p.segment + 2));
        lineStart(back);
        for (int i = 0; i <= p.segment; i++) raw(back, route.json(i));
        point(back, p.lat, p.lon);
        lineEnd(back);
        behind.setGeoJson(back.toString());

        StringBuilder fwd = new StringBuilder(64 + 40 * (route.size() - p.segment + 1));
        lineStart(fwd);
        point(fwd, p.lat, p.lon);
        for (int i = p.segment + 1; i < route.size(); i++) raw(fwd, route.json(i));
        lineEnd(fwd);
        ahead.setGeoJson(fwd.toString());
    }

    /**
     * The dimmer alternative of {@code route}: shown until the car has driven past the point
     * where it turns off (then it is no longer an option), hidden without a route.
     */
    public void updateAlternate(Route route, double along) {
        Route a = route == null ? null : route.alternate();
        boolean show = a != null && !(along > route.alternateSplitAlong() + 30);
        if (show == altVisible && route == altShownFor) return;
        altShownFor = route;
        altVisible = show;
        if (!show) {
            alt.setGeoJson(EMPTY);
            return;
        }
        StringBuilder sb = new StringBuilder(64 + 24 * a.size());
        lineStart(sb);
        for (int i = Math.max(0, route.alternateSplitIndex()); i < a.size(); i++) raw(sb, a.json(i));
        lineEnd(sb);
        alt.setGeoJson(sb.toString());
    }

    /** Off the route: a dotted line from the car to the route. Pass NaN to hide it. */
    public void showLink(double lat, double lon, double toLat, double toLon) {
        if (Double.isNaN(lat) || Double.isNaN(toLat)) {
            if (linkShown) link.setGeoJson(EMPTY);
            linkShown = false;
            return;
        }
        StringBuilder sb = new StringBuilder(128);
        lineStart(sb);
        point(sb, lat, lon);
        point(sb, toLat, toLon);
        lineEnd(sb);
        link.setGeoJson(sb.toString());
        linkShown = true;
    }

    private boolean linkShown;

    /** Current camera tilt in degrees (eases between 2D and 3D). */
    public double currentTilt() {
        return tilt;
    }

    public void clearRoute() {
        if (fRoute != null) { // keep following from where the car is drawn, without the route
            long now = clock.getAsLong();
            predict(now);
            fRoute = null;
            fAlong = Double.NaN;
            fLat = shownLat;
            fLon = shownLon;
            fBearing = cameraBearing;
            fTime = now;
            errAlong = errN = errE = 0;
        }
        lastSplitAlong = Double.NaN;
        ahead.setGeoJson(EMPTY);
        behind.setGeoJson(EMPTY);
        updateAlternate(null, Double.NaN);
        showLink(Double.NaN, 0, 0, 0);
    }

    private static void lineStart(StringBuilder sb) {
        sb.append("{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
    }

    private static void raw(StringBuilder sb, String lonLat) {
        if (sb.charAt(sb.length() - 1) == ']') sb.append(',');
        sb.append(lonLat);
    }

    private static void point(StringBuilder sb, double lat, double lon) {
        raw(sb, String.format(Locale.US, "[%.6f,%.6f]", lon, lat));
    }

    private static void lineEnd(StringBuilder sb) {
        sb.append("]}}");
    }
}
