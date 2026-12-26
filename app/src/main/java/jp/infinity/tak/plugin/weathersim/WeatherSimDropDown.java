package jp.infinity.tak.plugin.weathersim;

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

import java.util.Locale;

public class WeatherSimDropDown extends DropDownReceiver
        implements OnStateListener, WeatherEngine.Listener {

    public static final String SHOW = "jp.infinity.tak.plugin.weathersim.SHOW";
    private static final double MENU_WIDTH = 0.46;

    private static final WeatherModel.Scenario[] SCENARIOS = WeatherModel.Scenario.values();

    private final Context pluginContext;
    private final View mainView;
    private final WeatherEngine engine;

    private final CheckBox cbEnable;
    private final CheckBox cbCells;
    private final CheckBox cbWind;
    private final Spinner spScenario;
    private final ImageButton playButton;
    private final LinearLayout speedRow;
    private final SeekBar seekTemp;
    private final SeekBar seekWind;
    private final SeekBar seekWindDir;
    private final SeekBar seekVis;
    private final SeekBar seekPrecip;
    private final SeekBar seekCloud;
    private final TextView txtTemp;
    private final TextView txtWind;
    private final TextView txtWindDir;
    private final TextView txtVis;
    private final TextView txtPrecip;
    private final TextView txtCloud;
    private final TextView txtObs;
    private final TextView txtMetar;
    private final TextView txtStatus;

    private boolean loading;

    public WeatherSimDropDown(MapView mapView, Context context, WeatherEngine engine) {
        super(mapView);
        this.pluginContext = context;
        this.engine = engine;
        mainView = LayoutInflater.from(context).inflate(R.layout.main_layout, null);
        mainView.setFocusableInTouchMode(true);

        cbEnable = mainView.findViewById(R.id.cb_enable);
        cbCells = mainView.findViewById(R.id.cb_cells);
        cbWind = mainView.findViewById(R.id.cb_wind);
        spScenario = mainView.findViewById(R.id.sp_scenario);
        playButton = mainView.findViewById(R.id.btn_play);
        speedRow = mainView.findViewById(R.id.speed_row);
        seekTemp = mainView.findViewById(R.id.seek_temp);
        seekWind = mainView.findViewById(R.id.seek_wind);
        seekWindDir = mainView.findViewById(R.id.seek_wind_dir);
        seekVis = mainView.findViewById(R.id.seek_vis);
        seekPrecip = mainView.findViewById(R.id.seek_precip);
        seekCloud = mainView.findViewById(R.id.seek_cloud);
        txtTemp = mainView.findViewById(R.id.txt_temp);
        txtWind = mainView.findViewById(R.id.txt_wind);
        txtWindDir = mainView.findViewById(R.id.txt_wind_dir);
        txtVis = mainView.findViewById(R.id.txt_vis);
        txtPrecip = mainView.findViewById(R.id.txt_precip);
        txtCloud = mainView.findViewById(R.id.txt_cloud);
        txtObs = mainView.findViewById(R.id.txt_obs);
        txtMetar = mainView.findViewById(R.id.txt_metar);
        txtStatus = mainView.findViewById(R.id.txt_status);

        String[] labels = new String[] {
                context.getString(R.string.scenario_clear),
                context.getString(R.string.scenario_cloudy),
                context.getString(R.string.scenario_rain),
                context.getString(R.string.scenario_heavy_rain),
                context.getString(R.string.scenario_fog),
                context.getString(R.string.scenario_snow),
                context.getString(R.string.scenario_storm),
                context.getString(R.string.scenario_custom)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                context, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spScenario.setAdapter(adapter);

        buildSpeeds();
        bind();
        engine.setListener(this);
        loadIntoUi();
    }

    @Override
    public void onUpdate(WeatherSample sample, String metar, String status, boolean playing) {
        if (txtObs != null && sample != null) {
            txtObs.setText(WeatherEngine.formatObs(pluginContext, sample));
        }
        if (txtMetar != null && metar != null) {
            txtMetar.setText(metar);
        }
        if (txtStatus != null && status != null) {
            txtStatus.setText(status);
        }
        showPlayState(playing);
    }

    private void bind() {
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
        playButton.setOnClickListener(v -> engine.setPlaying(!engine.isPlaying()));
        spScenario.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (loading || position < 0 || position >= SCENARIOS.length) {
                    return;
                }
                WeatherModel.Scenario scenario = SCENARIOS[position];
                if (scenario == engine.params().scenario) {
                    return;
                }
                engine.applyScenario(scenario);
                loadSliders(engine.params());
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        SeekBar.OnSeekBarChangeListener slider = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateSliderLabels();
                if (!loading && fromUser) {
                    engine.applyCustom(readCustom());
                    loading = true;
                    spScenario.setSelection(SCENARIOS.length - 1);
                    loading = false;
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        };
        seekTemp.setOnSeekBarChangeListener(slider);
        seekWind.setOnSeekBarChangeListener(slider);
        seekWindDir.setOnSeekBarChangeListener(slider);
        seekVis.setOnSeekBarChangeListener(slider);
        seekPrecip.setOnSeekBarChangeListener(slider);
        seekCloud.setOnSeekBarChangeListener(slider);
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
        for (int i = 0; i < speedRow.getChildCount(); i++) {
            View child = speedRow.getChildAt(i);
            boolean selected = Integer.valueOf(current).equals(child.getTag());
            child.setAlpha(selected ? 1f : 0.55f);
        }
    }

    private void loadIntoUi() {
        loading = true;
        cbEnable.setChecked(engine.isEnabled());
        cbCells.setChecked(engine.showCells());
        cbWind.setChecked(engine.showWind());
        WeatherModel.Params params = engine.params();
        spScenario.setSelection(indexOf(params.scenario));
        loadSliders(params);
        paintSpeeds();
        showPlayState(engine.isPlaying());
        loading = false;
    }

    private void loadSliders(WeatherModel.Params params) {
        boolean was = loading;
        loading = true;
        seekTemp.setProgress((int) Math.round(params.tempC + 20.0));
        seekWind.setProgress((int) Math.round(params.windSpeedMs));
        seekWindDir.setProgress((int) Math.round(params.windDirDeg));
        seekVis.setProgress((int) Math.round(params.visibilityKm * 10.0));
        seekPrecip.setProgress((int) Math.round(params.precipMmH));
        seekCloud.setProgress((int) Math.round(params.cloudCover * 100.0));
        updateSliderLabels();
        loading = was;
    }

    private WeatherModel.Params readCustom() {
        WeatherModel.Params params = engine.params();
        params.scenario = WeatherModel.Scenario.CUSTOM;
        params.tempC = seekTemp.getProgress() - 20.0;
        params.windSpeedMs = seekWind.getProgress();
        params.windDirDeg = seekWindDir.getProgress();
        params.visibilityKm = Math.max(0.1, seekVis.getProgress() / 10.0);
        params.precipMmH = seekPrecip.getProgress();
        params.cloudCover = seekCloud.getProgress() / 100.0;
        return params;
    }

    private void updateSliderLabels() {
        txtTemp.setText(pluginContext.getString(R.string.temp_label)
                + String.format(Locale.US, "  %.0f°C", seekTemp.getProgress() - 20.0));
        txtWind.setText(pluginContext.getString(R.string.wind_label)
                + String.format(Locale.US, "  %d m/s", seekWind.getProgress()));
        txtWindDir.setText(pluginContext.getString(R.string.wind_dir_label)
                + String.format(Locale.US, "  %03d°", seekWindDir.getProgress()));
        txtVis.setText(pluginContext.getString(R.string.vis_label)
                + String.format(Locale.US, "  %.1f km", Math.max(0.1, seekVis.getProgress() / 10.0)));
        txtPrecip.setText(pluginContext.getString(R.string.precip_label)
                + String.format(Locale.US, "  %d mm/h", seekPrecip.getProgress()));
        txtCloud.setText(pluginContext.getString(R.string.cloud_label)
                + String.format(Locale.US, "  %d%%", seekCloud.getProgress()));
    }

    private void showPlayState(boolean playing) {
        if (playButton == null) {
            return;
        }
        playButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        playButton.setContentDescription(pluginContext.getString(
                playing ? R.string.pause : R.string.play));
    }

    private static int indexOf(WeatherModel.Scenario scenario) {
        for (int i = 0; i < SCENARIOS.length; i++) {
            if (SCENARIOS[i] == scenario) {
                return i;
            }
        }
        return 0;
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
