package jp.infinity.tak.plugin.weathersim;

import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.atakmap.android.dropdown.DropDown.OnStateListener;
import com.atakmap.android.dropdown.DropDownReceiver;
import com.atakmap.android.maps.MapView;
import com.atakmap.coremap.maps.coords.GeoPoint;

import java.util.Calendar;
import java.util.Locale;

public class WeatherSimDropDown extends DropDownReceiver
        implements OnStateListener, WeatherEngine.Listener, DaylightEngine.Listener {

    public static final String SHOW = "jp.infinity.tak.plugin.weathersim.SHOW";
    private static final double MENU_WIDTH = 0.46;
    private static final WeatherModel.Scenario[] SCENARIOS = WeatherModel.Scenario.values();

    private final Context pluginContext;
    private final View mainView;
    private final WeatherEngine engine;
    private final DaylightEngine daylight;

    private final WeeklyForecastView weeklyForecast;
    private final ImageButton btnGeopoint;
    private final TextView btnDate;
    private final CheckBox cbOnTime;
    private final TextView txtTime;
    private final SeekBar seekTime;
    private final CheckBox cbDaylight;
    private final View daylightPanel;
    private final TextView txtSun;
    private final TextView txtShadow;
    private final TextView txtDaylightStatus;
    private final CheckBox cbEnable;
    private final TextView txtPeriod;
    private final Spinner spScenario;
    private final CheckBox cbCells;
    private final CheckBox cbWind;
    private final CheckBox cbSimulation;
    private final View simulationControls;
    private final TextView txtSpeed;
    private final ImageButton rewindButton;
    private final ImageButton playButton;
    private final ImageButton forwardButton;
    private final TextView txtPlayTime;
    private final LinearLayout speedRow;
    private final TextView txtObs;
    private final TextView txtMetar;
    private final TextView txtStatus;

    private boolean loading;

    public WeatherSimDropDown(MapView mapView, Context context, WeatherEngine engine,
                              DaylightEngine daylight) {
        super(mapView);
        this.pluginContext = context;
        this.engine = engine;
        this.daylight = daylight;
        mainView = LayoutInflater.from(context).inflate(R.layout.main_layout, null);
        mainView.setFocusableInTouchMode(true);

        weeklyForecast = new WeeklyForecastView(context);
        ((android.widget.FrameLayout) mainView.findViewById(R.id.weekly_forecast)).addView(weeklyForecast);
        weeklyForecast.setOnDayClick(this::selectForecastDay);
        btnGeopoint = mainView.findViewById(R.id.btn_geopoint);
        btnDate = mainView.findViewById(R.id.btn_date);
        cbOnTime = mainView.findViewById(R.id.cb_ontime);
        txtTime = mainView.findViewById(R.id.txt_time);
        seekTime = mainView.findViewById(R.id.seek_time);
        cbDaylight = mainView.findViewById(R.id.cb_daylight);
        daylightPanel = mainView.findViewById(R.id.daylight_panel);
        txtSun = mainView.findViewById(R.id.txt_sun);
        txtShadow = mainView.findViewById(R.id.txt_shadow);
        txtDaylightStatus = mainView.findViewById(R.id.txt_daylight_status);
        cbEnable = mainView.findViewById(R.id.cb_enable);
        txtPeriod = mainView.findViewById(R.id.txt_period);
        spScenario = mainView.findViewById(R.id.sp_scenario);
        cbCells = mainView.findViewById(R.id.cb_cells);
        cbWind = mainView.findViewById(R.id.cb_wind);
        cbSimulation = mainView.findViewById(R.id.cb_simulation);
        simulationControls = mainView.findViewById(R.id.simulation_controls);
        txtSpeed = mainView.findViewById(R.id.txt_speed);
        rewindButton = mainView.findViewById(R.id.btn_rewind);
        playButton = mainView.findViewById(R.id.btn_play);
        forwardButton = mainView.findViewById(R.id.btn_forward);
        txtPlayTime = mainView.findViewById(R.id.txt_play_time);
        speedRow = mainView.findViewById(R.id.speed_row);
        txtObs = mainView.findViewById(R.id.txt_obs);
        txtMetar = mainView.findViewById(R.id.txt_metar);
        txtStatus = mainView.findViewById(R.id.txt_status);

        String[] labels = new String[] {
                context.getString(R.string.scenario_loaded),
                context.getString(R.string.scenario_clear),
                context.getString(R.string.scenario_cloudy),
                context.getString(R.string.scenario_rain),
                context.getString(R.string.scenario_heavy_rain),
                context.getString(R.string.scenario_fog),
                context.getString(R.string.scenario_snow),
                context.getString(R.string.scenario_storm),
                context.getString(R.string.scenario_custom)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                context, android.R.layout.simple_spinner_item, labels) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                tintSpinnerText(view);
                return view;
            }

            @Override
            public View getDropDownView(int position, View convertView, android.view.ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                if (view instanceof TextView) {
                    ((TextView) view).setTextColor(Color.BLACK);
                }
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spScenario.setAdapter(adapter);

        buildSpeeds();
        bind();
        engine.setListener(this);
        daylight.setListener(this);
        loadIntoUi();
    }

    @Override
    public void onDaylight(boolean enabled, String sunText, String durationText, String status) {
        if (daylightPanel != null) {
            daylightPanel.setVisibility(enabled ? View.VISIBLE : View.GONE);
        }
        if (txtSun != null && sunText != null) {
            txtSun.setText(sunText);
        }
        if (txtShadow != null && durationText != null) {
            txtShadow.setText(durationText);
        }
        if (txtDaylightStatus != null && status != null) {
            txtDaylightStatus.setText(status);
        }
    }

    @Override
    public void onUpdate(WeatherSample sample, String metar, String status, String period,
                         boolean playing, long timeMillis) {
        if (txtObs != null) {
            if (sample != null) {
                txtObs.setText(WeatherEngine.formatObs(pluginContext, sample));
            } else {
                txtObs.setText(status != null ? status : "");
            }
        }
        if (txtMetar != null) {
            txtMetar.setText(metar != null ? metar : "");
        }
        if (txtStatus != null && status != null) {
            txtStatus.setText(status);
        }
        if (txtPeriod != null && period != null) {
            txtPeriod.setText(period);
        }
        showPlayState(playing);
        showClock(timeMillis);
    }

    private void bind() {
        btnGeopoint.setOnClickListener(v -> centerOnWeatherPoint());
        btnDate.setOnClickListener(v -> showDatePicker());
        cbOnTime.setOnCheckedChangeListener((button, checked) -> {
            if (loading) {
                return;
            }
            if (checked) {
                leaveManualTime();
                loading = true;
                cbSimulation.setChecked(false);
                loading = false;
                engine.setSimulation(false);
            }
            engine.setOnTime(checked);
            if (checked) {
                showClock(engine.simTimeMillis());
            }
        });
        seekTime.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!loading && fromUser) {
                    leaveOnTime();
                }
                updateTimeLabel();
                if (!loading && fromUser) {
                    applyDateTime(currentYear(), currentMonth(), currentDay(),
                            WeatherPrefs.minutesOf(progress));
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (!loading) {
                    leaveOnTime();
                    applyDateTime(currentYear(), currentMonth(), currentDay(),
                            WeatherPrefs.minutesOf(seekBar.getProgress()));
                }
            }
        });
        cbDaylight.setOnCheckedChangeListener((button, checked) -> {
            if (!loading) {
                daylight.setEnabled(checked);
            }
        });
        cbEnable.setOnCheckedChangeListener((button, checked) -> {
            if (!loading) {
                engine.setEnabled(checked);
            }
        });
        cbCells.setOnCheckedChangeListener((button, checked) -> {
            if (!loading) {
                engine.setOverlay(cbCells.isChecked(), cbWind.isChecked());
            }
        });
        cbWind.setOnCheckedChangeListener((button, checked) -> {
            if (!loading) {
                engine.setOverlay(cbCells.isChecked(), cbWind.isChecked());
            }
        });
        cbSimulation.setOnCheckedChangeListener((button, checked) -> {
            if (!loading) {
                if (checked) {
                    leaveOnTime();
                }
                engine.setSimulation(checked);
                paintSimulationControls();
                if (checked) {
                    if (!cbEnable.isChecked()) {
                        loading = true;
                        cbEnable.setChecked(true);
                        loading = false;
                        engine.setEnabled(true);
                    }
                    if (!cbDaylight.isChecked()) {
                        loading = true;
                        cbDaylight.setChecked(true);
                        loading = false;
                        daylight.setEnabled(true);
                    }
                    applyDateTime(currentYear(), currentMonth(), currentDay(),
                            WeatherPrefs.minutesOf(seekTime.getProgress()));
                }
            }
        });
        playButton.setOnClickListener(v -> {
            boolean next = !engine.isPlaying();
            if (next) {
                leaveOnTime();
            }
            if (next && !engine.isSimulation()) {
                loading = true;
                cbSimulation.setChecked(true);
                loading = false;
                engine.setSimulation(true);
            }
            engine.setPlaying(next);
        });
        rewindButton.setOnClickListener(v -> {
            leaveOnTime();
            engine.skipMinutes(-WeatherEngine.SKIP_MINUTES);
        });
        forwardButton.setOnClickListener(v -> {
            leaveOnTime();
            engine.skipMinutes(WeatherEngine.SKIP_MINUTES);
        });
        spScenario.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (loading) {
                    return;
                }
                tintSpinnerText(view);
                if (position <= 0) {
                    engine.setLoadedData(true);
                    return;
                }
                int scenarioIndex = position - 1;
                if (scenarioIndex >= 0 && scenarioIndex < SCENARIOS.length) {
                    engine.applyScenario(SCENARIOS[scenarioIndex]);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void buildSpeeds() {
        speedRow.removeAllViews();
        float density = pluginContext.getResources().getDisplayMetrics().density;
        int gap = Math.round(6f * density);
        for (int speed : WeatherPrefs.SPEEDS) {
            Button button = new Button(pluginContext);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = gap;
            button.setLayoutParams(lp);
            button.setText(speed + "x");
            button.setTextColor(Color.WHITE);
            button.setBackgroundResource(R.drawable.btn_footer_transparent);
            button.setTag(speed);
            button.setOnClickListener(v -> {
                engine.setSpeed((Integer) v.getTag());
                paintSpeeds();
            });
            speedRow.addView(button);
        }
        paintSpeeds();
    }

    private void paintSpeeds() {
        int current = engine.speed();
        boolean active = simulationControlsEnabled();
        for (int i = 0; i < speedRow.getChildCount(); i++) {
            View child = speedRow.getChildAt(i);
            boolean selected = Integer.valueOf(current).equals(child.getTag());
            child.setEnabled(active);
            child.setAlpha(active && !selected ? 0.55f : 1f);
        }
    }

    private boolean simulationControlsEnabled() {
        return engine.isSimulation() && !engine.isOnTime();
    }

    private void paintSimulationControls() {
        boolean active = simulationControlsEnabled();
        float alpha = active ? 1f : 0.35f;
        if (simulationControls != null) {
            simulationControls.setAlpha(alpha);
        }
        setControlEnabled(rewindButton, active, 1f);
        setControlEnabled(playButton, active, 1f);
        setControlEnabled(forwardButton, active, 1f);
        paintSpeeds();
    }

    private static void setControlEnabled(View view, boolean enabled, float alpha) {
        if (view == null) {
            return;
        }
        view.setEnabled(enabled);
        view.setAlpha(alpha);
    }

    private void loadIntoUi() {
        loading = true;
        btnDate.setText(formatDate(engine.weekYear(), engine.weekMonth(), engine.weekDay()));
        seekTime.setProgress(WeatherPrefs.progressOf(daylight.minutes()));
        updateTimeLabel();
        cbDaylight.setChecked(daylight.isEnabled());
        daylightPanel.setVisibility(daylight.isEnabled() ? View.VISIBLE : View.GONE);
        cbEnable.setChecked(engine.isEnabled());
        cbCells.setChecked(engine.showCells());
        cbWind.setChecked(engine.showWind());
        cbOnTime.setChecked(engine.isOnTime());
        cbSimulation.setChecked(engine.isSimulation() && !engine.isOnTime());
        spScenario.setSelection(scenarioIndex());
        paintSimulationControls();
        showPlayState(engine.isPlaying());
        showClock(engine.simTimeMillis());
        loading = false;
    }

    private int scenarioIndex() {
        if (engine.isLoadedData()) {
            return 0;
        }
        WeatherModel.Scenario scenario = engine.params().scenario;
        for (int i = 0; i < SCENARIOS.length; i++) {
            if (SCENARIOS[i] == scenario) {
                return i + 1;
            }
        }
        return 0;
    }

    private void leaveOnTime() {
        if (!engine.isOnTime()) {
            return;
        }
        loading = true;
        cbOnTime.setChecked(false);
        loading = false;
        engine.setOnTime(false);
    }

    private void leaveManualTime() {
        if (!cbEnable.isChecked()) {
            loading = true;
            cbEnable.setChecked(true);
            loading = false;
            engine.setEnabled(true);
        }
        if (!cbDaylight.isChecked()) {
            loading = true;
            cbDaylight.setChecked(true);
            loading = false;
            daylight.setEnabled(true);
        }
    }

    private void showDatePicker() {
        leaveOnTime();
        DatePickerDialog dialog = new DatePickerDialog(
                getMapView().getContext(),
                (view, year, month, day) -> {
                    engine.setDate(year, month, day);
                    applyDateTime(year, month, day, WeatherPrefs.minutesOf(seekTime.getProgress()));
                    btnDate.setText(formatDate(year, month, day));
                },
                engine.weekYear(),
                engine.weekMonth(),
                engine.weekDay());
        dialog.show();
    }

    private void applyDateTime(int year, int month, int day, int minutes) {
        engine.setClock(year, month, day, minutes);
        updateTimeLabel();
        if (engine.isSimulation() && !daylight.isEnabled()) {
            loading = true;
            cbDaylight.setChecked(true);
            loading = false;
            daylight.setEnabled(true);
        }
    }

    private int currentYear() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(engine.simTimeMillis());
        return cal.get(Calendar.YEAR);
    }

    private int currentMonth() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(engine.simTimeMillis());
        return cal.get(Calendar.MONTH);
    }

    private int currentDay() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(engine.simTimeMillis());
        return cal.get(Calendar.DAY_OF_MONTH);
    }

    private void updateTimeLabel() {
        int minutes;
        if (engine.isOnTime()) {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(engine.simTimeMillis());
            minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        } else {
            minutes = WeatherPrefs.minutesOf(seekTime.getProgress());
        }
        String clock = String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
        txtTime.setText(pluginContext.getString(R.string.time_value_fmt, clock));
    }

    private void selectForecastDay(long dayMillis) {
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(dayMillis);
        int year = target.get(Calendar.YEAR);
        int month = target.get(Calendar.MONTH);
        int day = target.get(Calendar.DAY_OF_MONTH);
        if (year == currentYear() && month == currentMonth() && day == currentDay()) {
            return;
        }
        Calendar start = Calendar.getInstance();
        start.clear();
        start.set(engine.weekYear(), engine.weekMonth(), engine.weekDay());
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.DAY_OF_MONTH, 7);
        if (dayMillis < start.getTimeInMillis() || dayMillis >= end.getTimeInMillis()) {
            return;
        }
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(engine.simTimeMillis());
        int minutes = WeatherPrefs.snapMinutes(now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE));
        leaveOnTime();
        applyDateTime(year, month, day, minutes);
    }

    private void centerOnWeatherPoint() {
        double lat;
        double lon;
        WeeklyForecast forecast = engine.forecast();
        if (forecast != null) {
            lat = forecast.lat;
            lon = forecast.lon;
        } else if (engine.hasWeatherPoint()) {
            lat = engine.weatherLat();
            lon = engine.weatherLon();
        } else {
            return;
        }
        getMapView().getMapController().panTo(new GeoPoint(lat, lon), true);
    }

    private void showClock(long timeMillis) {
        weeklyForecast.show(engine.forecast(), engine.isForecastFailed(), timeMillis);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(timeMillis);
        int minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        String clock = String.format(Locale.US, "%02d:%02d",
                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
        if (txtPlayTime != null) {
            txtPlayTime.setText(clock);
        }
        if (!loading && seekTime != null) {
            int progress = WeatherPrefs.progressOf(minutes);
            if (seekTime.getProgress() != progress) {
                loading = true;
                seekTime.setProgress(progress);
                loading = false;
            }
            updateTimeLabel();
        }
        if (!loading && btnDate != null) {
            if (engine.isOnTime()) {
                btnDate.setText(formatDate(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                        cal.get(Calendar.DAY_OF_MONTH)));
            } else {
                btnDate.setText(formatDate(engine.weekYear(), engine.weekMonth(), engine.weekDay()));
            }
        }
        if (!loading && cbOnTime != null && cbOnTime.isChecked() != engine.isOnTime()) {
            loading = true;
            cbOnTime.setChecked(engine.isOnTime());
            loading = false;
        }
        if (!loading && cbSimulation != null
                && cbSimulation.isChecked() != (engine.isSimulation() && !engine.isOnTime())) {
            loading = true;
            cbSimulation.setChecked(engine.isSimulation() && !engine.isOnTime());
            loading = false;
        }
        paintSimulationControls();
    }

    private static String formatDate(int year, int month, int day) {
        return String.format(Locale.US, "%04d/%02d/%02d", year, month + 1, day);
    }

    private static void tintSpinnerText(View view) {
        if (view instanceof TextView) {
            ((TextView) view).setTextColor(Color.WHITE);
            view.setBackgroundColor(Color.TRANSPARENT);
        }
    }

    private void showPlayState(boolean playing) {
        if (playButton == null) {
            return;
        }
        playButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        playButton.setContentDescription(pluginContext.getString(
                playing ? R.string.pause : R.string.play));
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !SHOW.equals(intent.getAction())) {
            return;
        }
        loadIntoUi();
        showDropDown(mainView, MENU_WIDTH, FULL_HEIGHT, FULL_WIDTH, HALF_HEIGHT, false, this);
    }

    @Override
    protected void disposeImpl() {
    }

    @Override public void onDropDownSelectionRemoved() {}

    @Override
    public void onDropDownVisible(boolean visible) {
        if (visible) {
            TextView titleView = mainView.findViewById(R.id.txt_title);
            titleView.setText(pluginContext.getString(R.string.panel_title));
            loadIntoUi();
        }
    }

    @Override public void onDropDownSizeChanged(double w, double h) {}

    @Override
    public void onDropDownClose() {
    }
}
