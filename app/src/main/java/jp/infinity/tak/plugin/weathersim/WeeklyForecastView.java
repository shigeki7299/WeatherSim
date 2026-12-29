package jp.infinity.tak.plugin.weathersim;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Table of the weekly forecast: date, sky, high/low temperature and rain chance. */
public final class WeeklyForecastView extends View {
    public interface OnDayClick {
        void onDayClick(long dayMillis);
    }

    private static final int HEADER_BG = 0xFFE3EAF4;
    private static final int DATE_BG = 0xFFEEF2FA;
    private static final int LABEL_BG = 0xFFE8E8E8;
    private static final int CELL_BG = 0xFFFFFFFF;
    private static final int SELECTED_BG = 0xFFFFF6D8;
    private static final int LINE = 0xFFD3DAE5;
    private static final int TEXT = 0xFF333333;
    private static final int RED = 0xFFE53935;
    private static final int BLUE = 0xFF1E6FD9;
    private static final int SUN = 0xFFF57C00;
    private static final int CLOUD = 0xFFB8BEC6;
    private static final int CLOUD_LIGHT = 0xFFE4E7EB;
    private static final int CLOUD_EDGE = 0xFF9AA1AA;
    private static final int UMBRELLA = 0xFF2F6FE0;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final Calendar cal = Calendar.getInstance();
    private final float density;
    private final boolean japanese;
    private final SimpleDateFormat fetchedFormat;
    private final SimpleDateFormat dayFormat;
    private final SimpleDateFormat weekdayFormat;

    private WeeklyForecast forecast;
    private boolean failed;
    private long selectedDay = -1L;
    private String shownPlace = "";
    private OnDayClick onDayClick;
    private float downX;
    private float downY;

