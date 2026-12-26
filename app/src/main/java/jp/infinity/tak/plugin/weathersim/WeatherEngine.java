package jp.infinity.tak.plugin.weathersim;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.atakmap.android.maps.MapEvent;
import com.atakmap.android.maps.MapView;
import com.atakmap.coremap.log.Log;

import java.util.Locale;

/** Advances simulated time and redraws the weather overlay. */
public final class WeatherEngine {
    private static final String TAG = "WeatherSim";
    private static final long TICK_MS = 1000L;

    public interface Listener {
        void onUpdate(WeatherSample sample, String metar, String status, boolean playing);
    }

    private final MapView mapView;
    private final Context pluginContext;
    private final WeatherPrefs prefs;
    private final WeatherOverlay overlay;
    private final Handler main = new Handler(Looper.getMainLooper());

    private final Runnable tick = this::onTick;
    private final com.atakmap.android.maps.MapEventDispatcher.MapEventDispatchListener mapSettled =
            event -> refreshOverlay();

    private Listener listener;
    private boolean running;
    private boolean enabled;
    private boolean playing;
    private int speed;
    private boolean showCells;
    private boolean showWind;
    private WeatherModel.Params params;
    private long simTimeMillis;
    private MapViewportHelper.Bounds lastBounds;

    public WeatherEngine(MapView mapView, Context pluginContext) {
        this.mapView = mapView;
        this.pluginContext = pluginContext;
        this.prefs = new WeatherPrefs(mapView.getContext());
        this.overlay = new WeatherOverlay(mapView);
        this.enabled = prefs.enabled();
        this.playing = prefs.playing();
        this.speed = prefs.speed();
        this.showCells = prefs.showCells();
        this.showWind = prefs.showWind();
        this.params = prefs.params();
        this.simTimeMillis = System.currentTimeMillis();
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

    public void start() {
        if (running) {
            return;
        }
        running = true;
        MapViewCompat.getMapEventDispatcher(mapView)
                .addMapEventListener(MapEvent.MAP_SETTLED, mapSettled);
        main.post(tick);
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
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        persist();
        refreshOverlay();
        publish();
    }

    public void setPlaying(boolean playing) {
        this.playing = playing;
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

    public void applyScenario(WeatherModel.Scenario scenario) {
        if (scenario == WeatherModel.Scenario.CUSTOM) {
            params.scenario = WeatherModel.Scenario.CUSTOM;
        } else {
            params = WeatherModel.preset(scenario);
        }
        persist();
        refreshOverlay();
        publish();
    }

    public void applyCustom(WeatherModel.Params next) {
        this.params = next.copy();
        this.params.scenario = WeatherModel.Scenario.CUSTOM;
        persist();
        refreshOverlay();
        publish();
    }

    private void onTick() {
        if (!running) {
            return;
        }
        if (enabled && playing) {
            simTimeMillis += TICK_MS * Math.max(1, speed);
            refreshOverlay();
        }
        publish();
        main.postDelayed(tick, TICK_MS);
    }

    private void refreshOverlay() {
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
        try {
            overlay.show(bounds, params, simTimeMillis, showCells, showWind);
        } catch (Throwable t) {
            Log.w(TAG, "overlay refresh failed: " + t.getMessage());
        }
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
        WeatherSample sample = WeatherModel.sample(params, lat, lon, simTimeMillis);
        String status;
        if (!enabled) {
            status = pluginContext.getString(R.string.status_off);
        } else if (!playing) {
            status = pluginContext.getString(R.string.status_paused);
        } else {
            status = pluginContext.getString(R.string.status_on);
        }
        listener.onUpdate(sample, WeatherModel.metar(sample), status, playing);
    }

    private void persist() {
        prefs.save(enabled, playing, speed, showCells, showWind, params);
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
