package dev.pgrazor;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Keep the original control and its listener, with a separate help target over its end. */
final class OptionHelp {
    private OptionHelp() {}

    static void attach(TextView control, String title, String details) {
        Context context = control.getContext();
        LinearLayout parent = (LinearLayout) control.getParent();
        int index = parent.indexOfChild(control);
        FrameLayout box = new FrameLayout(context);
        int size = Theme.dp(context, 44);
        parent.removeViewAt(index);
        parent.addView(box, index, control.getLayoutParams());
        control.setPaddingRelative(control.getPaddingStart(), control.getPaddingTop(),
                Math.max(size, control.getPaddingEnd()), control.getPaddingBottom());
        control.setMinHeight(Math.max(size, control.getMinHeight()));
        box.addView(control, new FrameLayout.LayoutParams(-1, -2));

        View info = new View(context) {
            private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                float unit = getResources().getDisplayMetrics().density;
                canvas.save();
                canvas.translate(getWidth()/2f, getHeight()/2f);
                canvas.scale(unit, unit);
                ink.setColor(Theme.accent());
                ink.setStyle(Paint.Style.STROKE);
                ink.setStrokeWidth(1.5f);
                ink.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawCircle(0, 0, 8, ink);
                canvas.drawLine(0, 0, 0, 4, ink);
                ink.setStyle(Paint.Style.FILL);
                canvas.drawCircle(0, -3.5f, 1.1f, ink);
                canvas.restore();
            }
        };
        info.setContentDescription("Help with " + title);
        info.setFocusable(true);
        info.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()),
                null, Theme.shape(context, 0xffffffff, 0, 22)));
        box.addView(info, new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END));
        info.setOnClickListener(v -> {
            AlertDialog help = new AlertDialog.Builder(context).setTitle(title)
                .setMessage(details).setPositiveButton("Got it", null).show();
            Theme.chrome(help);
            Theme.card(help);
        });
    }
}
