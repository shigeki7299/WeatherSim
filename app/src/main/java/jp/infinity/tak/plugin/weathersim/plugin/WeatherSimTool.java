package jp.infinity.tak.plugin.weathersim.plugin;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;

import com.atak.plugins.impl.AbstractPluginTool;
import com.atakmap.coremap.log.Log;

import gov.tak.api.util.Disposable;

import jp.infinity.tak.plugin.weathersim.R;
import jp.infinity.tak.plugin.weathersim.WeatherSimDropDown;

public class WeatherSimTool extends AbstractPluginTool implements Disposable {

    private static final String TAG = "WeatherSimTool";

    public WeatherSimTool(Context context) {
        super(context,
                context.getString(R.string.app_name),
                context.getString(R.string.app_desc),
                menuIcon(context.getResources(), R.drawable.ic_launcher),
                WeatherSimDropDown.SHOW);
    }

    @Override
    public void dispose() {
    }

    /**
     * Nav buttons rasterize an ordinary drawable and paint it with SRC_ATOP.
     * This launcher image is fully opaque, so that tint turns the whole button
     * into a solid square and the artwork never appears.
     */
    private static Drawable menuIcon(Resources resources, int resId) {
        Bitmap bitmap = decode(resources, resId);
        return new LayerDrawable(new Drawable[] {
                new UntintedIcon(bitmap),
                new UntintedIcon(bitmap)
        }) {
            @Override
            public void setColorFilter(ColorFilter colorFilter) {
            }

            @Override
            public void setTintList(ColorStateList tint) {
            }
        };
    }

    private static Bitmap decode(Resources resources, int resId) {
        try {
            Drawable drawable = resources.getDrawable(resId, null);
            if (drawable instanceof BitmapDrawable) {
                Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
                if (bitmap != null) {
                    return bitmap;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "menu icon drawable failed: " + e.getMessage());
        }
        Bitmap bitmap = BitmapFactory.decodeResource(resources, resId);
        if (bitmap == null) {
            Log.w(TAG, "menu icon decode failed: " + resId);
        }
        return bitmap;
    }

    private static final class UntintedIcon extends Drawable {
        private final Bitmap bitmap;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        UntintedIcon(Bitmap bitmap) {
            this.bitmap = bitmap;
        }

        @Override
        public void draw(Canvas canvas) {
            if (bitmap == null) {
                return;
            }
            canvas.drawBitmap(bitmap, null, getBounds(), paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return bitmap == null ? -1 : bitmap.getWidth();
        }

        @Override
        public int getIntrinsicHeight() {
            return bitmap == null ? -1 : bitmap.getHeight();
        }

        @Override
        public Drawable mutate() {
            return this;
        }
    }
}
