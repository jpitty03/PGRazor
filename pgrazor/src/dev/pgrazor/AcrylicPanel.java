package dev.pgrazor;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.LinearLayout;

/**
 * A rounded card floating over content of its own window. Android's window blur only reaches other
 * windows, so with Acrylic on the card blurs the {@link Backdrop} below it by itself. Without
 * Acrylic it is the ordinary solid surface card.
 */
final class AcrylicPanel extends LinearLayout {
    /** The last recorded frame of the content below the panels, kept on the GPU and shared by all of them. */
    @TargetApi(31)
    static final class Backdrop {
        private final RenderNode frame = new RenderNode("panel-backdrop");

        static Backdrop create() { return Build.VERSION.SDK_INT >= 31 ? new Backdrop() : null; }

        Canvas begin(int width, int height) {
            frame.setPosition(0, 0, width, height);
            return frame.beginRecording();
        }
        void end(Canvas target) {
            frame.endRecording();
            target.drawRenderNode(frame);
        }
    }

    /** The backdrop's own part under one panel, blurred. */
    @TargetApi(31)
    private static final class Blur {
        private final Backdrop backdrop;
        private final RenderNode node = new RenderNode("panel-blur");

        Blur(Backdrop backdrop, float radius) {
            this.backdrop = backdrop;
            node.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        }
        void draw(Canvas canvas, View panel) {
            node.setPosition(0, 0, panel.getWidth(), panel.getHeight());
            Canvas part = node.beginRecording();
            part.translate(-panel.getLeft(), -panel.getTop());
            part.drawRenderNode(backdrop.frame);
            node.endRecording();
            canvas.drawRenderNode(node);
        }
    }

    private static final int OPAQUE_ENOUGH = 0xf2000000;
    private final Blur blur;
    private final GradientDrawable card;

    /** {@code backdrop} must fill the panel's parent; null (before Android 12) uses a nearly solid card. */
    AcrylicPanel(Context context, Backdrop backdrop) {
        super(context);
        blur = backdrop == null ? null : new Blur(backdrop, Theme.dp(context, 18));
        card = Theme.shape(context, Theme.surface(), Theme.border(), Theme.RADIUS_SHEET);
        setWillNotDraw(false);
        setClickable(true); // touches between the controls must not reach the content below
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Theme.dp(context, Theme.RADIUS_SHEET));
            }
        });
        setClipToOutline(true);
    }

    @Override protected void onDraw(Canvas canvas) {
        boolean blurred = blur != null && Theme.translucent() && canvas.isHardwareAccelerated();
        if (blurred) blur.draw(canvas, this);
        card.setColor(blurred ? Theme.surface() : Theme.surface() | OPAQUE_ENOUGH);
        card.setBounds(0, 0, getWidth(), getHeight());
        card.draw(canvas);
    }
}
