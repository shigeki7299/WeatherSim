package jp.infinity.tak.plugin.weathersim;

import com.atakmap.map.MapRenderer;
import com.atakmap.map.layer.Layer;
import com.atakmap.map.layer.opengl.GLLayer3;
import com.atakmap.map.opengl.GLMapView;

/** Plugin GL layer that does not extend the host GLAbstractLayer2. */
abstract class PluginGLLayer2 implements GLLayer3, Layer.OnLayerVisibleChangedListener {
    protected final MapRenderer renderContext;
    protected final Layer subject;
    protected final int renderPass;
    protected boolean visible;
    protected boolean initialized;

    PluginGLLayer2(MapRenderer surface, Layer subject, int renderPass) {
        this.renderContext = surface;
        this.subject = subject;
        this.renderPass = renderPass;
    }

    protected abstract void drawImpl(GLMapView view, int renderPass);

    protected void init() {
    }

    @Override
    public final void draw(GLMapView view) {
        draw(view, renderPass);
    }

    @Override
    public void draw(GLMapView view, int renderPass) {
        if (visible && (renderPass & this.renderPass) != 0) {
            drawImpl(view, renderPass);
        }
    }

    @Override
    public void release() {
        initialized = false;
    }

    @Override
    public Layer getSubject() {
        return subject;
    }

    @Override
    public int getRenderPass() {
        return renderPass;
    }

    @Override
    public void start() {
        this.visible = subject.isVisible();
        subject.addOnLayerVisibleChangedListener(this);
        if (!initialized) {
            init();
            initialized = true;
        }
    }

    @Override
    public void stop() {
        subject.removeOnLayerVisibleChangedListener(this);
    }

    @Override
    public void onLayerVisibleChanged(Layer layer) {
        this.visible = layer.isVisible();
        invalidate();
    }

    protected final void runOnGLThread(Runnable runnable) {
        renderContext.queueEvent(runnable);
    }

    protected final void invalidate() {
        renderContext.requestRefresh();
    }
}
