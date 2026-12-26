package jp.infinity.tak.plugin.weathersim.plugin;

import com.atak.plugins.impl.AbstractPlugin;
import com.atak.plugins.impl.PluginContextProvider;

import gov.tak.api.plugin.IServiceController;

import jp.infinity.tak.plugin.weathersim.WeatherSimPlugin;

public class WeatherSimLifecycle extends AbstractPlugin {

    public WeatherSimLifecycle(IServiceController serviceController) {
        super(serviceController,
                new WeatherSimTool(serviceController
                        .getService(PluginContextProvider.class)
                        .getPluginContext()),
                new WeatherSimPlugin());
    }
}
