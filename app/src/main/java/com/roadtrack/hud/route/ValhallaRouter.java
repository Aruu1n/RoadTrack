package com.roadtrack.hud.route;

import com.roadtrack.hud.geo.Geo;
import com.roadtrack.hud.net.Http;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;

/**
 * Valhalla HTTP client (FOSSGIS public server: free, no key, fair use).
 *
 * Chosen over the OSRM demo because its travel times are far more realistic on
 * ordinary roads: it slows down for towns, junctions and smaller roads, where
 * OSRM assumes near-speed-limit driving the whole way (OSRM was ~2x optimistic
 * on provincial routes in testing, while both agree on expressways).
 */
public final class ValhallaRouter implements Router, LegRouter {

    public static final String DEFAULT_SERVER = "https://valhalla1.openstreetmap.de";

    /** Height along the route every 30 m, for the 3D road hologram (free, same request). */
    private static final double ELEVATION_STEP_M = 30;

    private final String server;

    public ValhallaRouter(String server) {
        this.server = server.endsWith("/") ? server.substring(0, server.length() - 1) : server;
    }

    @Override
    public Route route(double fromLat, double fromLon, double toLat, double toLon, double headingDeg) throws IOException {
        try {
            JSONObject start = new JSONObject().put("lat", fromLat).put("lon", fromLon);
            if (!Double.isNaN(headingDeg)) {
                // Avoid routes that begin with a U-turn when already driving.
                start.put("heading", Math.round(Geo.normalize(headingDeg)) % 360).put("heading_tolerance", 60);
            }
            JSONObject req = new JSONObject()
                    .put("locations", new JSONArray()
                            .put(start)
                            .put(new JSONObject().put("lat", toLat).put("lon", toLon)))
                    .put("costing", "auto")
                    .put("units", "kilometers")
                    .put("directions_type", "maneuvers")
                    .put("elevation_interval", ELEVATION_STEP_M)
                    .put("alternates", 1); // one other way, drawn dimmer

            JSONObject json = new JSONObject(Http.postJson(server + "/route", req.toString()));
            JSONObject trip = json.optJSONObject("trip");
            if (trip == null) {
                throw new IOException("No route (" + json.optString("error", "unknown") + ")");
            }
            Route route = parseTrip(trip);
            JSONArray alts = json.optJSONArray("alternates");
            if (alts != null && alts.length() > 0) {
                JSONObject at = alts.getJSONObject(0).optJSONObject("trip");
                try {
                    if (at != null) route.setAlternate(parseTrip(at));
                } catch (IOException | JSONException ignored) {
                    // the main route is still fine
                }
            }
            return route;
        } catch (JSONException e) {
            throw new IOException("Bad routing response", e);
        }
    }

    /**
     * Track mode: the road route through every stop in order, one shape per leg (stop i to
     * stop i+1). Each leg starts where its stop meets the road.
     */
    @Override
    public List<List<double[]>> legs(List<double[]> stops) throws IOException {
        try {
            JSONArray locs = new JSONArray();
            for (double[] p : stops) locs.put(new JSONObject().put("lat", p[0]).put("lon", p[1]).put("type", "break"));
            JSONObject req = new JSONObject()
                    .put("locations", locs)
                    .put("costing", "auto")
                    .put("units", "kilometers")
                    .put("directions_type", "none");
            JSONObject json = new JSONObject(Http.postJson(server + "/route", req.toString()));
            JSONObject trip = json.optJSONObject("trip");
            if (trip == null) throw new IOException("No route (" + json.optString("error", "unknown") + ")");
            JSONArray legs = trip.getJSONArray("legs");
            List<List<double[]>> out = new java.util.ArrayList<>();
            for (int i = 0; i < legs.length(); i++) out.add(Geo.decodePolyline(legs.getJSONObject(i).getString("shape"), 6));
            return out;
        } catch (JSONException e) {
            throw new IOException("Bad routing response", e);
        }
    }

    private static Route parseTrip(JSONObject trip) throws IOException, JSONException {
        {
            JSONObject leg = trip.getJSONArray("legs").getJSONObject(0);
            List<double[]> pts = Geo.decodePolyline(leg.getString("shape"), 6);
            if (pts.size() < 2) throw new IOException("Route too short");
            double total = trip.getJSONObject("summary").getDouble("time");

            // Maneuvers give a time per stretch of road (shape index range); spread each
            // stretch's time over its segments by length, so the remaining time stays
            // accurate as the car moves along the route.
            int n = pts.size();
            double[] segLen = new double[n - 1];
            for (int i = 0; i < n - 1; i++) {
                segLen[i] = Geo.distance(pts.get(i)[0], pts.get(i)[1], pts.get(i + 1)[0], pts.get(i + 1)[1]);
            }
            double[] segDur = new double[n - 1];
            JSONArray man = leg.optJSONArray("maneuvers");
            boolean ok = man != null;
            if (ok) {
                for (int m = 0; m < man.length(); m++) {
                    JSONObject o = man.getJSONObject(m);
                    int a = o.optInt("begin_shape_index", -1), b = o.optInt("end_shape_index", -1);
                    double t = o.optDouble("time", 0);
                    if (a < 0 || b > n - 1 || b < a) {
                        ok = false;
                        break;
                    }
                    double len = 0;
                    for (int i = a; i < b; i++) len += segLen[i];
                    for (int i = a; i < b; i++) segDur[i] = len > 0 ? t * segLen[i] / len : t / (b - a);
                }
            }
            Route route = new Route(pts, ok ? segDur : null, total);
            JSONArray el = leg.optJSONArray("elevation");
            if (el != null) {
                double[] h = new double[el.length()];
                for (int i = 0; i < h.length; i++) h[i] = el.isNull(i) ? Double.NaN : el.optDouble(i, Double.NaN);
                route.setElevation(h, leg.optDouble("elevation_interval", ELEVATION_STEP_M));
            }
            route.setManeuvers(maneuvers(man, segLen, n));
            return route;
        }
    }

    /** Turn list: where each instruction starts along the route, its type and the road to take. */
    private static List<Route.Maneuver> maneuvers(JSONArray man, double[] segLen, int n) throws JSONException {
        List<Route.Maneuver> out = new java.util.ArrayList<>();
        if (man == null) return out;
        double[] along = new double[n];
        for (int i = 1; i < n; i++) along[i] = along[i - 1] + segLen[i - 1];
        for (int m = 0; m < man.length(); m++) {
            JSONObject o = man.getJSONObject(m);
            int a = Math.max(0, Math.min(n - 1, o.optInt("begin_shape_index", 0)));
            out.add(new Route.Maneuver(along[a], o.optInt("type", 0), roadName(o), o.optInt("roundabout_exit_count", 0)));
        }
        return out;
    }

    /** The road's name rather than its number ("Kennon Road", not "54"); else where an exit leads. */
    static String roadName(JSONObject o) {
        JSONArray names = o.optJSONArray("street_names");
        String first = null;
        if (names != null) {
            for (int i = 0; i < names.length(); i++) {
                String s = names.optString(i, "").trim();
                if (s.isEmpty()) continue;
                if (first == null) first = s;
                if (!s.matches("[A-Za-z]{0,3}[- ]?\\d+[A-Za-z]?")) return s;
            }
        }
        if (first != null) return first;
        JSONObject sign = o.optJSONObject("sign");
        JSONArray toward = sign == null ? null : sign.optJSONArray("exit_toward_elements");
        if (toward != null && toward.length() > 0) return "toward " + toward.optJSONObject(0).optString("text", "");
        return "";
    }
}
