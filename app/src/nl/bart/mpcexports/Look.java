package nl.bart.mpcexports;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.TextView;

/** Colours and shapes: a dark hardware body, rubber pads, and one warm accent. */
final class Look {
    static final int PAD = 0xFF2B2926, PAD_DARK = 0xFF45413B, EDGE = 0xFF3A3733, SCREEN = 0xFF0E0D0C,
            TEXT = 0xFFF1ECE3, DIM = 0xFFA9A196, ACCENT = 0xFFFF7A2F, SCREEN_TEXT = 0xFFFFB27A;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable panel(Context c, int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radius));
        d.setStroke(dp(c, 1), EDGE);
        return d;
    }

    static Drawable pressable(Context c, int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x66FF7A2F), panel(c, color, radius), null);
    }

    static TextView text(Context c, float sp, int color, Typeface face) {
        TextView t = new TextView(c);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        return t;
    }
}
