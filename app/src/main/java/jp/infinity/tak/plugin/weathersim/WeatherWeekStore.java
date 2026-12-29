package jp.infinity.tak.plugin.weathersim;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.atakmap.coremap.log.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Loads and keeps one week of hourly weather for the current map area. */
public final class WeatherWeekStore {
    private static final String TAG = "SkyCastWeather";
    private static final int GRID = 3;
    private static final int CONNECT_MS = 15000;
    private static final int READ_MS = 20000;
    private static final String HOURLY =
            "temperature_2m,relative_humidity_2m,precipitation,cloud_cover,visibility,"
                    + "wind_speed_10m,wind_direction_10m,surface_pressure,weather_code";

    public interface Listener {
        void onWeatherReady();

        void onWeatherFailed();
    }

    private static final class Point {
        double lat;
        double lon;
        long[] time;
        double[] temp;
        double[] humidity;
        double[] precip;
        double[] cloud;
        double[] visibilityM;
        double[] windMs;
        double[] windDir;
        double[] pressure;
        int[] code;
        double[] chance;
    }

    private static final class Week {
        String key;
        MapViewportHelper.Bounds bounds;
        int rows;
        int cols;
        Point[] points;
        long startMillis;
        long endMillis;
        WeeklyForecast forecast;
    }

    private final Context pluginContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService placeExecutor = Executors.newSingleThreadExecutor();
    private final PlaceLookup places;
    private final AtomicInteger generation = new AtomicInteger();

    private Listener listener;
    private volatile Week week;
    private volatile boolean fetching;
    private volatile boolean failed;
    private String pendingKey;

