package com.wubage.tvplayer.media;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从文件名解析片名 / 季集 / 年份 / 分辨率 / 来源 / 编码，模拟电视端"识别视频信息"的过程。 */
public final class FileNameParser {
    private FileNameParser() {}

    private static final Pattern P_SEASON_EP = Pattern.compile("[sS](\\d{1,2})\\s*[eE](\\d{1,3})(?:\\s*[-~]?\\s*[eE](\\d{1,3}))?");
    private static final Pattern P_XEP = Pattern.compile("(?<![0-9])(\\d{1,2})x(\\d{1,3})(?![0-9pPxX])");
    private static final Pattern P_EP = Pattern.compile("(?i)(?<![a-z])(?:EP?|第)\\s*(\\d{1,3})(?:\\s*(?:集|话|期|EP?\\s*(\\d{1,3})))?");
    private static final Pattern P_BRACKET_EP = Pattern.compile("\\[(\\d{1,3})\\]");
    private static final Pattern P_YEAR = Pattern.compile("[\\.\\s\\(\\[]((?:19|20)\\d{2})[\\.\\s\\)\\]]");
    private static final Pattern P_RES = Pattern.compile("(?i)(?<![0-9])(480|576|720|1080|1440|2160)[pi]|(?<![0-9a-z])(4k|8k)(?![a-z])");
    private static final Pattern P_SOURCE = Pattern.compile("(?i)WEB[-_. ]?DL|WEB[-_. ]?Rip|Blu[-_. ]?Ray|BDRip|BDMV|Remux|HDTV|HDRip|DVDRip|WEBRip|AMZN|Netflix|NF|DDP?5\\.1");
    private static final Pattern P_CODEC = Pattern.compile("(?i)x265|h\\.?265|hevc|x264|h\\.?264|avc|xvid|mpeg-?2|vc-?1|vp9|av1");
    private static final Pattern P_AUDIO = Pattern.compile("(?i)dts[-_. ]?hd|dts|truehd|ddp?5\\.1|dd\\+?|eac3|ac3|aac|flac|atmos|opus");
    private static final Pattern P_GROUP = Pattern.compile("-([A-Za-z0-9]+)(?:\\.[a-z]{2,4})?$");
    private static final String[] STOP_WORDS = {
            "WEB-DL", "WEBRip", "BluRay", "Blu-Ray", "BDRip", "Remux", "HDTV", "HDRip", "DVDRip", "AMZN", "Netflix",
            "x264", "x265", "H264", "H.264", "H265", "H.265", "HEVC", "AVC", "AAC", "AC3", "DTS", "DDP5", "DD5", "TrueHD", "10bit", "8bit", "HDR", "SDR", "DV", "Dolby", "Vision", "Atmos", "FLAC", "REMASTER", "Extended", "IMAX", "CN", "CHS", "CHT", "ENG", "Baha", "B-Global", "NCOP", "NCED", "Fin",
            "中英双字", "中英字幕", "简繁", "简体繁体", "中文字幕", "中字", "双语", "双语字幕", "高清", "高清版", "抢先版", "国语", "粤语", "配音"
    };

    public static class ParsedName implements java.io.Serializable {
        public String title;
        public int season = -1;
        public int episode = -1;
        public String year;
        public String resolution;
        public String source;
        public String codec;
        public boolean isEpisode() { return episode > 0; }

        public String episodeLabel() {
            if (episode <= 0) return "";
            if (season > 0) return String.format(Locale.US, "S%02dE%02d", season, episode);
            return String.format(Locale.US, "E%02d", episode);
        }

        /** 用于在线字幕搜索的关键词。 */
        public String keyword() {
            if (isEpisode()) return title + " " + episodeLabel();
            if (year != null) return title + " " + year;
            return title;
        }

        public String summary() {
            StringBuilder sb = new StringBuilder();
            if (year != null) sb.append(year);
            if (resolution != null) { if (sb.length() > 0) sb.append(" · "); sb.append(resolution); }
            if (source != null) { if (sb.length() > 0) sb.append(" · "); sb.append(source); }
            if (codec != null) { if (sb.length() > 0) sb.append(" · "); sb.append(codec.toUpperCase(Locale.US)); }
            return sb.toString();
        }
    }

