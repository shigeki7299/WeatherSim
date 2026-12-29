package jp.infinity.tak.plugin.weathersim;

import android.opengl.GLES20;
import android.util.Pair;

import com.atakmap.android.maps.MapView;
import com.atakmap.map.MapRenderer;
import com.atakmap.map.layer.Layer;
import com.atakmap.map.layer.opengl.GLLayer2;
import com.atakmap.map.layer.opengl.GLLayerFactory;
import com.atakmap.map.layer.opengl.GLLayerSpi2;
import com.atakmap.map.opengl.GLMapView;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.util.concurrent.CopyOnWriteArrayList;

/** Wind arrows drawn in screen space so the shafts and heads stay sharp. */
final class WindArrowLayer extends PluginMapLayer {
    interface ChangedListener {
        void onArrowsChanged(WindArrowLayer layer);
    }

    private static volatile boolean spiRegistered;

    static final GLLayerSpi2 GL_SPI = new GLLayerSpi2() {
        @Override
        public int getPriority() {
            return 2;
        }

        @Override
        public GLLayer2 create(Pair<MapRenderer, Layer> object) {
            if (!(object.second instanceof WindArrowLayer)) {
                return null;
            }
            return new GlRenderer(object.first, (WindArrowLayer) object.second);
        }
    };

    private final MapView mapView;
    private final CopyOnWriteArrayList<ChangedListener> listeners = new CopyOnWriteArrayList<>();
    private double[] arrows = new double[0];
    private boolean installed;

    static void registerGl() {
        if (!spiRegistered) {
            synchronized (WindArrowLayer.class) {
                if (!spiRegistered) {
                    GLLayerFactory.register(GL_SPI);
                    spiRegistered = true;
                }
            }
        }
    }

    WindArrowLayer(MapView mapView) {
        super("SkyCast Wind");
        this.mapView = mapView;
        registerGl();
    }

    void install() {
        if (installed || mapView == null) {
            return;
        }
        mapView.addLayer(MapView.RenderStack.MAP_SURFACE_OVERLAYS, this);
        setVisible(true);
        installed = true;
    }

    void uninstall() {
        if (installed && mapView != null) {
            mapView.removeLayer(MapView.RenderStack.MAP_SURFACE_OVERLAYS, this);
            installed = false;
        }
        clear();
    }

    synchronized void setArrows(double[] next) {
        arrows = next != null ? next : new double[0];
        dispatch();
    }

    synchronized void clear() {
        arrows = new double[0];
        dispatch();
    }

    synchronized double[] arrows() {
        return arrows;
    }

