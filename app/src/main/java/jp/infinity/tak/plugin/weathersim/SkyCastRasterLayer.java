package jp.infinity.tak.plugin.weathersim;

import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Pair;

import com.atakmap.android.maps.MapView;
import com.atakmap.coremap.maps.coords.GeoPoint;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Georeferenced bitmap drawn on the ATAK map surface. */
final class SkyCastRasterLayer extends PluginMapLayer {
    interface ChangedListener {
        void onRasterChanged(SkyCastRasterLayer layer);
    }

    private static final ConcurrentHashMap<String, SkyCastRasterLayer> BY_NAME = new ConcurrentHashMap<>();
    private static volatile boolean spiRegistered;

    static final GLLayerSpi2 GL_SPI = new GLLayerSpi2() {
        @Override
        public int getPriority() {
            return 2;
        }

        @Override
        public GLLayer2 create(Pair<MapRenderer, Layer> object) {
            SkyCastRasterLayer subject = resolve(object.second);
            if (subject == null) {
                return null;
            }
            return new GlRenderer(object.first, subject);
        }
    };

    private final MapView mapView;
    private final CopyOnWriteArrayList<ChangedListener> listeners = new CopyOnWriteArrayList<>();
    private GeoPoint upperLeft;
    private GeoPoint upperRight;
    private GeoPoint lowerRight;
    private GeoPoint lowerLeft;
    private int[] argb;
    private int width;
    private int height;
    private boolean installed;

    static void registerGl() {
        if (!spiRegistered) {
            synchronized (SkyCastRasterLayer.class) {
                if (!spiRegistered) {
                    GLLayerFactory.register(GL_SPI);
                    spiRegistered = true;
                }
            }
        }
    }

    static SkyCastRasterLayer resolve(Layer layer) {
        if (layer instanceof SkyCastRasterLayer) {
            return (SkyCastRasterLayer) layer;
        }
        if (layer == null || layer.getName() == null) {
            return null;
        }
        return BY_NAME.get(layer.getName());
    }

    SkyCastRasterLayer(MapView mapView, String name) {
        super(name);
        this.mapView = mapView;
        BY_NAME.put(name, this);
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
        BY_NAME.remove(getName(), this);
        clear();
    }

    synchronized void setRaster(MapViewportHelper.Bounds bounds, int[] pixels, int width, int height) {
        if (bounds == null || !bounds.isValid() || pixels == null || pixels.length < width * height) {
            clear();
            return;
        }
        this.upperLeft = new GeoPoint(bounds.north, bounds.west);
        this.upperRight = new GeoPoint(bounds.north, bounds.east);
        this.lowerRight = new GeoPoint(bounds.south, bounds.east);
        this.lowerLeft = new GeoPoint(bounds.south, bounds.west);
        this.argb = pixels;
        this.width = width;
        this.height = height;
        dispatch();
    }

    synchronized void clear() {
        argb = null;
        width = 0;
        height = 0;
        dispatch();
    }

    synchronized GeoPoint[] corners() {
        return new GeoPoint[] { upperLeft, upperRight, lowerRight, lowerLeft };
    }

    synchronized int[] pixels() {
        return argb;
    }

    synchronized int rasterWidth() {
        return width;
    }

