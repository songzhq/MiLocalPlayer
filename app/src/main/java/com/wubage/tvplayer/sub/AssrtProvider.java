package com.wubage.tvplayer.sub;

import com.wubage.tvplayer.Settings;
import com.wubage.tvplayer.util.Http;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 射手网(伪) assrt.net —— 中文字幕质量最好的来源，需免费 Token。 */
public final class AssrtProvider implements SubProvider {
    public static final String API = "https://api.assrt.net";

    @Override public String name() { return "assrt"; }

    @Override public List<SubCandidate> search(Query q, Settings s) throws Exception {
        String token = s.assrtToken();
        if (token.isEmpty()) throw new Exception("未配置 assrt.net Token（设置 → assrt.net Token）");
        Map<String, String> f = new HashMap<>();
        f.put("token", token);
        f.put("q", q.autoKeyword());
        f.put("is_file", "1");
        f.put("no_muxer", "1");
        f.put("cnt", "15");
        f.put("filelist", "1");
        byte[] body = Http.postForm(API + "/v1/sub/search", f, null);
        JSONObject jo = new JSONObject(Http.decode(body));
        if (jo.optInt("status", -1) != 0) throw new Exception("assrt 返回错误 status=" + jo.optInt("status") + " " + jo.optString("message"));
        List<SubCandidate> out = new ArrayList<>();
        JSONObject sub = jo.optJSONObject("sub");
        if (sub == null) return out;
        JSONArray arr = sub.optJSONArray("subs");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            SubCandidate c = new SubCandidate(this);
            c.source = "assrt";
            c.id = String.valueOf(o.optInt("id"));
            c.title = firstNonEmpty(o.optString("native_name"), o.optString("videoname"), "assrt #" + c.id);
            c.videoName = o.optString("videoname");
            c.lang = o.optJSONObject("lang") != null ? o.optJSONObject("lang").optString("desc") : "";
            c.format = simplify(o.optString("subtype"));
            c.author = o.optString("release_site");
            int votes = o.optInt("vote_score");
            c.rating = votes > 0 ? votes + " 分" : "";
            c.score = 40 + votes;
            JSONArray fl = o.optJSONArray("filelist");
            if (fl != null) {
                StringBuilder fmts = new StringBuilder();
                for (int k = 0; k < fl.length() && k < 4; k++) {
                    String fn = fl.optJSONObject(k) != null ? fl.optJSONObject(k).optString("f") : "";
                    String e = SubtitleFiles.extOf(fn).toLowerCase();
                    if (!e.isEmpty()) { if (fmts.length() > 0) fmts.append("/"); fmts.append(e); }
                }
                if (fmts.length() > 0) c.format = fmts.toString();
            }
            out.add(c);
        }
        return out;
    }

    @Override public List<SubFile> download(SubCandidate c, Settings s) throws Exception {
        String token = s.assrtToken();
        Map<String, String> f = new HashMap<>();
        f.put("token", token);
        f.put("id", c.id);
        JSONObject jo = new JSONObject(Http.decode(Http.postForm(API + "/v1/sub/detail", f, null)));
        if (jo.optInt("status", -1) != 0) throw new Exception("assrt detail 错误 " + jo.optInt("status"));
        JSONArray subs = jo.optJSONObject("sub") != null ? jo.optJSONObject("sub").optJSONArray("subs") : null;
        if (subs == null || subs.length() == 0) throw new Exception("assrt 未返回下载地址");
        JSONObject sub = subs.getJSONObject(0);
        List<SubFile> out = new ArrayList<>();
        // 优先逐个下载压缩包内的文本字幕（服务端已解包）
        JSONArray fl = sub.optJSONArray("filelist");
        if (fl != null) {
            for (int i = 0; i < fl.length(); i++) {
                JSONObject fo = fl.optJSONObject(i);
                if (fo == null) continue;
                String fn = fo.optString("f");
                String url = fo.optString("url");
                String ext = SubtitleFiles.extOf(fn).toLowerCase();
                if (url.isEmpty() || !SubtitleFiles.TEXT_EXTS.contains(ext)) continue;
                try { out.addAll(SubtitleFiles.extract(fn, Http.get(url, null))); }
                catch (Exception e) { android.util.Log.w("assrt", "file dl fail " + fn, e); }
            }
        }
        if (out.isEmpty() && !sub.optString("url").isEmpty()) {
            out.addAll(SubtitleFiles.extract(sub.optString("filename", "sub.zip"), Http.get(sub.optString("url"), null)));
        }
        return out;
    }

    static String simplify(String t) {
        String l = t.toLowerCase();
        if (l.contains("srt")) return "srt";
        if (l.contains("ass")) return "ass";
        if (l.contains("ssa")) return "ssa";
        if (l.contains("webvtt") || l.contains("vtt")) return "vtt";
        if (l.contains("sub") || l.contains("idx")) return "sub";
        return t;
    }

    static String firstNonEmpty(String a, String b, String c) {
        if (a != null && !a.isEmpty() && !"null".equals(a)) return a;
        if (b != null && !b.isEmpty() && !"null".equals(b)) return b;
        return c;
    }
}