    public WeatherWeekStore(Context pluginContext) {
        this.pluginContext = pluginContext;
        this.places = new PlaceLookup(pluginContext);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean isReady() {
        return week != null;
    }

    public boolean isFetching() {
        return fetching;
    }

    public boolean isFailed() {
        return failed;
    }

    public long periodStartMillis() {
        Week current = week;
        return current == null ? 0L : current.startMillis;
    }

    public long periodEndMillis() {
        Week current = week;
        return current == null ? 0L : current.endMillis;
    }

    public WeeklyForecast forecast() {
        Week current = week;
        return current == null ? null : current.forecast;
    }

    public void ensure(MapViewportHelper.Bounds bounds, int year, int month, int day) {
        if (bounds == null || !bounds.isValid()) {
            return;
        }
        String key = cacheKey(bounds, year, month, day);
        Week current = week;
        if (current != null && key.equals(current.key)) {
            return;
        }
        if (fetching && key.equals(pendingKey)) {
            return;
        }
        pendingKey = key;
        fetching = true;
        failed = false;
        final int token = generation.incrementAndGet();
        final MapViewportHelper.Bounds fetchBounds = padded(bounds);
        executor.execute(() -> load(token, key, fetchBounds, year, month, day));
    }

    public WeatherSample sample(double lat, double lon, long timeMillis) {
        Week current = week;
        if (current == null || current.points == null || current.points.length == 0) {
            return null;
        }
        long time = Math.max(current.startMillis, Math.min(current.endMillis, timeMillis));
        double[] values = interpolate(current, lat, lon, time);
        if (values == null) {
            return null;
        }
        double temp = values[0];
        double humidity = values[1];
        double precip = values[2];
        double cloud = values[3];
        double visKm = Math.max(0.05, values[4] / 1000.0);
        double windMs = Math.max(0.0, values[5]);
        double windDir = WeatherModel.wrap360(values[6]);
        double pressure = values[7];
        double ceiling = cloud < 0.15 ? 8000.0
                : WeatherModel.clamp(1800.0 - cloud * 1400.0 - precip * 20.0, 80.0, 8000.0);
        WeatherSample.Condition condition = conditionOf((int) Math.round(values[8]),
                temp, visKm, precip, cloud, windMs);
        return new WeatherSample(lat, lon, timeMillis, temp, humidity, pressure,
                windMs, windDir, visKm, precip, cloud, ceiling, condition);
    }

    public void dispose() {
        generation.incrementAndGet();
        executor.shutdownNow();
        placeExecutor.shutdownNow();
    }

    private void load(int token, String key, MapViewportHelper.Bounds bounds,
                      int year, int month, int day) {
        try {
            String json = readCache(key);
            if (json == null) {
                json = download(bounds, year, month, day);
                if (json != null) {
                    writeCache(key, json);
                }
            }
            if (json == null) {
                throw new IllegalStateException("empty response");
            }
            Week parsed = parse(key, bounds, json, year, month, day);
            long fetched = cacheFile(key).lastModified();
            Point center = parsed.points[parsed.points.length / 2];
            parsed.forecast = WeeklyForecast.build(fetched > 0L ? fetched : System.currentTimeMillis(),
                    startOf(year, month, day), center.time, center.temp, center.precip,
                    center.cloud, center.code, center.chance);
            parsed.forecast.lat = bounds.centerLat();
            parsed.forecast.lon = bounds.centerLon();
            main.post(() -> finish(token, parsed, false));
        } catch (Throwable t) {
            Log.w(TAG, "weather fetch failed: " + t.getMessage());
            main.post(() -> finish(token, null, true));
        }
    }

    private void finish(int token, Week parsed, boolean error) {
        if (token != generation.get()) {
            return;
        }
        fetching = false;
        if (error || parsed == null) {
            failed = week == null;
            if (listener != null) {
                listener.onWeatherFailed();
            }
            return;
        }
        week = parsed;
        failed = false;
        final WeeklyForecast forecast = parsed.forecast;
        if (!placeExecutor.isShutdown()) {
            placeExecutor.execute(() -> {
                if (week != parsed) {
                    return;
                }
                forecast.place = places.lookup(forecast.lat, forecast.lon);
                main.post(() -> {
                    if (week == parsed && listener != null) {
                        listener.onWeatherReady();
                    }
                });
            });
        }
        Log.i(TAG, "weather week ready points=" + parsed.points.length
                + " start=" + parsed.startMillis + " end=" + parsed.endMillis);
        if (listener != null) {
            listener.onWeatherReady();
        }
    }

    private String download(MapViewportHelper.Bounds bounds, int year, int month, int day)
            throws Exception {
        String forecast = buildUrl(false, bounds, year, month, day);
        try {
            return httpGet(forecast);
        } catch (Exception first) {
            Log.w(TAG, "forecast fetch failed, trying archive: " + first.getMessage());
            return httpGet(buildUrl(true, bounds, year, month, day));
        }
    }

    private String buildUrl(boolean archive, MapViewportHelper.Bounds bounds,
                            int year, int month, int day) throws Exception {
        Calendar start = startOf(year, month, day);
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.DAY_OF_MONTH, 6);
        String startDate = isoDate(start);
        String endDate = isoDate(end);
        StringBuilder lat = new StringBuilder();
        StringBuilder lon = new StringBuilder();
        for (int row = 0; row < GRID; row++) {
            for (int col = 0; col < GRID; col++) {
                if (lat.length() > 0) {
                    lat.append(',');
                    lon.append(',');
                }
                lat.append(String.format(Locale.US, "%.4f", latOf(bounds, row)));
                lon.append(String.format(Locale.US, "%.4f", lonOf(bounds, col)));
            }
        }
        String host = archive
                ? "https://archive-api.open-meteo.com/v1/archive"
                : "https://api.open-meteo.com/v1/forecast";
        String tz = URLEncoder.encode(TimeZone.getDefault().getID(), "UTF-8");
        return host
                + "?latitude=" + lat
                + "&longitude=" + lon
                + "&hourly=" + HOURLY + (archive ? "" : ",precipitation_probability")
                + "&start_date=" + startDate
                + "&end_date=" + endDate
                + "&timezone=" + tz
                + "&wind_speed_unit=ms";
    }

