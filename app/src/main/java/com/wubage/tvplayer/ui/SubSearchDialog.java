package com.wubage.tvplayer.ui;

import android.app.Dialog;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.wubage.tvplayer.App;
import com.wubage.tvplayer.R;
import com.wubage.tvplayer.media.VideoItem;
import com.wubage.tvplayer.sub.SubCandidate;
import com.wubage.tvplayer.sub.SubFile;
import com.wubage.tvplayer.sub.SubProvider;
import com.wubage.tvplayer.sub.SubSearcher;
import com.wubage.tvplayer.sub.SubtitleFiles;
import com.wubage.tvplayer.util.TextKit;
import com.wubage.tvplayer.util.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 在线字幕搜索弹窗：自动指纹搜索 + 手动关键词搜索 + 候选列表。 */
public class SubSearchDialog extends Dialog {
    public interface OnPicked {
        void onPicked(List<Uri> saved);
    }

    private final VideoItem item;
    private final OnPicked onPicked;
    private final List<SubCandidate> results = new ArrayList<>();
    private final RowAdapter adapter = new RowAdapter();
    private EditText keyword;
    private TextView status, sourceTags, prefixHint;
    private int searchSeq = 0;
    /** 候选标题的公共前缀分组；非空时列表头单独显示前缀，组内各行只显示不同的部分。 */
    private TextKit.PrefixGroup group;

