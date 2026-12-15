package br.com.orla.browser;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import androidx.core.graphics.PathParser;

/** Stroke icons share a 24-unit grid and scale with their touch targets. */
final class Glyph extends Drawable {
    static final String BACK = "M20 12H4 M11 5L4 12L11 19";
    static final String NEXT = "M4 12H20 M13 5L20 12L13 19";
    static final String REFRESH = "M20 10A8.2 8.2 0 1 0 19 17 M20 4V10H14";
    static final String CLOSE = "M6 6L18 18M6 18L18 6";
    static final String PLUS = "M5 12H19M12 5V19";
    static final String MORE = "M12 5v.1 M12 12v.1 M12 19v.1";
    static final String SLIDERS = "M4 7H7M11 7H20 M4 17H13M17 17H20 M7 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0 M13 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0";
    static final String SEARCH = "M17 10.5a6.75 6.75 0 1 0 -13.5 0a6.75 6.75 0 1 0 13.5 0M15.5 15.5L21 21";
    static final String STAR = "M12 2.6L14.9 8.7L21.7 9.7L16.8 14.4L18 21L12 17.8L6 21L7.2 14.4L2.3 9.7L9.1 8.7Z";
    static final String ADDON = "M4 4H9a3 3 0 0 1 6 0H20V10a3 3 0 0 1 0 6V21H14a3 3 0 0 0 -6 0H4V15a3 3 0 0 0 0 -6Z";
    static final String DESKTOP = "M3 4H21V16H3Z M12 16V20M8 20H16";
    static final String MOON = "M20.7 15A9 9 0 0 1 9 3.3A9 9 0 1 0 20.7 15Z";
    static final String CODE = "M7 7L2 12L7 17 M17 7L22 12L17 17 M14 4L10 20";
    static final String SHARE = "M7 12a2.3 2.3 0 1 0 -4.6 0a2.3 2.3 0 1 0 4.6 0M21 5a2.3 2.3 0 1 0 -4.6 0a2.3 2.3 0 1 0 4.6 0M21 19a2.3 2.3 0 1 0 -4.6 0a2.3 2.3 0 1 0 4.6 0M7 11L16.4 6M7 13L16.4 18";
    static final String CLOCK = "M21 12a9 9 0 1 0 -18 0a9 9 0 1 0 18 0M12 6V12L16 14";
    static final String LOCK = "M5 10H19V21H5Z M8 10V7a4 4 0 1 1 8 0V10M12 14V17";
    static final String WARN = "M12 3L22 21H2Z M12 10V14 M12 17V17.1";
    static final String TABS = "M4 4H20V20H4Z M9 9H15V15H9Z";
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path;

    Glyph(String shape, int color) {
        path = PathParser.createPathFromPathData(shape);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(MORE.equals(shape) ? 3.8f : 1.9f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }
    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        canvas.save();
        canvas.translate(b.left, b.top);
        canvas.scale(b.width()/24f, b.height()/24f);
        canvas.drawPath(path, paint);
        canvas.restore();
    }
    @Override public void setAlpha(int a) { paint.setAlpha(a); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
