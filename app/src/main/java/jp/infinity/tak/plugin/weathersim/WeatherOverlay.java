package jp.infinity.tak.plugin.weathersim;

import com.atakmap.android.maps.DefaultMapGroup;
import com.atakmap.android.maps.MapGroup;
import com.atakmap.android.maps.MapView;
import com.atakmap.android.maps.Polyline;
import com.atakmap.android.maps.Shape;
import com.atakmap.coremap.log.Log;
import com.atakmap.coremap.maps.coords.GeoPoint;

import java.util.ArrayList;
import java.util.List;

/** Precipitation cells and wind arrows drawn on the ATAK map. */
public final class WeatherOverlay {
    private static final String TAG = "WeatherSimOverlay";
    private static final int GRID = 8;
    private static final double METERS_PER_DEG_LAT = 111320.0;

    private final MapView mapView;
    private final MapGroup group;
    private final List<Polyline> items = new ArrayList<>();
    private int serial;

    public WeatherOverlay(MapView mapView) {
        this.mapView = mapView;
        MapGroup existing = mapView.getRootGroup().findMapGroup("WeatherSim");
        if (existing != null) {
            existing.clearItems();
            existing.clearGroups();
            group = existing;
        } else {
            group = new DefaultMapGroup("WeatherSim");
            group.setMetaBoolean("addToObjList", false);
            mapView.getRootGroup().addGroup(group);
        }
    }

    public void clear() {
        for (int i = 0; i < items.size(); i++) {
            try {
                group.removeItem(items.get(i));
            } catch (Throwable ignored) {
            }
        }
        items.clear();
        group.clearItems();
    }

    public void dispose() {
        clear();
        try {
            mapView.getRootGroup().removeGroup(group);
        } catch (Throwable ignored) {
        }
    }

    public void show(MapViewportHelper.Bounds bounds, WeatherModel.Params params, long timeMillis,
                     boolean cells, boolean wind) {
        clear();
        if (bounds == null || !bounds.isValid() || params == null) {
            return;
        }
        double latStep = (bounds.north - bounds.south) / GRID;
        double lonStep = (bounds.east - bounds.west) / GRID;
        if (latStep <= 0.0 || lonStep <= 0.0) {
            return;
        }
        for (int row = 0; row < GRID; row++) {
            for (int col = 0; col < GRID; col++) {
                double south = bounds.south + row * latStep;
                double north = south + latStep;
                double west = bounds.west + col * lonStep;
                double east = west + lonStep;
                double lat = (south + north) / 2.0;
                double lon = (west + east) / 2.0;
                WeatherSample sample = WeatherModel.sample(params, lat, lon, timeMillis);
                if (cells) {
                    addCell(south, north, west, east, sample);
                }
                if (wind) {
                    addWind(lat, lon, latStep, lonStep, sample);
                }
            }
        }
    }

    private void addCell(double south, double north, double west, double east, WeatherSample sample) {
        GeoPoint[] points = new GeoPoint[] {
                new GeoPoint(south, west),
                new GeoPoint(south, east),
                new GeoPoint(north, east),
                new GeoPoint(north, west)
        };
        Polyline cell = new Polyline("weathersim-cell-" + (serial++));
        cell.setPoints(points);
        cell.setStyle(Shape.STYLE_STROKE_MASK | Shape.STYLE_FILLED_MASK | Polyline.STYLE_CLOSED_MASK);
        cell.setBasicLineStyle(Shape.BASIC_LINE_STYLE_SOLID);
        int fill = WeatherModel.cellColor(sample);
        cell.setFillColor(fill);
        cell.setStrokeColor(0x33FFFFFF);
        cell.setStrokeWeight(1.0);
        decorate(cell);
        add(cell);
    }

    private void addWind(double lat, double lon, double latStep, double lonStep, WeatherSample sample) {
        double lengthDeg = Math.min(latStep, lonStep) * 0.38;
        double speedScale = WeatherModel.clamp(sample.windSpeedMs / 12.0, 0.35, 1.4);
        lengthDeg *= speedScale;
        double rad = Math.toRadians(sample.windDirDeg);
        // Meteorological wind direction is where the wind comes from.
        double dLat = -Math.cos(rad) * lengthDeg;
        double metersPerDegLon = METERS_PER_DEG_LAT * Math.max(0.2, Math.cos(Math.toRadians(lat)));
        double dLon = -Math.sin(rad) * lengthDeg * (METERS_PER_DEG_LAT / metersPerDegLon);
        GeoPoint start = new GeoPoint(lat - dLat * 0.45, lon - dLon * 0.45);
        GeoPoint end = new GeoPoint(lat + dLat * 0.55, lon + dLon * 0.55);
        Polyline shaft = arrowLine("weathersim-wind-" + (serial++), start, end, 0xEEFFFFFF, 3.0);
        add(shaft);

        double head = lengthDeg * 0.28;
        double leftRad = rad + Math.toRadians(155.0);
        double rightRad = rad - Math.toRadians(155.0);
        GeoPoint left = offset(end, lat, head, leftRad);
        GeoPoint right = offset(end, lat, head, rightRad);
        add(arrowLine("weathersim-windh-" + (serial++), end, left, 0xEEFFFFFF, 3.0));
        add(arrowLine("weathersim-windh-" + (serial++), end, right, 0xEEFFFFFF, 3.0));
    }

    private static GeoPoint offset(GeoPoint from, double lat, double lengthDeg, double fromDirRad) {
        double dLat = -Math.cos(fromDirRad) * lengthDeg;
        double metersPerDegLon = METERS_PER_DEG_LAT * Math.max(0.2, Math.cos(Math.toRadians(lat)));
        double dLon = -Math.sin(fromDirRad) * lengthDeg * (METERS_PER_DEG_LAT / metersPerDegLon);
        return new GeoPoint(from.getLatitude() + dLat, from.getLongitude() + dLon);
    }

    private Polyline arrowLine(String uid, GeoPoint start, GeoPoint end, int color, double weight) {
        Polyline line = new Polyline(uid);
        line.setPoints(new GeoPoint[] { start, end });
        line.setStyle(Shape.STYLE_STROKE_MASK);
        line.setBasicLineStyle(Shape.BASIC_LINE_STYLE_SOLID);
        line.setColor(color);
        line.setStrokeColor(color);
        line.setStrokeWeight(weight);
        decorate(line);
        return line;
    }

    private static void decorate(Polyline line) {
        line.setHeightStyle(Polyline.HEIGHT_STYLE_NONE);
        line.setMinRenderResolution(0);
        line.setMaxRenderResolution(Double.MAX_VALUE);
        line.setType("u-d-f");
        line.setVisible(true);
        line.setClickable(false);
        line.setEditable(false);
        line.setMetaString("entry", "weathersim");
        line.setMetaBoolean("nevercot", true);
        line.setMetaBoolean("neverPersist", true);
        line.setMetaBoolean("addToObjList", false);
    }

    private void add(Polyline item) {
        try {
            group.addItem(item);
            items.add(item);
        } catch (Throwable t) {
            Log.w(TAG, "overlay item failed: " + t.getMessage());
        }
    }
}
