package com.roadtrack.hud.route;

import com.roadtrack.hud.geo.Geo;
import com.roadtrack.hud.net.Http;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * OSRM HTTP client.
 *
 * The default server is the public demo (router.project-osrm.org): free, but
 * rate-limited and with no uptime guarantee. Fine for development; for daily
 * use, run your own OSRM (one Docker command) and change {@link #DEFAULT_SERVER}.
 */
public final class OsrmRouter implements Router, LegRouter {

    public static final String DEFAULT_SERVER = "https://router.project-osrm.org";

    private final String server;

    public OsrmRouter(String server) {
        this.server = server.endsWith("/") ? server.substring(0, server.length() - 1) : server;
    }

    /** Road shapes through the stops, one per leg (joined from each leg's steps). */
    @Override
    public List<List<double[]>> legs(List<double[]> stops) throws IOException {
        StringBuilder url = new StringBuilder(server).append("/route/v1/driving/");
        for (int i = 0; i < stops.size(); i++) {
            if (i > 0) url.append(';');
            url.append(String.format(Locale.US, "%.6f,%.6f", stops.get(i)[1], stops.get(i)[0]));
        }
        url.append("?overview=false&geometries=polyline6&steps=true&alternatives=false");
        try {
            JSONObject json = new JSONObject(Http.get(url.toString()));
            if (!"Ok".equals(json.optString("code"))) throw new IOException("No route (" + json.optString("code") + ")");
            JSONArray legs = json.getJSONArray("routes").getJSONObject(0).getJSONArray("legs");
            List<List<double[]>> out = new java.util.ArrayList<>();
            for (int i = 0; i < legs.length(); i++) {
                List<double[]> leg = new java.util.ArrayList<>();
                JSONArray steps = legs.getJSONObject(i).getJSONArray("steps");
                for (int s = 0; s < steps.length(); s++) {
                    for (double[] p : Geo.decodePolyline(steps.getJSONObject(s).getString("geometry"), 6)) {
                        if (!leg.isEmpty()) {
                            double[] q = leg.get(leg.size() - 1);
                            if (Math.abs(q[0] - p[0]) < 1e-7 && Math.abs(q[1] - p[1]) < 1e-7) continue;
                        }
                        leg.add(p);
                    }
                }
                out.add(leg);
            }
            return out;
        } catch (JSONException e) {
            throw new IOException("Bad routing response", e);
        }
    }

    @Override
    public Route route(double fromLat, double fromLon, double toLat, double toLon, double headingDeg) throws IOException {
        StringBuilder url = new StringBuilder(server)
                .append(String.format(Locale.US, "/route/v1/driving/%.6f,%.6f;%.6f,%.6f",
                        fromLon, fromLat, toLon, toLat))
                .append("?overview=full&geometries=polyline6&annotations=duration&steps=false&alternatives=false");
        if (!Double.isNaN(headingDeg)) {
            url.append(String.format(Locale.US, "&bearings=%d,60;", Math.round(Geo.normalize(headingDeg)) % 360));
        }

        String body = Http.get(url.toString());
        try {
            JSONObject json = new JSONObject(body);
            String code = json.optString("code");
            if (!"Ok".equals(code)) {
                throw new IOException("No route (" + code + ")");
            }
            JSONObject r = json.getJSONArray("routes").getJSONObject(0);
            List<double[]> pts = Geo.decodePolyline(r.getString("geometry"), 6);
            double duration = r.getDouble("duration");

            // Per-segment durations (single leg). They line up 1:1 with the
            // full-overview geometry; Route falls back to spreading the total
            // by length if the counts ever differ.
            double[] segDur = null;
            JSONArray legs = r.optJSONArray("legs");
            if (legs != null && legs.length() == 1) {
                JSONObject ann = legs.getJSONObject(0).optJSONObject("annotation");
                JSONArray d = ann == null ? null : ann.optJSONArray("duration");
                if (d != null) {
                    segDur = new double[d.length()];
                    for (int i = 0; i < d.length(); i++) segDur[i] = d.getDouble(i);
                }
            }
            if (pts.size() < 2) throw new IOException("Route too short");
            return new Route(pts, segDur, duration);
        } catch (JSONException e) {
            throw new IOException("Bad routing response", e);
        }
    }
}
