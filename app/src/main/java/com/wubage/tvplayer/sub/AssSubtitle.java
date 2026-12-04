package com.wubage.tvplayer.sub;

import android.text.Layout;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.text.Cue;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.text.Subtitle;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ASS / SSA 字幕解析：只提取对白文本。
 * <p>字幕站发布的 ASS 常带特效排版：用 {@code {\p1} m 20 -1 l ...} 这类矢量绘图“画”出地名、署名，
 * 并用 {@code \pos} / {@code \an} 定位。ExoPlayer 自带的解析器不认识绘图指令，会把绘图命令当文字显示成黑底乱码。
 * 这里把绘图整段丢弃、忽略定位与样式指令，只按时间轴输出可读的对白（属于顶部的对白保留在顶部，其余放底部）。
 */
@OptIn(markerClass = UnstableApi.class)
public final class AssSubtitle implements Subtitle {

    private static final class Ev {
        final long startUs, endUs;
        final Cue cue;
        Ev(long s, long e, Cue c) { startUs = s; endUs = e; cue = c; }
    }

    /** 一行对白提取出的结果。 */
    private static final class Line {
        final String text;
        final boolean top;
        Line(String text, boolean top) { this.text = text; this.top = top; }
    }

    private static final Pattern P_DRAW = Pattern.compile("\\\\p(\\d+)");
    private static final Pattern P_AN = Pattern.compile("\\\\an(\\d+)");
    private static final Pattern P_A = Pattern.compile("\\\\a(\\d+)");
    private static final Pattern P_POS = Pattern.compile("\\\\pos\\(\\s*-?\\d+\\s*,\\s*(-?\\d+)\\s*\\)");

    private final long[] eventTimesUs;
    private final List<Ev> events;

    private AssSubtitle(List<Ev> evs) {
        events = evs;
        long[] t = new long[evs.size() * 2];
        int n = 0;
        for (Ev e : evs) { t[n++] = e.startUs; t[n++] = e.endUs; }
        Arrays.sort(t, 0, n);
        int m = 0;
        for (int i = 0; i < n; i++) if (m == 0 || t[m - 1] != t[i]) t[m++] = t[i];
        eventTimesUs = Arrays.copyOf(t, m);
    }

