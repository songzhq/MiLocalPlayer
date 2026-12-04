package com.wubage.tvplayer.media;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;

import com.wubage.tvplayer.App;
import com.wubage.tvplayer.net.Smb;
import com.wubage.tvplayer.net.SmbShare;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 负责枚举存储设备、列目录、递归扫描。File 模式与 SAF 模式统一输出 VideoItem。 */
public final class Scanner {
    private Scanner() {}

    public static final Set<String> VIDEO_EXTS = new HashSet<>(Arrays.asList(
            "mkv", "mp4", "m4v", "avi", "mov", "wmv", "flv", "f4v", "webm", "ts", "m2ts", "mts", "trp", "tp",
            "rmvb", "rm", "3gp", "mpg", "mpeg", "vob", "ogv", "divx", "iso", "mpe"));

    public static boolean isVideo(String name) {
        int i = name.lastIndexOf('.');
        if (i < 0 || i == name.length() - 1) return false;
        String ext = name.substring(i + 1).toLowerCase();
        return VIDEO_EXTS.contains(ext);
    }

    /** NAS/系统的回收站与缩略图目录（群晖 #recycle、@eaDir，威联通 @Recycle，Windows $RECYCLE.BIN 等），不该出现在影片列表里。 */
    public static boolean isJunk(String name) {
        if (name == null) return true;
        String n = name.toLowerCase();
        return n.startsWith(".") || n.startsWith("#recycle") || n.startsWith("@recycle") || n.equals("@eadir") || n.equals("#snapshot")
                || n.equals("system volume information") || n.equals("$recycle.bin") || n.equals("lost+found");
    }

