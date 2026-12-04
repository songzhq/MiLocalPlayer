package com.wubage.tvplayer.net;

import java.io.Serializable;

/** 一个 SMB 网络共享的连接配置（持久化为 JSON）。 */
public class SmbShare implements Serializable {
    public int id;
    public String name;      // 显示名称（为空时自动用 "共享名 @ 主机"）
    public String host;      // IP 或主机名
    public int port;         // 默认 445
    public String share;     // 共享名
    public String subPath;   // 可选：进入共享后的子目录
    public String user;      // 可为空（匿名 / guest）
    public String pass;

    public String displayName() {
        if (name != null && !name.trim().isEmpty()) return name.trim();
        return share + " @ " + host;
    }

    /** 共享内绝对路径（以 / 分隔，不带前导斜杠）。 */
    public String rootPath() {
        String p = subPath == null ? "" : subPath.trim().replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    /** 解析用户输入：host / host:port / \\host\share\sub / smb://host[:port]/share/sub。 */
    public static String[] parse(String input) {
        String s = input == null ? "" : input.trim();
        String host = null, port = null, share = null, sub = null;
        if (s.startsWith("smb://")) s = s.substring(6);
        else if (s.startsWith("\\\\")) s = s.substring(2);
        else if (s.startsWith("//")) s = s.substring(2);
        String rest = s.replace('\\', '/');
        int slash = rest.indexOf('/');
        String authority = slash < 0 ? rest : rest.substring(0, slash);
        String tail = slash < 0 ? "" : rest.substring(slash + 1);
        int colon = authority.lastIndexOf(':');
        if (colon >= 0) { host = authority.substring(0, colon); port = authority.substring(colon + 1); }
        else host = authority;
        int slash2 = tail.indexOf('/');
        if (slash2 < 0) { share = tail; sub = ""; }
        else { share = tail.substring(0, slash2); sub = tail.substring(slash2 + 1); }
        while (sub.startsWith("/")) sub = sub.substring(1);
        while (sub.endsWith("/")) sub = sub.substring(0, sub.length() - 1);
        return new String[] { host == null ? "" : host.trim(), port == null ? "" : port.trim(), share == null ? "" : share.trim(), sub == null ? "" : sub.trim() };
    }
}
