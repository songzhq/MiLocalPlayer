package com.wubage.tvplayer.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** 纯 Java 文本工具（不依赖 Android，可在主机 JVM 上单测）。 */
public final class TextKit {
    private TextKit() {}

    /** 公共前缀至少要有这么长才值得抽出来单独显示。 */
    public static final int MIN_PREFIX = 8;
    /** 组内只有 2 条时，前缀至少要这么长才抽（如两条相邻剧集的子目录）。 */
    public static final int MIN_PREFIX_FOR_PAIR = 20;

    /** 前缀只在这些分隔符处截断，避免把一个词切成两半。 */
    private static final String SEPS = "._- /·:：";

    /** 一组共享同一前缀的条目：prefix 为公共前缀，member[i] 表示第 i 条是否属于该组。 */
    public static final class PrefixGroup {
        public final String prefix;
        private final boolean[] member;
        private final int size;

        PrefixGroup(String prefix, boolean[] member, int size) { this.prefix = prefix; this.member = member; this.size = size; }

        public int size() { return size; }
        public boolean isMember(int i) { return i >= 0 && i < member.length && member[i]; }

        /** 第 i 条去掉公共前缀后的部分；不属于该组、或整条就是前缀时返回原标题。 */
        public String rest(int i, String title) {
            if (title == null) return "";
            if (!isMember(i) || title.length() <= prefix.length() || !title.startsWith(prefix)) return title;
            return title.substring(prefix.length());
        }
    }