    void addListener(ChangedListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    void removeListener(ChangedListener listener) {
        listeners.remove(listener);
    }

    private void dispatch() {
        for (ChangedListener listener : listeners) {
            listener.onArrowsChanged(this);
        }
    }

    private static final class GlRenderer extends PluginGLLayer2 implements ChangedListener {
        private final WindArrowLayer subject;
        private Frame frame;

        GlRenderer(MapRenderer surface, WindArrowLayer subject) {
            super(surface, subject, GLMapView.RENDER_PASS_SURFACE);
            this.subject = subject;
            this.visible = subject.isVisible();
        }

        @Override
        protected void init() {
            frame = new Frame();
            subject.addListener(this);
            onArrowsChanged(subject);
        }

        @Override
        protected void drawImpl(GLMapView view, int renderPass) {
            if ((renderPass & GLMapView.RENDER_PASS_SURFACE) == 0 || frame == null) {
                return;
            }
            frame.draw(view, subject.arrows());
        }

        @Override
        public void release() {
            subject.removeListener(this);
            if (frame != null) {
                frame.release();
                frame = null;
            }
            super.release();
        }

        @Override
        public void onArrowsChanged(WindArrowLayer layer) {
            invalidate();
        }
    }

    private static final class Frame {
        private static final String VERT =
                "uniform vec2 uScreen;"
                        + "attribute vec2 aPosition;"
                        + "void main() {"
                        + "  gl_Position = vec4(aPosition.x / uScreen.x * 2.0 - 1.0,"
                        + "      aPosition.y / uScreen.y * 2.0 - 1.0, 0.0, 1.0);"
                        + "}";
        private static final String FRAG =
                "precision mediump float;"
                        + "uniform vec4 uColor;"
                        + "void main() {"
                        + "  gl_FragColor = uColor;"
                        + "}";
        private static final float SHAFT_HALF = 2.4f;
        private static final float HEAD_MIN = 11f;

        private int program;
        private int aPosition;
        private int uScreen;
        private int uColor;
        private DoubleBuffer geo = emptyDoubles(16);
        private FloatBuffer screen = emptyFloats(16);
        private FloatBuffer mesh = emptyFloats(64);

        void draw(GLMapView view, double[] arrows) {
            if (arrows == null || arrows.length < 4 || !ensureProgram()) {
                return;
            }
            int count = arrows.length / 4;
            ensureGeo(count * 4);
            ensureScreen(count * 4);
            geo.clear();
            for (int i = 0; i < count * 4; i++) {
                geo.put(arrows[i]);
            }
            geo.flip();
            screen.clear();
            view.forward(geo, screen);
            screen.rewind();

            ensureMesh(count * 18);
            mesh.clear();
            int vertices = 0;
            for (int i = 0; i < count; i++) {
                float tailX = screen.get();
                float tailY = screen.get();
                float tipX = screen.get();
                float tipY = screen.get();
                vertices += appendArrow(tailX, tailY, tipX, tipY);
            }
            if (vertices == 0) {
                return;
            }
            mesh.flip();

            int[] viewport = new int[4];
            GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0);
            float screenW = Math.max(1, viewport[2]);
            float screenH = Math.max(1, viewport[3]);
            int[] previous = new int[1];
            GLES20.glGetIntegerv(GLES20.GL_CURRENT_PROGRAM, previous, 0);
            boolean blend = GLES20.glIsEnabled(GLES20.GL_BLEND);
            GLES20.glUseProgram(program);
            GLES20.glUniform2f(uScreen, screenW, screenH);
            GLES20.glUniform4f(uColor, 0x12 / 255f, 0x32 / 255f, 0x4A / 255f, 0xF0 / 255f);
            mesh.position(0);
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, mesh);
            GLES20.glEnableVertexAttribArray(aPosition);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertices);
            GLES20.glDisableVertexAttribArray(aPosition);
            if (!blend) {
                GLES20.glDisable(GLES20.GL_BLEND);
            }
            GLES20.glUseProgram(previous[0]);
        }

        private int appendArrow(float tailX, float tailY, float tipX, float tipY) {
            float dx = tipX - tailX;
            float dy = tipY - tailY;
            float len = (float) Math.hypot(dx, dy);
            if (len < 8f) {
                return 0;
            }
            float ux = dx / len;
            float uy = dy / len;
            float headLen = Math.max(HEAD_MIN, len * 0.34f);
            float headHalf = headLen * 0.48f;
            float baseX = tipX - ux * headLen;
            float baseY = tipY - uy * headLen;
            float px = -uy;
            float py = ux;
            putQuad(
                    tailX + px * SHAFT_HALF, tailY + py * SHAFT_HALF,
                    tailX - px * SHAFT_HALF, tailY - py * SHAFT_HALF,
                    baseX - px * SHAFT_HALF, baseY - py * SHAFT_HALF,
                    baseX + px * SHAFT_HALF, baseY + py * SHAFT_HALF);
            putTriangle(tipX, tipY,
                    baseX + px * headHalf, baseY + py * headHalf,
                    baseX - px * headHalf, baseY - py * headHalf);
            return 9;
        }

        private void putQuad(float x0, float y0, float x1, float y1,
                             float x2, float y2, float x3, float y3) {
            putTriangle(x0, y0, x1, y1, x2, y2);
            putTriangle(x0, y0, x2, y2, x3, y3);
        }

        private void putTriangle(float x0, float y0, float x1, float y1, float x2, float y2) {
            mesh.put(x0).put(y0).put(x1).put(y1).put(x2).put(y2);
        }

        void release() {
            if (program != 0) {
                GLES20.glDeleteProgram(program);
                program = 0;
            }
        }

        private boolean ensureProgram() {
            if (program != 0) {
                return true;
            }
            int vs = compile(GLES20.GL_VERTEX_SHADER, VERT);
            int fs = compile(GLES20.GL_FRAGMENT_SHADER, FRAG);
            if (vs == 0 || fs == 0) {
                return false;
            }
            int prog = GLES20.glCreateProgram();
            GLES20.glAttachShader(prog, vs);
            GLES20.glAttachShader(prog, fs);
            GLES20.glLinkProgram(prog);
            GLES20.glDeleteShader(vs);
            GLES20.glDeleteShader(fs);
            int[] linked = new int[1];
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linked, 0);
            if (linked[0] == 0) {
                GLES20.glDeleteProgram(prog);
                return false;
            }
            program = prog;
            aPosition = GLES20.glGetAttribLocation(program, "aPosition");
            uScreen = GLES20.glGetUniformLocation(program, "uScreen");
            uColor = GLES20.glGetUniformLocation(program, "uColor");
            return true;
        }

        private void ensureGeo(int doubles) {
            if (geo.capacity() < doubles) {
                geo = emptyDoubles(doubles);
            }
        }

        private void ensureScreen(int floats) {
            if (screen.capacity() < floats) {
                screen = emptyFloats(floats);
            }
        }

        private void ensureMesh(int floats) {
            if (mesh.capacity() < floats) {
                mesh = emptyFloats(floats);
            }
        }

        private static DoubleBuffer emptyDoubles(int count) {
            return ByteBuffer.allocateDirect(count * 8).order(ByteOrder.nativeOrder()).asDoubleBuffer();
        }

        private static FloatBuffer emptyFloats(int count) {
            return ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }

        private static int compile(int type, String source) {
            int shader = GLES20.glCreateShader(type);
            GLES20.glShaderSource(shader, source);
            GLES20.glCompileShader(shader);
            int[] compiled = new int[1];
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0);
            if (compiled[0] == 0) {
                GLES20.glDeleteShader(shader);
                return 0;
            }
            return shader;
        }
    }
}
