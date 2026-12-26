package jp.infinity.tak.plugin.weathersim;

import android.content.Context;
import android.content.SharedPreferences;

/** Saved simulation switch, scenario, overlay flags, and custom parameters. */
public final class WeatherPrefs {
    private static final String NAME = "weathersim";

    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PLAYING = "playing";
    private static final String KEY_SPEED = "speed";
    private static final String KEY_CELLS = "cells";
    private static final String KEY_WIND = "wind";
    private static final String KEY_SCENARIO = "scenario";
    private static final String KEY_TEMP = "temp";
    private static final String KEY_WIND_MS = "wind_ms";
    private static final String KEY_WIND_DIR = "wind_dir";
    private static final String KEY_VIS = "vis";
    private static final String KEY_PRECIP = "precip";
    private static final String KEY_CLOUD = "cloud";

    public static final int[] SPEEDS = {1, 4, 16, 60};

    private final SharedPreferences prefs;

    public WeatherPrefs(Context context) {
        this.prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public boolean enabled() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    public boolean playing() {
        return prefs.getBoolean(KEY_PLAYING, true);
    }

    public int speed() {
        int speed = prefs.getInt(KEY_SPEED, 1);
        for (int allowed : SPEEDS) {
            if (allowed == speed) {
                return speed;
            }
        }
        return 1;
    }

    public boolean showCells() {
        return prefs.getBoolean(KEY_CELLS, true);
    }

    public boolean showWind() {
        return prefs.getBoolean(KEY_WIND, true);
    }

    public WeatherModel.Params params() {
        WeatherModel.Scenario scenario = scenario();
        WeatherModel.Params params = scenario == WeatherModel.Scenario.CUSTOM
                ? WeatherModel.preset(WeatherModel.Scenario.CLEAR)
                : WeatherModel.preset(scenario);
        params.scenario = scenario;
        if (scenario == WeatherModel.Scenario.CUSTOM) {
            params.tempC = prefs.getFloat(KEY_TEMP, 22f);
            params.windSpeedMs = prefs.getFloat(KEY_WIND_MS, 3f);
            params.windDirDeg = prefs.getFloat(KEY_WIND_DIR, 270f);
            params.visibilityKm = prefs.getFloat(KEY_VIS, 20f);
            params.precipMmH = prefs.getFloat(KEY_PRECIP, 0f);
            params.cloudCover = prefs.getFloat(KEY_CLOUD, 0.10f);
        }
        return params;
    }

    public WeatherModel.Scenario scenario() {
        String raw = prefs.getString(KEY_SCENARIO, WeatherModel.Scenario.CLEAR.name());
        try {
            return WeatherModel.Scenario.valueOf(raw);
        } catch (RuntimeException e) {
            return WeatherModel.Scenario.CLEAR;
        }
    }

    public void save(boolean enabled, boolean playing, int speed, boolean cells, boolean wind,
                     WeatherModel.Params params) {
        prefs.edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putBoolean(KEY_PLAYING, playing)
                .putInt(KEY_SPEED, speed)
                .putBoolean(KEY_CELLS, cells)
                .putBoolean(KEY_WIND, wind)
                .putString(KEY_SCENARIO, params.scenario.name())
                .putFloat(KEY_TEMP, (float) params.tempC)
                .putFloat(KEY_WIND_MS, (float) params.windSpeedMs)
                .putFloat(KEY_WIND_DIR, (float) params.windDirDeg)
                .putFloat(KEY_VIS, (float) params.visibilityKm)
                .putFloat(KEY_PRECIP, (float) params.precipMmH)
                .putFloat(KEY_CLOUD, (float) params.cloudCover)
                .apply();
    }
}
