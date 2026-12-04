package com.wubage.tvplayer.sub;

import com.wubage.tvplayer.Settings;
import com.wubage.tvplayer.util.Http;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 射手网(shooter.cn) 官方 API 协议实现：按文件指纹（4×4096B MD5）精确匹配。
 * 原站已于 2014 年停止服务（接口返回空），保留此实现是为了兼容同协议的镜像/替代端点，
 * 端点地址可在设置中修改。
 */
public final class ShooterProvider implements SubProvider {
    @Override public String name() { return "shooter"; }

    @Override public List<SubCandidate> search(Query q, Settings s) throws Exception {
        if (q.shooterHash == null) throw new Exception("文件过小或无法读取指纹");
        List<SubCandidate> out = new ArrayList<>();
        String[] langs = { "Chn", "Eng" };
        for (String lang : langs) {
            Map<String, String> f = new HashMap<>();
            f.put("filehash", q.shooterHash);
            f.put("pathinfo", q.fileName);
            f.put("format", "json");
            f.put("lang", lang);
            byte[] body = Http.postForm(s.shooterUrl(), f, null);
            String text = Http.decode(body).trim();
            if (text.isEmpty()) continue;
            if (!text.startsWith("[")) continue;
            JSONArray arr = new JSONArray(text);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                JSONArray files = o.optJSONArray("Files");
                if (files == null) continue;
                SubCandidate c = new SubCandidate(this);
                c.source = "射手";
                c.title = o.optString("Desc");
                if (c.title.isEmpty() || c.title.equals("null")) c.title = q.fileName;
                c.lang = "Chn".equals(lang) ? "简体中文" : "英文";
                c.author = "射手网";
                StringBuilder exts = new StringBuilder();
                List<String[]> links = new ArrayList<>();
                for (int k = 0; k < files.length(); k++) {
                    JSONObject fo = files.optJSONObject(k);
                    if (fo == null) continue;
                    String ext = fo.optString("Ext").toLowerCase();
                    String link = fo.optString("Link");
                    if (link.isEmpty() || !SubtitleFiles.TEXT_EXTS.contains(ext)) continue;
                    if (exts.length() > 0) exts.append("/");
                    exts.append(ext);
                    links.add(new String[] { ext, link });
                }
                c.format = exts.toString();
                c.id = String.valueOf(i);
                c.url = links.isEmpty() ? "" : links.get(0)[1];
                c.score = 35 + (i == 0 ? 5 : 0) + ("Chn".equals(lang) ? 5 : 0);
                if (!links.isEmpty()) {
                    c.rating = "";
                    out.add(c);
                    // 其余格式的链接放到 referer 字段中，用 | 分隔
                    StringBuilder sb = new StringBuilder();
                    for (String[] l : links) { if (sb.length() > 0) sb.append("|"); sb.append(l[0]).append(":").append(l[1]); }
                    c.referer = sb.toString();
                }
            }
        }
        return out;
    }

    @Override public List<SubFile> download(SubCandidate c, Settings s) throws Exception {
        List<SubFile> out = new ArrayList<>();
        if (c.referer != null) {
            for (String part : c.referer.split("\\|")) {
                int i = part.indexOf(':');
                String ext = part.substring(0, i);
                String url = part.substring(i + 1);
                try { out.addAll(SubtitleFiles.extract("sub." + ext, Http.get(url, null))); }
                catch (Exception e) { android.util.Log.w("shooter", "dl fail", e); }
            }
        }
        if (out.isEmpty() && c.url != null && !c.url.isEmpty()) out.addAll(SubtitleFiles.extract("sub.srt", Http.get(c.url, null)));
        return out;
    }
}
