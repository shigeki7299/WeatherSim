package jp.infinity.tak.plugin.weathersim;

import java.util.Calendar;

/** Daily summary of the loaded weather week. */
public final class WeeklyForecast {
    public enum Sky {
        CLEAR,
        CLEAR_CLOUD,
        CLOUD_CLEAR,
        CLOUDY,
        CLEAR_RAIN,
        CLOUD_RAIN,
        RAIN,
        CLEAR_SNOW,
        CLOUD_SNOW,
        SNOW,
        STORM,
        FOG
    }

    public static final class Day {
        public final long dayMillis;
        public final Sky sky;
        public final int highC;
        public final int lowC;
        public final int rainChance;

        Day(long dayMillis, Sky sky, int highC, int lowC, int rainChance) {
            this.dayMillis = dayMillis;
            this.sky = sky;
            this.highC = highC;
            this.lowC = lowC;
            this.rainChance = rainChance;
        }
    }

    public final long fetchedMillis;
    public final Day[] days;
    public double lat;
    public double lon;
    public volatile String place = "";

    WeeklyForecast(long fetchedMillis, Day[] days) {
        this.fetchedMillis = fetchedMillis;
        this.days = days;
    }

    static WeeklyForecast build(long fetchedMillis, Calendar start, long[] time, double[] temp,
                                double[] precip, double[] cloud, int[] code, double[] chance) {
        Day[] days = new Day[7];
        Calendar day = (Calendar) start.clone();
        Calendar hour = Calendar.getInstance();
        for (int d = 0; d < days.length; d++) {
            long from = day.getTimeInMillis();
            day.add(Calendar.DAY_OF_MONTH, 1);
            long to = day.getTimeInMillis();

            double high = Double.NEGATIVE_INFINITY;
            double low = Double.POSITIVE_INFINITY;
            double maxChance = -1.0;
            double totalPrecip = 0.0;
            double cloudSum = 0.0;
            int skyHours = 0;
            int rainHours = 0;
            int snowHours = 0;
            int stormHours = 0;
            int fogHours = 0;
            int hours = 0;

            for (int i = 0; i < time.length; i++) {
                if (time[i] < from || time[i] >= to) {
                    continue;
                }
                hours++;
                high = Math.max(high, temp[i]);
                low = Math.min(low, temp[i]);
                totalPrecip += Math.max(0.0, precip[i]);
                if (chance != null && chance[i] >= 0.0) {
                    maxChance = Math.max(maxChance, chance[i]);
                }
                hour.setTimeInMillis(time[i]);
                int h = hour.get(Calendar.HOUR_OF_DAY);
                int c = code[i];
                boolean daytime = h >= 6 && h <= 18;
                if (daytime) {
                    skyHours++;
                    cloudSum += cloud[i];
                }
                if (c >= 95) {
                    stormHours++;
                    rainHours++;
                } else if ((c >= 71 && c <= 77) || c == 85 || c == 86
                        || (temp[i] <= 0.5 && precip[i] >= 0.2)) {
                    snowHours++;
                } else if ((c >= 51 && c <= 67) || (c >= 80 && c <= 82) || precip[i] >= 0.3) {
                    rainHours++;
                } else if (daytime && (c == 45 || c == 48)) {
                    fogHours++;
                }
            }

            if (hours == 0) {
                days[d] = new Day(from, Sky.CLOUDY, 0, 0, 0);
                continue;
            }
            double avgCloud = skyHours == 0 ? 0.5 : cloudSum / skyHours;
            int percent = maxChance >= 0.0
                    ? (int) Math.round(maxChance)
                    : estimateChance(totalPrecip, avgCloud);
            percent = Math.max(0, Math.min(100, (int) Math.round(percent / 10.0) * 10));
            days[d] = new Day(from, skyOf(avgCloud, skyHours, rainHours, snowHours,
                    stormHours, fogHours, percent),
                    (int) Math.round(high), (int) Math.round(low), percent);
        }
        return new WeeklyForecast(fetchedMillis, days);
    }

    private static Sky skyOf(double avgCloud, int skyHours, int rainHours, int snowHours,
                             int stormHours, int fogHours, int percent) {
        boolean bright = avgCloud < 0.5;
        int many = 8;
        int fogMany = Math.max(4, skyHours / 2);
        if (stormHours > 0 && percent >= 40) {
            return Sky.STORM;
        }
        if (percent >= 20 && snowHours > 0 && snowHours >= rainHours) {
            if (snowHours >= many) {
                return Sky.SNOW;
            }
            return bright ? Sky.CLEAR_SNOW : Sky.CLOUD_SNOW;
        }
        if (percent >= 20 && rainHours > 0) {
            if (rainHours >= many) {
                return Sky.RAIN;
            }
            return bright ? Sky.CLEAR_RAIN : Sky.CLOUD_RAIN;
        }
        if (fogHours >= fogMany) {
            return Sky.FOG;
        }
        if (avgCloud < 0.25) {
            return Sky.CLEAR;
        }
        if (avgCloud < 0.5) {
            return Sky.CLEAR_CLOUD;
        }
        if (avgCloud < 0.75) {
            return Sky.CLOUD_CLEAR;
        }
        return Sky.CLOUDY;
    }

    private static int estimateChance(double totalPrecip, double avgCloud) {
        if (totalPrecip >= 5.0) {
            return 90;
        }
        if (totalPrecip >= 1.0) {
            return 70;
        }
        if (totalPrecip >= 0.2) {
            return 40;
        }
        return avgCloud >= 0.75 ? 20 : 0;
    }
}
