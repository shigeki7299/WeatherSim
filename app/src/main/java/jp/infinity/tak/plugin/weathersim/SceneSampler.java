package jp.infinity.tak.plugin.weathersim;

import com.atakmap.android.maps.MapGroup;
import com.atakmap.android.maps.MapItem;
import com.atakmap.android.maps.MapView;
import com.atakmap.android.maps.Shape;
import com.atakmap.coremap.log.Log;
import com.atakmap.coremap.maps.coords.GeoPoint;
import com.atakmap.map.layer.Layer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** Terrain elevation and building footprints from the ATAK map. */
public final class SceneSampler {
    private static final String TAG = "SkyCastScene";
    private static final double DEFAULT_BUILDING_M = 8.0;
    private static final long ELEVATION_TTL_MS = 10L * 60L * 1000L;
    private static final double ELEVATION_QUANT = 1e-5;
    private static final int ELEVATION_CACHE_LIMIT = 24000;

    private final MapView mapView;
    private final ConcurrentHashMap<Long, CachedElevation> elevationCache = new ConcurrentHashMap<>();
    private boolean elevationLogged;
    private static Method elevationMethod;
    private static Method elevationBatchMethod;
    private static int elevationBatchArity;
    private List<BuildingFootprint> cachedBuildings;
    private MapViewportHelper.Bounds cachedBuildingBounds;
    private long cachedBuildingAt;

    private static final class CachedElevation {
        final double value;
        final long storedAt;

        CachedElevation(double value, long storedAt) {
            this.value = value;
            this.storedAt = storedAt;
        }
    }

    public SceneSampler(MapView mapView) {
        this.mapView = mapView;
    }

    public double terrain(double lat, double lon) {
        long key = elevationKey(lat, lon);
        long now = System.currentTimeMillis();
        CachedElevation cached = elevationCache.get(key);
        if (cached != null && now - cached.storedAt < ELEVATION_TTL_MS) {
            return cached.value;
        }
        try {
            double elevation = lookupElevation(lat, lon);
            if (!elevationLogged) {
                elevationLogged = true;
                Log.i(TAG, "elevation sample " + elevation);
            }
            double value = Double.isFinite(elevation) ? elevation : 0.0;
            if (Double.isFinite(elevation)) {
                rememberElevation(key, value, now);
            }
            return value;
        } catch (Throwable t) {
            if (!elevationLogged) {
                elevationLogged = true;
                Log.w(TAG, "elevation failed: " + t.getMessage());
            }
            return 0.0;
        }
    }

    private void rememberElevation(long key, double value, long now) {
        if (elevationCache.size() >= ELEVATION_CACHE_LIMIT) {
            elevationCache.clear();
        }
        elevationCache.put(key, new CachedElevation(value, now));
    }

    private static long elevationKey(double lat, double lon) {
        long latKey = Math.round(lat / ELEVATION_QUANT);
        long lonKey = Math.round(lon / ELEVATION_QUANT);
        return (latKey << 32) ^ (lonKey & 0xffffffffL);
    }