    /** 根列表：内部存储 + 各 USB/SD 设备 + 用户授权的 SAF 目录。 */
    public static List<VideoItem> roots(Context ctx) {
        List<VideoItem> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null && ext.exists()) {
            out.add(new VideoItem(ext, "内部存储", 0, 0, true, null, null, null, true) {
                @Override public String toString() { return name; }
            });
            seen.add(ext.getAbsolutePath());
        }
        File storage = new File("/storage");
        File[] kids = storage.listFiles();
        if (kids != null) {
            for (File f : kids) {
                String n = f.getName();
                if ("emulated".equals(n) || "self".equals(n) || !f.isDirectory()) continue;
                if (seen.contains(f.getAbsolutePath())) continue;
                String label = n.startsWith("UsbDrive") ? "USB 存储 " + n.substring(8) : "USB / SD 存储";
                if (n.matches("[0-9A-F]{4}-[0-9A-F]{4}")) label = "移动存储 (" + n + ")";
                out.add(new VideoItem(f, label, 0, 0, true, null, null, null, true) {
                    @Override public String toString() { return name; }
                });
            }
        }
        // 常见电视厂商挂载点
        for (String p : new String[] { "/mnt/usb_storage", "/mnt/usbdisk", "/mnt/usb_host1", "/UsbDriveA", "/storage/usb_storage" }) {
            File f = new File(p);
            if (f.isDirectory() && !seen.contains(f.getAbsolutePath())) {
                seen.add(f.getAbsolutePath());
                out.add(new VideoItem(f, "USB 存储", 0, 0, true, null, null, null, true) {
                    @Override public String toString() { return name; }
                });
            }
        }
        for (SmbShare sh : App.settings().smbShares()) {
            try { out.add(VideoItem.smbRoot(sh)); } catch (Exception ignored) {}
        }
        for (String s : App.settings().safDirs()) {
            try {
                Uri tree = Uri.parse(s);
                out.add(new VideoItem(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
                        "授权目录", 0, 0, true, tree, DocumentsContract.getTreeDocumentId(tree), null, true));
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static List<VideoItem> list(Context ctx, VideoItem dir) {
        List<VideoItem> out = new ArrayList<>();
        if (dir.isSmb()) {
            try {
                SmbShare sh = App.settings().smbShare(dir.shareId);
                if (sh == null) throw new IOException("共享配置不存在");
                for (Smb.Entry e : Smb.list(sh, dir.smbPath)) {
                    if (isJunk(e.name)) continue;
                    if (e.dir) out.add(VideoItem.smb(sh, Smb.join(dir.smbPath, e.name), e.name, 0, e.modified, true));
                    else if (isVideo(e.name)) out.add(VideoItem.smb(sh, Smb.join(dir.smbPath, e.name), e.name, e.size, e.modified, false));
                }
            } catch (Exception e) {
                android.util.Log.w("Scanner", "smb list failed " + dir.name, e);
                throw new RuntimeException(e.getMessage() == null ? "读取共享目录失败" : e.getMessage(), e);
            }
        } else if (dir.file != null) {
            File[] fs = dir.file.listFiles();
            if (fs != null) for (File f : fs) {
                String n = f.getName();
                if (isJunk(n)) continue;
                if (f.isDirectory()) out.add(new VideoItem(f));
                else if (isVideo(n)) out.add(new VideoItem(f));
            }
        } else if (dir.treeUri != null && dir.docId != null) {
            try {
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(dir.treeUri, dir.docId);
                String[] cols = new String[] { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_MIME_TYPE };
                android.database.Cursor c = ctx.getContentResolver().query(children, cols, null, null, null);
                if (c != null) {
                    try {
                        while (c.moveToNext()) {
                            String id = c.getString(0);
                            String n = c.getString(1);
                            long size = c.isNull(2) ? 0 : c.getLong(2);
                            long mod = c.isNull(3) ? 0 : c.getLong(3);
                            String mime = c.getString(4);
                            if (n == null || n.startsWith(".")) continue;
                            boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                            Uri u = DocumentsContract.buildDocumentUriUsingTree(dir.treeUri, id);
                            if (isDir) out.add(new VideoItem(u, n, 0, mod, true, dir.treeUri, id, dir.docId, false));
                            else if (isVideo(n) || (mime != null && mime.startsWith("video/")))
                                out.add(new VideoItem(u, n, size, mod, false, dir.treeUri, id, dir.docId, false));
                        }
                    } finally { c.close(); }
                }
            } catch (Exception e) {
                android.util.Log.w("Scanner", "list failed " + dir.name, e);
            }
        }
        sort(out);
        return out;
    }

    public static VideoItem parentOf(VideoItem item) {
        if (item.isSmb()) {
            SmbShare sh = App.settings().smbShare(item.shareId);
            if (sh == null) return null;
            String root = sh.rootPath();
            if (item.smbPath == null || item.smbPath.equals(root) || item.smbPath.isEmpty()) return null;
            String pp = Smb.parentPath(item.smbPath);
            String nm = pp.equals(root) || pp.isEmpty() ? sh.displayName() : pp.substring(pp.lastIndexOf('/') + 1);
            VideoItem v = VideoItem.smb(sh, pp, nm, 0, 0, true);
            if (pp.equals(root) || pp.isEmpty()) v.isRoot = true;
            return v;
        }
        if (item.file != null) {
            File p = item.file.getParentFile();
            return p == null ? null : new VideoItem(p);
        }
        if (item.treeUri != null && item.parentId != null)
            return new VideoItem(DocumentsContract.buildDocumentUriUsingTree(item.treeUri, item.parentId), "..", 0, 0, true,
                    item.treeUri, item.parentId, null, false);
        return null;
    }

    /** 递归扫描某个根目录下全部视频（用于"全部影片"视图）。 */
    public static List<VideoItem> scanDeep(Context ctx, VideoItem root, int maxDepth, int limit, android.os.CancellationSignal cancel) {
        List<VideoItem> out = new ArrayList<>();
        if (root.isDir) scanDir(ctx, root, 0, maxDepth, limit, out, cancel);
        else out.add(root);
        sort(out);
        return out;
    }

    private static void scanDir(Context ctx, VideoItem dir, int depth, int maxDepth, int limit, List<VideoItem> out, android.os.CancellationSignal cancel) {
        if (depth > maxDepth || out.size() >= limit) return;
        if (cancel != null && cancel.isCanceled()) return;
        List<VideoItem> kids;
        try { kids = list(ctx, dir); } catch (RuntimeException e) { return; }
        for (VideoItem it : kids) {
            if (out.size() >= limit) return;
            if (cancel != null && cancel.isCanceled()) return;
            if (it.isDir) scanDir(ctx, it, depth + 1, maxDepth, limit, out, cancel);
            else out.add(it);
        }
    }

    public static void sort(List<VideoItem> items) {
        Collections.sort(items, new Comparator<VideoItem>() {
            @Override public int compare(VideoItem a, VideoItem b) {
                if (a.isDir != b.isDir) return a.isDir ? -1 : 1;
                if (!a.isDir && a.parsed != null && b.parsed != null) {
                    if (a.parsed.isEpisode() && b.parsed.isEpisode() && a.parsed.title.equalsIgnoreCase(b.parsed.title)) {
                        int c = Integer.compare(a.parsed.season, b.parsed.season);
                        if (c != 0) return c;
                        return Integer.compare(a.parsed.episode, b.parsed.episode);
                    }
                }
                return FileNameParser.naturalCompare(a.name, b.name);
            }
        });
    }

    /** 同一目录下与当前视频同属一部剧的其它集（含自身），按集数排序。 */
    public static List<VideoItem> episodesOf(Context ctx, VideoItem item) {
        List<VideoItem> eps = new ArrayList<>();
        if (item.parsed == null || !item.parsed.isEpisode()) return eps;
        VideoItem parent = parentOf(item);
        if (parent == null) return eps;
        List<VideoItem> sib;
        try { sib = list(ctx, parent); } catch (RuntimeException e) { return eps; }
        for (VideoItem v : sib) {
            if (v.isDir || v.parsed == null || !v.parsed.isEpisode()) continue;
            if (v.parsed.title.equalsIgnoreCase(item.parsed.title)) eps.add(v);
        }
        sort(eps);
        return eps;
    }

    /** 上一个 / 下一个视频（同目录顺序）。 */
    public static VideoItem neighbor(Context ctx, VideoItem item, int direction) {
        VideoItem parent = parentOf(item);
        if (parent == null) return null;
        List<VideoItem> vids = new ArrayList<>();
        List<VideoItem> sib;
        try { sib = list(ctx, parent); } catch (RuntimeException e) { return null; }
        for (VideoItem v : sib) if (!v.isDir) vids.add(v);
        sort(vids);
        int idx = -1;
        for (int i = 0; i < vids.size(); i++) if (vids.get(i).key().equals(item.key())) { idx = i; break; }
        int j = idx + direction;
        if (idx < 0 || j < 0 || j >= vids.size()) return null;
        return vids.get(j);
    }

    /** 与视频同名的外挂字幕（同目录）。 */
    public static List<Uri> localSubtitles(Context ctx, VideoItem item) {
        List<Uri> out = new ArrayList<>();
        Set<String> subExt = new HashSet<>(Arrays.asList("srt", "ass", "ssa", "vtt"));
        String base = nameWithoutExt(item.name).toLowerCase();
        VideoItem parent = parentOf(item);
        if (parent == null) return out;
        List<VideoItem> all = new ArrayList<>();
        if (parent.isSmb()) {
            try {
                SmbShare sh = App.settings().smbShare(parent.shareId);
                if (sh != null) for (Smb.Entry e : Smb.list(sh, parent.smbPath))
                    if (!e.dir) all.add(VideoItem.smb(sh, Smb.join(parent.smbPath, e.name), e.name, e.size, e.modified, false));
            } catch (Exception ignored) {}
        } else if (parent.file != null) {
            File[] fs = parent.file.listFiles();
            if (fs != null) for (File f : fs) all.add(new VideoItem(f));
        } else {
            // SAF 模式：直接查询
            try {
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(parent.treeUri, parent.docId);
                String[] cols = new String[] { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME };
                android.database.Cursor c = ctx.getContentResolver().query(children, cols, null, null, null);
                if (c != null) {
                    try {
                        while (c.moveToNext()) {
                            String n = c.getString(1);
                            if (n != null) all.add(new VideoItem(DocumentsContract.buildDocumentUriUsingTree(parent.treeUri, c.getString(0)), n, 0, 0, false, parent.treeUri, c.getString(0), parent.docId, false));
                        }
                    } finally { c.close(); }
                }
            } catch (Exception ignored) {}
        }
        for (VideoItem v : all) {
            if (v.isDir) continue;
            String n = v.name.toLowerCase();
            int i = n.lastIndexOf('.');
            if (i < 0) continue;
            String ext = n.substring(i + 1);
            String stem = n.substring(0, i);
            if (subExt.contains(ext) && stem.startsWith(base)) out.add(v.uri);
        }
        return out;
    }

    public static String nameWithoutExt(String n) {
        int i = n.lastIndexOf('.');
        return i <= 0 ? n : n.substring(0, i);
    }
}
