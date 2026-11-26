package com.mwdl.bot;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/** 显示截图并让用户拖一个矩形框，返回原图像素坐标。 */
public class CropView extends View {
    private Bitmap bmp;
    private float scale = 1f, ox = 0f, oy = 0f;
    private float sx = -1, sy = -1, ex = -1, ey = -1;
    private final Paint paint = new Paint();

    public CropView(Context c) {
        super(c);
    }

    public CropView(Context c, AttributeSet a) {
        super(c, a);
    }

    void setBitmap(Bitmap b) {
        bmp = b;
        sx = sy = ex = ey = -1;
        invalidate();
    }

    private void compute() {
        if (bmp == null) return;
        scale = Math.min(getWidth() / (float) bmp.getWidth(), getHeight() / (float) bmp.getHeight());
        ox = (getWidth() - bmp.getWidth() * scale) / 2f;
        oy = (getHeight() - bmp.getHeight() * scale) / 2f;
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        c.drawColor(Color.BLACK);
        if (bmp == null) return;
        compute();
        c.drawBitmap(bmp, ox, oy, null);
        if (sx >= 0 && ex >= 0) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(Color.YELLOW);
            paint.setStrokeWidth(3f);
            c.drawRect(Math.min(sx, ex), Math.min(sy, ey), Math.max(sx, ex), Math.max(sy, ey), paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bmp == null) return true;
        compute();
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            sx = ex = e.getX();
            sy = ey = e.getY();
            invalidate();
        } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
            ex = e.getX();
            ey = e.getY();
            invalidate();
        }
        return true;
    }

    int[] cropRect() {
        int[] r = {0, 0, 0, 0};
        if (bmp == null) return r;
        compute();
        float x1 = Math.min(sx, ex), x2 = Math.max(sx, ex);
        float y1 = Math.min(sy, ey), y2 = Math.max(sy, ey);
        r[0] = clamp((int) ((x1 - ox) / scale), 0, bmp.getWidth() - 1);
        r[1] = clamp((int) ((y1 - oy) / scale), 0, bmp.getHeight() - 1);
        r[2] = clamp((int) ((x2 - ox) / scale), 0, bmp.getWidth());
        r[3] = clamp((int) ((y2 - oy) / scale), 0, bmp.getHeight());
        if (r[2] <= r[0]) r[2] = Math.min(bmp.getWidth(), r[0] + 1);
        if (r[3] <= r[1]) r[3] = Math.min(bmp.getHeight(), r[1] + 1);
        return r;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
