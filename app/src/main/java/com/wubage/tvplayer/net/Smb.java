package com.wubage.tvplayer.net;

import android.net.Uri;
import android.util.Log;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.msdtyp.FileTime;
import com.hierynomus.msfscc.FileAttributes;
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2CreateOptions;
import com.hierynomus.mssmb2.SMB2ShareAccess;
import com.hierynomus.mssmb2.SMBApiException;
import com.hierynomus.smbj.SMBClient;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.File;

import com.wubage.tvplayer.App;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** SMB2/3 客户端封装：按共享缓存连接，提供列目录、随机读、写文件。所有方法阻塞，须在后台线程调用。 */
public final class Smb {
    private static final String TAG = "Smb";
    private static final int READ_AHEAD = 1024 * 1024;
    private static final Map<Integer, Conn> CACHE = new HashMap<>();
    /** 已被新连接替换、但仍被读取器（播放器/缩略图）持有的旧连接；最后一个读取器释放后才真正关闭。 */
    private static final List<Conn> ORPHANS = new ArrayList<>();
    /**
     * 跨网段时空闲连接常被路由/NAS 在几秒内回收，客户端却察觉不到，下一次请求会挂到超时（实测 8 秒）。
     * 因此空闲超过该时长的连接不再复用，直接新建（仅需 ~200ms）；仍在使用中的旧连接保留给持有者。
     */
    private static final long IDLE_MS = 5 * 1000;

    /** 一条 SMB 连接（含登录与树连接），带引用计数。 */
    private static final class Conn {
        final DiskShare ds;
        int opens;          // 正在使用的读取器数量
        long lastUsed;
        boolean orphan;     // 已从 CACHE 移除，等待持有者释放
        Conn(DiskShare ds) { this.ds = ds; this.lastUsed = android.os.SystemClock.elapsedRealtime(); }
    }

    /** 目录中的一个条目。 */
    public static final class Entry {
        public String name;
        public boolean dir;
        public long size;
        public long modified;
    }

    private Smb() {}

    // ---------------------------------------------------------------- 连接

    private static SmbConfig config() {
        return SmbConfig.builder()
                .withTimeout(8, TimeUnit.SECONDS)
                .withSoTimeout(8, TimeUnit.SECONDS)
                .withSigningRequired(false)
                .build();
    }

    /** 取得（或建立）共享对应的连接。空闲过久的连接不复用；旧连接若仍被读取器持有则保留。 */
    public static synchronized Conn share(SmbShare s) throws IOException {
        Conn c = CACHE.get(s.id);
        if (c != null) {
            long idle = android.os.SystemClock.elapsedRealtime() - c.lastUsed;
            if (idle < IDLE_MS && c.ds.isConnected()) {
                c.lastUsed = android.os.SystemClock.elapsedRealtime();
                return c;
            }
            CACHE.remove(s.id);
            retire(c);
        }
        long t0 = android.os.SystemClock.elapsedRealtime();
        SMBClient client = new SMBClient(config());
        try {
            Connection conn = client.connect(s.host, s.port);
            Session session;
            String user = s.user == null ? "" : s.user.trim();
            if (user.isEmpty()) session = conn.authenticate(AuthenticationContext.anonymous());
            else {
                String domain = "";
                int b = user.indexOf('\\');
                if (b > 0) { domain = user.substring(0, b); user = user.substring(b + 1); }
                session = conn.authenticate(new AuthenticationContext(user, (s.pass == null ? "" : s.pass).toCharArray(), domain));
            }
            DiskShare d = (DiskShare) session.connectShare(s.share);
            Conn n = new Conn(d);
            CACHE.put(s.id, n);
            Log.i(TAG, "connected " + s.host + ":" + s.port + "/" + s.share + " as " + (user.isEmpty() ? "anonymous" : user) + " in " + (android.os.SystemClock.elapsedRealtime() - t0) + "ms");
            return n;
        } catch (IOException e) {
            try { client.close(); } catch (Exception ignored) {}
            throw friendly(e, s);
        } catch (RuntimeException e) {
            try { client.close(); } catch (Exception ignored) {}
            throw friendly(e, s);
        }
    }

    /** 丢弃共享当前连接（如配置被修改）。仍被读取器持有的连接会等它们释放后再关闭。 */
    public static synchronized void evict(int shareId) {
        Conn c = CACHE.remove(shareId);
        if (c != null) retire(c);
    }

