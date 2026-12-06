package app.workouttimer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

final class TabIcon extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int type;

    TabIcon(Context context, int type, int color) {
        super(context);
        this.type = type;
        paint.setColor(color);
        paint.setStrokeWidth(1.7f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setTint(int color) {
        paint.setColor(color);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        canvas.scale(getWidth() / 24f, getHeight() / 24f);
        switch (type) {
            case 0 -> {
                canvas.drawLine(3, 10, 3, 14, paint);
                canvas.drawRoundRect(6, 7, 9, 17, 1, 1, paint);
                canvas.drawLine(9, 12, 15, 12, paint);
                canvas.drawRoundRect(15, 7, 18, 17, 1, 1, paint);
                canvas.drawLine(21, 10, 21, 14, paint);
            }
            case 1 -> {
                canvas.drawRoundRect(5, 4, 19, 21, 2, 2, paint);
                canvas.drawRoundRect(9, 2.5f, 15, 6, 1.2f, 1.2f, paint);
                canvas.drawLine(9, 10, 15, 10, paint);
                canvas.drawLine(9, 14, 15, 14, paint);
                canvas.drawLine(9, 18, 12, 18, paint);
            }
            case 2 -> {
                canvas.drawCircle(12, 12, 8, paint);
                lines(canvas, 12, 7, 12, 12, 15, 14);
            }
            case 3 -> {
                lines(canvas, 12, 3, 12, 14);
                lines(canvas, 8, 10, 12, 14, 16, 10);
                lines(canvas, 4, 15, 4, 20, 20, 20, 20, 15);
            }
        }
        canvas.restore();
    }

    private void lines(Canvas canvas, float... points) {
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        canvas.drawPath(path, paint);
    }
}
