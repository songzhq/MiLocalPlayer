package com.wubage.tvplayer.sub;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.util.Log;

import com.wubage.tvplayer.media.VideoItem;
import com.wubage.tvplayer.util.Http;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 字幕文件处理：解压、编码识别、转 UTF-8、保存到视频同目录。 */
public final class SubtitleFiles {
    private static final String TAG = "SubtitleFiles";
    public static final List<String> TEXT_EXTS = java.util.Arrays.asList("srt", "ass", "ssa", "vtt");

    private SubtitleFiles() {}

    /** 从原始下载字节中提取字幕文件（自动识别 zip）。 */
    public static List<SubFile> extract(String fileName, byte[] raw) {
        List<SubFile> out = new ArrayList<>();
        if (raw == null || raw.length == 0) return out;
        String ext = extOf(fileName).toLowerCase();
        if (isZip(raw)) {
            try {
                // 文件名统一重命名，因此无需关心 zip 内文件名编码，只取扩展名
                ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(raw));
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    if (e.isDirectory()) continue;
                    String x = extOf(e.getName()).toLowerCase();
                    if (!TEXT_EXTS.contains(x)) continue;
                    out.add(toUtf8(e.getName(), x, readAll(zis, 32 * 1024 * 1024)));
                }
                zis.close();
            } catch (Exception ex) {
                Log.w(TAG, "zip extract failed", ex);
            }
            return out;
        }
        if (TEXT_EXTS.contains(ext)) out.add(toUtf8(fileName, ext, raw));
        else if (looksLikeText(raw)) out.add(toUtf8(fileName, "srt", raw));
        return out;
    }

    public static boolean isZip(byte[] b) {
        return b.length > 4 && (b[0] & 0xFF) == 0x50 && (b[1] & 0xFF) == 0x4B && ((b[2] & 0xFF) == 0x03 || (b[2] & 0xFF) == 0x05 || (b[2] & 0xFF) == 0x07);
    }

    private static boolean looksLikeText(byte[] b) {
        int n = Math.min(b.length, 512);
        int zero = 0;
        for (int i = 0; i < n; i++) if (b[i] == 0) zero++;
        return zero < n / 8;
    }

    /** 编码识别 + 转 UTF-8。 */
    public static SubFile toUtf8(String name, String ext, byte[] raw) {
        byte[] body = raw;
        Charset cs = StandardCharsets.UTF_8;
        if (raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF) {
            body = java.util.Arrays.copyOfRange(raw, 3, raw.length);
        } else if (raw.length >= 2 && (raw[0] & 0xFF) == 0xFF && (raw[1] & 0xFF) == 0xFE) {
            cs = StandardCharsets.UTF_16LE; body = java.util.Arrays.copyOfRange(raw, 2, raw.length);
        } else if (raw.length >= 2 && (raw[0] & 0xFF) == 0xFE && (raw[1] & 0xFF) == 0xFF) {
            cs = StandardCharsets.UTF_16BE; body = java.util.Arrays.copyOfRange(raw, 2, raw.length);
        } else if (!isValidUtf8(body)) {
            cs = Charset.forName("GB18030");
        }
        String text;
        try { text = new String(body, cs); }
        catch (Exception e) { text = new String(body, StandardCharsets.ISO_8859_1); }
        // 统一换行
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        return new SubFile(name, ext, text.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isValidUtf8(byte[] b) {
        try {
            CharsetDecoder d = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
            d.decode(java.nio.ByteBuffer.wrap(b));
            return true;
        } catch (Exception e) { return false; }
    }

    /** 保存到视频同目录（不可写时保存到应用外部私有目录）。返回可播放的 URI 列表。 */
    public static List<Uri> save(Context ctx, VideoItem video, String tag, List<SubFile> subs) {
        List<Uri> out = new ArrayList<>();
        if (subs.isEmpty()) return out;
        String base = baseName(video.name);
        if (video.isSmb()) {
            try {
                com.wubage.tvplayer.net.SmbShare sh = com.wubage.tvplayer.App.settings().smbShare(video.shareId);
                if (sh == null) throw new IOException("共享配置不存在");
                String dirPath = com.wubage.tvplayer.net.Smb.parentPath(video.smbPath);
                int i = 0;
                for (SubFile sf : subs) {
                    String fn = base + "." + tag + (subs.size() > 1 ? "." + (i + 1) : "") + "." + sf.ext;
                    String written = com.wubage.tvplayer.net.Smb.write(sh, dirPath, sanitize(fn), sf.data);
                    out.add(com.wubage.tvplayer.net.Smb.uri(sh, com.wubage.tvplayer.net.Smb.join(dirPath, written)));
                    i++;
                }
                return out;
            } catch (IOException e) {
                Log.w(TAG, "smb save subtitle failed, fallback to local", e);
            }
        }
        File dir = null;
        if (video.file != null && video.file.getParentFile() != null) {
            File p = video.file.getParentFile();
            if (p.exists() && p.canWrite()) dir = p;
        }
        if (dir == null) {
            File ext = ctx.getExternalFilesDir("subtitles");
            if (ext == null) ext = ctx.getFilesDir();
            dir = new File(ext, "subtitles");
        }
        if (!dir.exists() && !dir.mkdirs()) Log.w(TAG, "mkdirs failed " + dir);
        int i = 0;
        for (SubFile sf : subs) {
            String fn = base + "." + tag + (subs.size() > 1 ? "." + (i + 1) : "") + "." + sf.ext;
            File target = new File(dir, sanitize(fn));
            // 不覆盖已存在的同名文件；但同名且同大小视为同一内容，直接复用
            int k = 1;
            File reuse = null;
            while (target.exists() && k < 100) {
                if (sf.data.length > 0 && target.length() == sf.data.length) { reuse = target; break; }
                target = new File(dir, sanitize(base + "." + tag + (subs.size() > 1 ? "." + (i + 1) : "") + "." + (k++) + "." + sf.ext));
            }
            if (reuse != null) { out.add(Uri.fromFile(reuse)); i++; continue; }
            try {
                try (FileOutputStream fos = new FileOutputStream(target)) { fos.write(sf.data); }
                out.add(Uri.fromFile(target));
            } catch (IOException e) {
                Log.w(TAG, "save subtitle failed " + target, e);
                // 回退到应用目录
                File fb = ctx.getExternalFilesDir("subtitles");
                if (fb == null) fb = ctx.getFilesDir();
                File t2 = new File(fb, sanitize(fn));
                try (FileOutputStream fos = new FileOutputStream(t2)) { fos.write(sf.data); out.add(Uri.fromFile(t2)); }
                catch (IOException e2) { Log.w(TAG, "save fallback failed", e2); }
            }
            i++;
        }
        return out;
    }

    public static String sanitize(String n) {
        return n.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    public static String baseName(String n) {
        int i = n.lastIndexOf('.');
        return i <= 0 ? n : n.substring(0, i);
    }

    public static String extOf(String n) {
        int i = n.lastIndexOf('.');
        return i < 0 ? "" : n.substring(i + 1);
    }

    public static byte[] readAll(InputStream in, int max) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0 && bos.size() < max) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    /** 判断字幕语言（简单关键字）。 */
    public static String guessLang(String name, String text) {
        String s = (name + " " + firstLines(text, 2000)).toLowerCase();
        if (s.contains("双语") || s.contains("中英") || s.contains("简英") || s.contains("繁英") || s.contains("bilingual")) return "双语";
        if (s.contains("简体") || s.contains("简中") || s.contains("chs") || s.contains("gb")) return "简体中文";
        if (s.contains("繁体") || s.contains("繁中") || s.contains("cht") || s.contains("big5")) return "繁体中文";
        if (s.contains("english") || s.contains("eng") || s.contains("英文")) return "英文";
        return "";
    }

    private static String firstLines(String t, int n) { return t.length() > n ? t.substring(0, n) : t; }
}
