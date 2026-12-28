package com.roadtrack.hud.route;

import com.roadtrack.hud.net.Http;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Speed limit of the road the car is on, from OpenStreetMap through the same Valhalla server
 * used for routing: the last few GPS points are matched to roads, and the last road's limit
 * is returned. Works with or without a route. Many roads have no limit mapped: then 0.
 */
public final class SpeedLimits {

    private static final String URL = "https://valhalla1.openstreetmap.de/trace_attributes";

    private SpeedLimits() {
    }

    /** km/h, or 0 when unknown. Points are {lat, lon}, oldest first. Blocking: call off the UI thread. */
    public static int lookup(List<double[]> points) throws IOException {
        if (points.size() < 2) return 0;
        StringBuilder shape = new StringBuilder("[");
        for (int i = 0; i < points.size(); i++) {
            double[] p = points.get(i);
            if (i > 0) shape.append(',');
            shape.append(String.format(Locale.US, "{\"lat\":%.6f,\"lon\":%.6f}", p[0], p[1]));
        }
        shape.append(']');
        String body = "{\"shape\":" + shape + ",\"costing\":\"auto\",\"shape_match\":\"map_snap\","
                + "\"filters\":{\"attributes\":[\"edge.speed_limit\",\"edge.end_shape_index\"],\"action\":\"include\"}}";
        try {
            JSONArray edges = new JSONObject(Http.postJson(URL, body)).optJSONArray("edges");
            if (edges == null || edges.length() == 0) return 0;
            // The road the car is on now: the edge reaching furthest along the points.
            JSONObject last = edges.getJSONObject(0);
            for (int i = 1; i < edges.length(); i++) {
                JSONObject e = edges.getJSONObject(i);
                if (e.optInt("end_shape_index") >= last.optInt("end_shape_index")) last = e;
            }
            int v = last.optInt("speed_limit", 0);
            return v > 0 && v <= 150 ? v : 0;
        } catch (org.json.JSONException e) {
            return 0;
        }
    }
}
