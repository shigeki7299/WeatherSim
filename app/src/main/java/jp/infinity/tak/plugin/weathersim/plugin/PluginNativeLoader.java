package jp.infinity.tak.plugin.weathersim.plugin;

import java.io.File;

import android.content.Context;

/** Loads native libraries from this plugin package when they exist. */
public class PluginNativeLoader {

    private static String nativeDir;

    private PluginNativeLoader() {}

    public static synchronized void init(Context context) {
        if (nativeDir != null) {
            return;
        }
        try {
            nativeDir = context.getPackageManager()
                    .getApplicationInfo(context.getPackageName(), 0).nativeLibraryDir;
        } catch (Exception e) {
            throw new IllegalArgumentException("Unable to resolve nativeLibraryDir", e);
        }
    }

    public static void loadLibrary(String name) {
        if (nativeDir == null) {
            throw new IllegalArgumentException("NativeLoader not initialized");
        }
        String lib = nativeDir + File.separator + System.mapLibraryName(name);
        if (new File(lib).exists()) {
            System.load(lib);
        }
    }
}
