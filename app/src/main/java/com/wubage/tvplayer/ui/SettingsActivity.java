package com.wubage.tvplayer.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import com.wubage.tvplayer.App;
import com.wubage.tvplayer.R;
import com.wubage.tvplayer.Settings;
import com.wubage.tvplayer.util.Ui;

import java.util.ArrayList;
import java.util.List;

/** 设置页：密钥、字幕源开关、播放偏好、目录授权。 */
public class SettingsActivity extends Activity {
    private static final int REQ_TREE = 10;
    private final List<Row> rows = new ArrayList<>();
    private BaseAdapter adapter;
    private static final int[] SUB_SIZES = { 18, 20, 22, 24, 26, 28, 32 };
    private static final String[] LANG_NAMES = { "简体中文优先", "中英双语优先", "英文优先" };
    private static final float[] SPEEDS = { 1.0f, 1.25f, 1.5f, 2.0f };

    private static final class Row {
        int icon; String title, value, sub; Runnable action;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_settings);
        ListView list = findViewById(R.id.list);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int i) { return rows.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup parent) {
                if (cv == null) cv = LayoutInflater.from(SettingsActivity.this).inflate(R.layout.item_row, parent, false);
                Row r = rows.get(i);
                ((ImageView) cv.findViewById(R.id.icon)).setImageResource(r.icon);
                ((TextView) cv.findViewById(R.id.title)).setText(r.title);
                TextView v = cv.findViewById(R.id.value);
                v.setVisibility(r.value == null ? View.GONE : View.VISIBLE);
                v.setText(r.value);
                TextView s = cv.findViewById(R.id.sub);
                s.setVisibility(r.sub == null ? View.GONE : View.VISIBLE);
                s.setText(r.sub);
                cv.findViewById(R.id.check).setVisibility(View.GONE);
                return cv;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> { if (rows.get(pos).action != null) rows.get(pos).action.run(); });
        rebuild();
        list.setSelection(0);
    }

    private void rebuild() {
        final Settings s = App.settings();
        rows.clear();
        add(R.drawable.ic_sub, "assrt.net Token", empty(s.assrtToken()) ? "未配置" : "已配置", "射手网(伪)，中文字幕质量最好；在 assrt.net 免费注册后于用户面板获取", () -> input("assrt.net Token", s.assrtToken(), s::setAssrtToken));
        add(R.drawable.ic_sub, "OpenSubtitles Api-Key", empty(s.openSubtitlesApiKey()) ? "未配置" : "已配置", "国际字幕库；在 rest.opensubtitles.org 免费注册后创建 API Key", () -> input("OpenSubtitles Api-Key", s.openSubtitlesApiKey(), s::setOpenSubtitlesApiKey));
        add(R.drawable.ic_sub, "字幕源：assrt.net（伪射手网）", on(s.enableAssrt()), null, () -> { s.setEnableAssrt(!s.enableAssrt()); rebuild(); });
        add(R.drawable.ic_sub, "字幕源：OpenSubtitles", on(s.enableOpenSubtitles()), null, () -> { s.setEnableOpenSubtitles(!s.enableOpenSubtitles()); rebuild(); });
        add(R.drawable.ic_sub, "字幕源：射手网兼容接口", on(s.enableShooter()), "射手网原站已停止服务；仅在你知道可用的同协议镜像时才需要", () -> { s.setEnableShooter(!s.enableShooter()); rebuild(); });
        if (s.enableShooter()) add(R.drawable.ic_refresh, "射手接口地址", s.shooterUrl(), null, () -> input("射手兼容接口地址", s.shooterUrl(), v -> { s.setShooterUrl(v.isEmpty() ? Settings.DEFAULT_SHOOTER_URL : v); rebuild(); }));
        add(R.drawable.ic_refresh, "自动下载字幕", on(s.autoDownload()), "播放时自动搜索并加载匹配度最高的字幕", () -> { s.setAutoDownload(!s.autoDownload()); rebuild(); });
        add(R.drawable.ic_sub, "字幕语言偏好", LANG_NAMES[s.langMode()], null, () -> { s.setLangMode((s.langMode() + 1) % 3); rebuild(); });
        add(R.drawable.ic_sub, "字幕字号", s.subtitleSizeSp() + " sp", null, () -> {
            int i = 0;
            for (int k = 0; k < SUB_SIZES.length; k++) if (SUB_SIZES[k] == s.subtitleSizeSp()) i = k;
            s.setSubtitleSizeSp(SUB_SIZES[(i + 1) % SUB_SIZES.length]);
            rebuild();
        });
        add(R.drawable.ic_speed, "默认播放倍速", trim(s.defaultSpeed()) + "x", null, () -> {
            int i = 0;
            for (int k = 0; k < SPEEDS.length; k++) if (Math.abs(SPEEDS[k] - s.defaultSpeed()) < 0.01f) i = k;
            s.setDefaultSpeed(SPEEDS[(i + 1) % SPEEDS.length]);
            rebuild();
        });
        add(R.drawable.ic_clock, "记忆播放位置", on(s.resumeEnabled()), "再次打开时询问是否从上次位置继续", () -> { s.setResumeEnabled(!s.resumeEnabled()); rebuild(); });
        add(R.drawable.ic_next, "自动连播下一集", on(s.autoNext()), null, () -> { s.setAutoNext(!s.autoNext()); rebuild(); });
        add(R.drawable.ic_usb, "添加访问目录", s.safDirs().size() + " 个已授权", "系统未自动识别 U 盘 / 硬盘时，手动授权一个目录", this::pickTree);
        if (!s.safDirs().isEmpty()) add(R.drawable.ic_usb, "清除已授权目录", null, null, () -> {
            for (String u : s.safDirs()) try { getContentResolver().releasePersistableUriPermission(Uri.parse(u), Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
            // 逐个移除
            for (String u : new ArrayList<>(s.safDirs())) s.removeSafDir(u);
            rebuild();
        });
        add(R.drawable.ic_refresh, "清除播放记录", null, null, () -> new AlertDialog.Builder(this, R.style.DarkDialog).setTitle("清除全部播放进度记录？")
                .setPositiveButton("清除", (d, w) -> { s.clearPositions(); Ui.toast(this, "已清除"); }).setNegativeButton("取消", null).show());
        add(R.drawable.ic_info, "关于", "v1.0.0", "小米电视风格本地播放器 · 字幕来自 assrt.net / OpenSubtitles.org", null);
        adapter.notifyDataSetChanged();
    }

    private void add(int icon, String title, String value, String sub, Runnable action) {
        Row r = new Row();
        r.icon = icon; r.title = title; r.value = value; r.sub = sub; r.action = action;
        rows.add(r);
    }

    private interface Setter { void set(String v); }

    private void input(String title, String cur, final Setter setter) {
        final EditText et = new EditText(this);
        et.setText(cur == null ? "" : cur);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setTextColor(0xFFFFFFFF);
        et.setHint("请输入");
        et.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        et.setBackgroundColor(0xFF1C1C20);
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle(title)
                .setView(et)
                .setPositiveButton("保存", (d, w) -> { setter.set(et.getText().toString().trim()); rebuild(); })
                .setNegativeButton("取消", null)
                .show();
        et.requestFocus();
    }

    private void pickTree() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        try { startActivityForResult(i, REQ_TREE); } catch (Exception e) { Ui.toast(this, "此设备不支持目录授权"); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_TREE && res == RESULT_OK && data != null && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                App.settings().addSafDir(tree.toString());
                Ui.toast(this, "已添加目录");
            } catch (Exception e) { Ui.toast(this, "授权失败：" + e.getMessage()); }
            rebuild();
        }
    }

    private static boolean empty(String s) { return s == null || s.trim().isEmpty(); }
    private static String on(boolean b) { return b ? "开" : "关"; }
    private static String trim(float f) { return f == Math.floor(f) ? String.valueOf((int) f) : String.valueOf(f); }
}
