package com.jpustudent.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Redesign theme: deep blue + white, saaf cards, badi spacing. */
public class Ui {
    public static final int NAVY = Color.parseColor("#0A2472");
    public static final int BLUE = Color.parseColor("#0B3FA8");
    public static final int BLUE2 = Color.parseColor("#1559D6");
    public static final int BG = Color.parseColor("#F3F6FD");
    public static final int INK = Color.parseColor("#0D1B3E");
    public static final int MUT = Color.parseColor("#5B6B8C");
    public static final int LINE = Color.parseColor("#E2E9F7");
    public static final int SOFT = Color.parseColor("#E7EEFC");
    public static final int GREEN = Color.parseColor("#22A35A");
    public static final int GREEN_BG = Color.parseColor("#E7F6EC");
    public static final int WARN = Color.parseColor("#D97706");
    public static final int WARN_BG = Color.parseColor("#FFF4E0");
    public static final int RED = Color.parseColor("#DC2626");
    public static final int RED_BG = Color.parseColor("#FEE2E2");

    public static int dp(Context c, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    public static GradientDrawable round(int color, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, (int) radiusDp));
        return d;
    }

    public static GradientDrawable roundStroke(int color, int stroke, float radiusDp, Context c) {
        GradientDrawable d = round(color, radiusDp, c);
        d.setStroke(Math.max(1, dp(c, 1)), stroke);
        return d;
    }

    public static GradientDrawable gradient(Context c, float radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{NAVY, BLUE2});
        d.setCornerRadius(dp(c, (int) radiusDp));
        return d;
    }

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static TextView text(Context c, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s == null ? "" : s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.12f);
        return t;
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = col(c);
        l.setBackground(roundStroke(Color.WHITE, LINE, 20, c));
        l.setElevation(dp(c, 2));
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 6), 0, dp(c, 6));
        l.setLayoutParams(lp);
        return l;
    }

    public static TextView iconBox(Context c, String emoji, int bg, int sizeDp) {
        TextView t = text(c, emoji, 24, INK, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(bg, 16, c));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp));
        lp.setMargins(0, 0, dp(c, 14), 0);
        t.setLayoutParams(lp);
        return t;
    }

    public static TextView chevron(Context c, boolean dark) {
        TextView t = text(c, "›", 20, dark ? Color.WHITE : BLUE, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(dark ? Color.parseColor("#3355B8") : Color.parseColor("#EEF3FD"), 16, c));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 32), dp(c, 32)));
        return t;
    }

    public static TextView pill(Context c, String s, int bg, int fg) {
        TextView t = text(c, s, 12, fg, true);
        t.setBackground(round(bg, 20, c));
        t.setPadding(dp(c, 12), dp(c, 4), dp(c, 12), dp(c, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 10), 0, 0);
        t.setLayoutParams(lp);
        return t;
    }

    public static Button button(Context c, String s, boolean primary) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? Color.WHITE : BLUE);
        b.setBackground(primary ? round(BLUE, 14, c) : roundStroke(Color.WHITE, BLUE, 14, c));
        b.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 6), 0, dp(c, 6));
        b.setLayoutParams(lp);
        return b;
    }

    public static EditText input(Context c, String hint, String value) {
        EditText e = new EditText(c);
        e.setHint(hint);
        if (value != null) e.setText(value);
        e.setTextSize(15);
        e.setTextColor(INK);
        e.setHintTextColor(MUT);
        e.setBackground(roundStroke(Color.WHITE, LINE, 14, c));
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 4), 0, dp(c, 12));
        e.setLayoutParams(lp);
        e.setSingleLine(false);
        return e;
    }

    public static TextView label(Context c, String s) {
        TextView t = text(c, s, 13, MUT, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 6), 0, 0);
        t.setLayoutParams(lp);
        return t;
    }

    public static TextView banner(Context c, String s, int bg, int fg) {
        TextView t = text(c, s, 14, fg, false);
        t.setBackground(roundStroke(bg, LINE, 16, c));
        int p = dp(c, 13);
        t.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 6), 0, dp(c, 6));
        t.setLayoutParams(lp);
        return t;
    }

    public static View spacer(Context c, int hDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, hDp)));
        return v;
    }

    public static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }
}
