package com.jpustudent.app;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.view.MotionEvent;
import android.widget.ImageView;

/** Document photo ke liye pinch-zoom + drag (halka, koi library nahi). */
public class ZoomImageView extends ImageView {
    private final Matrix matrix = new Matrix();
    private final Matrix saved = new Matrix();
    private final PointF start = new PointF();
    private final PointF mid = new PointF();
    private float oldDist = 1f;
    private int mode = 0; // 0 none, 1 drag, 2 zoom
    private float scale = 1f;

    public ZoomImageView(Context c) {
        super(c);
        setScaleType(ScaleType.MATRIX);
        setAdjustViewBounds(true);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (changed && getDrawable() != null && scale == 1f) fit();
    }

    private void fit() {
        int vw = getWidth(), vh = getHeight();
        int dw = getDrawable().getIntrinsicWidth(), dh = getDrawable().getIntrinsicHeight();
        if (vw <= 0 || vh <= 0 || dw <= 0 || dh <= 0) return;
        float s = Math.min((float) vw / dw, (float) vh / dh);
        matrix.reset();
        matrix.postScale(s, s);
        matrix.postTranslate((vw - dw * s) / 2f, (vh - dh * s) / 2f);
        scale = s;
        setImageMatrix(matrix);
    }

    private float spacing(MotionEvent e) {
        float x = e.getX(0) - e.getX(1), y = e.getY(0) - e.getY(1);
        return (float) Math.sqrt(x * x + y * y);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                saved.set(matrix);
                start.set(e.getX(), e.getY());
                mode = 1;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                oldDist = spacing(e);
                if (oldDist > 10f) {
                    saved.set(matrix);
                    mid.set((e.getX(0) + e.getX(1)) / 2f, (e.getY(0) + e.getY(1)) / 2f);
                    mode = 2;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (mode == 1) {
                    matrix.set(saved);
                    matrix.postTranslate(e.getX() - start.x, e.getY() - start.y);
                } else if (mode == 2) {
                    float d = spacing(e);
                    if (d > 10f) {
                        float f = d / oldDist;
                        float ns = scale * f;
                        if (ns > 0.2f && ns < 8f) {
                            matrix.set(saved);
                            matrix.postScale(f, f, mid.x, mid.y);
                        }
                    }
                }
                setImageMatrix(matrix);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                float[] v = new float[9];
                matrix.getValues(v);
                scale = v[Matrix.MSCALE_X];
                mode = 0;
                break;
        }
        return true;
    }
}
