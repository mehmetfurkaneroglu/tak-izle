package tr.tabletfilm;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** A plain progress line: the part watched, on a dim track. Draws nothing at all while empty and without a track. */
final class Line extends View {
    private final Paint paint = new Paint();
    private float part;
    private int track;

    Line(Context context) {
        super(context);
    }

    void set(float part, int track) {
        this.part = part;
        this.track = part > 0 && track == 0 ? 0x80000000 : track;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        paint.setColor(track);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        paint.setColor(0xFFF4F4F2);
        canvas.drawRect(0, 0, getWidth() * part, getHeight(), paint);
    }
}