    public SubSearchDialog(Context ctx, VideoItem item, OnPicked onPicked) {
        super(ctx, R.style.FullDialog);
        this.item = item;
        this.onPicked = onPicked;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.dialog_subsearch);
        Window w = getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.setGravity(Gravity.CENTER);
            w.setBackgroundDrawableResource(android.R.color.transparent);
            // 焦点默认在关键词输入框，不设这个输入法会自动弹出挡住半个列表；需要改关键词时在输入框上按 OK 再弹出
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        setCanceledOnTouchOutside(false);
        // 字幕标题（发布组命名）很长，面板加宽到屏幕的 94%，尽量一行放完
        View panel = findViewById(R.id.panel);
        ViewGroup.LayoutParams plp = panel.getLayoutParams();
        plp.width = Math.round(getContext().getResources().getDisplayMetrics().widthPixels * 0.94f);
        panel.setLayoutParams(plp);
        TextView title = findViewById(R.id.title);
        String kw = item.parsed != null ? item.parsed.keyword() : item.name;
        title.setText("搜索字幕 — " + (item.displayTitle().length() > 30 ? item.displayTitle().substring(0, 30) + "…" : item.displayTitle()));
        keyword = findViewById(R.id.keyword);
        keyword.setText(kw);
        status = findViewById(R.id.status);
        sourceTags = findViewById(R.id.sourceTags);
        prefixHint = findViewById(R.id.prefixHint);
        final ListView list = findViewById(R.id.list);
        list.setAdapter(adapter);
        list.setItemsCanFocus(true);
        // 焦点所在的行展开成多行，完整显示标题（行视图自身也会响应选中/焦点，这里双保险）
        list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { adapter.setSel(pos); }
            @Override public void onNothingSelected(AdapterView<?> p) { adapter.setSel(-1); }
        });
        findViewById(R.id.btnDo).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doSearch(keyword.getText().toString().trim(), true); }
        });
        keyword.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, KeyEvent e) {
                if (code == KeyEvent.KEYCODE_ENTER && e.getAction() == KeyEvent.ACTION_DOWN) { doSearch(keyword.getText().toString().trim(), true); return true; }
                return false;
            }
        });
        list.setOnItemClickListener((parent, view, pos, id) -> pick(results.get(pos)));
        doSearch(kw, false);
    }

    private void doSearch(String kw, boolean manual) {
        final int seq = ++searchSeq;
        results.clear();
        group = null;
        prefixHint.setVisibility(View.GONE);
        adapter.setSel(-1);
        adapter.notifyDataSetChanged();
        status.setText(R.string.sub_auto_searching);
        sourceTags.setText("");
        String k = manual ? kw : null;
        SubProvider.Query q = SubSearcher.build(item.uri, item.size, item.name, item.parsed, k);
        SubSearcher.search(getContext(), q, App.settings(), new SubSearcher.Listener() {
            @Override public void onStatus(String msg) { if (seq == searchSeq) status.setText(msg); }

            @Override public void onResults(List<SubCandidate> res, Map<String, String> st) {
                if (seq != searchSeq) return;
                results.clear();
                results.addAll(res);
                updatePrefix();
                adapter.setSel(-1);
                adapter.notifyDataSetChanged();
                StringBuilder tags = new StringBuilder();
                for (Map.Entry<String, String> e : st.entrySet()) { if (tags.length() > 0) tags.append("   "); tags.append(e.getKey()).append(": ").append(e.getValue()); }
                sourceTags.setText(tags.toString());
                status.setText(res.isEmpty() ? getContext().getString(R.string.sub_none_found) : ("共找到 " + res.size() + " 个字幕，按 OK 下载"));
            }
        });
    }

    private void pick(final SubCandidate c) {
        status.setText(R.string.sub_downloading);
        SubSearcher.download(c, App.settings(), new SubSearcher.DownloadListener() {
            @Override public void onResult(final List<SubFile> files, final String error) {
                if (error != null || files == null) { status.setText("下载失败：" + error); return; }
                final android.content.Context ctx = getContext();
                // 写回 SMB 是网络 I/O，放到后台线程，避免 NetworkOnMainThreadException
                new Thread(new Runnable() { @Override public void run() {
                    final List<Uri> saved = SubtitleFiles.save(ctx, item, tagOf(c), files);
                    status.post(new Runnable() { @Override public void run() {
                        status.setText(saved.isEmpty() ? "保存失败" : ("已保存 " + saved.size() + " 个字幕文件"));
                        if (!saved.isEmpty()) {
                            dismiss();
                            if (onPicked != null) onPicked.onPicked(saved);
                        }
                    }});
                }}, "sub-save").start();
            }
        });
    }

    static String tagOf(SubCandidate c) {
        String l = c.lang == null ? "" : c.lang;
        if (l.contains("双")) return "双语";
        if (l.contains("简")) return "简体";
        if (l.contains("繁")) return "繁体";
        if (l.contains("英")) return "英文";
        return "zh";
    }

    /** 候选标题前面大段相同（片名 + 季集），把公共前缀抽到列表头，组内各行只显示不同的部分。 */
    private void updatePrefix() {
        List<String> ts = titlesOf(results);
        group = TextKit.prefixGroup(ts);
        if (group == null) prefixHint.setVisibility(View.GONE);
        else {
            prefixHint.setText(getContext().getString(R.string.sub_prefix_hint, group.size(), group.prefix));
            prefixHint.setVisibility(View.VISIBLE);
        }
    }

    private final class RowAdapter extends BaseAdapter {
        /** 当前选中（展开）的行；仅在变化时通知，避免与 ListView 的选中回调互相触发。 */
        void setSel(int pos) {
            if (pos == selPos) return;
            selPos = pos;
            notifyDataSetChanged();
        }

        private int selPos = -1;

        @Override public int getCount() { return results.size(); }
        @Override public Object getItem(int i) { return results.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View cv, ViewGroup parent) {
            if (cv == null) cv = Ui.inflate(getContext(), R.layout.item_sub, parent);
            SubCandidate c = results.get(i);
            boolean open = i == selPos;
            TextView t = cv.findViewById(R.id.title);
            // 选中行最多 6 行完整显示，其余行单行省略
            t.setMaxLines(open ? 6 : 1);
            t.setText((i + 1) + ". " + rowTitle(i, c));
            TextView sub = cv.findViewById(R.id.sub);
            sub.setMaxLines(open ? 2 : 1);
            sub.setText(c.videoName == null ? "" : "匹配：" + c.videoName);
            LinearLayout badges = cv.findViewById(R.id.badges);
            badges.removeAllViews();
            Ui.addBadge(getContext(), badges, c.source, true);
            Ui.addBadge(getContext(), badges, c.lang, false);
            Ui.addBadge(getContext(), badges, c.format, false);
            Ui.addBadge(getContext(), badges, c.author, false);
            Ui.addBadge(getContext(), badges, c.rating, false);
            return cv;
        }

        /** 去掉列表头已显示的公共前缀；多条标题完全相同时改用 语言·格式 做标题（标题本身没有区分度）。 */
        private String rowTitle(int i, SubCandidate c) {
            String dup = dupTitle(results, i);
            if (dup != null) return dup;
            return group == null ? (c.title == null ? "" : c.title) : group.rest(i, c.title);
        }
    }

    private static List<String> titlesOf(List<SubCandidate> all) {
        List<String> ts = new ArrayList<>();
        for (SubCandidate c : all) ts.add(c.title);
        return ts;
    }

    /**
     * 多条候选标题完全相同（如射手网把标题默认成视频文件名）时，用 "语言 · 格式（序号）" 代替标题；
     * 同语言同格式只有一条时不带序号。不是重复标题、或没有语言/格式可用时返回 null。
     */
    static String dupTitle(List<SubCandidate> all, int i) {
        SubCandidate c = all.get(i);
        if (c.title == null || !TextKit.duplicated(titlesOf(all), c.title)) return null;
        String base = TextKit.join(c.lang, c.format);
        if (base.isEmpty()) return null;
        int same = 0, before = 0;
        for (int j = 0; j < all.size(); j++) {
            SubCandidate o = all.get(j);
            if (java.util.Objects.equals(o.title, c.title) && java.util.Objects.equals(o.lang, c.lang) && java.util.Objects.equals(o.format, c.format)) {
                same++;
                if (j < i) before++;
            }
        }
        return same > 1 ? base + "（" + (before + 1) + "/" + same + "）" : base;
    }
}
