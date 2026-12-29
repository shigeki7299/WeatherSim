package jp.infinity.tak.plugin.weathersim;

import java.util.Calendar;
import java.util.TimeZone;

/** Solar azimuth and elevation from latitude, longitude, and UTC time. */
public final class SunPosition {
    public final double azimuthDeg;
    public final double elevationDeg;
    public final long timeMillis;

    public SunPosition(double azimuthDeg, double elevationDeg, long timeMillis) {
        this.azimuthDeg = azimuthDeg;
        this.elevationDeg = elevationDeg;
        this.timeMillis = timeMillis;
    }

    public boolean isUp() {
        return elevationDeg > 0.0;
    }

    public static SunPosition at(double lat, double lon, long timeMillis) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.setTimeInMillis(timeMillis);
        int year = cal.get(Calendar.YEAR);
        int month = cal.get(Calendar.MONTH) + 1;
        int day = cal.get(Calendar.DAY_OF_MONTH);
        double hour = cal.get(Calendar.HOUR_OF_DAY)
                + cal.get(Calendar.MINUTE) / 60.0
                + cal.get(Calendar.SECOND) / 3600.0;

        double jd = julianDay(year, month, day) + hour / 24.0;
        double t = (jd - 2451545.0) / 36525.0;
        double l0 = wrap360(280.46646 + t * (36000.76983 + t * 0.0003032));
        double m = wrap360(357.52911 + t * (35999.05029 - 0.0001537 * t));
        double e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t);
        double mRad = Math.toRadians(m);
        double c = Math.sin(mRad) * (1.914602 - t * (0.004817 + 0.000014 * t))
                + Math.sin(2.0 * mRad) * (0.019993 - 0.000101 * t)
                + Math.sin(3.0 * mRad) * 0.000289;
        double trueLong = l0 + c;
        double omega = 125.04 - 1934.136 * t;
        double lambda = trueLong - 0.00569 - 0.00478 * Math.sin(Math.toRadians(omega));
        double seconds = 21.448 - t * (46.815 + t * (0.00059 - t * 0.001813));
        double epsilon = 23.0 + (26.0 + seconds / 60.0) / 60.0
                + 0.00256 * Math.cos(Math.toRadians(omega));
        double lambdaRad = Math.toRadians(lambda);
        double epsRad = Math.toRadians(epsilon);
        double decl = Math.asin(Math.sin(epsRad) * Math.sin(lambdaRad));
        double y = Math.tan(epsRad / 2.0);
        y *= y;
        double eqTime = 4.0 * Math.toDegrees(
                y * Math.sin(2.0 * Math.toRadians(l0))
                        - 2.0 * e * Math.sin(mRad)
                        + 4.0 * e * y * Math.sin(mRad) * Math.cos(2.0 * Math.toRadians(l0))
                        - 0.5 * y * y * Math.sin(4.0 * Math.toRadians(l0))
                        - 1.25 * e * e * Math.sin(2.0 * mRad));
        double trueSolar = wrapMinutes(hour * 60.0 + eqTime + 4.0 * lon);
        double hourAngle = trueSolar / 4.0 - 180.0;
        double latRad = Math.toRadians(lat);
        double haRad = Math.toRadians(hourAngle);
        double cosZenith = Math.sin(latRad) * Math.sin(decl)
                + Math.cos(latRad) * Math.cos(decl) * Math.cos(haRad);
        cosZenith = Math.max(-1.0, Math.min(1.0, cosZenith));
        double zenith = Math.acos(cosZenith);
        double elevation = 90.0 - Math.toDegrees(zenith);
        double azimuth;
        double denom = Math.cos(latRad) * Math.sin(zenith);
        if (Math.abs(denom) < 1e-6) {
            azimuth = hourAngle > 0.0 ? 180.0 : 0.0;
        } else {
            double cosAz = (Math.sin(latRad) * Math.cos(zenith) - Math.sin(decl)) / denom;
            cosAz = Math.max(-1.0, Math.min(1.0, cosAz));
            // NOAA azimuth is degrees clockwise from north.
            azimuth = 180.0 - Math.toDegrees(Math.acos(cosAz));
            if (hourAngle > 0.0) {
                azimuth = -azimuth;
            }
        }
        return new SunPosition(wrap360(azimuth), elevation, timeMillis);
    }

    public static long[] daylightWindow(double lat, double lon, long timeMillis) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(timeMillis);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long start = cal.getTimeInMillis();
        Long rise = null;
        Long set = null;
        boolean prevUp = at(lat, lon, start).isUp();
        for (int minute = 1; minute <= 24 * 60; minute++) {
            long t = start + minute * 60000L;
            boolean up = at(lat, lon, t).isUp();
            if (!prevUp && up && rise == null) {
                rise = t;
            }
            if (prevUp && !up && set == null) {
                set = t;
            }
            prevUp = up;
        }
        if (rise == null) {
            rise = start;
        }
        if (set == null) {
            set = start + 24L * 3600000L;
        }
        return new long[] { rise, set };
    }

    private static double julianDay(int year, int month, int day) {
        int y = year;
        int m = month;
        if (m <= 2) {
            y -= 1;
            m += 12;
        }
        int a = y / 100;
        int b = 2 - a + a / 4;
        return Math.floor(365.25 * (y + 4716))
                + Math.floor(30.6001 * (m + 1))
                + day + b - 1524.5;
    }

    private static double wrap360(double deg) {
        double wrapped = deg % 360.0;
        return wrapped < 0.0 ? wrapped + 360.0 : wrapped;
    }

    private static double wrapMinutes(double minutes) {
        double wrapped = minutes % 1440.0;
        return wrapped < 0.0 ? wrapped + 1440.0 : wrapped;
    }
}