    static String httpGet(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(CONNECT_MS);
        connection.setReadTimeout(READ_MS);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "SkyCastSim/0.1");
        try {
            int code = connection.getResponseCode();
            InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String body = readStream(stream);
            if (code >= 400) {
                throw new IllegalStateException("HTTP " + code + " " + body);
            }
            return body;
        } finally {
            connection.disconnect();
        }
    }

    private Week parse(String key, MapViewportHelper.Bounds bounds, String json,
                       int year, int month, int day) throws Exception {
        JSONArray array;
        String trimmed = json.trim();
        if (trimmed.startsWith("[")) {
            array = new JSONArray(trimmed);
        } else {
            array = new JSONArray();
            array.put(new JSONObject(trimmed));
        }
        if (array.length() < GRID * GRID) {
            throw new IllegalStateException("incomplete weather grid");
        }
        TimeZone zone = TimeZone.getDefault();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US);
        format.setTimeZone(zone);
        Point[] points = new Point[GRID * GRID];
        for (int i = 0; i < points.length; i++) {
            JSONObject object = array.getJSONObject(i);
            JSONObject hourly = object.getJSONObject("hourly");
            JSONArray times = hourly.getJSONArray("time");
            Point point = new Point();
            point.lat = object.optDouble("latitude", latOf(bounds, i / GRID));
            point.lon = object.optDouble("longitude", lonOf(bounds, i % GRID));
            int n = times.length();
            point.time = new long[n];
            point.temp = doubles(hourly, "temperature_2m", n, 15.0);
            point.humidity = doubles(hourly, "relative_humidity_2m", n, 60.0);
            point.precip = doubles(hourly, "precipitation", n, 0.0);
            point.cloud = percents(hourly, "cloud_cover", n);
            point.visibilityM = doubles(hourly, "visibility", n, 20000.0);
            point.windMs = doubles(hourly, "wind_speed_10m", n, 0.0);
            point.windDir = doubles(hourly, "wind_direction_10m", n, 0.0);
            point.pressure = doubles(hourly, "surface_pressure", n, 1013.0);
            point.code = ints(hourly, "weather_code", n);
            JSONArray chance = hourly.optJSONArray("precipitation_probability");
            point.chance = new double[n];
            for (int t = 0; t < n; t++) {
                point.chance[t] = chance == null || chance.isNull(t) ? -1.0 : chance.optDouble(t, -1.0);
            }
            for (int t = 0; t < n; t++) {
                point.time[t] = format.parse(times.getString(t)).getTime();
            }
            points[i] = point;
        }
        Calendar start = startOf(year, month, day);
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.DAY_OF_MONTH, 7);
        Week parsed = new Week();
        parsed.key = key;
        parsed.bounds = bounds;
        parsed.rows = GRID;
        parsed.cols = GRID;
        parsed.points = points;
        parsed.startMillis = points[0].time[0];
        parsed.endMillis = points[0].time[points[0].time.length - 1];
        if (parsed.startMillis <= 0L) {
            parsed.startMillis = start.getTimeInMillis();
            parsed.endMillis = end.getTimeInMillis();
        }
        return parsed;
    }

    private static double[] interpolate(Week week, double lat, double lon, long timeMillis) {
        double rowF = fraction(lat, week.bounds.south, week.bounds.north, week.rows);
        double colF = fraction(lon, week.bounds.west, week.bounds.east, week.cols);
        int row0 = clampIndex((int) Math.floor(rowF), week.rows);
        int col0 = clampIndex((int) Math.floor(colF), week.cols);
        int row1 = clampIndex(row0 + 1, week.rows);
        int col1 = clampIndex(col0 + 1, week.cols);
        double ty = rowF - row0;
        double tx = colF - col0;
        double[] a = samplePoint(week.points[row0 * week.cols + col0], timeMillis);
        double[] b = samplePoint(week.points[row0 * week.cols + col1], timeMillis);
        double[] c = samplePoint(week.points[row1 * week.cols + col0], timeMillis);
        double[] d = samplePoint(week.points[row1 * week.cols + col1], timeMillis);
        if (a == null || b == null || c == null || d == null) {
            return a != null ? a : b != null ? b : c != null ? c : d;
        }
        double[] out = new double[a.length];
        for (int i = 0; i < out.length; i++) {
            if (i == 6) {
                out[i] = blendDir(blendDir(a[i], b[i], tx), blendDir(c[i], d[i], tx), ty);
            } else {
                double top = a[i] + (b[i] - a[i]) * tx;
                double bottom = c[i] + (d[i] - c[i]) * tx;
                out[i] = top + (bottom - top) * ty;
            }
        }
        return out;
    }

    private static double[] samplePoint(Point point, long timeMillis) {
        if (point == null || point.time == null || point.time.length == 0) {
            return null;
        }
        if (timeMillis <= point.time[0]) {
            return valuesAt(point, 0, 0, 0.0);
        }
        int last = point.time.length - 1;
        if (timeMillis >= point.time[last]) {
            return valuesAt(point, last, last, 0.0);
        }
        int hi = 1;
        while (hi < point.time.length && point.time[hi] < timeMillis) {
            hi++;
        }
        int lo = hi - 1;
        long span = Math.max(1L, point.time[hi] - point.time[lo]);
        double t = (timeMillis - point.time[lo]) / (double) span;
        return valuesAt(point, lo, hi, t);
    }

    private static double[] valuesAt(Point point, int lo, int hi, double t) {
        return new double[] {
                lerp(point.temp[lo], point.temp[hi], t),
                lerp(point.humidity[lo], point.humidity[hi], t),
                lerp(point.precip[lo], point.precip[hi], t),
                lerp(point.cloud[lo], point.cloud[hi], t),
                lerp(point.visibilityM[lo], point.visibilityM[hi], t),
                lerp(point.windMs[lo], point.windMs[hi], t),
                blendDir(point.windDir[lo], point.windDir[hi], t),
                lerp(point.pressure[lo], point.pressure[hi], t),
                t < 0.5 ? point.code[lo] : point.code[hi]
        };
    }

    private static WeatherSample.Condition conditionOf(int code, double temp, double vis,
                                                       double precip, double cloud, double wind) {
        if (code >= 95) {
            return WeatherSample.Condition.STORM;
        }
        if ((code >= 71 && code <= 77) || (code >= 85 && code <= 86) || (temp <= 0.5 && precip >= 0.3)) {
            return WeatherSample.Condition.SNOW;
        }
        if (code == 45 || code == 48 || (vis < 1.0 && precip < 1.0)) {
            return WeatherSample.Condition.FOG;
        }
        if (code == 65 || code == 67 || code == 82 || precip >= 10.0) {
            return WeatherSample.Condition.HEAVY_RAIN;
        }
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82) || precip >= 0.4) {
            return WeatherSample.Condition.RAIN;
        }
        if (code >= 1 && code <= 3 || cloud >= 0.55) {
            return WeatherSample.Condition.CLOUDY;
        }
        return WeatherModel.classifyObservation(temp, vis, precip, cloud, wind);
    }

    private String readCache(String key) {
        File file = cacheFile(key);
        if (!file.isFile()) {
            return null;
        }
        try (FileInputStream in = new FileInputStream(file)) {
            return readStream(in);
        } catch (Exception e) {
            return null;
        }
    }

    private void writeCache(String key, String json) {
        File file = cacheFile(key);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return;
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private File cacheFile(String key) {
        File dir = new File(pluginContext.getFilesDir(), "weather-week");
        return new File(dir, Integer.toHexString(key.hashCode()) + ".json");
    }

    private static String cacheKey(MapViewportHelper.Bounds bounds, int year, int month, int day) {
        return String.format(Locale.US, "v2:%04d%02d%02d:%.2f:%.2f:%.2f:%.2f",
                year, month + 1, day,
                bounds.south, bounds.north, bounds.west, bounds.east);
    }

    private static MapViewportHelper.Bounds padded(MapViewportHelper.Bounds bounds) {
        double latPad = Math.max(0.01, (bounds.north - bounds.south) * 0.08);
        double lonPad = Math.max(0.01, (bounds.east - bounds.west) * 0.08);
        return new MapViewportHelper.Bounds(
                bounds.south - latPad, bounds.north + latPad,
                bounds.west - lonPad, bounds.east + lonPad);
    }

    private static double latOf(MapViewportHelper.Bounds bounds, int row) {
        return bounds.south + (row + 0.5) * (bounds.north - bounds.south) / GRID;
    }

    private static double lonOf(MapViewportHelper.Bounds bounds, int col) {
        return bounds.west + (col + 0.5) * (bounds.east - bounds.west) / GRID;
    }

    private static Calendar startOf(int year, int month, int day) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month);
        cal.set(Calendar.DAY_OF_MONTH, day);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal;
    }

    private static String isoDate(Calendar cal) {
        return String.format(Locale.US, "%04d-%02d-%02d",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH));
    }

    private static double[] doubles(JSONObject hourly, String name, int n, double fallback)
            throws Exception {
        JSONArray array = hourly.optJSONArray(name);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            if (array == null || array.isNull(i)) {
                out[i] = i > 0 ? out[i - 1] : fallback;
            } else {
                out[i] = array.getDouble(i);
            }
        }
        return out;
    }

    private static double[] percents(JSONObject hourly, String name, int n) throws Exception {
        double[] raw = doubles(hourly, name, n, 0.0);
        for (int i = 0; i < n; i++) {
            raw[i] = WeatherModel.clamp(raw[i] / 100.0, 0.0, 1.0);
        }
        return raw;
    }

    private static int[] ints(JSONObject hourly, String name, int n) {
        JSONArray array = hourly.optJSONArray(name);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            if (array == null || array.isNull(i)) {
                out[i] = i > 0 ? out[i - 1] : 0;
            } else {
                out[i] = array.optInt(i, 0);
            }
        }
        return out;
    }

    private static String readStream(InputStream stream) throws Exception {
        if (stream == null) {
            return "";
        }
        StringBuilder body = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                body.append(line);
            }
        }
        return body.toString();
    }

    private static double fraction(double value, double min, double max, int count) {
        if (max <= min || count <= 1) {
            return 0.0;
        }
        double step = (max - min) / count;
        double f = (value - min) / step - 0.5;
        return Math.max(0.0, Math.min(count - 1.0, f));
    }

    private static int clampIndex(int index, int count) {
        return Math.max(0, Math.min(count - 1, index));
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private static double blendDir(double a, double b, double t) {
        double delta = ((b - a + 540.0) % 360.0) - 180.0;
        return WeatherModel.wrap360(a + delta * t);
    }
}