    public static synchronized void evictAll() {
        for (Integer id : new ArrayList<>(CACHE.keySet())) evict(id);
    }

    /** 把连接移出缓存：无人持有立即关闭，否则进入 ORPHANS 等待释放。 */
    private static synchronized void retire(Conn c) {
        if (c.orphan) return;
        c.orphan = true;
        if (c.opens <= 0) closeHard(c); else ORPHANS.add(c);
    }

    /** 若 c 仍是该共享的当前连接，则将其移出缓存（用于读取器发现连接已失效时）。 */
    private static synchronized void stale(Conn c, int shareId) {
        if (CACHE.get(shareId) == c) CACHE.remove(shareId);
        retire(c);
    }

    private static synchronized void acquire(Conn c) { c.opens++; }

    private static synchronized void release(Conn c) {
        c.opens--;
        if (c.opens <= 0 && c.orphan && ORPHANS.remove(c)) closeHard(c);
    }

    private static void closeHard(Conn c) {
        try {
            final Connection conn = c.ds.getTreeConnect().getSession().getConnection();
            // smbj 的 close() 会先在旧连接上发注销请求；连接已被回收时会挂到超时（实测 8 秒）。改为强制关闭传输层。
            try {
                java.lang.reflect.Method m = conn.getClass().getDeclaredMethod("close", boolean.class);
                m.setAccessible(true);
                m.invoke(conn, true);
            } catch (NoSuchMethodException e) {
                // 退回：后台线程关闭，不阻塞当前操作
                new Thread(new Runnable() { @Override public void run() { try { conn.close(); } catch (Exception ignored) {} } }, "smb-close").start();
            }
        } catch (Exception ignored) {}
    }

    /** 测试连接：能否登录并列出根目录。 */
    public static void test(SmbShare s) throws IOException {
        list(s, s.rootPath());
    }

    private static IOException friendly(Throwable e, SmbShare s) {
        if (e instanceof SMBApiException) {
            long st = ((SMBApiException) e).getStatusCode();
            if (st == 0xC000006AL) return new IOException("用户名或密码错误");
            if (st == 0xC0000034L) return new IOException("路径不存在，请检查共享名和子目录");
            if (st == 0xC00000CCL) return new IOException("共享名不存在：" + s.share);
            if (st == 0xC0000022L || st == 0xC00000BBL) return new IOException("没有访问权限，请检查该账号对共享的权限");
            if (st == 0xC000006DL) return new IOException("服务器拒绝了登录（需要账号密码，或该账号被禁止访问）");
            return new IOException("服务器返回错误 0x" + Long.toHexString(st).toUpperCase() + "：" + e.getMessage());
        }
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (e instanceof java.net.SocketTimeoutException || e instanceof java.net.ConnectException || m.toLowerCase().contains("timeout") || m.toLowerCase().contains("connection refused") || m.toLowerCase().contains("unreachable"))
            return new IOException("无法连接到 " + s.host + ":" + s.port + "，请检查 IP、端口以及电视与 NAS 在同一网络");
        if (e instanceof IOException) return (IOException) e;
        return new IOException(m);
    }

    // ---------------------------------------------------------------- 路径与 URI

    private static String win(String path) {
        String p = path == null ? "" : path.replace('/', '\\');
        while (p.startsWith("\\")) p = p.substring(1);
        while (p.endsWith("\\")) p = p.substring(0, p.length() - 1);
        return p;
    }

    public static String join(String dir, String name) {
        return dir == null || dir.isEmpty() ? name : dir + "/" + name;
    }

    public static String parentPath(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }

    /** 由共享配置 + 共享内路径生成 smb:// URI。 */
    public static Uri uri(SmbShare s, String path) {
        Uri.Builder b = new Uri.Builder().scheme("smb").encodedAuthority(s.host + ":" + s.port).appendPath(s.share);
        if (path != null) for (String seg : path.split("/")) if (!seg.isEmpty()) b.appendPath(seg);
        return b.build();
    }

