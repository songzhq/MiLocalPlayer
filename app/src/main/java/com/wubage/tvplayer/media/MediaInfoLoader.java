package com.wubage.tvplayer.media;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/** 异步加载缩略图 + 时长/分辨率（MediaMetadataRetriever），带内存缓存。 */
public final class MediaInfoLoader {
    public interface Callback {
        void onLoaded(String key, Bitmap thumb, String duration, String resolution, String mime);
    }

    private static final int CORES = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
    private static final ExecutorService POOL = Executors.newFixedThreadPool(CORES, new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "thumb-loader");
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        }
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> THUMBS = new LruCache<String, Bitmap>(32 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static final LruCache<String, String[]> META = new LruCache<String, String[]>(600);

    private MediaInfoLoader() {}

    public static String[] cachedMeta(String key) { return META.get(key); }
    public static Bitmap cachedThumb(String key) { return THUMBS.get(key); }

    public static void load(final Context ctx, final VideoItem item, final Callback cb) {
        final String key = item.key();
        String[] meta = META.get(key);
        Bitmap bmp = THUMBS.get(key);
        if (meta != null && (bmp != null || "done".equals(meta[3]))) {
            cb.onLoaded(key, bmp, meta[0], meta[1], meta[2]);
            return;
        }
        POOL.execute(new Runnable() {
            @Override public void run() {
                Bitmap tb = null;
                String dur = null, res = null, mime = null;
                try {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    try {
                        if (item.isSmb()) {
                            com.wubage.tvplayer.net.SmbShare sh = com.wubage.tvplayer.App.settings().smbShare(item.shareId);
                            if (sh == null) throw new IllegalStateException("共享配置不存在");
                            r.setDataSource(new com.wubage.tvplayer.net.SmbDataSource.MediaSource(sh, item.smbPath));
                        } else r.setDataSource(ctx, item.uri);
                        String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                        if (d != null) dur = fmtDur(Long.parseLong(d));
                        String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                        String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                        if (w != null && h != null) res = w + "×" + h;
                        mime = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
                        if (Build.VERSION.SDK_INT >= 27) {
                            tb = r.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 400, 225);
                        } else {
                            Bitmap full = r.getFrameAtTime();
                            if (full != null) tb = scale(full, 400, 225);
                        }
                    } finally {
                        try { r.release(); } catch (Exception ignored) {}
                    }
                } catch (Throwable e) {
                    android.util.Log.w("MediaInfo", "meta failed " + item.name + ": " + e);
                }
                final Bitmap ftb = tb;
                final String fdur = dur, fres = res, fmime = mime;
                if (tb != null) THUMBS.put(key, tb);
                META.put(key, new String[] { dur, res, mime, "done" });
                MAIN.post(new Runnable() {
                    @Override public void run() { cb.onLoaded(key, ftb, fdur, fres, fmime); }
                });
            }
        });
    }

    private static Bitmap scale(Bitmap src, int w, int h) {
        float ratio = Math.min((float) w / src.getWidth(), (float) h / src.getHeight());
        return Bitmap.createScaledBitmap(src, Math.max(1, (int) (src.getWidth() * ratio)), Math.max(1, (int) (src.getHeight() * ratio)), true);
    }

    private static String fmtDur(long ms) {
        long s = ms / 1000;
        return String.format("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }
}
