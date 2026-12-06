package app.wifianalyzer.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import app.wifianalyzer.R;

/** Health score ring on the home screen. */
public class ScoreRing extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float d;
    private int score = -1;
    private String caption = "";

    public ScoreRing(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
    }

    private float shown;

    public void set(int s, String c) {
        if (s >= 0 && s != score) {
            android.animation.ValueAnimator v = android.animation.ValueAnimator.ofFloat(0, s);
            v.setDuration(700);
            v.setInterpolator(new android.view.animation.DecelerateInterpolator());
            v.addUpdateListener(x -> { shown = (Float) x.getAnimatedValue(); invalidate(); });
            v.start();
        }
        score = s;
        caption = c;
        setContentDescription(s < 0 ? c : s + app.wifianalyzer.data.Lang.fw(getContext(), "，") + c);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        Context x = getContext();
        float cx = getWidth() / 2f, r = 62 * d, cy = r + 12 * d;
        box.set(cx - r, cy - r, cx + r, cy + r);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(12 * d);
        p.setColor(x.getColor(R.color.surface2));
        c.drawArc(box, 0, 360, false, p);
        int color = x.getColor(score >= 80 ? R.color.good : score >= 55 ? R.color.warn : score >= 0 ? R.color.bad : R.color.accent);
        p.setColor(color);
        if (score >= 0) c.drawArc(box, -90, 3.6f * Math.min(shown, score), false, p);
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(x.getColor(R.color.text));
        p.setTextSize(44 * d);
        c.drawText(score < 0 ? "--" : String.valueOf(Math.round(Math.min(shown, score))), cx, cy + 15 * d, p);
        p.setTextSize(14 * d);
        p.setColor(color);
        c.drawText(caption, cx, cy + r + 28 * d, p);
    }
}
