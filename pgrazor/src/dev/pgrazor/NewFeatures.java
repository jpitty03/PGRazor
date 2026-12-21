package dev.pgrazor;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;
import android.widget.TextView;

/**
 * The settings rows of the newest release's new features. Each gets a small "NEW" chip after its
 * label, and so do the collapsible card and the home category that hold it, so a user can see at a
 * glance where the update added something. Replace {@link #LABELS} with the new features' row labels
 * at each release.
 */
final class NewFeatures {
    private NewFeatures() {}

    /** Settings and dialog labels, without their changing values. */
    static final String[] LABELS = {
        "Accounts", "Import PTC accounts (CSV)", "Set up new accounts",
        "Multi-account", "Auto-Raid", "Auto Gym", "Unassigned accounts",
        "World map", "Pokémon storage list", "Auto-off timer", "Highest ball", "Hide the 3D world",
        "Research", "Auto-claim Special research", "Auto-claim Timed research",
        "Auto-claim weekly, pass and other tasks", "Complete tasks automatically",
        "Evolve a new catch, then transfer", "Shiny Sniper", "LivePokeMap area", "Last 7 days"
    };
    /** What the chip adds to a label's text: a no-break space and the placeholder the chip draws over. */
    static final String MARK = " ￼";

    static boolean matches(CharSequence text) {
        if (text == null) return false;
        String s = plain(text.toString());
        for (String label : LABELS) if (s.equals(label) || s.startsWith(label + ":") || s.startsWith(label + " · ")) return true;
        return false;
    }
    /** The label alone: without the chip and without the explanation under it. */
    static String plain(String text) {
        if (text == null) return "";
        int hint = text.indexOf(Hint.MARK);
        return (hint < 0 ? text : text.substring(0, hint)).replace(MARK, "");
    }
    static boolean marked(CharSequence text) { return text != null && text.toString().contains(MARK); }

    /** Dialog rows outside the settings panel and controls that refresh their own text. */
    static CharSequence label(String text) {
        return matches(text) ? withChip(text) : text;
    }
    static void setLabel(TextView view, String text) {
        if (text.equals(plain(view.getText().toString()))) return;
        if (view.getTag(SettingsUi.TAG_HINT) != null) SettingsUi.setLabel(view, text);
        else view.setText(label(text));
    }

    /** The text with the chip after it. */
    static SpannableStringBuilder withChip(CharSequence text) {
        SpannableStringBuilder b = new SpannableStringBuilder(text);
        int at = b.length();
        b.append(MARK);
        b.setSpan(new Chip(), at + 1, at + 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    /** A small rounded "NEW" chip in the panel's accent colours, centred on the text line. */
    static final class Chip extends ReplacementSpan {
        private static final String WORD = "NEW";
        private final Paint chip = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Paint label(Paint base) {
            Paint p = new Paint(base); p.setTextSize(base.getTextSize() * 0.6f); p.setTypeface(Theme.medium());
            p.setLetterSpacing(0.08f); p.setFakeBoldText(true); return p;
        }
        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            Paint p = label(paint);
            return Math.round(p.measureText(WORD) + p.getTextSize() * 1.2f);
        }
        @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            Paint p = label(paint);
            float w = p.measureText(WORD) + p.getTextSize() * 1.2f, h = p.getTextSize() * 1.55f;
            Paint.FontMetrics m = paint.getFontMetrics();
            float mid = y + (m.ascent + m.descent) / 2f;
            RectF r = new RectF(x, mid - h / 2f, x + w, mid + h / 2f);
            chip.setColor((Theme.accent() & 0x00ffffff) | 0x33000000);
            c.drawRoundRect(r, h / 2f, h / 2f, chip);
            p.setColor(Theme.accent()); p.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics lm = p.getFontMetrics();
            c.drawText(WORD, r.centerX(), mid - (lm.ascent + lm.descent) / 2f, p);
        }
    }
}
