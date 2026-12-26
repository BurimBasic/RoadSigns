package io.github.burimbasic.roadsigns;
import android.content.Context;
import android.graphics.*;
import android.view.View;

final class SignView extends View {
    static final int MIN_SIZE_PX = 36;
    static final int MAX_SIZE_PX = 165;
    static final int DEFAULT_SIZE_PX = 80;

    static int clampSize(int size) {
        return Math.max(MIN_SIZE_PX, Math.min(MAX_SIZE_PX, size));
    }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int limit;
    SignView(Context context) { super(context); }
    void showLimit(int value) { limit = value; invalidate(); }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (limit == 0) return;
        float x = getWidth()/2f, y = getHeight()/2f, r = Math.min(x,y)-1;
        if (r <= 0) return;
        p.setColor(Color.WHITE); c.drawCircle(x,y,r,p);
        p.setColor(0xffc51a20); c.drawCircle(x,y,r*.96f,p);
        p.setColor(Color.WHITE); c.drawCircle(x,y,r*.76f,p);
        p.setColor(0xff161616); p.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER); p.setTextSize(r*(limit>=100?.83f:1.04f));
        c.drawText(Integer.toString(limit),x,y-(p.ascent()+p.descent())/2,p);
    }
}
