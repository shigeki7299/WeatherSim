package jp.infinity.tak.plugin.weathersim;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Training weather field. Values vary with location and simulated time,
 * and a front drifts downwind.
 */
public final class WeatherModel {

    public enum Scenario {
        CLEAR,
        CLOUDY,
        RAIN,
        HEAVY_RAIN,
        FOG,
        SNOW,
        STORM,
        CUSTOM
    }

    public static final class Params {
        public Scenario scenario = Scenario.CLEAR;
        public double tempC = 22.0;
        public double windSpeedMs = 3.0;
        public double windDirDeg = 270.0;
        public double visibilityKm = 20.0;
        public double precipMmH = 0.0;
        public double cloudCover = 0.10;
        public long seed = 20261227L;

        public Params copy() {
            Params next = new Params();
            next.scenario = scenario;
            next.tempC = tempC;
            next.windSpeedMs = windSpeedMs;
            next.windDirDeg = windDirDeg;
            next.visibilityKm = visibilityKm;
            next.precipMmH = precipMmH;
            next.cloudCover = cloudCover;
            next.seed = seed;
            return next;
        }
    }

    private WeatherModel() {}

    public static Params preset(Scenario scenario) {
        Params p = new Params();
        p.scenario = scenario;
        switch (scenario) {
            case CLOUDY:
                p.tempC = 18.0;
                p.windSpeedMs = 5.0;
                p.windDirDeg = 240.0;
                p.visibilityKm = 12.0;
                p.precipMmH = 0.0;
                p.cloudCover = 0.80;
                break;
            case RAIN:
                p.tempC = 14.0;
                p.windSpeedMs = 8.0;
                p.windDirDeg = 220.0;
                p.visibilityKm = 6.0;
                p.precipMmH = 4.0;
                p.cloudCover = 1.00;
                break;
            case HEAVY_RAIN:
                p.tempC = 16.0;
                p.windSpeedMs = 12.0;
                p.windDirDeg = 200.0;
                p.visibilityKm = 2.0;
                p.precipMmH = 20.0;
                p.cloudCover = 1.00;
                break;
            case FOG:
                p.tempC = 10.0;
                p.windSpeedMs = 1.0;
                p.windDirDeg = 180.0;
                p.visibilityKm = 0.4;
                p.precipMmH = 0.0;
                p.cloudCover = 1.00;
                break;
            case SNOW:
                p.tempC = -2.0;
                p.windSpeedMs = 6.0;
                p.windDirDeg = 330.0;
                p.visibilityKm = 3.0;
                p.precipMmH = 2.0;
                p.cloudCover = 0.95;
                break;
            case STORM:
                p.tempC = 20.0;
                p.windSpeedMs = 18.0;
                p.windDirDeg = 190.0;
                p.visibilityKm = 1.5;
                p.precipMmH = 30.0;
                p.cloudCover = 1.00;
                break;
            case CUSTOM:
            case CLEAR:
            default:
                p.tempC = 22.0;
                p.windSpeedMs = 3.0;
                p.windDirDeg = 270.0;
                p.visibilityKm = 20.0;
                p.precipMmH = 0.0;
                p.cloudCover = 0.10;
                break;
        }
        return p;
    }

    public static WeatherSample sample(Params params, double lat, double lon, long timeMillis) {
        Params p = params == null ? preset(Scenario.CLEAR) : params;
        double hours = timeMillis / 3600000.0;
        double diurnal = Math.sin((hours % 24.0) / 24.0 * Math.PI * 2.0 - Math.PI / 2.0);
        double n1 = noise(p.seed, lat * 8.0, lon * 8.0, hours * 0.15);
        double n2 = noise(p.seed + 17, lat * 18.0, lon * 18.0, hours * 0.35);
        double n3 = noise(p.seed + 41, lat * 4.0, lon * 4.0, hours * 0.08);

        double windDir = wrap360(p.windDirDeg + n3 * 18.0 + hours * 1.4);
        double windSpeed = clamp(p.windSpeedMs * (0.75 + 0.5 * (n2 * 0.5 + 0.5)), 0.0, 45.0);

        double front = frontFactor(p, lat, lon, timeMillis, windDir, windSpeed);
        double temp = p.tempC + diurnal * 3.2 + n1 * 1.4 - front * 1.6;
        double cloud = clamp(p.cloudCover + n2 * 0.12 + front * 0.25, 0.0, 1.0);
        double precip = Math.max(0.0, p.precipMmH * (0.55 + 0.9 * front) + Math.max(0.0, n2) * p.precipMmH * 0.35);
        if (p.scenario == Scenario.CLEAR && p.precipMmH <= 0.05) {
            precip = 0.0;
        }
        double humidity = clamp(45.0 + cloud * 40.0 + precip * 1.2 - diurnal * 6.0, 15.0, 100.0);
        double vis = p.visibilityKm * (1.05 - cloud * 0.25) / (1.0 + precip * 0.08);
        if (p.scenario == Scenario.FOG || (humidity > 96.0 && windSpeed < 2.5 && precip < 0.4)) {
            vis = Math.min(vis, p.scenario == Scenario.FOG ? p.visibilityKm * (0.7 + 0.4 * (n1 * 0.5 + 0.5)) : vis);
        }
        vis = clamp(vis, 0.05, 40.0);
        double pressure = 1013.2 - precip * 0.35 - cloud * 4.0 + n3 * 2.0;
        double ceiling = cloud < 0.15 ? 8000.0 : clamp(1800.0 - cloud * 1400.0 - precip * 20.0, 80.0, 8000.0);

        WeatherSample.Condition condition = classify(p.scenario, temp, vis, precip, cloud, windSpeed);
        return new WeatherSample(lat, lon, timeMillis, temp, humidity, pressure,
                windSpeed, windDir, vis, precip, cloud, ceiling, condition);
    }

