package com.winlator.games;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** Original arcade skyline for the game shelf and navigation drawer. */
public final class DeskSkyline extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path sun = new Path();
    private final Path line = new Path();
    private LinearGradient sky, disc, shade;
    private RadialGradient glow;
    private float w, h, cx, cy, radius, horizon;

    public DeskSkyline(Context context, AttributeSet attrs) {
        super(context, attrs);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        w = width; h = height;
        if (w == 0 || h == 0) return;
        cx = w * .78f; cy = h * .42f; horizon = h * .77f;
        radius = Math.min(h * .32f, w * .17f);
        sky = new LinearGradient(0, 0, w, h, 0xff0a1022, 0xff32204c, Shader.TileMode.CLAMP);
        glow = new RadialGradient(cx, cy, radius * 2.3f, 0x9adb397c, 0x00db397c, Shader.TileMode.CLAMP);
        disc = new LinearGradient(0, cy-radius, 0, cy+radius, 0xffffc477, 0xffff408e, Shader.TileMode.CLAMP);
        shade = new LinearGradient(0, 0, w*.70f, 0, 0xff0b1021, 0x000b1021, Shader.TileMode.CLAMP);
        sun.reset(); sun.addCircle(cx, cy, radius, Path.Direction.CW);
    }

    private void color(int argb) { paint.setShader(null); paint.setColor(argb); }
    private void fill(Canvas c, Shader shader) {
        color(0xffffffff); paint.setShader(shader); c.drawRect(0, 0, w, h, paint);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (sky == null) return;
        fill(c, sky); fill(c, glow);
        c.save(); c.clipPath(sun);
        fill(c, disc);
        color(0xff5a2f52);
        for (int i = 0; i < 6; i++) {
            float y = cy + radius*(.02f+i*.16f);
            c.drawRect(cx-radius, y, cx+radius, y + radius*(.02f+i*.009f), paint);
        }
        c.restore();

        float unit = Math.min(w/58f, h/21f);
        for (int i = 0; i < 32; i++) {
            float x = w - i*unit*2.3f;
            float top = horizon - unit*(2 + (i*17 % 13)*.56f);
            float width = unit*(1.25f + (i%4)*.18f);
            color(i%3 == 0 ? 0xff20213e : 0xff151a34);
            c.drawRect(x-width, top, x, horizon, paint);
            if (i%4 == 1) c.drawRect(x-width*.62f, top-unit*1.6f, x-width*.52f, top, paint);
            color(i%3 == 0 ? 0xffb45591 : 0xff446b88);
            c.drawRect(x-width, top, x, top+unit*.10f, paint);
            for (int row = 0; top+unit*(row+.85f) < horizon; row++) {
                if ((row+i)%3 == 0) continue;
                float y = top+unit*(row+.65f);
                c.drawRect(x-width*.8f, y, x-width*.60f, y+unit*.17f, paint);
            }
        }
        color(0xff0b172b); c.drawRect(0,horizon,w,h,paint);
        color(0xff305367); paint.setStrokeWidth(Math.max(1f,h/200));
        for (int i = -4; i <= 11; i++) c.drawLine(cx, horizon-unit, w*i/6f, h+unit, paint);
        for (float fraction : GRID_ROWS) c.drawLine(0, horizon+(h-horizon)*fraction, w, horizon+(h-horizon)*fraction, paint);
        color(0xff3b9d9e); c.drawLine(0,horizon,w,horizon,paint);
        fill(c, shade);
        color(0xff65f5d0); line.reset();
        line.moveTo(w-h*.25f, h); line.lineTo(w-h*.22f, h-h*.027f);
        line.lineTo(w, h-h*.027f); line.lineTo(w,h); line.close(); c.drawPath(line,paint);
    }

    private static final float[] GRID_ROWS = {.1f, .31f, .63f};
}
