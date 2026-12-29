package jp.infinity.tak.plugin.weathersim;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import com.atakmap.android.maps.MapView;
import com.atakmap.coremap.log.Log;
import com.atakmap.coremap.maps.coords.GeoPoint;

import java.util.List;

/** Draws terrain shade and building shadows for the current sun position. */
public final class DaylightOverlay {
    private static final String TAG = "SkyCastShadow";
    private static final int RASTER = 384;
    private static final int SHADE = 0x99081420;
    private static final int BUILDING_SHADE = 0xB3081420;

    private final SkyCastRasterLayer layer;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public DaylightOverlay(MapView mapView) {
        this.layer = new SkyCastRasterLayer(mapView, "SkyCast Shadow");
        this.layer.install();
        paint.setStyle(Paint.Style.FILL);
    }

    public void clear() {
        layer.clear();
    }

    public void dispose() {
        layer.uninstall();
    }

    public void show(ShadowCaster.Grid grid, List<GeoPoint[]> buildingShadows) {
        if (grid == null || grid.bounds == null || !grid.bounds.isValid()) {
            clear();
            return;
        }
        Bitmap bitmap = Bitmap.createBitmap(RASTER, RASTER, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0x00000000);
        Canvas canvas = new Canvas(bitmap);
        paint.setColor(SHADE);
        int shaded = 0;
        float cellW = RASTER / (float) grid.cols;
        float cellH = RASTER / (float) grid.rows;
        for (int row = 0; row < grid.rows; row++) {
            for (int col = 0; col < grid.cols; col++) {
                if (!grid.shaded[row * grid.cols + col]) {
                    continue;
                }
                shaded++;
                float left = col * cellW;
                float top = (grid.rows - 1 - row) * cellH;
                canvas.drawRect(left, top, left + cellW + 0.6f, top + cellH + 0.6f, paint);
            }
        }
        paint.setColor(BUILDING_SHADE);
        int polygons = 0;
        if (buildingShadows != null) {
            for (int i = 0; i < buildingShadows.size(); i++) {
                if (drawPolygon(canvas, grid.bounds, buildingShadows.get(i))) {
                    polygons++;
                }
            }
        }
        int[] pixels = new int[RASTER * RASTER];
        bitmap.getPixels(pixels, 0, RASTER, 0, 0, RASTER, RASTER);
        bitmap.recycle();
        layer.setRaster(grid.bounds, pixels, RASTER, RASTER);
        Log.i(TAG, "shadow shapes " + shaded + " polygons " + polygons
                + " bounds " + grid.bounds.south + "," + grid.bounds.west
                + " " + grid.bounds.north + "," + grid.bounds.east);
    }

    private boolean drawPolygon(Canvas canvas, MapViewportHelper.Bounds bounds, GeoPoint[] points) {
        if (points == null || points.length < 3) {
            return false;
        }
        Path path = new Path();
        for (int i = 0; i < points.length; i++) {
            float x = (float) ((points[i].getLongitude() - bounds.west)
                    / (bounds.east - bounds.west) * RASTER);
            float y = (float) ((bounds.north - points[i].getLatitude())
                    / (bounds.north - bounds.south) * RASTER);
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        path.close();
        canvas.drawPath(path, paint);
        return true;
    }
}
