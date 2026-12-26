package jp.infinity.tak.plugin.weathersim;

import com.atakmap.android.maps.MapEventDispatcher;
import com.atakmap.android.maps.MapView;

final class MapViewCompat {
    private MapViewCompat() {}

    static MapEventDispatcher getMapEventDispatcher(MapView mapView) {
        try {
            for (java.lang.reflect.Method method : MapView.class.getMethods()) {
                if (!"getMapEventDispatcher".equals(method.getName())) {
                    continue;
                }
                if (MapEventDispatcher.class.isAssignableFrom(method.getReturnType())) {
                    return (MapEventDispatcher) method.invoke(mapView);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to resolve MapEventDispatcher", e);
        }
        throw new IllegalStateException("Unable to resolve MapEventDispatcher");
    }
}