    synchronized int rasterHeight() {
        return height;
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
            listener.onRasterChanged(this);
        }
    }

    private static final class GlRenderer extends PluginGLLayer2 implements ChangedListener {
        private final SkyCastRasterLayer subject;
        private Frame frame;

        GlRenderer(MapRenderer surface, SkyCastRasterLayer subject) {
            super(surface, subject, GLMapView.RENDER_PASS_SURFACE);
            this.subject = subject;
            this.visible = subject.isVisible();
        }

        @Override
        protected void init() {
            frame = new Frame();
            subject.addListener(this);
            onRasterChanged(subject);
        }

        @Override
        protected void drawImpl(GLMapView view, int renderPass) {
            if ((renderPass & GLMapView.RENDER_PASS_SURFACE) == 0 || frame == null || !frame.ready) {
                return;
            }
            view.forward(frame.points, frame.vertices);
            frame.draw();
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
        public void onRasterChanged(SkyCastRasterLayer layer) {
            final GeoPoint[] corners = subject.corners();
            final int[] pixels = subject.pixels();
            final int width = subject.rasterWidth();
            final int height = subject.rasterHeight();
            if (pixels == null || width <= 0 || height <= 0
                    || corners[0] == null || corners[1] == null
                    || corners[2] == null || corners[3] == null) {
                runOnGLThread(() -> {
                    if (frame != null) {
                        frame.ready = false;
                    }
                    invalidate();
                });
                return;
            }
            final Bitmap bitmap;
            try {
                bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
                bitmap.setPremultiplied(false);
            } catch (Throwable ignored) {
                return;
            }
            final GeoPoint ul = new GeoPoint(corners[0]);
            final GeoPoint ur = new GeoPoint(corners[1]);
            final GeoPoint lr = new GeoPoint(corners[2]);
            final GeoPoint ll = new GeoPoint(corners[3]);
            runOnGLThread(() -> {
                try {
                    if (frame != null) {
                        frame.update(bitmap, ul, ur, lr, ll);
                    }
                    invalidate();
                } finally {
                    bitmap.recycle();
                }
            });
        }

        private static final class Frame {
            private static final String VERT =
                    "uniform vec2 uScreen;"
                            + "attribute vec2 aPosition;"
                            + "attribute vec2 aTexCoord;"
                            + "varying vec2 vTexCoord;"
                            + "void main() {"
                            + "  gl_Position = vec4(aPosition.x / uScreen.x * 2.0 - 1.0,"
                            + "      aPosition.y / uScreen.y * 2.0 - 1.0, 0.0, 1.0);"
                            + "  vTexCoord = aTexCoord;"
                            + "}";
            private static final String FRAG =
                    "precision mediump float;"
                            + "uniform sampler2D uTexture;"
                            + "varying vec2 vTexCoord;"
                            + "void main() {"
                            + "  gl_FragColor = texture2D(uTexture, vTexCoord);"
                            + "}";

            boolean ready;
            final DoubleBuffer points = ByteBuffer.allocateDirect(8 * 2 * 4)
                    .order(ByteOrder.nativeOrder()).asDoubleBuffer();
            final FloatBuffer vertices = ByteBuffer.allocateDirect(4 * 2 * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            final FloatBuffer tex = ByteBuffer.allocateDirect(4 * 2 * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            private int textureId;
            private int program;
            private int aPosition;
            private int aTexCoord;
            private int uScreen;
            private int uTexture;

            void update(Bitmap bitmap, GeoPoint ul, GeoPoint ur, GeoPoint lr, GeoPoint ll) {
                if (textureId == 0) {
                    int[] ids = new int[1];
                    GLES20.glGenTextures(1, ids, 0);
                    textureId = ids[0];
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                } else {
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
                }
                boolean premultiplied = bitmap.isPremultiplied();
                bitmap.setPremultiplied(false);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
                bitmap.setPremultiplied(premultiplied);
                tex.clear();
                tex.put(0f).put(0f).put(1f).put(0f).put(1f).put(1f).put(0f).put(1f);
                tex.flip();
                points.clear();
                points.put(ul.getLongitude()).put(ul.getLatitude());
                points.put(ur.getLongitude()).put(ur.getLatitude());
                points.put(lr.getLongitude()).put(lr.getLatitude());
                points.put(ll.getLongitude()).put(ll.getLatitude());
                points.flip();
                ready = textureId != 0;
            }

            void draw() {
                if (!ready || !ensureProgram()) {
                    return;
                }
                int[] viewport = new int[4];
                GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0);
                float screenW = Math.max(1, viewport[2]);
                float screenH = Math.max(1, viewport[3]);
                int[] previous = new int[1];
                GLES20.glGetIntegerv(GLES20.GL_CURRENT_PROGRAM, previous, 0);
                boolean blend = GLES20.glIsEnabled(GLES20.GL_BLEND);
                GLES20.glUseProgram(program);
                GLES20.glUniform2f(uScreen, screenW, screenH);
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
                GLES20.glUniform1i(uTexture, 0);
                vertices.position(0);
                GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, vertices);
                GLES20.glEnableVertexAttribArray(aPosition);
                tex.position(0);
                GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, tex);
                GLES20.glEnableVertexAttribArray(aTexCoord);
                GLES20.glEnable(GLES20.GL_BLEND);
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                        GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, 4);
                GLES20.glDisableVertexAttribArray(aPosition);
                GLES20.glDisableVertexAttribArray(aTexCoord);
                if (!blend) {
                    GLES20.glDisable(GLES20.GL_BLEND);
                }
                GLES20.glUseProgram(previous[0]);
            }

            void release() {
                if (textureId != 0) {
                    GLES20.glDeleteTextures(1, new int[] { textureId }, 0);
                    textureId = 0;
                }
                if (program != 0) {
                    GLES20.glDeleteProgram(program);
                    program = 0;
                }
                ready = false;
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
                aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord");
                uScreen = GLES20.glGetUniformLocation(program, "uScreen");
                uTexture = GLES20.glGetUniformLocation(program, "uTexture");
                return true;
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
}