    public static String metar(WeatherSample sample) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.setTimeInMillis(sample.timeMillis);
        int day = cal.get(Calendar.DAY_OF_MONTH);
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        int minute = cal.get(Calendar.MINUTE);
        int windKt = (int) Math.round(sample.windSpeedMs * 1.94384);
        int dir = ((int) Math.round(sample.windDirDeg / 10.0) * 10) % 360;
        int visM = (int) Math.round(Math.min(sample.visibilityKm, 10.0) * 1000.0);
        String wx = wxCode(sample);
        String cloud = cloudCode(sample);
        int temp = (int) Math.round(sample.tempC);
        int dew = (int) Math.round(sample.tempC - (100.0 - sample.humidity) / 5.0);
        int qnh = (int) Math.round(sample.pressureHpa);
        return String.format(Locale.US,
                "SIM %02d%02d%02dZ %03d%02dKT %04d %s %s %s/%s Q%04d",
                day, hour, minute, dir, windKt, visM, wx, cloud,
                signedTemp(temp), signedTemp(dew), qnh);
    }

    public static int cellColor(WeatherSample sample) {
        int alpha;
        int rgb;
        switch (sample.condition) {
            case STORM:
                rgb = 0xC62828;
                alpha = 150;
                break;
            case HEAVY_RAIN:
                rgb = 0x1565C0;
                alpha = 140;
                break;
            case RAIN:
                rgb = 0x1E88E5;
                alpha = 110;
                break;
            case SNOW:
                rgb = 0xE3F2FD;
                alpha = 130;
                break;
            case FOG:
                rgb = 0xB0BEC5;
                alpha = 120;
                break;
            case CLOUDY:
                rgb = 0x78909C;
                alpha = 70;
                break;
            case CLEAR:
            default:
                rgb = 0x81D4FA;
                alpha = 28;
                break;
        }
        if (sample.precipMmH > 0.2) {
            alpha = Math.min(170, alpha + (int) Math.round(sample.precipMmH * 2.0));
        }
        return (alpha << 24) | rgb;
    }

    private static WeatherSample.Condition classify(Scenario scenario, double temp,
                                                    double vis, double precip,
                                                    double cloud, double wind) {
        if (scenario == Scenario.STORM || (wind >= 16.0 && precip >= 12.0)) {
            return WeatherSample.Condition.STORM;
        }
        if (temp <= 0.5 && precip >= 0.3) {
            return WeatherSample.Condition.SNOW;
        }
        if (vis < 1.0 && precip < 1.0) {
            return WeatherSample.Condition.FOG;
        }
        if (precip >= 10.0) {
            return WeatherSample.Condition.HEAVY_RAIN;
        }
        if (precip >= 0.4) {
            return WeatherSample.Condition.RAIN;
        }
        if (cloud >= 0.55) {
            return WeatherSample.Condition.CLOUDY;
        }
        return WeatherSample.Condition.CLEAR;
    }

    private static double frontFactor(Params p, double lat, double lon, long timeMillis,
                                      double windDir, double windSpeed) {
        double hours = timeMillis / 3600000.0;
        double rad = Math.toRadians(windDir);
        double driftLat = Math.cos(rad) * hours * Math.max(windSpeed, 1.0) * 0.012;
        double driftLon = Math.sin(rad) * hours * Math.max(windSpeed, 1.0) * 0.012;
        double band = Math.sin((lat - driftLat) * 14.0 + (lon - driftLon) * 9.0 + p.seed * 0.001);
        double envelope = 0.5 + 0.5 * Math.sin(hours * 0.21 + p.seed * 0.0003);
        return clamp(0.5 + 0.5 * band * envelope, 0.0, 1.0);
    }

    private static double noise(long seed, double x, double y, double t) {
        double n = Math.sin(x * 12.9898 + y * 78.233 + t * 37.719 + seed * 0.00013) * 43758.5453;
        return (n - Math.floor(n)) * 2.0 - 1.0;
    }

    private static String wxCode(WeatherSample sample) {
        switch (sample.condition) {
            case STORM:
                return "TSRA";
            case HEAVY_RAIN:
                return "+RA";
            case RAIN:
                return "RA";
            case SNOW:
                return "SN";
            case FOG:
                return "FG";
            case CLOUDY:
                return "NSW";
            case CLEAR:
            default:
                return "NSW";
        }
    }

    private static String cloudCode(WeatherSample sample) {
        int oktas = (int) Math.round(sample.cloudCover * 8.0);
        int hundreds = Math.max(1, (int) Math.round(sample.ceilingM / 30.48 / 100.0));
        if (oktas <= 1) {
            return "SKC";
        }
        if (oktas <= 2) {
            return String.format(Locale.US, "FEW%03d", hundreds);
        }
        if (oktas <= 4) {
            return String.format(Locale.US, "SCT%03d", hundreds);
        }
        if (oktas <= 7) {
            return String.format(Locale.US, "BKN%03d", hundreds);
        }
        return String.format(Locale.US, "OVC%03d", hundreds);
    }

    private static String signedTemp(int value) {
        if (value < 0) {
            return String.format(Locale.US, "M%02d", Math.abs(value));
        }
        return String.format(Locale.US, "%02d", value);
    }

    static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    static double wrap360(double deg) {
        double wrapped = deg % 360.0;
        return wrapped < 0.0 ? wrapped + 360.0 : wrapped;
    }
}
