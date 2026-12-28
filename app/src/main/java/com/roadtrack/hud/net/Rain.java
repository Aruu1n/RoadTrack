package com.roadtrack.hud.net;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;

/**
 * "Rain in about 30 minutes": the next hour's rain from Open-Meteo (free, no key). Only a rounded
 * position is sent (two decimals, about 1 km), never the exact one.
 */
public final class Rain {

    private Rain() {
    }

    /** Minutes until rain starts within the next hour; 0 if it is raining now; -1 if none. Blocking. */
    public static int minutesUntilRain(double lat, double lon) throws IOException {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f"
                        + "&minutely_15=precipitation&forecast_minutely_15=5&timezone=auto", lat, lon);
        try {
            JSONArray mm = new JSONObject(Http.get(url)).getJSONObject("minutely_15").getJSONArray("precipitation");
            for (int i = 0; i < mm.length(); i++) {
                if (mm.optDouble(i, 0) >= 0.2) return i * 15; // slot 0 is the current quarter hour
            }
            return -1;
        } catch (org.json.JSONException e) {
            return -1;
        }
    }
}