    public WeeklyForecastView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        Locale locale = context.getResources().getConfiguration().locale;
        if (locale == null) {
            locale = Locale.getDefault();
        }
        japanese = "ja".equals(locale.getLanguage());
        fetchedFormat = new SimpleDateFormat(context.getString(R.string.weekly_fetched_pattern), locale);
        dayFormat = new SimpleDateFormat(context.getString(R.string.weekly_day_pattern), locale);
        weekdayFormat = new SimpleDateFormat(context.getString(R.string.weekly_weekday_pattern), locale);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        text.setTextAlign(Paint.Align.CENTER);
    }

    public void setOnDayClick(OnDayClick listener) {
        onDayClick = listener;
    }

    public void show(WeeklyForecast next, boolean nextFailed, long timeMillis) {
        cal.setTimeInMillis(timeMillis);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long day = cal.getTimeInMillis();
        String place = next == null || next.place == null ? "" : next.place;
        if (next == forecast && nextFailed == failed && day == selectedDay && place.equals(shownPlace)) {
            return;
        }
        forecast = next;
        failed = nextFailed;
        selectedDay = day;
        shownPlace = place;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, Math.round(dp(162)));
    }

    private float dp(float value) {
        return value * density;
    }

    private float labelWidth() {
        return Math.max(dp(34), getWidth() * 0.11f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float header = dp(22);
        float top = header + dp(3);
        float dateH = dp(29);
        float skyH = dp(42);
        float tempH = dp(32);
        float rainH = h - top - dateH - skyH - tempH;
        float label = labelWidth();
        int count = forecast == null ? 7 : forecast.days.length;
        float colW = (w - label) / count;

        box(canvas, 0, 0, w, header, HEADER_BG);
        Context ctx = getContext();
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(TEXT);
        text.setTextSize(dp(13));
        String title = ctx.getString(R.string.weekly_title);
        float titleW = text.measureText(title);
        canvas.drawText(title, dp(6), baseline(header / 2f), text);
        float used = dp(6) + titleW;
        if (shownPlace.length() > 0) {
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(dp(12));
            text.setColor(0xFF1E4F8A);
            float placeMax = Math.max(dp(40), w * 0.34f);
            fit(shownPlace, placeMax, dp(12));
            canvas.drawText(shownPlace, used + dp(8), baseline(header / 2f), text);
            used += dp(8) + text.measureText(shownPlace);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setColor(TEXT);
        }

        String status;
        if (forecast != null) {
            status = fetchedFormat.format(new Date(forecast.fetchedMillis));
        } else {
            status = ctx.getString(failed ? R.string.weekly_failed : R.string.weekly_loading);
        }
        text.setTypeface(Typeface.DEFAULT);
        text.setTextAlign(Paint.Align.RIGHT);
        fit(status, w - used - dp(16), dp(11));
        canvas.drawText(status, w - dp(6), baseline(header / 2f), text);
        text.setTextAlign(Paint.Align.CENTER);

        float yDate = top;
        float ySky = yDate + dateH;
        float yTemp = ySky + skyH;
        float yRain = yTemp + tempH;

        labelCell(canvas, label, yDate, dateH, ctx.getString(R.string.weekly_date));
        labelCell(canvas, label, ySky, skyH, ctx.getString(R.string.weekly_weather));
        labelCell(canvas, label, yTemp, tempH, ctx.getString(R.string.weekly_temp));
        labelCell(canvas, label, yRain, rainH, ctx.getString(R.string.weekly_rain));

        for (int i = 0; i < count; i++) {
            float x = label + i * colW;
            float cx = x + colW / 2f;
            WeeklyForecast.Day day = forecast == null ? null : forecast.days[i];
            boolean selected = day != null && day.dayMillis == selectedDay;
            int bg = selected ? SELECTED_BG : CELL_BG;
            box(canvas, x, yDate, x + colW, ySky, selected ? 0xFFFFEDB0 : DATE_BG);
            box(canvas, x, ySky, x + colW, yTemp, bg);
            box(canvas, x, yTemp, x + colW, yRain, bg);
            box(canvas, x, yRain, x + colW, h, bg);
            if (day == null) {
                cellText(canvas, "–", cx, ySky + skyH / 2f, colW, dp(11), 0xFF999999);
                continue;
            }
            Date date = new Date(day.dayMillis);
            cal.setTimeInMillis(day.dayMillis);
            int dow = cal.get(Calendar.DAY_OF_WEEK);
            int dowColor = TEXT;
            if (dow == Calendar.SUNDAY || (japanese && isJapaneseHoliday(cal))) {
                dowColor = RED;
            } else if (dow == Calendar.SATURDAY) {
                dowColor = BLUE;
            }
            cellText(canvas, dayFormat.format(date), cx, yDate + dateH * 0.3f, colW, dp(11), TEXT);
            cellText(canvas, weekdayFormat.format(date), cx, yDate + dateH * 0.72f, colW, dp(11), dowColor);

            float icon = Math.min(dp(24), colW * 0.78f);
            drawIcon(canvas, day.sky, cx, ySky + dp(15), icon);
            cellText(canvas, ctx.getString(skyLabel(day.sky)), cx, ySky + skyH - dp(8), colW, dp(10), TEXT);

            cellText(canvas, String.valueOf(day.highC), cx, yTemp + tempH * 0.3f, colW, dp(12), RED);
            cellText(canvas, String.valueOf(day.lowC), cx, yTemp + tempH * 0.72f, colW, dp(12), BLUE);
            cellText(canvas, String.valueOf(day.rainChance), cx, yRain + rainH / 2f, colW, dp(12), TEXT);
        }

        stroke.setColor(LINE);
        stroke.setStrokeWidth(Math.max(1f, dp(0.8f)));
        canvas.drawRect(0.5f, top, w - 0.5f, h - 0.5f, stroke);
        canvas.drawLine(0, ySky, w, ySky, stroke);
        canvas.drawLine(0, yTemp, w, yTemp, stroke);
        canvas.drawLine(0, yRain, w, yRain, stroke);
        for (int i = 0; i < count; i++) {
            float x = label + i * colW;
            canvas.drawLine(x, top, x, h, stroke);
        }
    }

    private void box(Canvas canvas, float l, float t, float r, float b, int color) {
        fill.setColor(color);
        canvas.drawRect(l, t, r, b, fill);
    }

    private void labelCell(Canvas canvas, float width, float y, float height, String value) {
        box(canvas, 0, y, width, y + height, LABEL_BG);
        String[] lines = value.split("\n");
        float size = dp(10);
        text.setTextSize(size);
        for (String line : lines) {
            float measured = text.measureText(line);
            if (measured > width - dp(4)) {
                size = Math.min(size, text.getTextSize() * (width - dp(4)) / measured);
            }
        }
        text.setTextSize(size);
        text.setColor(TEXT);
        float lineH = size * 1.1f;
        if (lineH * lines.length > height - dp(2)) {
            lineH = (height - dp(2)) / lines.length;
            text.setTextSize(Math.min(size, lineH / 1.05f));
        }
        float first = y + height / 2f - lineH * (lines.length - 1) / 2f;
        for (int i = 0; i < lines.length; i++) {
            canvas.drawText(lines[i], width / 2f, baseline(first + i * lineH), text);
        }
    }

    private void cellText(Canvas canvas, String value, float cx, float cy, float width,
                          float size, int color) {
        fit(value, width - dp(3), size);
        text.setColor(color);
        canvas.drawText(value, cx, baseline(cy), text);
    }

    private void fit(String value, float width, float size) {
        text.setTextSize(size);
        float measured = text.measureText(value);
        if (measured > width && width > 0) {
            text.setTextSize(size * width / measured);
        }
    }

    private float baseline(float cy) {
        Paint.FontMetrics fm = text.getFontMetrics();
        return cy - (fm.ascent + fm.descent) / 2f;
    }

    private void drawIcon(Canvas canvas, WeeklyForecast.Sky sky, float cx, float cy, float s) {
        switch (sky) {
            case CLEAR:
                sun(canvas, cx, cy, s * 0.42f);
                break;
            case CLEAR_CLOUD:
                cloud(canvas, cx + s * 0.2f, cy + s * 0.08f, s * 0.62f, CLOUD_LIGHT);
                sun(canvas, cx - s * 0.16f, cy - s * 0.04f, s * 0.34f);
                break;
            case CLOUD_CLEAR:
                sun(canvas, cx + s * 0.2f, cy - s * 0.14f, s * 0.28f);
                cloud(canvas, cx - s * 0.08f, cy + s * 0.08f, s * 0.78f, CLOUD);
                break;
            case CLOUDY:
                cloud(canvas, cx, cy, s * 0.95f, CLOUD);
                break;
            case CLEAR_RAIN:
                sun(canvas, cx - s * 0.14f, cy - s * 0.08f, s * 0.34f);
                umbrella(canvas, cx + s * 0.24f, cy + s * 0.12f, s * 0.5f);
                break;
            case CLOUD_RAIN:
                cloud(canvas, cx - s * 0.1f, cy - s * 0.06f, s * 0.8f, CLOUD);
                umbrella(canvas, cx + s * 0.26f, cy + s * 0.14f, s * 0.5f);
                break;
            case RAIN:
                umbrella(canvas, cx, cy, s * 0.9f);
                break;
            case CLEAR_SNOW:
                sun(canvas, cx - s * 0.14f, cy - s * 0.08f, s * 0.34f);
                snow(canvas, cx + s * 0.24f, cy + s * 0.16f, s * 0.22f);
                break;
            case CLOUD_SNOW:
                cloud(canvas, cx - s * 0.1f, cy - s * 0.06f, s * 0.8f, CLOUD);
                snow(canvas, cx + s * 0.26f, cy + s * 0.18f, s * 0.22f);
                break;
            case SNOW:
                cloud(canvas, cx, cy - s * 0.14f, s * 0.85f, CLOUD);
                snow(canvas, cx - s * 0.16f, cy + s * 0.28f, s * 0.12f);
                snow(canvas, cx + s * 0.16f, cy + s * 0.28f, s * 0.12f);
                break;
            case STORM:
                cloud(canvas, cx, cy - s * 0.12f, s * 0.9f, 0xFF8E959E);
                path.reset();
                path.moveTo(cx + s * 0.06f, cy - s * 0.02f);
                path.lineTo(cx - s * 0.14f, cy + s * 0.22f);
                path.lineTo(cx, cy + s * 0.22f);
                path.lineTo(cx - s * 0.08f, cy + s * 0.46f);
                path.lineTo(cx + s * 0.16f, cy + s * 0.14f);
                path.lineTo(cx + s * 0.02f, cy + s * 0.14f);
                path.close();
                fill.setColor(0xFFFFC107);
                canvas.drawPath(path, fill);
                break;
            case FOG:
            default:
                cloud(canvas, cx, cy - s * 0.12f, s * 0.8f, CLOUD_LIGHT);
                stroke.setColor(CLOUD_EDGE);
                stroke.setStrokeWidth(s * 0.07f);
                canvas.drawLine(cx - s * 0.4f, cy + s * 0.2f, cx + s * 0.4f, cy + s * 0.2f, stroke);
                canvas.drawLine(cx - s * 0.28f, cy + s * 0.36f, cx + s * 0.28f, cy + s * 0.36f, stroke);
                break;
        }
    }

    private void sun(Canvas canvas, float cx, float cy, float r) {
        stroke.setColor(SUN);
        stroke.setStrokeWidth(r * 0.2f);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 4 * i;
            float cos = (float) Math.cos(a);
            float sin = (float) Math.sin(a);
            canvas.drawLine(cx + cos * r * 0.72f, cy + sin * r * 0.72f,
                    cx + cos * r, cy + sin * r, stroke);
        }
        fill.setColor(SUN);
        canvas.drawCircle(cx, cy, r * 0.62f, fill);
        stroke.setColor(0xFFFFFFFF);
        stroke.setStrokeWidth(r * 0.12f);
        canvas.drawCircle(cx, cy, r * 0.42f, stroke);
    }

    private void cloud(Canvas canvas, float cx, float cy, float s, int color) {
        path.reset();
        path.addCircle(cx - s * 0.22f, cy + s * 0.06f, s * 0.18f, Path.Direction.CW);
        path.addCircle(cx - s * 0.02f, cy - s * 0.06f, s * 0.24f, Path.Direction.CW);
        path.addCircle(cx + s * 0.24f, cy + s * 0.06f, s * 0.18f, Path.Direction.CW);
        rect.set(cx - s * 0.22f, cy - s * 0.02f, cx + s * 0.24f, cy + s * 0.24f);
        path.addRect(rect, Path.Direction.CW);
        stroke.setColor(CLOUD_EDGE);
        stroke.setStrokeWidth(s * 0.06f);
        canvas.drawPath(path, stroke);
        fill.setColor(color);
        canvas.drawPath(path, fill);
    }

    private void umbrella(Canvas canvas, float cx, float cy, float s) {
        float r = s * 0.46f;
        float rim = cy;
        stroke.setColor(0xFF3A4A66);
        stroke.setStrokeWidth(s * 0.08f);
        path.reset();
        path.moveTo(cx, rim);
        path.lineTo(cx, cy + s * 0.36f);
        path.quadTo(cx, cy + s * 0.5f, cx - s * 0.14f, cy + s * 0.42f);
        canvas.drawPath(path, stroke);
        rect.set(cx - r, rim - r, cx + r, rim + r);
        fill.setColor(UMBRELLA);
        canvas.drawArc(rect, 180f, 180f, true, fill);
    }

    private void snow(Canvas canvas, float cx, float cy, float r) {
        stroke.setColor(0xFF4FA3E0);
        stroke.setStrokeWidth(r * 0.28f);
        for (int i = 0; i < 3; i++) {
            double a = Math.PI / 3 * i;
            float dx = (float) Math.cos(a) * r;
            float dy = (float) Math.sin(a) * r;
            canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, stroke);
        }
    }

    private static int skyLabel(WeeklyForecast.Sky sky) {
        switch (sky) {
            case CLEAR: return R.string.sky_clear;
            case CLEAR_CLOUD: return R.string.sky_clear_cloud;
            case CLOUD_CLEAR: return R.string.sky_cloud_clear;
            case CLEAR_RAIN: return R.string.sky_clear_rain;
            case CLOUD_RAIN: return R.string.sky_cloud_rain;
            case RAIN: return R.string.sky_rain;
            case CLEAR_SNOW: return R.string.sky_clear_snow;
            case CLOUD_SNOW: return R.string.sky_cloud_snow;
            case SNOW: return R.string.sky_snow;
            case STORM: return R.string.sky_storm;
            case FOG: return R.string.sky_fog;
            case CLOUDY:
            default: return R.string.sky_cloudy;
        }
    }

    private static boolean isJapaneseHoliday(Calendar c) {
        if (isFixedHoliday(c)) {
            return true;
        }
        Calendar prev = (Calendar) c.clone();
        prev.add(Calendar.DAY_OF_MONTH, -1);
        while (isFixedHoliday(prev)) {
            if (prev.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
                return true;
            }
            prev.add(Calendar.DAY_OF_MONTH, -1);
        }
        prev = (Calendar) c.clone();
        prev.add(Calendar.DAY_OF_MONTH, -1);
        Calendar next = (Calendar) c.clone();
        next.add(Calendar.DAY_OF_MONTH, 1);
        return c.get(Calendar.DAY_OF_WEEK) != Calendar.SUNDAY
                && isFixedHoliday(prev) && isFixedHoliday(next);
    }

    private static boolean isFixedHoliday(Calendar c) {
        int year = c.get(Calendar.YEAR);
        int month = c.get(Calendar.MONTH) + 1;
        int day = c.get(Calendar.DAY_OF_MONTH);
        boolean monday = c.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY;
        int nth = (day - 1) / 7 + 1;
        int offset = year - 1980;
        switch (month) {
            case 1: return day == 1 || (monday && nth == 2);
            case 2: return day == 11 || day == 23;
            case 3: return day == (int) (20.8431 + 0.242194 * offset - offset / 4);
            case 4: return day == 29;
            case 5: return day >= 3 && day <= 5;
            case 7: return monday && nth == 3;
            case 8: return day == 11;
            case 9: return (monday && nth == 3) || day == (int) (23.2488 + 0.242194 * offset - offset / 4);
            case 10: return monday && nth == 2;
            case 11: return day == 3 || day == 23;
            default: return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (forecast == null || onDayClick == null) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (Math.abs(event.getX() - downX) < dp(10) && Math.abs(event.getY() - downY) < dp(10)) {
                    float label = labelWidth();
                    if (event.getX() >= label && event.getY() > dp(25)) {
                        int count = forecast.days.length;
                        int index = (int) ((event.getX() - label) / ((getWidth() - label) / count));
                        if (index >= 0 && index < count) {
                            performClick();
                            onDayClick.onDayClick(forecast.days[index].dayMillis);
                        }
                    }
                }
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
