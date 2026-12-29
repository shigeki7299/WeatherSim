package jp.infinity.tak.plugin.weathersim;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

import com.atakmap.android.maps.MapView;

import java.util.ArrayList;
import java.util.List;

/** Precipitation cells and wind arrows drawn on the ATAK map. */
public final class WeatherOverlay {
    private static final int GRID = 8;
    private static final int RASTER = 512;
    private static final double METERS_PER_DEG_LAT = 111320.0;

    private final SkyCastRasterLayer layer;
    private final WindArrowLayer arrows;
    private final Paint cellPaint = new Paint();

    public WeatherOverlay(MapView mapView) {
        this.layer = new SkyCastRasterLayer(mapView, "SkyCast Weather");
        this.arrows = new WindArrowLayer(mapView);
        this.layer.install();
        this.arrows.install();
        cellPaint.setStyle(Paint.Style.FILL);
    }

    public void clear() {
        layer.clear();
        arrows.clear();
    }

    public void dispose() {
        arrows.uninstall();
        layer.uninstall();
    }

    public interface Sampler {
        WeatherSample sample(double lat, double lon, long timeMillis);
    }

    public void show(MapViewportHelper.Bounds bounds, Sampler sampler, long timeMillis,
                     boolean cells, boolean wind) {
        if (bounds == null || !bounds.isValid() || sampler == null) {
            clear();
            return;
        }
        double latStep = (bounds.north - bounds.south) / GRID;
        double lonStep = (bounds.east - bounds.west) / GRID;
        if (latStep <= 0.0 || lonStep <= 0.0) {
            clear();
            return;
        }
        WeatherSample[][] samples = new WeatherSample[GRID][GRID];
        for (int row = 0; row < GRID; row++) {
            for (int col = 0; col < GRID; col++) {
                double lat = bounds.south + (row + 0.5) * latStep;
                double lon = bounds.west + (col + 0.5) * lonStep;
                samples[row][col] = sampler.sample(lat, lon, timeMillis);
                if (samples[row][col] == null) {
                    clear();
                    return;
                }
            }
        }
        if (cells) {
            Bitmap bitmap = Bitmap.createBitmap(RASTER, RASTER, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(0x00000000);
            Canvas canvas = new Canvas(bitmap);
            float cellW = RASTER / (float) GRID;
            float cellH = RASTER / (float) GRID;
            for (int row = 0; row < GRID; row++) {
                for (int col = 0; col < GRID; col++) {
                    int fill = (WeatherModel.cellColor(samples[row][col]) & 0x00FFFFFF) | 0x80000000;
                    cellPaint.setColor(fill);
                    float left = col * cellW;
                    float top = (GRID - 1 - row) * cellH;
                    canvas.drawRect(left, top, left + cellW, top + cellH, cellPaint);
                }
            }
            int[] pixels = new int[RASTER * RASTER];
            bitmap.getPixels(pixels, 0, RASTER, 0, 0, RASTER, RASTER);
            bitmap.recycle();
            layer.setRaster(bounds, pixels, RASTER, RASTER);
        } else {
            layer.clear();
        }
        if (wind) {
            List<Double> points = new ArrayList<>();
            for (int row = 0; row < GRID; row++) {
                for (int col = 0; col < GRID; col++) {
                    addWind(points, samples[row][col],
                            bounds.south + (row + 0.5) * latStep,
                            bounds.west + (col + 0.5) * lonStep,
                            latStep, lonStep);
                }
            }
            double[] packed = new double[points.size()];
            for (int i = 0; i < packed.length; i++) {
                packed[i] = points.get(i);
            }
            arrows.setArrows(packed);
        } else {
            arrows.clear();
        }
    }

    private static void addWind(List<Double> points, WeatherSample sample,
                                double lat, double lon, double latStep, double lonStep) {
        double lengthDeg = Math.min(latStep, lonStep) * 0.42;
        double speedScale = WeatherModel.clamp(sample.windSpeedMs / 12.0, 0.45, 1.35);
        lengthDeg *= speedScale;
        double rad = Math.toRadians(sample.windDirDeg);
        double dLat = -Math.cos(rad) * lengthDeg;
        double metersPerDegLon = METERS_PER_DEG_LAT * Math.max(0.2, Math.cos(Math.toRadians(lat)));
        double dLon = -Math.sin(rad) * lengthDeg * (METERS_PER_DEG_LAT / metersPerDegLon);
        points.add(lon - dLon * 0.45);
        points.add(lat - dLat * 0.45);
        points.add(lon + dLon * 0.55);
        points.add(lat + dLat * 0.55);
    }
}
