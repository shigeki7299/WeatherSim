package jp.infinity.tak.plugin.weathersim;

import com.atakmap.coremap.maps.coords.GeoPoint;

import java.util.ArrayList;
import java.util.List;

/** Casts terrain and building shadows for a sun position. */
public final class ShadowCaster {
    public static final int GRID = 32;
    private static final double METERS_PER_DEG_LAT = 111320.0;
    private static final int MAX_STEPS = 36;
    private static final double MAX_SHADOW_M = 320.0;

    public static final class Grid {
        public final MapViewportHelper.Bounds bounds;
        public final int rows;
        public final int cols;
        public final boolean[] shaded;
        public final double[] surface;

        Grid(MapViewportHelper.Bounds bounds, int rows, int cols, boolean[] shaded, double[] surface) {
            this.bounds = bounds;
            this.rows = rows;
            this.cols = cols;
            this.shaded = shaded;
            this.surface = surface;
        }

        public boolean shadedAt(double lat, double lon) {
            if (bounds == null || !bounds.isValid()) {
                return false;
            }
            int col = (int) Math.floor((lon - bounds.west) / (bounds.east - bounds.west) * cols);
            int row = (int) Math.floor((lat - bounds.south) / (bounds.north - bounds.south) * rows);
            col = Math.max(0, Math.min(cols - 1, col));
            row = Math.max(0, Math.min(rows - 1, row));
            return shaded[row * cols + col];
        }
    }

    public static final class Duration {
        public final long sunriseMillis;
        public final long sunsetMillis;
        public final double daylightHours;
        public final double shadowHours;
        public final double sunHours;
        public final boolean currentlyShaded;

        Duration(long sunriseMillis, long sunsetMillis, double daylightHours,
                 double shadowHours, double sunHours, boolean currentlyShaded) {
            this.sunriseMillis = sunriseMillis;
            this.sunsetMillis = sunsetMillis;
            this.daylightHours = daylightHours;
            this.shadowHours = shadowHours;
            this.sunHours = sunHours;
            this.currentlyShaded = currentlyShaded;
        }
    }

    private static final long HEIGHT_TTL_MS = 10L * 60L * 1000L;

    private final SceneSampler scene;
    private HeightField cachedHeights;
    private MapViewportHelper.Bounds cachedBounds;
    private int cachedSize;
    private int cachedBuildings;
    private long cachedAt;

    public ShadowCaster(SceneSampler scene) {
        this.scene = scene;
    }

    public static int gridSize(MapViewportHelper.Bounds bounds) {
        if (bounds == null || !bounds.isValid()) {
            return GRID;
        }
        double span = bounds.spanMeters();
        int grid = (int) Math.round(span / 280.0);
        if (grid < 32) {
            return 32;
        }
        if (grid > 48) {
            return 48;
        }
        return grid;
    }