    /** smb:// URI 中共享内的路径。 */
    public static String pathOf(Uri u) {
        List<String> segs = u.getPathSegments();
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < segs.size(); i++) { if (sb.length() > 0) sb.append('/'); sb.append(segs.get(i)); }
        return sb.toString();
    }

    public static String shareNameOf(Uri u) {
        List<String> segs = u.getPathSegments();
        return segs.isEmpty() ? "" : segs.get(0);
    }

    /** 按主机/端口/共享名查找已保存的共享配置。 */
    public static SmbShare match(Uri u) {
        String host = u.getHost(), share = shareNameOf(u);
        int port = u.getPort() > 0 ? u.getPort() : 445;
        for (SmbShare s : App.settings().smbShares()) {
            if (s.host.equalsIgnoreCase(host) && s.share.equals(share) && (s.port == port || (s.port == 445 && u.getPort() <= 0))) return s;
        }
        return null;
    }

    // ---------------------------------------------------------------- 列目录

    /** 列出目录全部条目（不含 . 与 ..，不含隐藏文件）。 */
    public static List<Entry> list(SmbShare s, String path) throws IOException {
        try {
            return listOnce(s, path);
        } catch (IOException e) {
            // 连接可能已被服务器回收：重连一次再试
            if (isUnreachable(e)) return listOnce(s, path);
            throw e;
        }
    }

    private static boolean isUnreachable(IOException e) {
        String m = String.valueOf(e.getMessage()).toLowerCase();
        return m.contains("connection") || m.contains("closed") || m.contains("reset") || m.contains("broken pipe")
                || m.contains("timeout") || m.contains("transport") || e instanceof java.net.SocketException;
    }

    private static List<Entry> listOnce(SmbShare s, String path) throws IOException {
        long t0 = android.os.SystemClock.elapsedRealtime();
        Conn c = null;
        try {
            c = share(s);
            List<FileIdBothDirectoryInformation> infos = c.ds.list(win(path));
            List<Entry> out = new ArrayList<>();
            for (FileIdBothDirectoryInformation fi : infos) {
                String n = fi.getFileName();
                if (n == null || n.equals(".") || n.equals("..") || n.startsWith(".")) continue;
                Entry e = new Entry();
                e.name = n;
                e.dir = (fi.getFileAttributes() & FileAttributes.FILE_ATTRIBUTE_DIRECTORY.getValue()) != 0;
                e.size = fi.getEndOfFile();
                FileTime t = fi.getLastWriteTime();
                e.modified = t == null ? 0 : t.toEpochMillis();
                out.add(e);
            }
            Log.d(TAG, "list " + path + " -> " + out.size() + " in " + (android.os.SystemClock.elapsedRealtime() - t0) + "ms");
            return out;
        } catch (SMBApiException e) { throw friendly(e, s); }
        catch (IOException e) { if (c != null) stale(c, s.id); throw friendly(e, s); }
    }

    public static boolean isDir(SmbShare s, String path) throws IOException {
        Conn c = null;
        try {
            if (path.isEmpty()) return true;
            c = share(s);
            return c.ds.folderExists(win(path));
        } catch (SMBApiException e) { throw friendly(e, s); }
        catch (IOException e) { if (c != null) stale(c, s.id); throw friendly(e, s); }
    }

    public static long size(SmbShare s, String path) throws IOException {
        Conn c = null;
        try {
            if (path.isEmpty()) return 0;
            c = share(s);
            return c.ds.getFileInformation(win(path)).getStandardInformation().getEndOfFile();
        } catch (SMBApiException e) { throw friendly(e, s); }
        catch (IOException e) { if (c != null) stale(c, s.id); throw friendly(e, s); }
    }

    // ---------------------------------------------------------------- 随机读

    /** 带预读缓冲的随机访问读取器。 */
    public static final class Reader {
        private File file;
        private Conn conn;
        private final long size;
        private final SmbShare share;
        private final String path;
        private boolean retried;
        private long lastIo;
        private byte[] buf = new byte[0];
        private long bufStart;
        private int bufLen;

        private Reader(File file, Conn conn, long size, SmbShare share, String path) {
            this.file = file; this.conn = conn; this.size = size; this.share = share; this.path = path;
        }

        public long size() { return size; }

        /** 读取到 out[off, off+len)，返回读取字节数，到文件末尾返回 -1。 */
        public int readAt(long pos, byte[] out, int off, int len) throws IOException {
            if (pos < 0 || pos >= size) return -1;
            len = (int) Math.min(len, size - pos);
            if (len == 0) return 0;
            if (pos < bufStart || pos + len > bufStart + bufLen) fill(pos, len);
            int o = (int) (pos - bufStart);
            int n = Math.min(len, bufLen - o);
            if (n <= 0) return -1;
            System.arraycopy(buf, o, out, off, n);
            return n;
        }

        private void fill(long pos, int need) throws IOException {
            // 停顿（暂停播放等）超过空闲阈值：连接大概率已被回收，先主动重开文件，避免挂到超时
            if (lastIo != 0 && android.os.SystemClock.elapsedRealtime() - lastIo > IDLE_MS && share != null) reopenSelf(false);
            int want = (int) Math.min(Math.max(need, READ_AHEAD), size - pos);
            byte[] nb = new byte[want];
            int got = 0;
            while (got < want) {
                int n;
                try { n = file.read(nb, pos + got); }
                catch (Exception e) {
                    // 读取中途连接被回收：重连并重开文件一次
                    if (retried || share == null) throw (e instanceof IOException) ? (IOException) e : new IOException(e);
                    retried = true;
                    reopenSelf(true);
                    continue;
                }
                if (n <= 0) break;
                got += n;
            }
            lastIo = android.os.SystemClock.elapsedRealtime();
            buf = nb; bufStart = pos; bufLen = got;
        }

        /** 在（必要时新建的）连接上重开当前文件。 */
        private void reopenSelf(boolean connDead) throws IOException {
            try { file.close(); } catch (Exception ignored) {}
            if (connDead) stale(conn, share.id);
            release(conn);
            conn = share(share);
            acquire(conn);
            try {
                file = conn.ds.openFile(win(path), java.util.EnumSet.of(AccessMask.GENERIC_READ), java.util.EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null);
            } catch (Exception e) {
                release(conn);
                throw friendly(e, share);
            }
        }

        public void close() {
            try { file.close(); } catch (Exception ignored) {}
            if (conn != null) { release(conn); conn = null; }
        }
    }

    public static Reader open(SmbShare s, String path) throws IOException {
        Conn c = share(s);
        acquire(c);
        try {
            File f = c.ds.openFile(win(path), java.util.EnumSet.of(AccessMask.GENERIC_READ), java.util.EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null);
            long size = f.getFileInformation().getStandardInformation().getEndOfFile();
            return new Reader(f, c, size, s, path);
        } catch (SMBApiException e) { release(c); throw friendly(e, s); }
        catch (RuntimeException e) { release(c); stale(c, s.id); throw friendly(e, s); }
    }

    public static byte[] readAll(SmbShare s, String path, int max) throws IOException {
        Reader r = open(s, path);
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] tmp = new byte[64 * 1024];
            long pos = 0;
            while (pos < r.size()) {
                int n = r.readAt(pos, tmp, 0, (int) Math.min(tmp.length, r.size() - pos));
                if (n <= 0) break;
                if (bos.size() + n > max) { bos.write(tmp, 0, max - bos.size()); break; }
                bos.write(tmp, 0, n);
                pos += n;
            }
            return bos.toByteArray();
        } finally { r.close(); }
    }

    /** 写入文件（不覆盖：同名已存在时自动追加序号）。返回实际文件名。 */
    public static String write(SmbShare s, String dir, String fileName, byte[] data) throws IOException {
        Conn c = null;
        try {
            c = share(s);
            DiskShare ds = c.ds;
            String base = fileName, name;
            int k = 0;
            while (true) {
                name = k == 0 ? base : base.replaceFirst("\\.(\\w+)$", "." + k + ".$1");
                String p = win(join(dir, name));
                if (!ds.fileExists(p)) break;
                // 已有同名且同大小的文件：视为同一内容，直接复用，不再另存 .2/.3 副本
                if (data.length > 0) {
                    try { if (ds.getFileInformation(p).getStandardInformation().getEndOfFile() == data.length) return name; } catch (Exception ignored) {}
                }
                k++;
                if (k > 99) throw new IOException("同名文件过多");
            }
            File f = ds.openFile(win(join(dir, name)), java.util.EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_CREATE, java.util.EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE));
            try {
                OutputStream os = f.getOutputStream();
                os.write(data);
                os.flush();
            } finally { f.close(); }
            return name;
        } catch (SMBApiException e) { throw friendly(e, s); }
        catch (IOException e) { if (c != null) stale(c, s.id); throw friendly(e, s); }
    }

    /** 目录是否可写（尝试创建并删除一个临时文件）。 */
    public static boolean canWrite(SmbShare s, String dir) {
        try {
            String n = write(s, dir, ".wb_write_test_" + System.currentTimeMillis(), new byte[0]);
            share(s).ds.rm(win(join(dir, n)));
            return true;
        } catch (Exception e) { return false; }
    }
}
