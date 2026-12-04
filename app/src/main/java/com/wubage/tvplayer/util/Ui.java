package com.wubage.tvplayer.util;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.wubage.tvplayer.R;

public final class Ui {
    private Ui() {}

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static void toast(Context c, String msg) {
        Toast t = Toast.makeText(c, msg, Toast.LENGTH_SHORT);
        t.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, dp(c, 48));
        t.show();
    }

    public static String time(long ms) {
        if (ms < 0) return "--:--";
        long s = (ms + 500) / 1000;
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, sec);
        return String.format("%02d:%02d", m, sec);
    }

    public static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double k = bytes / 1024.0;
        if (k < 1024) return String.format("%.0f KB", k);
        double m = k / 1024.0;
        if (m < 1024) return String.format("%.1f MB", m);
        return String.format("%.2f GB", m / 1024.0);
    }

    public static View inflate(Context c, int layout, ViewGroup parent) {
        return LayoutInflater.from(c).inflate(layout, parent, false);
    }

    /** 在容器中追加一个小徽章（如 "简中" "SRT" "assrt"）。 */
    public static void addBadge(Context c, LinearLayout container, String text, boolean accent) {
        if (text == null || text.isEmpty()) return;
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextColor(Color.WHITE);
        tv.setBackground(c.getResources().getDrawable(accent ? R.drawable.bg_badge_accent : R.drawable.bg_badge));
        int ph = dp(c, 6), pv = dp(c, 2);
        tv.setPadding(ph, pv, ph, pv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(c, 6);
        container.addView(tv, lp);
    }

    public static String ext(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase();
    }

    public static String baseName(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? name : name.substring(0, i);
    }
}
