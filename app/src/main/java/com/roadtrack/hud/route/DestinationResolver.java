package com.roadtrack.hud.route;

import android.content.Intent;
import android.net.Uri;

import com.roadtrack.hud.net.Http;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns whatever another app sent us into destination coordinates.
 *
 * Handles, in order:
 *  1. coordinates written directly in the text or link (geo:, google.navigation:,
 *     Google Maps URLs with !3d..!4d.., @lat,lng, ?q=lat,lng, plain "lat, lng");
 *  2. Google Maps short links (maps.app.goo.gl/...): followed to the full URL,
 *     then parsed as in 1;
 *  3. otherwise the place name / address is looked up with OSM Nominatim.
 */
public final class DestinationResolver {

    public static final class Destination {
        public final double lat, lon;
        public final String label;

        public Destination(double lat, double lon, String label) {
            this.lat = lat;
            this.lon = lon;
            this.label = label;
        }
    }

    private static final String NUM = "(-?\\d{1,3}(?:\\.\\d+)?)";
    // Most specific first: !3d/!4d is the pin of the place itself, @lat,lng is only the viewport centre.
    private static final Pattern[] COORD_PATTERNS = {
            Pattern.compile("!3d" + NUM + "!4d" + NUM),
            Pattern.compile("[?&;](?:q|ll|daddr|destination|query|center)=(?:loc:)?" + NUM + ",\\s*" + NUM),
            Pattern.compile("google\\.navigation:q=" + NUM + ",\\s*" + NUM),
            Pattern.compile("geo:" + NUM + ",\\s*" + NUM),
            Pattern.compile("/@" + NUM + "," + NUM),
            Pattern.compile("(?<![\\d.])(-?\\d{1,2}\\.\\d{4,}),\\s*(-?\\d{1,3}\\.\\d{4,})"),
    };
    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+");
    private static final Pattern PLACE_PATH = Pattern.compile("/maps/place/([^/@?]+)");
    private static final Pattern QUERY_PARAM = Pattern.compile("[?&](?:q|query|daddr|destination)=([^&#]+)");

    private DestinationResolver() {
    }

    /** True if this intent might carry a destination. */
    public static boolean isNavigationIntent(Intent intent) {
        if (intent == null) return false;
        String a = intent.getAction();
        return Intent.ACTION_SEND.equals(a) || Intent.ACTION_VIEW.equals(a);
    }

