package com.wubage.tvplayer.sub;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public final class Hash {
    private Hash() {}

    public static String md5Hex(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(b);
            StringBuilder sb = new StringBuilder(32);
            for (byte x : d) sb.append(String.format("%02x", x & 0xFF));
            return sb.toString();
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** 射手网算法：4 个位置各 4096 字节分别 MD5，用 ';' 连接。位置：4096、size*2/3、size/3、size-8192。 */
    public static String shooter(SubProvider.BlockReader r) throws IOException {
        long size = r.size();
        if (size < 8192 + 4096) return null;
        long[] pos = { 4096, size / 3 * 2, size / 3, size - 8192 };
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (i > 0) sb.append(';');
            sb.append(md5Hex(r.read(pos[i], 4096)));
        }
        return sb.toString();
    }

    /** OpenSubtitles 算法：MD5(文件大小 int64 小端 + 前 64KB + 后 64KB)。 */
    public static String openSubtitles(SubProvider.BlockReader r) throws IOException {
        long size = r.size();
        ByteBuffer bb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        bb.putLong(size);
        MessageDigest md;
        try { md = MessageDigest.getInstance("MD5"); } catch (Exception e) { throw new RuntimeException(e); }
        md.update(bb.array());
        int blk = 65536;
        if (size < 2 * blk) md.update(r.read(0, (int) size));
        else { md.update(r.read(0, blk)); md.update(r.read(size - blk, blk)); }
        StringBuilder sb = new StringBuilder(32);
        for (byte x : md.digest()) sb.append(String.format("%02x", x & 0xFF));
        return sb.toString();
    }

    /** 兼容旧工具的 SubDB 风格哈希（备用）。 */
    public static String subdb(SubProvider.BlockReader r) throws IOException {
        long size = r.size();
        MessageDigest md;
        try { md = MessageDigest.getInstance("MD5"); } catch (Exception e) { throw new RuntimeException(e); }
        md.update(r.read(size - 65536, 65536));
        md.update(r.read(0, 65536));
        byte[] d = md.digest();
        return String.format("%016x", new BigInteger(1, new byte[] { d[7], d[6], d[5], d[4], d[3], d[2], d[1], d[0] }));
    }

    public static List<String> splitLines(String s) {
        List<String> out = new ArrayList<>();
        for (String l : s.split("\r?\n")) out.add(l);
        return out;
    }
}
