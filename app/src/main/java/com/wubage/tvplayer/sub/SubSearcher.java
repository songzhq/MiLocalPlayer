package com.wubage.tvplayer.sub;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.wubage.tvplayer.Settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 字幕搜索编排：计算指纹 → 并行查询各源 → 合并排序。 */
public final class SubSearcher {
    private static final String TAG = "SubSearcher";
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Listener {
        void onStatus(String msg);
        void onResults(List<SubCandidate> results, Map<String, String> sourceStatus);
    }

    public interface DownloadListener {
        void onResult(List<SubFile> files, String error);
    }

    private SubSearcher() {}

    public static void search(final Context ctx, final SubProvider.Query q, final Settings s, final Listener l) {
        post(l, "正在识别视频指纹…");
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    SubProvider.BlockReader r = SubProvider.Readers.forUri(ctx, q.uri, q.size);
                    q.shooterHash = Hash.shooter(r);
                    q.osHash = Hash.openSubtitles(r);
                } catch (Exception e) {
                    Log.w(TAG, "hash failed", e);
                }
                post(l, "正在搜索字幕…");

                final List<SubProvider> providers = new ArrayList<>();
                if (s.enableAssrt()) providers.add(new AssrtProvider());
                if (s.enableShooter()) providers.add(new ShooterProvider());
                if (s.enableOpenSubtitles()) providers.add(new OpenSubtitlesProvider());

                List<Future<SubProvider.Result>> futures = new ArrayList<>();
                for (final SubProvider p : providers) {
                    futures.add(POOL.submit(new Callable<SubProvider.Result>() {
                        @Override public SubProvider.Result call() {
                            try { return new SubProvider.Result(p, p.search(q, s), null); }
                            catch (Exception e) { return new SubProvider.Result(p, null, e.getMessage()); }
                        }
                    }));
                }
                final List<SubCandidate> all = new ArrayList<>();
                final Map<String, String> status = new LinkedHashMap<>();
                for (Future<SubProvider.Result> f : futures) {
                    SubProvider.Result res;
                    try { res = f.get(45, TimeUnit.SECONDS); }
                    catch (Exception e) {
                        f.cancel(true);
                        status.put("源", "超时");
                        continue;
                    }
                    if (res.error != null) status.put(res.provider.name(), "失败：" + res.error);
                    else {
                        status.put(res.provider.name(), res.list.isEmpty() ? "无结果" : res.list.size() + " 个");
                        all.addAll(res.list);
                    }
                }
                rank(all, s.langMode(), q.parsed);
                final Map<String, String> fst = status;
                MAIN.post(new Runnable() {
                    @Override public void run() { l.onResults(all, fst); }
                });
            }
        });
    }

    private static void post(final Listener l, final String m) {
        MAIN.post(new Runnable() { @Override public void run() { l.onStatus(m); } });
    }

    public static void download(final SubCandidate c, final Settings s, final DownloadListener l) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    final List<SubFile> files = c.provider.download(c, s);
                    MAIN.post(new Runnable() { @Override public void run() { l.onResult(files, files.isEmpty() ? "压缩包中没有可用的文本字幕" : null); } });
                } catch (final Exception e) {
                    Log.w(TAG, "download failed", e);
                    MAIN.post(new Runnable() { @Override public void run() { l.onResult(null, e.getMessage()); } });
                }
            }
        });
    }

    /** 语言偏好 + 来源权重排序。 */
    public static void rank(List<SubCandidate> list, final int langMode) {
        rank(list, langMode, null);
    }

    /** 语言偏好 + 来源权重 + 季集相关度排序：剧集先按相关度排（同一集 > 整季包 > 没写季集 > 别的集），同级再按分数。 */
    public static void rank(List<SubCandidate> list, final int langMode, final com.wubage.tvplayer.media.FileNameParser.ParsedName parsed) {
        final boolean episode = parsed != null && parsed.isEpisode() && parsed.season > 0;
        Collections.sort(list, new Comparator<SubCandidate>() {
            @Override public int compare(SubCandidate a, SubCandidate b) {
                if (episode) {
                    int r = Integer.compare(relevance(b, parsed), relevance(a, parsed));
                    if (r != 0) return r;
                }
                int c = Integer.compare(score(a, langMode), score(b, langMode));
                if (c != 0) return c;
                return a.title.compareToIgnoreCase(b.title);
            }
        });
    }

    private static int relevance(SubCandidate c, com.wubage.tvplayer.media.FileNameParser.ParsedName parsed) {
        return com.wubage.tvplayer.util.TextKit.episodeRelevance(c.title + " " + c.videoName, parsed.season, parsed.episode);
    }

    public static int score(SubCandidate c, int langMode) {
        int s = c.score;
        String l = c.lang == null ? "" : c.lang;
        boolean bilingual = l.contains("双") || l.contains("中英");
        boolean simp = l.contains("简");
        boolean trad = l.contains("繁");
        boolean eng = l.contains("英") || l.toLowerCase().contains("en");
        if (langMode == 0) { if (bilingual) s += 30; if (simp) s += 25; if (trad) s += 10; if (eng) s -= 10; }
        else if (langMode == 1) { if (bilingual) s += 35; if (simp) s += 20; if (trad) s += 8; if (eng) s -= 10; }
        else { if (eng) s += 30; if (bilingual) s += 10; }
        if (l.isEmpty()) s += 5;
        return s;
    }

    /** 构建 Query。 */
    public static SubProvider.Query build(Uri uri, long size, String fileName, com.wubage.tvplayer.media.FileNameParser.ParsedName parsed, String keyword) {
        SubProvider.Query q = new SubProvider.Query();
        q.uri = uri;
        q.size = size;
        q.fileName = fileName;
        q.parsed = parsed;
        q.keyword = keyword;
        return q;
    }
}
