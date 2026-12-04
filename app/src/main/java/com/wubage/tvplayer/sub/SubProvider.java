package com.wubage.tvplayer.sub;

import android.net.Uri;

import com.wubage.tvplayer.Settings;
import com.wubage.tvplayer.media.FileNameParser;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.InputStream;
import java.util.List;


public interface SubProvider {
    String name();

    /** 按文件指纹 + 关键词搜索；返回候选列表（可为空）。抛异常视为该源失败。 */
    List<SubCandidate> search(Query q, Settings s) throws Exception;

    /** 下载并解包，返回字幕文件（已转为 UTF-8）。 */
    List<SubFile> download(SubCandidate c, Settings s) throws Exception;

    interface Progress {
        void onStatus(String msg);
    }

    final class Result {
        public final SubProvider provider;
        public final List<SubCandidate> list;
        public final String error;

        public Result(SubProvider p, List<SubCandidate> l, String e) { provider = p; list = l; error = e; }
    }

    /** 搜索请求所需的全部信息。 */
    final class Query {
        public Uri uri;
        public long size;
        public String fileName;
        public String keyword;   // 用户手动输入的关键词（可空）
        public FileNameParser.ParsedName parsed;
        public String shooterHash;
        public String osHash;
        public String autoKeyword() {
            if (keyword != null && !keyword.trim().isEmpty()) return keyword.trim();
            return parsed != null ? parsed.keyword() : fileName;
        }
    }

    /** 随机读取文件的若干片段（File / content:// 两种实现）。 */
    interface BlockReader {
        long size();
        byte[] read(long offset, int len) throws IOException;
    }

    final class Readers {
        public static BlockReader forUri(final android.content.Context ctx, final Uri uri, final long size) {
            if ("file".equals(uri.getScheme())) {
                final java.io.File f = new java.io.File(uri.getPath());
                return new BlockReader() {
                    @Override public long size() { return f.length(); }
                    @Override public byte[] read(long offset, int len) throws IOException {
                        RandomAccessFile raf = new RandomAccessFile(f, "r");
                        try {
                            raf.seek(offset);
                            byte[] buf = new byte[len];
                            int n = raf.read(buf);
                            raf.close();
                            return n == len ? buf : java.util.Arrays.copyOf(buf, Math.max(n, 0));
                        } finally { try { raf.close(); } catch (IOException ignored) {} }
                    }
                };
            }
            if ("smb".equals(uri.getScheme())) {
                final com.wubage.tvplayer.net.SmbShare sh = com.wubage.tvplayer.net.Smb.match(uri);
                final String path = com.wubage.tvplayer.net.Smb.pathOf(uri);
                final com.wubage.tvplayer.net.Smb.Reader[] holder = new com.wubage.tvplayer.net.Smb.Reader[1];
                return new BlockReader() {
                    private com.wubage.tvplayer.net.Smb.Reader r() throws IOException {
                        if (holder[0] == null) {
                            if (sh == null) throw new IOException("未找到共享配置");
                            holder[0] = com.wubage.tvplayer.net.Smb.open(sh, path);
                        }
                        return holder[0];
                    }
                    @Override public long size() { try { return r().size(); } catch (IOException e) { throw new IllegalStateException(e); } }
                    @Override public byte[] read(long offset, int len) throws IOException {
                        byte[] buf = new byte[len];
                        int got = 0;
                        while (got < len) { int n = r().readAt(offset + got, buf, got, len - got); if (n <= 0) break; got += n; }
                        return got == len ? buf : java.util.Arrays.copyOf(buf, got);
                    }
                };
            }
            return new BlockReader() {
                @Override public long size() { return size; }
                @Override public byte[] read(long offset, int len) throws IOException {
                    InputStream in = ctx.getContentResolver().openInputStream(uri);
                    if (in == null) throw new IOException("open failed " + uri);
                    try {
                        long remain = offset;
                        while (remain > 0) { long sk = in.skip(remain); if (sk <= 0) { if (in.read() < 0) break; sk = 1; } remain -= sk; }
                        byte[] buf = new byte[len];
                        int got = 0;
                        while (got < len) { int n = in.read(buf, got, len - got); if (n < 0) break; got += n; }
                        return got == len ? buf : java.util.Arrays.copyOf(buf, got);
                    } finally { in.close(); }
                }
            };
        }
    }
}
