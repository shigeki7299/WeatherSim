package jp.infinity.tak.plugin.weathersim;

import com.atakmap.android.maps.MapView;
import com.atakmap.coremap.log.Log;
import com.atakmap.coremap.maps.coords.GeoPoint;

/** Visible map bounds taken from the four corners of the map view. */
public final class MapViewportHelper {
    private static final String TAG = "WeatherSimViewport";

    public static final class Bounds {
        public final double south;
        public final double north;
        public final double west;
        public final double east;

        public Bounds(double south, double north, double west, double east) {
            this.south = Math.min(south, north);
            this.north = Math.max(south, north);
            this.west = Math.min(west, east);
            this.east = Math.max(west, east);
        }

        public double centerLat() {
            return (south + north) / 2.0;
        }

        public double centerLon() {
            return (west + east) / 2.0;
        }

        public boolean isValid() {
            return Double.isFinite(south) && Double.isFinite(north)
                    && Double.isFinite(west) && Double.isFinite(east)
                    && north > south && east > west
                    && Math.abs(north) <= 90.0
                    && Math.abs(east) <= 180.0
                    && Math.abs(west) <= 180.0;
        }

        public boolean near(Bounds other) {
            if (other == null) {
                return false;
            }
            double latSpan = Math.max(north - south, 1e-6);
            double lonSpan = Math.max(east - west, 1e-6);
            return Math.abs(south - other.south) < latSpan * 0.02
                    && Math.abs(north - other.north) < latSpan * 0.02
                    && Math.abs(west - other.west) < lonSpan * 0.02
                    && Math.abs(east - other.east) < lonSpan * 0.02;
        }
    }

    private MapViewportHelper() {}

    public static Bounds getVisibleBounds(MapView mapView) {
        if (mapView == null) {
            return null;
        }
        try {
            int w = mapView.getWidth();
            int h = mapView.getHeight();
            if (w <= 0 || h <= 0) {
                GeoPoint c = mapView.getCenterPoint().get();
                return c != null ? boxAround(c, 0.04, 0.05) : null;
            }
            GeoPoint tl = inverse(mapView, 0, 0);
            GeoPoint tr = inverse(mapView, w, 0);
            GeoPoint bl = inverse(mapView, 0, h);
            GeoPoint br = inverse(mapView, w, h);
            if (tl == null || tr == null || bl == null || br == null) {
                GeoPoint c = mapView.getCenterPoint().get();
                return c != null ? boxAround(c, 0.04, 0.05) : null;
            }
            Bounds bounds = new Bounds(
                    Math.min(Math.min(tl.getLatitude(), tr.getLatitude()),
                            Math.min(bl.getLatitude(), br.getLatitude())),
                    Math.max(Math.max(tl.getLatitude(), tr.getLatitude()),
                            Math.max(bl.getLatitude(), br.getLatitude())),
                    Math.min(Math.min(tl.getLongitude(), tr.getLongitude()),
                            Math.min(bl.getLongitude(), br.getLongitude())),
                    Math.max(Math.max(tl.getLongitude(), tr.getLongitude()),
                            Math.max(bl.getLongitude(), br.getLongitude())));
            return bounds.isValid() ? bounds : null;
        } catch (Throwable t) {
            Log.w(TAG, "getVisibleBounds failed", t);
            return null;
        }
    }

    private static GeoPoint inverse(MapView mapView, float x, float y) {
        try {
            return mapView.inverse(x, y).get();
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bounds boxAround(GeoPoint c, double dLat, double dLon) {
        return new Bounds(
                c.getLatitude() - dLat,
                c.getLatitude() + dLat,
                c.getLongitude() - dLon,
                c.getLongitude() + dLon);
    }
}