    public Grid cast(MapViewportHelper.Bounds bounds, SunPosition sun, List<BuildingFootprint> buildings) {
        int rows = gridSize(bounds);
        int cols = rows;
        boolean[] shaded = new boolean[rows * cols];
        double[] surface = new double[rows * cols];
        HeightField heights = heightsFor(bounds, rows, buildings);
        double latStep = (bounds.north - bounds.south) / rows;
        double lonStep = (bounds.east - bounds.west) / cols;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                double lat = bounds.south + (row + 0.5) * latStep;
                double lon = bounds.west + (col + 0.5) * lonStep;
                surface[row * cols + col] = heights.at(lat, lon);
            }
        }
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                double lat = bounds.south + (row + 0.5) * latStep;
                double lon = bounds.west + (col + 0.5) * lonStep;
                shaded[row * cols + col] = isShaded(lat, lon, surface[row * cols + col],
                        sun, bounds, heights, latStep, lonStep)
                        || slopeShaded(row, col, rows, cols, surface, sun, latStep, lonStep,
                        bounds.centerLat());
            }
        }
        return new Grid(bounds, rows, cols, shaded, surface);
    }

    public List<GeoPoint[]> buildingShadows(List<BuildingFootprint> buildings, SunPosition sun) {
        List<GeoPoint[]> out = new ArrayList<>();
        if (buildings == null || sun == null || sun.elevationDeg <= 0.2) {
            return out;
        }
        double tanElev = Math.tan(Math.toRadians(sun.elevationDeg));
        if (tanElev <= 0.0) {
            return out;
        }
        double az = Math.toRadians(sun.azimuthDeg + 180.0);
        for (int i = 0; i < buildings.size(); i++) {
            BuildingFootprint building = buildings.get(i);
            double length = Math.min(MAX_SHADOW_M, building.heightM / tanElev);
            if (!(length > 0.4) || building.lat.length < 3) {
                continue;
            }
            double[] dLatLon = offsetDegrees(building.lat[0], length, az);
            int n = building.lat.length;
            if (n > 1 && nearlySame(building.lat[0], building.lon[0], building.lat[n - 1], building.lon[n - 1])) {
                n -= 1;
            }
            if (n < 3) {
                continue;
            }
            GeoPoint[] roof = new GeoPoint[n];
            for (int p = 0; p < n; p++) {
                roof[p] = new GeoPoint(building.lat[p] + dLatLon[0], building.lon[p] + dLatLon[1]);
            }
            out.add(roof);
            for (int p = 0; p < n; p++) {
                int q = (p + 1) % n;
                out.add(new GeoPoint[] {
                        new GeoPoint(building.lat[p], building.lon[p]),
                        new GeoPoint(building.lat[q], building.lon[q]),
                        new GeoPoint(building.lat[q] + dLatLon[0], building.lon[q] + dLatLon[1]),
                        new GeoPoint(building.lat[p] + dLatLon[0], building.lon[p] + dLatLon[1])
                });
            }
        }
        return out;
    }

    public Duration duration(double lat, double lon, long timeMillis, List<BuildingFootprint> buildings,
                             MapViewportHelper.Bounds bounds) {
        long[] window = SunPosition.daylightWindow(lat, lon, timeMillis);
        long rise = window[0];
        long set = window[1];
        double daylightHours = Math.max(0.0, (set - rise) / 3600000.0);
        double shadowHours = 0.0;
        double stepHours = 10.0 / 60.0;
        int grid = gridSize(bounds);
        double latStep = bounds == null ? 0.001 : (bounds.north - bounds.south) / grid;
        double lonStep = bounds == null ? 0.001 : (bounds.east - bounds.west) / grid;
        HeightField heights = bounds == null ? null : heightsFor(bounds, grid, buildings);
        for (long t = rise; t < set; t += 10L * 60000L) {
            SunPosition sun = SunPosition.at(lat, lon, t);
            double height = heights == null ? scene.surface(lat, lon, buildings) : heights.at(lat, lon);
            if (isShaded(lat, lon, height, sun, bounds, heights, latStep, lonStep)) {
                shadowHours += stepHours;
            }
        }
        shadowHours = Math.min(shadowHours, daylightHours);
        SunPosition now = SunPosition.at(lat, lon, timeMillis);
        double nowHeight = heights == null ? scene.surface(lat, lon, buildings) : heights.at(lat, lon);
        boolean shadedNow = isShaded(lat, lon, nowHeight, now, bounds, heights, latStep, lonStep);
        return new Duration(rise, set, daylightHours, shadowHours,
                Math.max(0.0, daylightHours - shadowHours), shadedNow);
    }

    private HeightField heightsFor(MapViewportHelper.Bounds bounds, int size,
                                   List<BuildingFootprint> buildings) {
        int buildingCount = buildings == null ? 0 : buildings.size();
        long now = System.currentTimeMillis();
        if (cachedHeights != null && cachedBounds != null && bounds.near(cachedBounds)
                && cachedSize == size && cachedBuildings == buildingCount
                && now - cachedAt < HEIGHT_TTL_MS) {
            return cachedHeights;
        }
        HeightField sampled = HeightField.sample(scene,
                bounds.padded(Math.max(220.0, bounds.spanMeters() * 0.2)), size, buildings);
        cachedHeights = sampled;
        cachedBounds = bounds;
        cachedSize = size;
        cachedBuildings = buildingCount;
        cachedAt = now;
        return sampled;
    }

    private boolean isShaded(double lat, double lon, double height, SunPosition sun,
                             MapViewportHelper.Bounds bounds, HeightField heights,
                             double latStep, double lonStep) {
        if (sun == null || sun.elevationDeg <= 0.2) {
            return true;
        }
        double tanElev = Math.tan(Math.toRadians(sun.elevationDeg));
        if (tanElev <= 0.0) {
            return true;
        }
        double az = Math.toRadians(sun.azimuthDeg);
        double cellM = Math.max(8.0, Math.min(latStep, lonStep) * METERS_PER_DEG_LAT);
        double stepM = Math.max(8.0, cellM * 0.45);
        double relief = heights == null ? 80.0 : Math.max(40.0, heights.relief());
        double maxM = Math.max(cellM * 5.0, relief / Math.max(0.08, tanElev));
        if (bounds != null) {
            maxM = Math.min(maxM, Math.max(cellM * 6.0, bounds.spanMeters() * 0.35));
        }
        maxM = Math.min(maxM, 12000.0);
        for (double dist = stepM; dist <= maxM; dist += stepM) {
            double[] dLatLon = offsetDegrees(lat, dist, az);
            double sampleLat = lat + dLatLon[0];
            double sampleLon = lon + dLatLon[1];
            double sampleH = heights == null
                    ? scene.surface(sampleLat, sampleLon, null)
                    : heights.at(sampleLat, sampleLon);
            double rayH = height + dist * tanElev;
            if (sampleH > rayH + 0.4) {
                return true;
            }
        }
        return false;
    }

    private static final class HeightField {
        final MapViewportHelper.Bounds bounds;
        final int rows;
        final int cols;
        final double[] height;

        HeightField(MapViewportHelper.Bounds bounds, int rows, int cols, double[] height) {
            this.bounds = bounds;
            this.rows = rows;
            this.cols = cols;
            this.height = height;
        }

        static HeightField sample(SceneSampler scene, MapViewportHelper.Bounds bounds, int size,
                                  List<BuildingFootprint> buildings) {
            int rows = Math.max(8, size);
            int cols = rows;
            double[] height = new double[rows * cols];
            scene.sampleSurface(bounds, rows, cols, buildings, height);
            return new HeightField(bounds, rows, cols, height);
        }

        double at(double lat, double lon) {
            if (bounds == null || !bounds.isValid()) {
                return 0.0;
            }
            double rowF = (lat - bounds.south) / (bounds.north - bounds.south) * rows - 0.5;
            double colF = (lon - bounds.west) / (bounds.east - bounds.west) * cols - 0.5;
            int row0 = Math.max(0, Math.min(rows - 1, (int) Math.floor(rowF)));
            int col0 = Math.max(0, Math.min(cols - 1, (int) Math.floor(colF)));
            int row1 = Math.max(0, Math.min(rows - 1, row0 + 1));
            int col1 = Math.max(0, Math.min(cols - 1, col0 + 1));
            double ty = Math.max(0.0, Math.min(1.0, rowF - row0));
            double tx = Math.max(0.0, Math.min(1.0, colF - col0));
            double h00 = height[row0 * cols + col0];
            double h10 = height[row0 * cols + col1];
            double h01 = height[row1 * cols + col0];
            double h11 = height[row1 * cols + col1];
            double top = h00 + (h10 - h00) * tx;
            double bottom = h01 + (h11 - h01) * tx;
            return top + (bottom - top) * ty;
        }

        double relief() {
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < height.length; i++) {
                min = Math.min(min, height[i]);
                max = Math.max(max, height[i]);
            }
            return Double.isFinite(min) && Double.isFinite(max) ? Math.max(0.0, max - min) : 0.0;
        }
    }

    private static boolean slopeShaded(int row, int col, int rows, int cols, double[] surface,
                                       SunPosition sun, double latStep, double lonStep, double lat) {
        if (sun == null || sun.elevationDeg <= 0.2 || surface == null) {
            return sun == null || sun.elevationDeg <= 0.2;
        }
        int left = Math.max(0, col - 1);
        int right = Math.min(cols - 1, col + 1);
        int down = Math.max(0, row - 1);
        int up = Math.min(rows - 1, row + 1);
        double metersPerDegLon = METERS_PER_DEG_LAT * Math.max(0.2, Math.cos(Math.toRadians(lat)));
        double dx = Math.max(1.0, (right - left) * lonStep * metersPerDegLon);
        double dy = Math.max(1.0, (up - down) * latStep * METERS_PER_DEG_LAT);
        double dzdx = (surface[row * cols + right] - surface[row * cols + left]) / dx;
        double dzdy = (surface[up * cols + col] - surface[down * cols + col]) / dy;
        double az = Math.toRadians(sun.azimuthDeg);
        double el = Math.toRadians(sun.elevationDeg);
        double sunEast = Math.sin(az) * Math.cos(el);
        double sunNorth = Math.cos(az) * Math.cos(el);
        double sunUp = Math.sin(el);
        double nx = -dzdx;
        double ny = -dzdy;
        double nz = 1.0;
        double norm = Math.sqrt(nx * nx + ny * ny + nz * nz);
        double lit = (nx * sunEast + ny * sunNorth + nz * sunUp) / norm;
        double flat = Math.sin(el);
        if (lit < flat * 0.98) {
            return true;
        }
        double towardSun = dzdx * Math.sin(az) + dzdy * Math.cos(az);
        return towardSun > 0.004;
    }

    private static double[] offsetDegrees(double lat, double meters, double azimuthRad) {
        double dLat = Math.cos(azimuthRad) * meters / METERS_PER_DEG_LAT;
        double metersPerDegLon = METERS_PER_DEG_LAT * Math.max(0.2, Math.cos(Math.toRadians(lat)));
        double dLon = Math.sin(azimuthRad) * meters / metersPerDegLon;
        return new double[] { dLat, dLon };
    }

    private static boolean nearlySame(double lat1, double lon1, double lat2, double lon2) {
        return Math.abs(lat1 - lat2) < 1e-8 && Math.abs(lon1 - lon2) < 1e-8;
    }
}