    /** Blocking (may do network I/O); call from a background thread. Returns null if nothing usable. */
    public static Destination resolve(Intent intent) throws IOException {
        String text;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (text == null) text = intent.getStringExtra(Intent.EXTRA_SUBJECT);
        } else {
            Uri data = intent.getData();
            text = data == null ? null : data.toString();
        }
        if (text == null || text.trim().isEmpty()) return null;
        return resolveText(text.trim());
    }

    static Destination resolveText(String text) throws IOException {
        String label = firstLine(text);

        // 1. Coordinates already present.
        Destination d = parseCoords(decode(text), label);
        if (d != null) return d;

        // 2. Links: expand short links and look again.
        String placeQuery = null;
        Matcher um = URL_PATTERN.matcher(text);
        while (um.find()) {
            String finalUrl = decode(Http.resolveRedirects(um.group()));
            // EU consent interstitial: the real URL is in ?continue=
            int ci = finalUrl.indexOf("continue=");
            if (finalUrl.contains("consent.") && ci >= 0) {
                finalUrl = decode(finalUrl.substring(ci + "continue=".length()));
            }
            d = parseCoords(finalUrl, label);
            if (d != null) return d;
            if (placeQuery == null) placeQuery = placeQueryFromUrl(finalUrl);
        }

        // 3. Geocode a name or address.
        if (placeQuery == null) placeQuery = placeQueryFromUrl(decode(text)); // geo:0,0?q=address
        if (placeQuery == null) {
            String withoutUrls = URL_PATTERN.matcher(text).replaceAll(" ").trim();
            if (!withoutUrls.isEmpty()) placeQuery = withoutUrls.replaceAll("\\s*\\n\\s*", ", ");
        }
        return placeQuery == null ? null : geocode(placeQuery);
    }

    private static Destination parseCoords(String s, String label) {
        for (Pattern p : COORD_PATTERNS) {
            Matcher m = p.matcher(s);
            while (m.find()) {
                try {
                    double lat = Double.parseDouble(m.group(1));
                    double lon = Double.parseDouble(m.group(2));
                    boolean valid = Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && !(lat == 0 && lon == 0);
                    if (valid) return new Destination(lat, lon, label);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    private static String placeQueryFromUrl(String url) {
        Matcher m = PLACE_PATH.matcher(url);
        if (m.find()) return m.group(1).replace('+', ' ').trim();
        m = QUERY_PARAM.matcher(url);
        if (m.find()) {
            String q = m.group(1).replace('+', ' ').trim();
            q = q.replaceAll("\\(.*\\)$", "").trim(); // geo:0,0?q=Address(Label)
            if (!q.isEmpty() && !q.matches("[-\\d.,\\s]+")) return q;
        }
        return null;
    }

    /** Name of the place at a pinned spot (street address or nearest named place), or null. */
    public static String reverse(double lat, double lon) throws IOException {
        String url = String.format(Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&lat=%.6f&lon=%.6f&accept-language=%s",
                lat, lon, Locale.getDefault().getLanguage());
        try {
            JSONObject o = new JSONObject(Http.get(url));
            String name = o.optString("display_name", "");
            return name.isEmpty() ? null : name;
        } catch (JSONException e) {
            throw new IOException("Bad geocoder response", e);
        }
    }

    /**
     * Typed search for the sidebar: up to {@code limit} places for {@code query},
     * preferring ones near the car (pass NaN when there is no position yet).
     * Called only when the user presses search, never per keystroke (Nominatim policy).
     */
    public static java.util.List<Destination> search(String query, double nearLat, double nearLon, int limit)
            throws IOException {
        StringBuilder url = new StringBuilder("https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=0")
                .append("&limit=").append(limit)
                .append("&q=").append(URLEncoder.encode(query, StandardCharsets.UTF_8.name()))
                .append("&accept-language=").append(Locale.getDefault().getLanguage());
        if (!Double.isNaN(nearLat)) {
            // ~50 km box around the car: nearer matches rank first, farther ones are still allowed.
            double d = 0.45;
            url.append(String.format(Locale.US, "&viewbox=%.5f,%.5f,%.5f,%.5f&bounded=0",
                    nearLon - d, nearLat + d, nearLon + d, nearLat - d));
        }
        java.util.List<Destination> out = new java.util.ArrayList<>();
        try {
            JSONArray arr = new JSONArray(Http.get(url.toString()));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Destination(Double.parseDouble(o.getString("lat")),
                        Double.parseDouble(o.getString("lon")), o.optString("display_name", query)));
            }
        } catch (JSONException | NumberFormatException e) {
            throw new IOException("Bad geocoder response", e);
        }
        return out;
    }

    /** OSM Nominatim (free; max 1 request/second, which a human sharing places never exceeds). */
    private static Destination geocode(String query) throws IOException {
        String url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q="
                + URLEncoder.encode(query, StandardCharsets.UTF_8.name())
                + "&accept-language=" + Locale.getDefault().getLanguage();
        try {
            JSONArray arr = new JSONArray(Http.get(url));
            if (arr.length() == 0) return null;
            JSONObject o = arr.getJSONObject(0);
            return new Destination(Double.parseDouble(o.getString("lat")),
                    Double.parseDouble(o.getString("lon")), o.optString("display_name", query));
        } catch (JSONException | NumberFormatException e) {
            throw new IOException("Bad geocoder response", e);
        }
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8.name());
        } catch (IllegalArgumentException | java.io.UnsupportedEncodingException e) {
            return s;
        }
    }

    private static String firstLine(String text) {
        int nl = text.indexOf('\n');
        return (nl >= 0 ? text.substring(0, nl) : text).trim();
    }
}
