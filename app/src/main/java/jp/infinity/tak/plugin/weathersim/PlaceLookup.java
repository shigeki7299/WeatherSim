package jp.infinity.tak.plugin.weathersim;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;

import com.atakmap.coremap.log.Log;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** Resolves a coordinate to a prefecture and city name. */
final class PlaceLookup {
    private static final String TAG = "SkyCastPlace";

    private final Context context;
    private final Locale locale;
    private final boolean japanese;
    private final ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();

    PlaceLookup(Context context) {
        this.context = context;
        Locale configured = context.getResources().getConfiguration().locale;
        this.locale = configured == null ? Locale.getDefault() : configured;
        this.japanese = "ja".equals(locale.getLanguage());
    }

    String lookup(double lat, double lon) {
        String key = String.format(Locale.US, "%.3f,%.3f", lat, lon);
        String cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        String name = fromGeocoder(lat, lon);
        if (name.isEmpty()) {
            name = fromWeb(lat, lon);
        }
        if (!name.isEmpty()) {
            cache.put(key, name);
        }
        Log.i(TAG, "place " + key + " " + name);
        return name;
    }

    private String fromGeocoder(double lat, double lon) {
        try {
            if (!Geocoder.isPresent()) {
                return "";
            }
            List<Address> found = new Geocoder(context, locale).getFromLocation(lat, lon, 1);
            if (found == null || found.isEmpty()) {
                return "";
            }
            Address address = found.get(0);
            String region = clean(address.getAdminArea());
            String city = clean(address.getLocality());
            if (city.isEmpty()) {
                city = clean(address.getSubAdminArea());
            }
            if (city.isEmpty() || city.equals(region)) {
                city = clean(address.getSubLocality());
            }
            if (region.isEmpty() || city.isEmpty() || city.equals(region)) {
                return "";
            }
            return join(region, city);
        } catch (Throwable t) {
            Log.w(TAG, "geocoder failed: " + t.getMessage());
            return "";
        }
    }

    private String fromWeb(double lat, double lon) {
        try {
            String url = String.format(Locale.US,
                    "https://api-bdc.io/data/reverse-geocode-client?latitude=%.4f&longitude=%.4f&localityLanguage=%s",
                    lat, lon, locale.getLanguage());
            JSONObject json = new JSONObject(WeatherWeekStore.httpGet(url));
            String region = clean(json.optString("principalSubdivision", ""));
            String city = clean(json.optString("city", ""));
            if (city.isEmpty() || city.equals(region)) {
                city = clean(json.optString("locality", ""));
            }
            if (region.isEmpty() && city.isEmpty()) {
                return clean(json.optString("countryName", ""));
            }
            return join(region, city);
        } catch (Throwable t) {
            Log.w(TAG, "place lookup failed: " + t.getMessage());
            return "";
        }
    }

    private String join(String region, String city) {
        if (region.isEmpty()) {
            return city;
        }
        if (city.isEmpty() || city.equals(region)) {
            return region;
        }
        if (city.startsWith(region)) {
            return city;
        }
        return japanese ? region + city : city + ", " + region;
    }

    private static String clean(String value) {
        return value == null || "null".equals(value) ? "" : value.trim();
    }
}
