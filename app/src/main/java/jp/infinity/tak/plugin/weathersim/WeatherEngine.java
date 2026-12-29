package jp.infinity.tak.plugin.weathersim;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.atakmap.android.maps.MapEvent;
import com.atakmap.android.maps.MapView;
import com.atakmap.coremap.log.Log;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Plays weather and keeps the map display tied to the selected date and time. */
public final class WeatherEngine {
    private static final String TAG = "WeatherSim";
    private static final long TICK_MS = 1000L;
    public static final int SKIP_MINUTES = 60;

    public interface Listener {
        void onUpdate(WeatherSample sample, String metar, String status, String period,
                      boolean playing, long timeMillis);
    }

    private final MapView mapView;
    private final Context pluginContext;
    private final WeatherPrefs prefs;
    private final WeatherOverlay overlay;
    private final WeatherWeekStore store;
    private final DaylightEngine daylight;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat periodFormat =
            new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault());

    private final Runnable tick = this::onTick;
    private final com.atakmap.android.maps.MapEventDispatcher.MapEventDispatchListener mapSettled =
            event -> refreshOverlay();

    private Listener listener;
    private boolean running;
    private boolean enabled;
    private boolean simulation;
    private boolean onTime;
    private boolean loadedData;
    private boolean playing;
    private long lastLiveMinute = -1L;
    private int speed;
    private boolean showCells;
    private boolean showWind;
    private WeatherModel.Params params;
    private long simTimeMillis;
    private MapViewportHelper.Bounds lastBounds;
    private int weekYear;
    private int weekMonth;
    private int weekDay;

    public WeatherEngine(MapView mapView, Context pluginContext, DaylightEngine daylight) {
        this.mapView = mapView;
        this.pluginContext = pluginContext;
        this.prefs = new WeatherPrefs(mapView.getContext());
        this.overlay = new WeatherOverlay(mapView);
        this.store = new WeatherWeekStore(pluginContext);
        this.daylight = daylight;
        this.weekYear = daylight != null ? daylight.year() : prefs.year();
        this.weekMonth = daylight != null ? daylight.month() : prefs.month();
        this.weekDay = daylight != null ? daylight.day() : prefs.day();
        this.enabled = prefs.enabled();
        this.simulation = prefs.simulation();
        this.onTime = prefs.onTime();
        this.loadedData = prefs.loadedData();
        this.playing = prefs.playing();
        this.speed = prefs.speed();
        this.showCells = prefs.showCells();
        this.showWind = prefs.showWind();
        this.params = prefs.params();
        this.simTimeMillis = onTime ? System.currentTimeMillis() : timeFromDaylight();
        if (onTime) {
            Calendar now = Calendar.getInstance();
            this.weekYear = now.get(Calendar.YEAR);
            this.weekMonth = now.get(Calendar.MONTH);
            this.weekDay = now.get(Calendar.DAY_OF_MONTH);
            this.simulation = false;
            this.playing = false;
            prefs.saveOnTime(true);
            persist();
        }
        this.store.setListener(new WeatherWeekStore.Listener() {
            @Override
            public void onWeatherReady() {
                refreshOverlay();
                publish();
            }

            @Override
            public void onWeatherFailed() {
                publish();
            }
        });
    }

    public void setListener(Listener listener) {
        this.listener = listener;
        publish();
    }

    public WeatherPrefs prefs() {
        return prefs;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isSimulation() {
        return simulation;
    }

    public boolean isOnTime() {
        return onTime;
    }

    public boolean isLoadedData() {
        return loadedData;
    }

    public boolean isPlaying() {
        return playing;
    }

    public int speed() {
        return speed;
    }

    public boolean showCells() {
        return showCells;
    }

    public boolean showWind() {
        return showWind;
    }

    public WeatherModel.Params params() {
        return params.copy();
    }

    public long simTimeMillis() {
        return simTimeMillis;
    }

    public WeeklyForecast forecast() {
        return store.forecast();
    }

    public boolean hasWeatherPoint() {
        WeeklyForecast forecast = store.forecast();
        return forecast != null || lastBounds != null;
    }

    public double weatherLat() {
        WeeklyForecast forecast = store.forecast();
        if (forecast != null) {
            return forecast.lat;
        }
        return lastBounds == null ? Double.NaN : lastBounds.centerLat();
    }

    public double weatherLon() {
        WeeklyForecast forecast = store.forecast();
        if (forecast != null) {
            return forecast.lon;
        }
        return lastBounds == null ? Double.NaN : lastBounds.centerLon();
    }

    public boolean isForecastFailed() {
        return store.isFailed();
    }

    public int weekYear() {
        return weekYear;
    }

    public int weekMonth() {
        return weekMonth;
    }

    public int weekDay() {
        return weekDay;
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        MapViewCompat.getMapEventDispatcher(mapView)
                .addMapEventListener(MapEvent.MAP_SETTLED, mapSettled);
        main.post(tick);
        if (onTime) {
            followNow(true);
        }
        prefetch();
        refreshOverlay();
        publish();
    }

    public void stop() {
        running = false;
        main.removeCallbacks(tick);
        try {
            MapViewCompat.getMapEventDispatcher(mapView)
                    .removeMapEventListener(MapEvent.MAP_SETTLED, mapSettled);
        } catch (Throwable ignored) {
        }
        overlay.dispose();
        store.dispose();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        persist();
        if (enabled) {
            prefetch();
        }
        refreshOverlay();
        publish();
    }

    public void setSimulation(boolean simulation) {
        this.simulation = simulation;
        if (!simulation) {
            playing = false;
        } else if (onTime) {
            onTime = false;
            prefs.saveOnTime(false);
            simTimeMillis = clamp(simTimeMillis);
            syncDaylight();
            refreshOverlay();
        }
        persist();
        publish();
    }

    public void setOnTime(boolean onTime) {
        this.onTime = onTime;
        prefs.saveOnTime(onTime);
        if (onTime) {
            simulation = false;
            playing = false;
            followNow(true);
        } else {
            simTimeMillis = clamp(simTimeMillis);
            syncDaylight();
            refreshOverlay();
        }
        persist();
        publish();
    }

    public void setPlaying(boolean playing) {
        if (playing && onTime) {
            return;
        }
        if (playing && !simulation) {
            this.simulation = true;
        }
        this.playing = playing && this.simulation;
        persist();
        publish();
    }

    public void setSpeed(int speed) {
        this.speed = speed;
        persist();
        publish();
    }

    public void setOverlay(boolean cells, boolean wind) {
        this.showCells = cells;
        this.showWind = wind;
        persist();
        refreshOverlay();
        publish();
    }

    public void setLoadedData(boolean loadedData) {
        this.loadedData = loadedData;
        persist();
        refreshOverlay();
        publish();
    }

    public void applyScenario(WeatherModel.Scenario scenario) {
        this.loadedData = false;
        if (scenario == WeatherModel.Scenario.CUSTOM) {
            params.scenario = WeatherModel.Scenario.CUSTOM;
        } else {
            params = WeatherModel.preset(scenario);
        }
        persist();
        refreshOverlay();
        publish();
    }

    public void setDate(int year, int month, int day) {
        if (onTime) {
            return;
        }
        this.weekYear = year;
        this.weekMonth = month;
        this.weekDay = day;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(simTimeMillis);
        int minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        setClock(year, month, day, minutes);
        prefetch();
    }

    public void setClock(int year, int month, int day, int minutes) {
        if (onTime) {
            return;
        }
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month);
        cal.set(Calendar.DAY_OF_MONTH, day);
        cal.set(Calendar.HOUR_OF_DAY, minutes / 60);
        cal.set(Calendar.MINUTE, minutes % 60);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        simTimeMillis = clamp(cal.getTimeInMillis());
        syncDaylight();
        refreshOverlay();
        publish();
    }

    public void skipMinutes(int deltaMinutes) {
        if (!simulation || onTime) {
            return;
        }
        simTimeMillis = clamp(simTimeMillis + deltaMinutes * 60_000L);
        syncDaylight();
        refreshOverlay();
        publish();
    }

    private void onTick() {
        if (!running) {
            return;
        }
        if (onTime) {
            followNow(false);
        } else if (simulation && playing) {
            long next = simTimeMillis + TICK_MS * Math.max(1, speed);
            long end = windowEnd();
            if (next >= end) {
                simTimeMillis = end;
                playing = false;
                persist();
            } else {
                simTimeMillis = clamp(next);
            }
            syncDaylight();
            refreshOverlay();
        }
        publish();
        main.postDelayed(tick, TICK_MS);
    }

    private void prefetch() {
        MapViewportHelper.Bounds bounds = MapViewportHelper.getVisibleBounds(mapView);
        if (bounds == null) {
            return;
        }
        store.ensure(bounds, weekYear, weekMonth, weekDay);
    }

    private void refreshOverlay() {
        prefetch();
        if (!enabled) {
            overlay.clear();
            lastBounds = null;
            return;
        }
        MapViewportHelper.Bounds bounds = MapViewportHelper.getVisibleBounds(mapView);
        if (bounds == null) {
            return;
        }
        lastBounds = bounds;
        if (loadedData && !store.isReady()) {
            overlay.clear();
            return;
        }
        try {
            overlay.show(bounds, this::sampleAt, simTimeMillis, showCells, showWind);
            mapView.invalidate();
        } catch (Throwable t) {
            Log.w(TAG, "overlay refresh failed: " + t.getMessage());
        }
    }

    private WeatherSample sampleAt(double lat, double lon, long timeMillis) {
        if (loadedData) {
            return store.sample(lat, lon, timeMillis);
        }
        return WeatherModel.sample(params, lat, lon, timeMillis);
    }

    private void publish() {
        if (listener == null) {
            return;
        }
        MapViewportHelper.Bounds bounds = lastBounds != null
                ? lastBounds
                : MapViewportHelper.getVisibleBounds(mapView);
        double lat = bounds != null ? bounds.centerLat() : 35.6812;
        double lon = bounds != null ? bounds.centerLon() : 139.7671;
        WeatherSample sample = sampleAt(lat, lon, simTimeMillis);
        String status;
        if (!enabled) {
            status = pluginContext.getString(R.string.status_off);
        } else if (loadedData && store.isFetching() && !store.isReady()) {
            status = pluginContext.getString(R.string.status_fetching);
        } else if (loadedData && store.isFailed() && !store.isReady()) {
            status = pluginContext.getString(R.string.status_fetch_failed);
        } else if (sample == null) {
            status = pluginContext.getString(R.string.status_waiting);
        } else if (onTime) {
            status = pluginContext.getString(R.string.status_on_time);
        } else if (!simulation || !playing) {
            status = pluginContext.getString(R.string.status_paused);
        } else {
            status = pluginContext.getString(R.string.status_on);
        }
        String metar = sample == null ? "" : WeatherModel.metar(sample);
        listener.onUpdate(sample, metar, status, periodText(), playing, simTimeMillis);
    }

    private String periodText() {
        long start = store.periodStartMillis();
        long end = store.periodEndMillis();
        if (start <= 0L || end <= 0L) {
            Calendar from = weekStart();
            Calendar to = weekStart();
            to.add(Calendar.DAY_OF_MONTH, 6);
            to.set(Calendar.HOUR_OF_DAY, 23);
            to.set(Calendar.MINUTE, 0);
            return pluginContext.getString(R.string.period_fmt,
                    periodFormat.format(from.getTime()),
                    periodFormat.format(to.getTime()));
        }
        return pluginContext.getString(R.string.period_fmt,
                periodFormat.format(new Date(start)),
                periodFormat.format(new Date(end)));
    }

    private void persist() {
        prefs.save(enabled, simulation, loadedData, playing, speed, showCells, showWind, params);
    }

    private void syncDaylight() {
        if (daylight == null) {
            return;
        }
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(simTimeMillis);
        int minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        if (onTime) {
            daylight.setExactDateTime(
                    cal.get(Calendar.YEAR),
                    cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH),
                    minutes);
        } else {
            daylight.setDateTime(
                    cal.get(Calendar.YEAR),
                    cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH),
                    minutes);
        }
    }

    private void followNow(boolean force) {
        Calendar now = Calendar.getInstance();
        long minute = now.getTimeInMillis() / 60_000L;
        int year = now.get(Calendar.YEAR);
        int month = now.get(Calendar.MONTH);
        int day = now.get(Calendar.DAY_OF_MONTH);
        boolean dateChanged = weekYear != year || weekMonth != month || weekDay != day;
        if (!force && minute == lastLiveMinute && !dateChanged) {
            return;
        }
        lastLiveMinute = minute;
        weekYear = year;
        weekMonth = month;
        weekDay = day;
        simTimeMillis = now.getTimeInMillis();
        if (dateChanged || force) {
            prefetch();
        }
        syncDaylight();
        refreshOverlay();
    }

    private long timeFromDaylight() {
        int year = daylight != null ? daylight.year() : prefs.year();
        int month = daylight != null ? daylight.month() : prefs.month();
        int day = daylight != null ? daylight.day() : prefs.day();
        int minutes = daylight != null ? daylight.minutes() : prefs.minutes();
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month);
        cal.set(Calendar.DAY_OF_MONTH, day);
        cal.set(Calendar.HOUR_OF_DAY, minutes / 60);
        cal.set(Calendar.MINUTE, minutes % 60);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return clamp(cal.getTimeInMillis());
    }

    private long clamp(long timeMillis) {
        long bounded = Math.max(windowStart(), Math.min(windowEnd(), timeMillis));
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(bounded);
        int minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        if (minutes > WeatherPrefs.TIME_END_MIN) {
            cal.add(Calendar.DAY_OF_MONTH, 1);
            cal.set(Calendar.HOUR_OF_DAY, WeatherPrefs.TIME_START_MIN / 60);
            cal.set(Calendar.MINUTE, WeatherPrefs.TIME_START_MIN % 60);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            bounded = cal.getTimeInMillis();
        } else if (minutes < WeatherPrefs.TIME_START_MIN) {
            cal.add(Calendar.DAY_OF_MONTH, -1);
            cal.set(Calendar.HOUR_OF_DAY, WeatherPrefs.TIME_END_MIN / 60);
            cal.set(Calendar.MINUTE, WeatherPrefs.TIME_END_MIN % 60);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            bounded = cal.getTimeInMillis();
        }
        return Math.max(windowStart(), Math.min(windowEnd(), bounded));
    }

    private long windowStart() {
        Calendar start = weekStart();
        start.set(Calendar.HOUR_OF_DAY, WeatherPrefs.TIME_START_MIN / 60);
        start.set(Calendar.MINUTE, WeatherPrefs.TIME_START_MIN % 60);
        return start.getTimeInMillis();
    }

    private long windowEnd() {
        Calendar end = weekStart();
        end.add(Calendar.DAY_OF_MONTH, 6);
        end.set(Calendar.HOUR_OF_DAY, WeatherPrefs.TIME_END_MIN / 60);
        end.set(Calendar.MINUTE, WeatherPrefs.TIME_END_MIN % 60);
        return end.getTimeInMillis();
    }

    private Calendar weekStart() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.YEAR, weekYear);
        cal.set(Calendar.MONTH, weekMonth);
        cal.set(Calendar.DAY_OF_MONTH, weekDay);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal;
    }

    static String formatObs(Context context, WeatherSample sample) {
        return String.format(Locale.getDefault(),
                "%s  %.1f°C  %.0f%%  %.1f m/s %03.0f°  vis %.1f km  %.1f mm/h  Q%.0f",
                conditionLabel(context, sample.condition),
                sample.tempC,
                sample.humidity,
                sample.windSpeedMs,
                sample.windDirDeg,
                sample.visibilityKm,
                sample.precipMmH,
                sample.pressureHpa);
    }

    static String conditionLabel(Context context, WeatherSample.Condition condition) {
        switch (condition) {
            case CLOUDY:
                return context.getString(R.string.cond_cloudy);
            case RAIN:
                return context.getString(R.string.cond_rain);
            case HEAVY_RAIN:
                return context.getString(R.string.cond_heavy_rain);
            case FOG:
                return context.getString(R.string.cond_fog);
            case SNOW:
                return context.getString(R.string.cond_snow);
            case STORM:
                return context.getString(R.string.cond_storm);
            case CLEAR:
            default:
                return context.getString(R.string.cond_clear);
        }
    }
}
