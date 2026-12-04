package com.wubage.tvplayer.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import com.wubage.tvplayer.R;
import com.wubage.tvplayer.media.MediaInfoLoader;
import com.wubage.tvplayer.media.VideoItem;
import com.wubage.tvplayer.util.TextKit;
import com.wubage.tvplayer.util.Ui;

import java.util.ArrayList;
import java.util.List;

/**
 * 文件网格适配器，三种视图：
 *  - 大图标：文件夹 / 视频卡片（缩略图、时长角标、分辨率、大小）
 *  - 小图标：小缩略图或文件夹图标 + 右侧文字，一屏能放更多条目
 *  - 列表：  单列行，图标 + 标题 + 右对齐的时长/大小
 */
public class CardAdapter extends BaseAdapter {
    public static final int MODE_BIG = 0, MODE_SMALL = 1, MODE_LIST = 2;

    private final Context ctx;
    private final List<VideoItem> items = new ArrayList<>();
    private int mode = MODE_BIG;
    /** 当前列表中共享公共前缀的最大一组（如每集一个子目录 "…S01E01…"）；非空时组内卡片只显示不同的部分。 */
    private TextKit.PrefixGroup group;

    public CardAdapter(Context ctx) { this.ctx = ctx; }

    public int getMode() { return mode; }

    public String getPrefix() { return group == null ? null : group.prefix; }

    /** 切换视图后调用方需同步调整 GridView 的列参数。 */
    public void setMode(int m) {
        if (m < MODE_BIG || m > MODE_LIST || m == mode) return;
        mode = m;
        notifyDataSetChanged();
    }

    private void recomputePrefix() {
        // 只有目录会去前缀（剧集文件显示"第 N 季 第 N 集"），所以只按目录名分组（非目录占位为空串以保持下标一致），
        // 否则一季剧集的目录会提示"名称前缀：XXX."而列表里根本看不到该前缀
        List<String> names = new ArrayList<>();
        for (VideoItem it : items) names.add(it.isDir ? it.name : "");
        group = TextKit.prefixGroup(names);
    }

    /** 目录里各项名称前面大段相同（如每集一个子目录）时，去掉公共前缀只显示有区别的部分。 */
    private String shownName(int position, VideoItem it) {
        return group == null ? it.name : group.rest(position, it.name);
    }

    public void setItems(List<VideoItem> list) {
        items.clear();
        items.addAll(list);
        recomputePrefix();
        notifyDataSetChanged();
    }

    public void addAll(List<VideoItem> list) {
        items.addAll(list);
        recomputePrefix();
        notifyDataSetChanged();
    }

    @Override public int getCount() { return items.size(); }
    @Override public VideoItem getItem(int i) { return items.get(i); }
    @Override public long getItemId(int i) { return i; }

    /** 每种视图一种行类型，回收时不会把大卡片塞给列表行。 */
    @Override public int getViewTypeCount() { return 3; }
    @Override public int getItemViewType(int position) { return mode; }

    static class Holder {
        ImageView thumb, folderIcon;
        TextView duration, name, meta;
        String key;
    }

    @Override public View getView(int position, View convertView, ViewGroup parent) {
        Holder h;
        if (convertView == null) {
            int layout = mode == MODE_BIG ? R.layout.item_card : mode == MODE_SMALL ? R.layout.item_card_small : R.layout.item_list;
            convertView = Ui.inflate(ctx, layout, parent);
            h = new Holder();
            h.thumb = convertView.findViewById(R.id.thumb);
            h.folderIcon = convertView.findViewById(R.id.folderIcon);
            h.duration = convertView.findViewById(R.id.duration);   // 小图标 / 列表视图没有时长角标
            h.name = convertView.findViewById(R.id.name);
            h.meta = convertView.findViewById(R.id.meta);
            convertView.setTag(h);
        } else h = (Holder) convertView.getTag();
        bind(h, position, items.get(position));
        return convertView;
    }

