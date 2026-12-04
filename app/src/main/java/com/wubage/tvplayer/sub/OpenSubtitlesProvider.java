package com.wubage.tvplayer.sub;

import com.wubage.tvplayer.Settings;
import com.wubage.tvplayer.util.Http;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** OpenSubtitles.org REST API（需免费 Api-Key）。 */
public final class OpenSubtitlesProvider implements SubProvider {
    public static final String API = "https://rest.opensubtitles.org";
    private static final String LANGS = "zh-CN,zh-TW,zh,en";

    @Override public String name() { return "OpenSubtitles"; }

    private Map<String, String> headers(Settings s) throws Exception {
        if (s.openSubtitlesApiKey().isEmpty()) throw new Exception("未配置 OpenSubtitles Api-Key（设置 → OpenSubtitles Api-Key）");
        Map<String, String> h = new HashMap<>();
        h.put("Api-Key", s.openSubtitlesApiKey());
        h.put("User-Agent", "MiLocalPlayer v1.0");
        return h;
    }

    @Override public List<SubCandidate> search(Query q, Settings s) throws Exception {
        Map<String, String> h = headers(s);
        List<SubCandidate> out = new ArrayList<>();
        if (q.osHash != null) {
            out.addAll(parse(Http.getString(API + "/search?moviehash=" + Http.urlEncode(q.osHash) + "&languages=" + LANGS, h)));
        }
        if (out.isEmpty()) {
            String kw = q.autoKeyword();
            if (kw.length() >= 2) {
                out.addAll(parse(Http.getString(API + "/search?query=" + Http.urlEncode(kw) + "&languages=" + LANGS, h)));
            }
        }
        for (SubCandidate c : out) c.provider = this;
        return out;
    }

    private List<SubCandidate> parse(String json) throws Exception {
        List<SubCandidate> out = new ArrayList<>();
        JSONArray arr = new JSONArray(json);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.getJSONObject(i);
            JSONObject a = item.optJSONObject("attributes");
            if (a == null) a = item.optJSONObject("data");
            if (a == null) a = item;
            SubCandidate c = new SubCandidate(this);
            c.source = "OpenSubtitles";
            String sid = item.optString("id", a.optString("subtitle_id", a.optString("id")));
            c.id = sid;
            JSONArray files = a.optJSONArray("files");
            if (files == null) continue;
            StringBuilder ids = new StringBuilder();
            StringBuilder names = new StringBuilder();
            for (int k = 0; k < files.length(); k++) {
                JSONObject f = files.optJSONObject(k);
                if (f == null) continue;
                if (ids.length() > 0) ids.append(",");
                ids.append(f.optLong("file_id", -1));
                String fn = f.optString("file_name");
                c.format = SubtitleFiles.extOf(fn).toLowerCase();
                if (names.length() > 0) names.append(" / ");
                names.append(fn);
            }
            if (ids.length() == 0) continue;
            c.id = ids.toString();
            JSONObject fd = a.optJSONObject("feature_details");
            String movie = fd != null ? fd.optString("movie_name", fd.optString("title")) : "";
            c.title = a.optString("release", names.toString());
            if (c.title.isEmpty() || c.title.equals("null")) c.title = movie.isEmpty() ? names.toString() : movie + " " + names.toString();
            c.videoName = names.toString();
            c.lang = langName(a.optString("language"));
            int dl = a.optInt("download_count", 0);
            float rating = (float) a.optDouble("ratings", 0);
            c.rating = (rating > 0 ? rating + " 分 · " : "") + dl + " 次下载";
            c.score = 20 + Math.min(20, dl / 1000);
            if (!movie.isEmpty()) c.title = movie + "  ·  " + names.toString();
            out.add(c);
        }
        return out;
    }

    static String langName(String code) {
        if (code == null) return "";
        String c = code.toLowerCase();
        if (c.contains("zh-cn") || c.contains("zh-hans") || c.equals("zh")) return "简体中文";
        if (c.contains("zh-tw") || c.contains("zh-hant")) return "繁体中文";
        if (c.startsWith("en")) return "英文";
        return code;
    }

    @Override public List<SubFile> download(SubCandidate c, Settings s) throws Exception {
        Map<String, String> h = headers(s);
        List<SubFile> out = new ArrayList<>();
        for (String idStr : c.id.split(",")) {
            if (idStr.isEmpty() || "-1".equals(idStr)) continue;
            JSONObject body = new JSONObject();
            try { body.put("file_id", Long.parseLong(idStr)); } catch (NumberFormatException e) { continue; }
            JSONObject resp = new JSONObject(Http.decode(Http.postJson(API + "/download", body.toString(), h)));
            String link = resp.optString("link");
            String fname = resp.optString("file_name", "subtitle");
            if (link.isEmpty()) continue;
            byte[] data = Http.get(link, null);
            out.addAll(SubtitleFiles.extract(fname, data));
        }
        return out;
    }
}