    private static double lookupElevation(double lat, double lon) throws Exception {
        Method best = elevationMethod;
        if (best == null) {
            Class<?> manager = Class.forName("com.atakmap.map.elevation.ElevationManager");
            for (Method method : manager.getMethods()) {
                if (method.getReturnType() != double.class) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 3 && params[0] == double.class && params[1] == double.class) {
                    best = method;
                    break;
                }
                if (best == null && params.length == 2
                        && params[0] == double.class && params[1] == double.class) {
                    best = method;
                }
            }
            if (best == null) {
                throw new NoSuchMethodException("elevation lookup");
            }
            elevationMethod = best;
        }
        Object value = best.getParameterTypes().length == 3
                ? best.invoke(null, lat, lon, null)
                : best.invoke(null, lat, lon);
        return value instanceof Number ? ((Number) value).doubleValue() : Double.NaN;
    }

    public void sampleSurface(MapViewportHelper.Bounds bounds, int rows, int cols,
                              List<BuildingFootprint> buildings, double[] out) {
        int count = rows * cols;
        double[] lats = new double[count];
        double[] lons = new double[count];
        double latStep = (bounds.north - bounds.south) / rows;
        double lonStep = (bounds.east - bounds.west) / cols;
        int index = 0;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                lats[index] = bounds.south + (row + 0.5) * latStep;
                lons[index] = bounds.west + (col + 0.5) * lonStep;
                index++;
            }
        }
        long started = System.currentTimeMillis();
        fillTerrain(lats, lons, out);
        if (buildings != null && !buildings.isEmpty()) {
            for (int i = 0; i < count; i++) {
                for (int b = 0; b < buildings.size(); b++) {
                    BuildingFootprint building = buildings.get(b);
                    if (building.contains(lats[i], lons[i])) {
                        out[i] += building.heightM;
                    }
                }
            }
        }
        Log.i(TAG, "elevation samples " + count + " in " + (System.currentTimeMillis() - started) + " ms");
    }

    private void fillTerrain(double[] lats, double[] lons, double[] out) {
        long now = System.currentTimeMillis();
        List<GeoPoint> missing = new ArrayList<>();
        int[] missingIndex = new int[lats.length];
        int missingCount = 0;
        for (int i = 0; i < lats.length; i++) {
            CachedElevation cached = elevationCache.get(elevationKey(lats[i], lons[i]));
            if (cached != null && now - cached.storedAt < ELEVATION_TTL_MS) {
                out[i] = cached.value;
            } else {
                missing.add(new GeoPoint(lats[i], lons[i]));
                missingIndex[missingCount++] = i;
            }
        }
        if (missingCount == 0) {
            return;
        }
        double[] fetched = new double[missingCount];
        boolean batched = lookupElevationBatch(missing, fetched);
        if (!batched) {
            for (int i = 0; i < missingCount; i++) {
                GeoPoint point = missing.get(i);
                fetched[i] = terrain(point.getLatitude(), point.getLongitude());
            }
        }
        for (int i = 0; i < missingCount; i++) {
            int dest = missingIndex[i];
            double value = Double.isFinite(fetched[i]) ? fetched[i] : 0.0;
            out[dest] = value;
            if (batched && Double.isFinite(fetched[i])) {
                rememberElevation(elevationKey(lats[dest], lons[dest]), value, now);
            }
        }
        if (!elevationLogged) {
            elevationLogged = true;
            Log.i(TAG, "elevation sample " + out[0] + (batched ? " batch" : " point"));
        }
    }

    private static boolean lookupElevationBatch(List<GeoPoint> points, double[] out) {
        try {
            Method method = elevationBatchMethod;
            if (method == null) {
                Class<?> manager = Class.forName("com.atakmap.map.elevation.ElevationManager");
                Method best = null;
                int arity = 0;
                for (Method candidate : manager.getMethods()) {
                    Class<?>[] params = candidate.getParameterTypes();
                    if (candidate.getReturnType() != boolean.class || params.length < 3 || params.length > 4) {
                        continue;
                    }
                    if (!Iterator.class.isAssignableFrom(params[0]) || params[1] != double[].class) {
                        continue;
                    }
                    best = candidate;
                    arity = params.length;
                    if (params.length == 3) {
                        break;
                    }
                }
                if (best == null) {
                    return false;
                }
                elevationBatchMethod = best;
                elevationBatchArity = arity;
                method = best;
            }
            Object result = elevationBatchArity == 4
                    ? method.invoke(null, points.iterator(), out, null, null)
                    : method.invoke(null, points.iterator(), out, null);
            return !(result instanceof Boolean) || (Boolean) result;
        } catch (Throwable t) {
            Log.w(TAG, "elevation batch failed: " + t.getMessage());
            elevationBatchMethod = null;
            return false;
        }
    }

    public double surface(double lat, double lon, List<BuildingFootprint> buildings) {
        double height = terrain(lat, lon);
        if (buildings != null) {
            for (int i = 0; i < buildings.size(); i++) {
                BuildingFootprint building = buildings.get(i);
                if (building.contains(lat, lon)) {
                    height += building.heightM;
                }
            }
        }
        return height;
    }

    public List<BuildingFootprint> buildings(MapViewportHelper.Bounds bounds) {
        if (bounds == null || !bounds.isValid()) {
            return new ArrayList<>();
        }
        long now = System.currentTimeMillis();
        if (cachedBuildings != null && cachedBuildingBounds != null
                && bounds.near(cachedBuildingBounds)
                && now - cachedBuildingAt < ELEVATION_TTL_MS) {
            return cachedBuildings;
        }
        List<BuildingFootprint> out = new ArrayList<>();
        MapViewportHelper.Bounds search = bounds.padded(280.0);
        collectMapItems(mapView.getRootGroup(), search, out);
        try {
            collectFeatureLayers(search, out);
            collectOverlays(search, out);
        } catch (Throwable t) {
            Log.w(TAG, "feature layers unavailable: " + t.getMessage());
        }
        Log.i(TAG, "buildings " + out.size());
        cachedBuildings = out;
        cachedBuildingBounds = bounds;
        cachedBuildingAt = now;
        return out;
    }

    private void collectMapItems(MapGroup group, MapViewportHelper.Bounds bounds,
                                 List<BuildingFootprint> out) {
        if (group == null) {
            return;
        }
        Collection<MapItem> items = group.getItems();
        if (items != null) {
            for (MapItem item : items) {
                BuildingFootprint footprint = fromMapItem(item, bounds);
                if (footprint != null) {
                    out.add(footprint);
                }
            }
        }
        Collection<MapGroup> children = group.getChildGroups();
        if (children != null) {
            for (MapGroup child : children) {
                collectMapItems(child, bounds, out);
            }
        }
    }

    private BuildingFootprint fromMapItem(MapItem item, MapViewportHelper.Bounds bounds) {
        if (!(item instanceof Shape) || item.getMetaBoolean("neverPersist", false)
                && "skycast".equals(item.getMetaString("entry", ""))) {
            return null;
        }
        if ("skycast".equals(item.getMetaString("entry", ""))
                || "weathersim".equals(item.getMetaString("entry", ""))) {
            return null;
        }
        double height = buildingHeight(item);
        if (!(height > 0.0) && !looksLikeBuilding(item)) {
            return null;
        }
        if (!(height > 0.0)) {
            height = DEFAULT_BUILDING_M;
        }
        GeoPoint[] points = ((Shape) item).getPoints();
        return fromPoints(points, height, bounds);
    }

    private void collectFeatureLayers(MapViewportHelper.Bounds bounds, List<BuildingFootprint> out) {
        for (MapView.RenderStack stack : MapView.RenderStack.values()) {
            List<Layer> layers;
            try {
                layers = mapView.getLayers(stack);
            } catch (Throwable t) {
                continue;
            }
            if (layers == null) {
                continue;
            }
            for (Layer layer : layers) {
                Object store = dataStoreOf(layer);
                if (store == null) {
                    store = storeFromFields(layer);
                }
                if (store == null) {
                    continue;
                }
                try {
                    collectStore(store, bounds, out);
                } catch (Throwable t) {
                    Log.w(TAG, "feature query failed: " + t.getMessage());
                }
            }
        }
    }

    private void collectOverlays(MapViewportHelper.Bounds bounds, List<BuildingFootprint> out) {
        Collection<?> overlays;
        try {
            Object manager = mapView.getClass().getMethod("getMapOverlayManager").invoke(mapView);
            Object listed = manager.getClass().getMethod("getOverlays").invoke(manager);
            overlays = listed instanceof Collection ? (Collection<?>) listed : null;
        } catch (Throwable t) {
            Log.w(TAG, "overlays unavailable: " + t.getMessage());
            return;
        }
        if (overlays == null) {
            return;
        }
        for (Object overlay : overlays) {
            Object store = storeFromOverlay(overlay);
            if (store == null) {
                continue;
            }
            try {
                collectStore(store, bounds, out);
            } catch (Throwable t) {
                Log.w(TAG, "overlay query failed: " + t.getMessage());
            }
        }
    }

    private static Object storeFromOverlay(Object overlay) {
        if (overlay == null) {
            return null;
        }
        Object store = dataStoreOfObject(overlay);
        if (store != null) {
            return store;
        }
        return storeFromFields(overlay);
    }

    private static Object storeFromFields(Object target) {
        Class<?> type = target == null ? null : target.getClass();
        while (type != null) {
            Field[] fields;
            try {
                fields = type.getDeclaredFields();
            } catch (Throwable t) {
                return null;
            }
            for (Field field : fields) {
                try {
                    field.setAccessible(true);
                    Object value = field.get(target);
                    if (value != null && value.getClass().getName().contains("FeatureDataStore")) {
                        return value;
                    }
                } catch (Throwable ignored) {
                }
            }
            type = type.getSuperclass();
        }
        return null;
    }

    private static Object dataStoreOfObject(Object target) {
        if (target == null) {
            return null;
        }
        try {
            Method method = target.getClass().getMethod("getDataStore");
            Object store = method.invoke(target);
            if (store != null) {
                return store;
            }
        } catch (Throwable ignored) {
        }
        try {
            for (Method method : target.getClass().getMethods()) {
                if (method.getParameterTypes().length != 0) {
                    continue;
                }
                Class<?> returned = method.getReturnType();
                if (returned != null && returned.getName().contains("FeatureDataStore")) {
                    Object store = method.invoke(target);
                    if (store != null) {
                        return store;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return storeFromFields(target);
    }

    private static Object dataStoreOf(Layer layer) {
        return dataStoreOfObject(layer);
    }

    private void collectStore(Object store, MapViewportHelper.Bounds bounds,
                              List<BuildingFootprint> out) throws Exception {
        String type = store.getClass().getName();
        Object cursor = null;
        try {
            if (type.contains("FeatureDataStore2") || hasMethod(store, "queryFeatures",
                    "com.atakmap.map.layer.feature.FeatureDataStore2$FeatureQueryParameters")) {
                cursor = queryStore2(store, bounds);
            } else if (hasMethod(store, "queryFeatures",
                    "com.atakmap.map.layer.feature.FeatureDataStore$FeatureQueryParameters")) {
                cursor = queryStore1(store, bounds);
            } else {
                Log.i(TAG, "store has no feature query " + type);
                return;
            }
            int before = out.size();
            int seen = readCursor(cursor, bounds, out);
            if (seen == 0) {
                closeCursor(cursor);
                cursor = queryStoreLoose(store, type);
                seen = readCursor(cursor, bounds, out);
            }
            if (out.size() != before) {
                Log.i(TAG, "store query added " + (out.size() - before));
            }
        } finally {
            closeCursor(cursor);
        }
    }

    private static boolean hasMethod(Object store, String name, String paramClass) {
        try {
            Class<?> param = Class.forName(paramClass);
            store.getClass().getMethod(name, param);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private Object queryStoreLoose(Object store, String type) throws Exception {
        if (type.contains("FeatureDataStore2") || hasMethod(store, "queryFeatures",
                "com.atakmap.map.layer.feature.FeatureDataStore2$FeatureQueryParameters")) {
            Class<?> paramsClass = Class.forName(
                    "com.atakmap.map.layer.feature.FeatureDataStore2$FeatureQueryParameters");
            Object params = paramsClass.getConstructor().newInstance();
            setField(params, "visibleOnly", Boolean.FALSE);
            setField(params, "limit", 400);
            Method query = store.getClass().getMethod("queryFeatures", paramsClass);
            return query.invoke(store, params);
        }
        return null;
    }

    private Object queryStore2(Object store, MapViewportHelper.Bounds bounds) throws Exception {
        Class<?> paramsClass = Class.forName(
                "com.atakmap.map.layer.feature.FeatureDataStore2$FeatureQueryParameters");
        Object params = paramsClass.getConstructor().newInstance();
        setField(params, "spatialFilter", viewportPolygon(bounds));
        setField(params, "visibleOnly", Boolean.FALSE);
        setField(params, "limit", 500);
        Method query = store.getClass().getMethod("queryFeatures", paramsClass);
        return query.invoke(store, params);
    }

    private Object queryStore1(Object store, MapViewportHelper.Bounds bounds) throws Exception {
        Class<?> paramsClass = Class.forName(
                "com.atakmap.map.layer.feature.FeatureDataStore$FeatureQueryParameters");
        Object params = paramsClass.getConstructor().newInstance();
        Class<?> filterClass = Class.forName(
                "com.atakmap.map.layer.feature.FeatureDataStore$FeatureQueryParameters$RegionSpatialFilter");
        Object filter = filterClass.getConstructor(GeoPoint.class, GeoPoint.class)
                .newInstance(new GeoPoint(bounds.north, bounds.west),
                        new GeoPoint(bounds.south, bounds.east));
        setField(params, "spatialFilter", filter);
        setField(params, "visibleOnly", Boolean.FALSE);
        setField(params, "limit", 500);
        Method query = store.getClass().getMethod("queryFeatures", paramsClass);
        return query.invoke(store, params);
    }

    private static Object viewportPolygon(MapViewportHelper.Bounds bounds) throws Exception {
        Class<?> lineClass = Class.forName("com.atakmap.map.layer.feature.geometry.LineString");
        Object ring = lineClass.getConstructor(int.class).newInstance(2);
        Method addPoint = lineClass.getMethod("addPoint", double.class, double.class);
        addPoint.invoke(ring, bounds.west, bounds.south);
        addPoint.invoke(ring, bounds.east, bounds.south);
        addPoint.invoke(ring, bounds.east, bounds.north);
        addPoint.invoke(ring, bounds.west, bounds.north);
        addPoint.invoke(ring, bounds.west, bounds.south);
        Class<?> polygonClass = Class.forName("com.atakmap.map.layer.feature.geometry.Polygon");
        Class<?> lineIface = Class.forName("com.atakmap.map.layer.feature.geometry.LineString");
        return polygonClass.getConstructor(lineIface).newInstance(ring);
    }

    private int readCursor(Object cursor, MapViewportHelper.Bounds bounds,
                           List<BuildingFootprint> out) throws Exception {
        if (cursor == null) {
            return 0;
        }
        Method move = cursorMethod(cursor, "moveToNext");
        Method get = cursorMethod(cursor, "get");
        int seen = 0;
        while (Boolean.TRUE.equals(move.invoke(cursor))) {
            seen++;
            fromFeature(get.invoke(cursor), bounds, out);
            if (seen >= 400) {
                break;
            }
        }
        return seen;
    }

    private static Method cursorMethod(Object cursor, String name) throws Exception {
        try {
            return cursor.getClass().getMethod(name);
        } catch (NoSuchMethodException missing) {
            for (Method method : cursor.getClass().getMethods()) {
                if (method.getParameterTypes().length == 0
                        && method.getReturnType() == boolean.class
                        && "moveToNext".equals(name)) {
                    return method;
                }
                if (method.getParameterTypes().length == 0
                        && method.getReturnType().getName().endsWith(".Feature")
                        && "get".equals(name)) {
                    return method;
                }
            }
            throw missing;
        }
    }

    private static void closeCursor(Object cursor) {
        if (cursor == null) {
            return;
        }
        try {
            cursor.getClass().getMethod("close").invoke(cursor);
        } catch (Throwable ignored) {
        }
    }

    private void fromFeature(Object feature, MapViewportHelper.Bounds bounds,
                             List<BuildingFootprint> out) {
        if (feature == null) {
            return;
        }
        try {
            Object geometry = feature.getClass().getMethod("getGeometry").invoke(feature);
            if (geometry == null) {
                return;
            }
            String geometryType = geometry.getClass().getName();
            if (geometryType.endsWith("GeometryCollection")) {
                Object children = geometry.getClass().getMethod("getGeometries").invoke(geometry);
                if (children instanceof Collection) {
                    for (Object child : (Collection<?>) children) {
                        addFeatureGeometry(feature, child, bounds, out);
                    }
                }
                return;
            }
            addFeatureGeometry(feature, geometry, bounds, out);
        } catch (Throwable t) {
            Log.w(TAG, "feature read failed: " + t.getMessage());
        }
    }

    private void addFeatureGeometry(Object feature, Object geometry,
                                    MapViewportHelper.Bounds bounds, List<BuildingFootprint> out) {
        if (feature == null || geometry == null
                || !geometry.getClass().getName().endsWith(".Polygon")) {
            return;
        }
        try {
            double height = number(feature.getClass().getMethod("getExtrude").invoke(feature));
            Object attributes = feature.getClass().getMethod("getAttributes").invoke(feature);
            if (!(height > 0.0)) {
                height = attributeHeight(attributes);
            }
            boolean tagged = height > 0.0 || featureLooksLikeBuilding(feature, attributes);
            if (!(height > 0.0)) {
                height = DEFAULT_BUILDING_M;
            }
            Object ring = geometry.getClass().getMethod("getExteriorRing").invoke(geometry);
            if (ring == null) {
                return;
            }
            int count = ((Number) ring.getClass().getMethod("getNumPoints").invoke(ring)).intValue();
            if (count < 3) {
                return;
            }
            Method getX = ring.getClass().getMethod("getX", int.class);
            Method getY = ring.getClass().getMethod("getY", int.class);
            double[] lat = new double[count];
            double[] lon = new double[count];
            for (int i = 0; i < count; i++) {
                lon[i] = ((Number) getX.invoke(ring, i)).doubleValue();
                lat[i] = ((Number) getY.invoke(ring, i)).doubleValue();
            }
            BuildingFootprint footprint = clip(new BuildingFootprint(lat, lon, height), bounds);
            if (footprint != null && (tagged || compactFootprint(footprint))) {
                out.add(footprint);
            }
        } catch (Throwable t) {
            Log.w(TAG, "building geometry failed: " + t.getMessage());
        }
    }

    private static BuildingFootprint fromPoints(GeoPoint[] points, double height,
                                                MapViewportHelper.Bounds bounds) {
        if (points == null || points.length < 3) {
            return null;
        }
        double[] lat = new double[points.length];
        double[] lon = new double[points.length];
        for (int i = 0; i < points.length; i++) {
            lat[i] = points[i].getLatitude();
            lon[i] = points[i].getLongitude();
        }
        return clip(new BuildingFootprint(lat, lon, height), bounds);
    }

    private static boolean compactFootprint(BuildingFootprint footprint) {
        double latM = (footprint.north - footprint.south) * 111320.0;
        double lonM = (footprint.east - footprint.west) * 111320.0
                * Math.max(0.2, Math.cos(Math.toRadians((footprint.south + footprint.north) / 2.0)));
        double span = Math.max(latM, lonM);
        return span >= 3.0 && span <= 450.0;
    }

    private static BuildingFootprint clip(BuildingFootprint footprint, MapViewportHelper.Bounds bounds) {
        if (footprint.north < bounds.south || footprint.south > bounds.north
                || footprint.east < bounds.west || footprint.west > bounds.east) {
            return null;
        }
        return footprint;
    }

    private static boolean looksLikeBuilding(MapItem item) {
        String type = item.getType() == null ? "" : item.getType().toLowerCase(Locale.US);
        String name = item.getMetaString("callsign", item.getMetaString("title", ""));
        String blob = (type + " " + name).toLowerCase(Locale.US);
        return blob.contains("building") || blob.contains("bldg") || blob.contains("建物");
    }

    private static boolean featureLooksLikeBuilding(Object feature, Object attributes) {
        try {
            Object nameObj = feature.getClass().getMethod("getName").invoke(feature);
            String name = nameObj == null ? "" : nameObj.toString().toLowerCase(Locale.US);
            if (name.contains("building") || name.contains("建物")) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return hasAttribute(attributes, "building")
                || hasAttribute(attributes, "building:levels")
                || hasAttribute(attributes, "height");
    }

    private static double buildingHeight(MapItem item) {
        double height = metaDouble(item, "height");
        if (!(height > 0.0)) {
            height = metaDouble(item, "buildingHeight");
        }
        if (!(height > 0.0)) {
            double levels = metaDouble(item, "building:levels");
            if (levels > 0.0) {
                height = levels * 3.0;
            }
        }
        return height;
    }

    private static double attributeHeight(Object attributes) {
        double height = attrDouble(attributes, "height");
        if (!(height > 0.0)) {
            height = attrDouble(attributes, "building:height");
        }
        if (!(height > 0.0)) {
            double levels = attrDouble(attributes, "building:levels");
            if (levels > 0.0) {
                height = levels * 3.0;
            }
        }
        return height;
    }

    private static double metaDouble(MapItem item, String key) {
        try {
            if (item.hasMetaValue(key)) {
                return item.getMetaDouble(key, Double.NaN);
            }
        } catch (Throwable ignored) {
        }
        return Double.NaN;
    }

    private static boolean hasAttribute(Object attributes, String key) {
        if (attributes == null) {
            return false;
        }
        try {
            Object result = attributes.getClass().getMethod("containsAttribute", String.class)
                    .invoke(attributes, key);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            return false;
        }
    }

    private static double attrDouble(Object attributes, String key) {
        if (!hasAttribute(attributes, key)) {
            return Double.NaN;
        }
        try {
            Method typeMethod = attributes.getClass().getMethod("getAttributeType", String.class);
            Class<?> type = (Class<?>) typeMethod.invoke(attributes, key);
            if (type == Double.class || type == double.class) {
                return number(attributes.getClass().getMethod("getDoubleAttribute", String.class)
                        .invoke(attributes, key));
            }
            if (type == Integer.class || type == int.class) {
                return number(attributes.getClass().getMethod("getIntAttribute", String.class)
                        .invoke(attributes, key));
            }
            Object text = attributes.getClass().getMethod("getStringAttribute", String.class)
                    .invoke(attributes, key);
            if (text == null) {
                return Double.NaN;
            }
            String cleaned = text.toString().replace("m", "").replace("M", "").trim();
            return Double.parseDouble(cleaned);
        } catch (Throwable t) {
            return Double.NaN;
        }
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getField(name);
        field.set(target, value);
    }

    private static double number(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : Double.NaN;
    }
}