    /**
     * 找出"共享公共前缀的条目"中最大的一组（允许有离群条目：它们不属于任何组、保持原标题）。
     * 候选不足两条、或没有任何 ≥2 条的组拥有 ≥MIN_PREFIX 的前缀时返回 null。
     */
    public static PrefixGroup prefixGroup(List<String> titles) {
        int n = titles == null ? 0 : titles.size();
        if (n < 2) return null;
        final List<String> ts = new ArrayList<>(n);
        for (String t : titles) ts.add(t == null ? "" : t.trim());
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, new Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) { return ts.get(a).compareTo(ts.get(b)); }
        });
        boolean[] best = null, cur = new boolean[n];
        String bestPrefix = null;
        int bestSize = 0;
        int i = 0;
        while (i < n) {
            // 字典序相邻的条目才可能共享最长前缀：从 i 开始尽量往后扩
            String common = ts.get(order[i]);
            int j = i + 1;
            while (j < n) {
                String c = lcp(common, ts.get(order[j]));
                if (cutBack(c) < MIN_PREFIX) break;
                common = c;
                j++;
            }
            int size = j - i;
            // 两条同名前缀的条目收益很小、提示反而添乱：要么组够大，要么前缀够长才值得抽
            int cut = cutBack(common);
            boolean worth = size >= 2 && (size >= 3 || cut >= MIN_PREFIX_FOR_PAIR);
            if (worth && cut >= MIN_PREFIX && size > bestSize) {
                bestSize = size;
                bestPrefix = common.substring(0, cut);
                Arrays.fill(cur, false);
                for (int k = i; k < j; k++) cur[order[k]] = true;
                best = cur.clone();
            }
            i = j;
        }
        return best == null ? null : new PrefixGroup(bestPrefix, best, bestSize);
    }

    /** 该标题在列表里是否出现不止一次（重复的标题没有区分度，应改用语言/格式等做标题）。 */
    public static boolean duplicated(List<String> titles, String t) {
        if (t == null || titles == null) return false;
        int c = 0;
        for (String s : titles) if (t.equals(s)) { if (++c >= 2) return true; }
        return false;
    }

    /** 用 " · " 连接非空片段。 */
    public static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null) continue;
            String s = p.trim();
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(s);
        }
        return sb.toString();
    }

    /** 字幕候选与视频的季集相关度加分：同一集 +60，只提到同一季（整季字幕包）+10，明确是别的集 -40，没提季集 0。 */
    public static final int REL_EXACT_EPISODE = 60, REL_SAME_SEASON = 10, REL_OTHER_EPISODE = -40;
    private static final java.util.regex.Pattern SXEX = java.util.regex.Pattern.compile("(?<![0-9])s(\\d{1,2})\\s*[xe]\\s*(\\d{1,3})(?![0-9])");
    private static final java.util.regex.Pattern CN_EP = java.util.regex.Pattern.compile("第\\s*(\\d{1,3})\\s*季.{0,12}?第\\s*(\\d{1,3})\\s*集");
    private static final java.util.regex.Pattern NXE = java.util.regex.Pattern.compile("(?<![0-9])(\\d{1,2})x(\\d{1,3})(?![0-9])");
    private static final java.util.regex.Pattern CN_SEASON = java.util.regex.Pattern.compile("第\\s*(\\d{1,2})\\s*季");
    private static final java.util.regex.Pattern SXX = java.util.regex.Pattern.compile("(?<![0-9a-z])s(\\d{1,2})(?![0-9])");

    private static int seasonOf(java.util.regex.Matcher m) { return Integer.parseInt(m.group(1)); }

    public static int episodeRelevance(String text, int season, int episode) {
        if (text == null || text.trim().isEmpty() || episode <= 0 || season <= 0) return 0;
        String t = text.toLowerCase();
        boolean sameSeason = false, otherEpisode = false;
        java.util.regex.Matcher m = SXEX.matcher(t);
        while (m.find()) {
            int s = Integer.parseInt(m.group(1)), e = Integer.parseInt(m.group(2));
            if (s == season && e == episode) return REL_EXACT_EPISODE;
            if (s != season || e != episode) otherEpisode = true;
            if (s == season) sameSeason = true;
        }
        m = CN_EP.matcher(t);
        while (m.find()) {
            int s = Integer.parseInt(m.group(1)), e = Integer.parseInt(m.group(2));
            if (s == season && e == episode) return REL_EXACT_EPISODE;
            otherEpisode = true;
            if (s == season) sameSeason = true;
        }
        // "1x01" 写法（"1920x1080" 这类分辨率因为前面紧挨数字而不会被当成季集）
        m = NXE.matcher(t);
        while (m.find()) {
            int s = Integer.parseInt(m.group(1)), e = Integer.parseInt(m.group(2));
            if (s == season && e == episode) return REL_EXACT_EPISODE;
            otherEpisode = true;
            if (s == season) sameSeason = true;
        }
        if (otherEpisode) return REL_OTHER_EPISODE;
        m = CN_SEASON.matcher(t);
        if (m.find() && Integer.parseInt(m.group(1)) == season) sameSeason = true;
        // 只写了季号（"Bridgerton.S01.1080p…"）通常是整季字幕包，多半包含这一集
        if (!sameSeason) {
            m = SXX.matcher(t);
            while (m.find()) if (seasonOf(m) == season) { sameSeason = true; break; }
        }
        return sameSeason ? REL_SAME_SEASON : 0;
    }

    private static String lcp(String a, String b) {
        int n = 0, lim = Math.min(a.length(), b.length());
        while (n < lim && a.charAt(n) == b.charAt(n)) n++;
        return a.substring(0, n);
    }

    /** 回退到最后一个分隔符之后。 */
    private static int cutBack(String p) {
        int cut = p.length();
        while (cut > 0 && SEPS.indexOf(p.charAt(cut - 1)) < 0) cut--;
        return cut;
    }

    /** 兼容旧调用：仅当全部标题共享前缀时返回该前缀，否则 null。 */
    public static String commonPrefix(List<String> titles) {
        PrefixGroup g = prefixGroup(titles);
        if (g == null || g.size() != titles.size()) return null;
        for (int i = 0; i < titles.size(); i++) if (g.rest(i, titles.get(i)).equals(titles.get(i))) return null;
        return g.prefix;
    }
}
