package jp.infinity.tak.plugin.weathersim;

import com.atakmap.map.layer.Layer;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Plugin layer that does not extend the host AbstractLayer. */
class PluginMapLayer implements Layer {
    private final String name;
    private boolean visible = true;
    private final Set<OnLayerVisibleChangedListener> listeners = Collections
            .newSetFromMap(new IdentityHashMap<OnLayerVisibleChangedListener, Boolean>());

    PluginMapLayer(String name) {
        this.name = name;
    }

    @Override
    public synchronized void setVisible(boolean visible) {
        if (this.visible == visible) {
            return;
        }
        this.visible = visible;
        for (OnLayerVisibleChangedListener listener : listeners) {
            listener.onLayerVisibleChanged(this);
        }
    }

    @Override
    public synchronized boolean isVisible() {
        return visible;
    }

    @Override
    public synchronized void addOnLayerVisibleChangedListener(OnLayerVisibleChangedListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    @Override
    public synchronized void removeOnLayerVisibleChangedListener(OnLayerVisibleChangedListener listener) {
        listeners.remove(listener);
    }

    @Override
    public String getName() {
        return name;
    }
}