    private void bind(final Holder h, int position, final VideoItem it) {
        h.key = it.key();
        h.name.setText(it.isDir ? shownName(position, it) : cardTitle(it));
        if (it.isDir) {
            h.thumb.setImageBitmap(null);
            h.thumb.setVisibility(View.INVISIBLE);
            h.folderIcon.setVisibility(View.VISIBLE);
            h.folderIcon.setImageResource(dirIcon(it));
            setDuration(h, "");
            String sub;
            if (it.kind == VideoItem.KIND_PLACEHOLDER) sub = it.hint;
            else if (it.kind == VideoItem.KIND_ADD_SHARE) sub = ctx.getString(R.string.smb_card_add_sub);
            else if (it.isSmb() && it.isRoot) sub = ctx.getString(R.string.smb_root_sub);
            else if ("全部影片".equals(it.name)) sub = "所有存储与网络共享中的视频";
            else sub = it.isRoot ? "存储设备" : "文件夹";
            h.meta.setText(sub);
            return;
        }
        h.folderIcon.setVisibility(View.GONE);
        h.thumb.setVisibility(View.VISIBLE);
        String key = it.key();
        Bitmap cached = MediaInfoLoader.cachedThumb(key);
        String[] meta = MediaInfoLoader.cachedMeta(key);
        h.thumb.setImageBitmap(cached);
        if (meta != null) fillMeta(h, it, meta[0], meta[1]);
        else { setDuration(h, null); h.meta.setText(Ui.size(it.size)); }
        if (cached == null || meta == null) {
            MediaInfoLoader.load(ctx, it, new MediaInfoLoader.Callback() {
                @Override public void onLoaded(String k, Bitmap thumb, String dur, String res, String mime) {
                    if (!k.equals(h.key)) return;
                    if (thumb != null) h.thumb.setImageBitmap(thumb);
                    fillMeta(h, it, dur, res);
                }
            });
        }
    }

    /** 文件夹类条目的图标：共享根 / 存储设备用硬盘，"全部影片"用影片，共享内的普通子目录用文件夹。 */
    private static int dirIcon(VideoItem it) {
        if (it.kind == VideoItem.KIND_PLACEHOLDER) return R.drawable.ic_folder;
        if (it.kind == VideoItem.KIND_ADD_SHARE || (it.isSmb() && it.isRoot) || it.isRoot) return R.drawable.ic_drive;
        if ("全部影片".equals(it.name)) return R.drawable.ic_video;
        return R.drawable.ic_folder;
    }

    private void setDuration(Holder h, String dur) {
        if (h.duration == null) return;
        if (dur != null && dur.length() > 0) { h.duration.setText(dur); h.duration.setVisibility(View.VISIBLE); }
        else h.duration.setVisibility(View.GONE);
    }

    /** 卡片标题：剧集显示集数，普通影片显示片名。 */
    static String cardTitle(VideoItem it) {
        if (it.parsed != null && it.parsed.isEpisode()) {
            if (it.parsed.season > 0) return String.format(java.util.Locale.US, "第%d季 第%d集", it.parsed.season, it.parsed.episode);
            return String.format(java.util.Locale.US, "第%d集", it.parsed.episode);
        }
        return it.displayTitle();
    }

    /** 剧集卡片的副标题前缀：片名（多季时带季数）。 */
    private static String epPrefix(VideoItem it) {
        if (it.parsed == null || !it.parsed.isEpisode()) return "";
        String t = it.parsed.title;
        return it.parsed.season > 0 ? t + " 第 " + it.parsed.season + " 季" : t;
    }

    private void fillMeta(Holder h, VideoItem it, String dur, String res) {
        setDuration(h, dur);
        StringBuilder sb = new StringBuilder();
        String ep = epPrefix(it);
        if (mode != MODE_BIG) {
            // 紧凑视图没有时长角标：元信息行放 片名(剧集时) · 时长 · 大小
            if (ep.length() > 0) sb.append(ep).append("  ·  ");
            if (dur != null && dur.length() > 0) sb.append(dur).append("  ·  ");
        } else {
            if (ep.length() > 0) sb.append(ep);
            else if (it.parsed != null && it.parsed.summary().length() > 0) sb.append(it.parsed.summary());
            else if (res != null) sb.append(res);
            if (sb.length() > 0) sb.append("  ·  ");
        }
        sb.append(Ui.size(it.size));
        h.meta.setText(sb.toString());
    }
}
