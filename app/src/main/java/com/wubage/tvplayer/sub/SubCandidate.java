package com.wubage.tvplayer.sub;

import java.util.List;

/** 一条字幕候选。下载逻辑由产生它的 SubProvider 完成。 */
public class SubCandidate {
    public String title;      // 展示名
    public String lang;       // 简中 / 繁中 / 双语 / 英文 ...
    public String format;     // srt / ass / ...
    public String source;     // assrt / 射手 / OpenSubtitles / zimuku
    public String author;     // 字幕组 / 发布者
    public String rating;     // 评分或下载次数
    public String url;        // 直接下载地址（可空）
    public String id;         // 提供方内部 id（assrt / opensubtitles file_id）
    public String referer;
    public String videoName;  // 匹配的视频文件名
    public int score;         // 内部排序分（越高越靠前）
    public transient SubProvider provider;

    public SubCandidate(SubProvider p) { provider = p; }

    public boolean isZip() {
        String u = url == null ? "" : url.toLowerCase();
        return u.endsWith(".zip") || u.endsWith(".rar") || u.endsWith(".7z") || u.contains(".zip") || u.contains(".rar");
    }
}
