package jp.infinity.tak.plugin.weathersim;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.view.Menu;
import android.view.MenuItem;

import com.atakmap.android.ipc.AtakBroadcast;
import com.atakmap.android.maps.MapComponent;
import com.atakmap.android.maps.MapView;

import jp.infinity.tak.plugin.weathersim.plugin.PluginNativeLoader;

public class WeatherSimPlugin implements MapComponent {

    private WeatherSimDropDown receiver;
    private WeatherEngine engine;
    private DaylightEngine daylight;

    @Override
    public void onCreate(Context context, Intent intent, MapView mapView) {
        PluginNativeLoader.init(context);
        SkyCastRasterLayer.registerGl();
        WindArrowLayer.registerGl();
        daylight = new DaylightEngine(mapView, context);
        engine = new WeatherEngine(mapView, context, daylight);
        receiver = new WeatherSimDropDown(mapView, context, engine, daylight);
        engine.start();
        daylight.start();
        AtakBroadcast.DocumentedIntentFilter filter = new AtakBroadcast.DocumentedIntentFilter();
        filter.addAction(WeatherSimDropDown.SHOW);
        AtakBroadcast.getInstance().registerReceiver(receiver, filter);
    }

    @Override
    public void onDestroy(Context context, MapView mapView) {
        if (daylight != null) {
            daylight.stop();
            daylight = null;
        }
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        if (receiver != null) {
            AtakBroadcast.getInstance().unregisterReceiver(receiver);
            receiver.dispose();
            receiver = null;
        }
    }

    @Override public void onStart(Context context, MapView mapView) {}
    @Override public void onStop(Context context, MapView mapView) {}
    @Override public void onPause(Context context, MapView mapView) {}
    @Override public void onResume(Context context, MapView mapView) {}
    @Override public void onConfigurationChanged(Configuration configuration) {}
    @Override public boolean onCreateOptionsMenu(Context context, Menu menu) { return false; }
    @Override public boolean onPrepareOptionsMenu(Context context, Menu menu) { return false; }
    @Override public boolean onOptionsItemSelected(Context context, MenuItem item) { return false; }
    @Override public void onOptionsMenuClosed(Context context, Menu menu) {}
}