    /** 解析 UTF-8 编码的 ASS/SSA 文本；返回 null 表示没有解析到任何对白。 */
    public static AssSubtitle parse(byte[] utf8) {
        String[] lines = new String(utf8, StandardCharsets.UTF_8).replace("\uFEFF", "").split("\n");
        Map<String, Boolean> styleTop = new HashMap<>();
        int playResY = 288;
        String section = "";
        String[] styleFmt = null, eventFmt = null;
        List<Ev> evs = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("[") && line.endsWith("]")) { section = line.substring(1, line.length() - 1).trim().toLowerCase(Locale.US); continue; }
            int c = line.indexOf(':');
            if (c < 0) continue;
            String key = line.substring(0, c).trim().toLowerCase(Locale.US);
            String val = line.substring(c + 1).trim();
            if (section.equals("script info")) {
                if (key.equals("playresy")) {
                    try { int v = Integer.parseInt(val.split("[^0-9]", 2)[0]); if (v > 0) playResY = v; } catch (Exception ignored) {}
                }
            } else if (section.equals("v4+ styles") || section.equals("v4 styles")) {
                boolean ssaV4 = section.equals("v4 styles");
                if (key.equals("format")) styleFmt = splitFmt(val);
                else if (key.equals("style") && styleFmt != null) {
                    String[] p = val.split(",", -1);
                    int ai = idx(styleFmt, "alignment");
                    if (p.length > Math.max(0, ai)) styleTop.put(p[0].trim(), ai >= 0 && isTopAlign(parseInt(p[ai]), ssaV4));
                }
            } else if (section.equals("events")) {
                if (key.equals("format")) eventFmt = splitFmt(val);
                else if (key.equals("dialogue") && eventFmt != null) {
                    // Comment 行是制作者备注，不上屏
                    int fStart = idx(eventFmt, "start"), fEnd = idx(eventFmt, "end"), fStyle = idx(eventFmt, "style"), fText = idx(eventFmt, "text");
                    if (fStart < 0 || fEnd < 0 || fText < 0) continue;
                    String[] p = splitFields(val, fText);   // Text 字段本身含逗号，只切到第 fText 个
                    if (p.length <= fText || p.length <= Math.max(fStart, fEnd)) continue;
                    long s = parseTime(p[fStart]), e = parseTime(p[fEnd]);
                    if (s < 0 || e < 0 || e <= s) continue;
                    Boolean styleDefault = (fStyle >= 0 && p.length > fStyle) ? styleTop.get(p[fStyle].trim()) : null;
                    Line ln = extractText(p[fText], playResY, styleDefault != null && styleDefault);
                    if (ln == null) continue;
                    Cue.Builder b = new Cue.Builder().setText(ln.text).setTextAlignment(Layout.Alignment.ALIGN_CENTER);
                    if (ln.top) b.setLine(0.08f, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START);
                    evs.add(new Ev(s, e, b.build()));
                }
            }
        }
        return evs.isEmpty() ? null : new AssSubtitle(evs);
    }

    // ---------------------------------------------------------------- Subtitle

    @Override public int getEventTimeCount() { return eventTimesUs.length; }

    @Override public long getEventTime(int index) { return eventTimesUs[index]; }

    @Override public int getNextEventTimeIndex(long timeUs) {
        int lo = 0, hi = eventTimesUs.length;   // 第一个严格大于 timeUs 的事件下标
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (eventTimesUs[mid] <= timeUs) lo = mid + 1; else hi = mid;
        }
        return lo < eventTimesUs.length ? lo : C.INDEX_UNSET;
    }

    @Override public List<Cue> getCues(long timeUs) {
        List<Cue> out = new ArrayList<>();
        for (Ev e : events) if (e.startUs <= timeUs && timeUs < e.endUs) out.add(e.cue);
        return out;
    }

    // ---------------------------------------------------------------- 工具

    /** 是否为顶部对齐。ASS（V4+）用小键盘 1-9；SSA（V4）和 \a 用 1-3 底部、5-7 顶部。 */
    private static boolean isTopAlign(int align, boolean ssaV4) {
        return ssaV4 ? align >= 5 && align <= 7 : align >= 7;
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 2; }
    }

    private static String[] splitFmt(String val) {
        String[] p = val.split(",");
        for (int i = 0; i < p.length; i++) p[i] = p[i].trim().toLowerCase(Locale.US);
        return p;
    }

    private static int idx(String[] fmt, String name) {
        for (int i = 0; i < fmt.length; i++) if (fmt[i].equals(name)) return i;
        return -1;
    }

    /** 按逗号切分，最后一段（第 max 段起）保留其中的逗号。 */
    private static String[] splitFields(String val, int max) {
        List<String> out = new ArrayList<>();
        int start = 0;
        while (out.size() < max) {
            int c = val.indexOf(',', start);
            if (c < 0) break;
            out.add(val.substring(start, c));
            start = c + 1;
        }
        out.add(val.substring(start));
        return out.toArray(new String[0]);
    }

    /** "H:MM:SS.CC" 或 SSA 的 "H:MM:SS:CC" → 微秒；无法解析返回 -1。 */
    private static long parseTime(String s) {
        try {
            String[] p = s.trim().split(":");
            if (p.length < 3) return -1;
            double secs = Double.parseDouble(p.length >= 4 ? p[2] + "." + p[3] : p[2]);
            long totalCs = Math.round((Long.parseLong(p[0].trim()) * 3600L + Long.parseLong(p[1].trim()) * 60L + secs) * 100.0);
            return totalCs * 10_000L;
        } catch (Exception e) { return -1; }
    }

    /**
     * 提取一行对白的可读文本：换行标记转成换行，花括号内的指令全部丢弃（样式、定位、绘图等），
     * 其中 {@code \p1}…{@code \p0} 之间的内容是绘图命令而不是文字。纯绘图行返回 null。
     */
    private static Line extractText(String in, int playResY, boolean topDefault) {
        StringBuilder sb = new StringBuilder();
        Boolean top = null;          // 指令里显式给出的对齐方式（后者覆盖前者）
        Boolean posTop = null;       // \pos 的纵向位置推断出的对齐方式（优先级低于 \an / \a）
        int drawing = 0;             // >0：处于绘图模式
        int i = 0;
        final int n = in.length();
        while (i < n) {
            char c = in.charAt(i);
            if (c == '{') {
                int j = in.indexOf('}', i + 1);
                String tag = (j < 0 ? in.substring(i + 1) : in.substring(i + 1, j)).toLowerCase(Locale.US);
                Matcher m = P_DRAW.matcher(tag);
                while (m.find()) drawing += parseInt(m.group(1)) > 0 ? 1 : -1;
                if (drawing < 0) drawing = 0;
                m = P_AN.matcher(tag);
                if (m.find()) top = isTopAlign(parseInt(m.group(1)), false);
                m = P_A.matcher(tag);
                if (m.find()) top = isTopAlign(parseInt(m.group(1)), true);
                m = P_POS.matcher(tag);
                if (m.find()) posTop = Integer.parseInt(m.group(1)) < playResY / 2;
                i = j < 0 ? n : j + 1;
            } else if (c == '\\' && i + 1 < n) {
                char nx = in.charAt(i + 1);
                boolean known = nx == 'N' || nx == 'n' || nx == 'h';
                if (drawing == 0 && known) sb.append(nx == 'h' ? ' ' : '\n');
                i += known ? 2 : 1;
            } else {
                if (drawing == 0) sb.append(c);
                i++;
            }
        }
        String text = sb.toString().trim();
        if (text.isEmpty()) return null;
        boolean isTop = top != null ? top : posTop != null ? posTop : topDefault;
        return new Line(text, isTop);
    }
}
