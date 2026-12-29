package jp.infinity.tak.plugin.weathersim;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.atakmap.android.maps.MapEvent;
import com.atakmap.android.maps.MapView;
import com.atakmap.coremap.log.Log;
import com.atakmap.coremap.maps.coords.GeoPoint;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Runs daylight analysis when the checkbox is on. */
public final class DaylightEngine {
    private static final String TAG = "SkyCastDaylight";

    public interface Listener {
        void onDaylight(boolean enabled, String sunText, String durationText, String status);
    }

    public interface Clock {
        long now();
    }

    private final MapView mapView;
    private final Context pluginContext;
    private final WeatherPrefs prefs;
    private final SceneSampler scene;
    private final ShadowCaster caster;
    private final DaylightOverlay overlay;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger generation = new AtomicInteger();
    private final SimpleDateFormat clockFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private static final long MAP_WATCH_MS = 700L;
    private final Runnable mapWatch = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            if (enabled) {
                refresh();
            }
            main.postDelayed(this, MAP_WATCH_MS);
        }
    };
    private final com.atakmap.android.maps.MapEventDispatcher.MapEventDispatchListener mapSettled =
            event -> refresh();

    private Listener listener;
    private boolean running;
    private boolean enabled;
    private int year;
    private int month;
    private int day;
    private int minutes;
    private final Object stateLock = new Object();
    private MapViewportHelper.Bounds lastBounds;
    private long lastTime;
    private boolean computing;
    private boolean pendingRefresh;

    public DaylightEngine(MapView mapView, Context pluginContext) {
        this.mapView = mapView;
        this.pluginContext = pluginContext;
        this.prefs = new WeatherPrefs(mapView.getContext());
        this.scene = new SceneSampler(mapView);
        this.caster = new ShadowCaster(scene);
        this.overlay = new DaylightOverlay(mapView);
        this.enabled = prefs.daylight();
        this.year = prefs.year();
        this.month = prefs.month();
        this.day = prefs.day();
        this.minutes = prefs.minutes();
    }

    public int year() {
        return year;
    }

    public int month() {
        return month;
    }

    public int day() {
        return day;
    }

    public int minutes() {
        return minutes;
    }

    public void setDateTime(int year, int month, int day, int minutes) {
        setDateTime(year, month, day, minutes, true);
    }

    public void setExactDateTime(int year, int month, int day, int minutes) {
        setDateTime(year, month, day, minutes, false);
    }

    private void setDateTime(int year, int month, int day, int minutes, boolean snap) {
        int value = snap
                ? WeatherPrefs.snapMinutes(minutes)
                : Math.max(0, Math.min(23 * 60 + 59, minutes));
        if (this.year == year && this.month == month && this.day == day && this.minutes == value) {
            return;
        }
        this.year = year;
        this.month = month;
        this.day = day;
        this.minutes = value;
        prefs.saveDateTime(this.year, this.month, this.day, this.minutes);
        if (enabled) {
            refresh();
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
        publishIdle();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        MapViewCompat.getMapEventDispatcher(mapView)
                .addMapEventListener(MapEvent.MAP_SETTLED, mapSettled);
        main.removeCallbacks(mapWatch);
        main.postDelayed(mapWatch, MAP_WATCH_MS);
        refresh();
    }

    public void stop() {
        running = false;
        main.removeCallbacks(mapWatch);
        synchronized (stateLock) {
            generation.incrementAndGet();
            computing = false;
            pendingRefresh = false;
        }
        try {
            MapViewCompat.getMapEventDispatcher(mapView)
                    .removeMapEventListener(MapEvent.MAP_SETTLED, mapSettled);
        } catch (Throwable ignored) {
        }
        overlay.dispose();
        executor.shutdownNow();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        prefs.saveDaylight(enabled);
        if (!enabled) {
            synchronized (stateLock) {
                generation.incrementAndGet();
                computing = false;
                pendingRefresh = false;
                lastBounds = null;
            }
            overlay.clear();
            publishIdle();
            return;
        }
        refresh();
    }

    private void refresh() {
        if (!enabled) {
            overlay.clear();
            publishIdle();
            return;
        }
        final MapViewportHelper.Bounds bounds = MapViewportHelper.getVisibleBounds(mapView);
        if (bounds == null) {
            return;
        }
        final long time = selectedTimeMillis();
        synchronized (stateLock) {
            if (computing) {
                if (lastBounds == null || !bounds.near(lastBounds) || time != lastTime) {
                    pendingRefresh = true;
                }
                return;
            }
            if (lastBounds != null && bounds.near(lastBounds) && time == lastTime) {
                return;
            }
            beginComputeLocked(bounds, time);
        }
    }

    private void beginComputeLocked(MapViewportHelper.Bounds bounds, long time) {
        lastBounds = bounds;
        lastTime = time;
        computing = true;
        pendingRefresh = false;
        final int gen = generation.incrementAndGet();
        publishComputing();
        executor.execute(() -> compute(gen, bounds, time));
    }

    private void publishComputing() {
        main.post(() -> {
            if (listener != null && enabled) {
                listener.onDaylight(true, null, null,
                        pluginContext.getString(R.string.daylight_status_computing));
            }
        });
    }

    private void compute(int gen, MapViewportHelper.Bounds bounds, long time) {
        long started = System.currentTimeMillis();
        try {
            double lat = bounds.centerLat();
            double lon = bounds.centerLon();
            SunPosition sun = SunPosition.at(lat, lon, time);
            List<BuildingFootprint> buildings = scene.buildings(bounds);
            ShadowCaster.Grid grid = caster.cast(bounds, sun, buildings);
            List<GeoPoint[]> shadows = caster.buildingShadows(buildings, sun);
            int shaded = 0;
            double minH = Double.POSITIVE_INFINITY;
            double maxH = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < grid.shaded.length; i++) {
                if (grid.shaded[i]) {
                    shaded++;
                }
                minH = Math.min(minH, grid.surface[i]);
                maxH = Math.max(maxH, grid.surface[i]);
            }
            Log.i(TAG, "sun az " + sun.azimuthDeg + " el " + sun.elevationDeg
                    + " buildings " + buildings.size()
                    + " shaded " + shaded + "/" + grid.shaded.length
                    + " shadows " + shadows.size()
                    + " elev " + minH + ".." + maxH
                    + " castMs " + (System.currentTimeMillis() - started));
            final String earlySun = formatSun(sun, buildings.size());
            main.post(() -> {
                if (!enabled || gen != generation.get()) {
                    return;
                }
                overlay.show(grid, shadows);
                mapView.invalidate();
                if (listener != null) {
                    listener.onDaylight(true, earlySun, null,
                            pluginContext.getString(R.string.daylight_status_computing));
                }
            });
            ShadowCaster.Duration duration = caster.duration(lat, lon, time, buildings, bounds);
            final String sunText = formatSun(sun, buildings.size());
            final String durationText = formatDuration(duration);
            final String status = pluginContext.getString(duration.currentlyShaded
                    ? R.string.daylight_status_shade
                    : R.string.daylight_status_sun);
            main.post(() -> finishCompute(gen, sunText, durationText, status, false));
        } catch (Throwable t) {
            Log.w(TAG, "daylight compute failed: " + t.getMessage());
            main.post(() -> finishCompute(gen, "", "",
                    pluginContext.getString(R.string.daylight_status_failed), true));
        }
    }

    private void finishCompute(int gen, String sunText, String durationText, String status, boolean failed) {
        boolean restart = false;
        MapViewportHelper.Bounds nextBounds = null;
        long nextTime = 0L;
        synchronized (stateLock) {
            if (gen == generation.get()) {
                computing = false;
            }
            if (enabled && pendingRefresh) {
                pendingRefresh = false;
                nextBounds = MapViewportHelper.getVisibleBounds(mapView);
                nextTime = selectedTimeMillis();
                if (nextBounds != null && (lastBounds == null || !nextBounds.near(lastBounds) || nextTime != lastTime)) {
                    beginComputeLocked(nextBounds, nextTime);
                    restart = true;
                }
            }
        }
        if (restart || gen != generation.get() || !enabled || listener == null) {
            return;
        }
        if (failed || durationText != null) {
            listener.onDaylight(true, sunText, durationText, status);
        }
    }

    private void publishIdle() {
        if (listener != null) {
            listener.onDaylight(false, "", "",
                    pluginContext.getString(R.string.daylight_status_off));
        }
    }

    private long selectedTimeMillis() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.YEAR, year);
        cal.set(java.util.Calendar.MONTH, month);
        cal.set(java.util.Calendar.DAY_OF_MONTH, day);
        cal.set(java.util.Calendar.HOUR_OF_DAY, minutes / 60);
        cal.set(java.util.Calendar.MINUTE, minutes % 60);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private String formatSun(SunPosition sun, int buildings) {
        return pluginContext.getString(R.string.daylight_sun_fmt,
                sun.azimuthDeg, sun.elevationDeg, buildings);
    }

    private String formatDuration(ShadowCaster.Duration duration) {
        return pluginContext.getString(R.string.daylight_duration_fmt,
                clockFormat.format(new Date(duration.sunriseMillis)),
                clockFormat.format(new Date(duration.sunsetMillis)),
                duration.daylightHours,
                duration.shadowHours,
                duration.sunHours);
    }
}