    public static ParsedName parse(String fileName) {
        ParsedName p = new ParsedName();
        String base = fileName;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        // 去掉发布站点/字幕组方括号标识，如 [电影天堂www.dy2018.com]
        base = base.replaceAll("[\\[【][^\\]】]*(?:www\\.|\\.com|\\.cn|\\.net|\\.org)[^\\]】]*[\\]】]", " ").trim();
        if (base.isEmpty()) base = fileName;

        Matcher m = P_SEASON_EP.matcher(base);
        if (m.find()) {
            p.season = Integer.parseInt(m.group(1));
            p.episode = Integer.parseInt(m.group(2));
        } else {
            Matcher m2 = P_EP.matcher(base);
            if (m2.find()) {
                p.episode = Integer.parseInt(m2.group(1));
            } else {
                Matcher m3 = P_XEP.matcher(base);
                if (m3.find()) {
                    p.season = Integer.parseInt(m3.group(1));
                    p.episode = Integer.parseInt(m3.group(2));
                } else {
                    Matcher m4 = P_BRACKET_EP.matcher(base);
                    if (m4.find()) p.episode = Integer.parseInt(m4.group(1));
                }
            }
        }

        m = P_YEAR.matcher(base);
        if (m.find()) p.year = m.group(1);

        m = P_RES.matcher(base);
        if (m.find()) {
            String r = m.group(1) != null ? m.group(1) : m.group(2);
            if ("2160".equals(r) || "4k".equalsIgnoreCase(r)) p.resolution = "4K";
            else if ("8k".equalsIgnoreCase(r)) p.resolution = "8K";
            else p.resolution = r + "p";
        }

        m = P_SOURCE.matcher(base);
        if (m.find()) p.source = m.group().toUpperCase(Locale.US).replace("_", "").replace(".", "").replace(" ", "");
        m = P_CODEC.matcher(base);
        if (m.find()) {
            String c = m.group().toLowerCase(Locale.US);
            if (c.contains("265") || c.contains("hevc")) p.codec = "HEVC";
            else if (c.contains("264") || c.contains("avc")) p.codec = "H.264";
            else p.codec = c.toUpperCase(Locale.US);
        }

        // 片名 = 第一个标记位置之前的文本
        int cut = base.length();
        int[] marks = new int[512];
        int n = 0;
        Matcher[] ms = new Matcher[] { P_SEASON_EP.matcher(base), P_EP.matcher(base), P_XEP.matcher(base), P_YEAR.matcher(base),
                P_RES.matcher(base), Pattern.compile("(?i)WEB|BluRay|Blu-Ray|BDRip|Remux|HDTV|HDRip|DVDRip|AMZN|Netflix|x264|x265|H\\.?264|H\\.?265|HEVC|AAC|AC3|DTS|DDP|DD5|TrueHD|10bit|\\[|\\]").matcher(base) };
        for (Matcher mm : ms) if (mm.find()) marks[n++] = mm.start();
        for (int i = 0; i < n; i++) cut = Math.min(cut, marks[i]);

        String head = base.substring(0, cut);
        head = head.replaceAll("[\\(\\)\\[\\]【】]", " ");
        head = head.replace('.', ' ').replace('_', ' ').replace('．', ' ');
        for (String sw : STOP_WORDS) head = head.replace(sw, " ");
        head = head.replaceAll("\\s{2,}", " ").trim();
        head = head.replaceAll("^[\\-–—\\s]+|[\\-–—\\s]+$", "");
        if (head.isEmpty()) head = base.replaceAll("[._]", " ").trim();
        p.title = head;

        // 剧集名兜底：若片名末尾仍是季号 (如 "xxx 2")，不处理
        return p;
    }

    public static int naturalCompare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String na = a.substring(si, i).replaceFirst("^0+", ""), nb = b.substring(sj, j).replaceFirst("^0+", "");
                int c = na.length() != nb.length() ? Integer.compare(na.length(), nb.length()) : na.compareTo(nb);
                if (c != 0) return c;
            } else {
                int c = Character.compare(Character.toLowerCase(ca), Character.toLowerCase(cb));
                if (c != 0) return c;
                i++; j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }
}
