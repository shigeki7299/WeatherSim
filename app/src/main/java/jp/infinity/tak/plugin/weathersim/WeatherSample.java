package jp.infinity.tak.plugin.weathersim;

/** One simulated observation at a point and time. */
public final class WeatherSample {
    public enum Condition {
        CLEAR,
        CLOUDY,
        RAIN,
        HEAVY_RAIN,
        FOG,
        SNOW,
        STORM
    }

    public final double latitude;
    public final double longitude;
    public final long timeMillis;
    public final double tempC;
    public final double humidity;
    public final double pressureHpa;
    public final double windSpeedMs;
    public final double windDirDeg;
    public final double visibilityKm;
    public final double precipMmH;
    public final double cloudCover;
    public final double ceilingM;
    public final Condition condition;

    public WeatherSample(double latitude, double longitude, long timeMillis,
                         double tempC, double humidity, double pressureHpa,
                         double windSpeedMs, double windDirDeg, double visibilityKm,
                         double precipMmH, double cloudCover, double ceilingM,
                         Condition condition) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.timeMillis = timeMillis;
        this.tempC = tempC;
        this.humidity = humidity;
        this.pressureHpa = pressureHpa;
        this.windSpeedMs = windSpeedMs;
        this.windDirDeg = windDirDeg;
        this.visibilityKm = visibilityKm;
        this.precipMmH = precipMmH;
        this.cloudCover = cloudCover;
        this.ceilingM = ceilingM;
        this.condition = condition;
    }
}
