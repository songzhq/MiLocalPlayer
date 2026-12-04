package com.wubage.tvplayer;

import android.content.Context;
import android.content.SharedPreferences;

import com.wubage.tvplayer.net.Smb;
import com.wubage.tvplayer.net.SmbShare;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 所有可配置项集中在此，基于 SharedPreferences 持久化。 */
public class Settings {
    private final SharedPreferences sp;

    private static final String K_ASSRT_TOKEN = "assrt_token";
    private static final String K_OS_APIKEY = "opensubtitles_apikey";
    private static final String K_SHOOTER_URL = "shooter_url";
    private static final String K_ENABLE_SHOOTER = "enable_shooter";
    private static final String K_ENABLE_ASSRT = "enable_assrt";
    private static final String K_ENABLE_OS = "enable_os";
    private static final String K_ENABLE_ZIMUKU = "enable_zimuku";
    private static final String K_AUTO_DOWNLOAD = "auto_download";
    private static final String K_LANG_MODE = "lang_mode"; // 0 中文优先 1 中英双语优先 2 英文
    private static final String K_SUB_SIZE = "sub_size"; // sp
    private static final String K_SPEED = "default_speed";
    private static final String K_RESUME = "resume_enabled";
    private static final String K_AUTO_NEXT = "auto_next";
    private static final String K_SAF_DIRS = "saf_dirs";
    private static final String K_POSITIONS = "positions";
    private static final String K_SMB_SHARES = "smb_shares";
    private static final String K_VIEW_MODE = "view_mode"; // 0 大图标 1 小图标 2 列表（见 CardAdapter.MODE_*）

    public static final String DEFAULT_SHOOTER_URL = "https://www.shooter.cn/api/subapi.php";

    public Settings(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences("mi_local_player", Context.MODE_PRIVATE);
    }

    public String assrtToken() { return sp.getString(K_ASSRT_TOKEN, ""); }
    public void setAssrtToken(String v) { sp.edit().putString(K_ASSRT_TOKEN, v.trim()).apply(); }

    public String openSubtitlesApiKey() { return sp.getString(K_OS_APIKEY, ""); }
    public void setOpenSubtitlesApiKey(String v) { sp.edit().putString(K_OS_APIKEY, v.trim()).apply(); }

    public String shooterUrl() { return sp.getString(K_SHOOTER_URL, DEFAULT_SHOOTER_URL); }
    public void setShooterUrl(String v) { sp.edit().putString(K_SHOOTER_URL, v.trim()).apply(); }

    public boolean enableShooter() { return sp.getBoolean(K_ENABLE_SHOOTER, true); }
    public void setEnableShooter(boolean v) { sp.edit().putBoolean(K_ENABLE_SHOOTER, v).apply(); }

    public boolean enableAssrt() { return sp.getBoolean(K_ENABLE_ASSRT, true); }
    public void setEnableAssrt(boolean v) { sp.edit().putBoolean(K_ENABLE_ASSRT, v).apply(); }

    public boolean enableOpenSubtitles() { return sp.getBoolean(K_ENABLE_OS, true); }
    public void setEnableOpenSubtitles(boolean v) { sp.edit().putBoolean(K_ENABLE_OS, v).apply(); }

    public boolean enableZimuku() { return sp.getBoolean(K_ENABLE_ZIMUKU, true); }
    public void setEnableZimuku(boolean v) { sp.edit().putBoolean(K_ENABLE_ZIMUKU, v).apply(); }

    public boolean autoDownload() { return sp.getBoolean(K_AUTO_DOWNLOAD, true); }
    public void setAutoDownload(boolean v) { sp.edit().putBoolean(K_AUTO_DOWNLOAD, v).apply(); }

    public int langMode() { return sp.getInt(K_LANG_MODE, 0); }
    public void setLangMode(int v) { sp.edit().putInt(K_LANG_MODE, v).apply(); }

    public int subtitleSizeSp() { return sp.getInt(K_SUB_SIZE, 24); }
    public void setSubtitleSizeSp(int v) { sp.edit().putInt(K_SUB_SIZE, v).apply(); }

    public float defaultSpeed() {
        try { return Float.parseFloat(sp.getString(K_SPEED, "1.0")); }
        catch (Exception e) { return 1f; }
    }
    public void setDefaultSpeed(float v) { sp.edit().putString(K_SPEED, String.valueOf(v)).apply(); }

    public boolean resumeEnabled() { return sp.getBoolean(K_RESUME, true); }
    public void setResumeEnabled(boolean v) { sp.edit().putBoolean(K_RESUME, v).apply(); }

    public boolean autoNext() { return sp.getBoolean(K_AUTO_NEXT, true); }
    public void setAutoNext(boolean v) { sp.edit().putBoolean(K_AUTO_NEXT, v).apply(); }

    public int viewMode() {
        int v = sp.getInt(K_VIEW_MODE, 0);
        return v < 0 || v > 2 ? 0 : v;
    }
    public void setViewMode(int v) { sp.edit().putInt(K_VIEW_MODE, v).apply(); }

    public List<String> safDirs() { return new ArrayList<>(sp.getStringSet(K_SAF_DIRS, new LinkedHashSet<String>())); }
    public void addSafDir(String uri) {
        Set<String> s = new LinkedHashSet<>(sp.getStringSet(K_SAF_DIRS, new LinkedHashSet<String>()));
        s.add(uri);
        sp.edit().putStringSet(K_SAF_DIRS, s).apply();
    }
    public void removeSafDir(String uri) {
        Set<String> s = new LinkedHashSet<>(sp.getStringSet(K_SAF_DIRS, new LinkedHashSet<String>()));
        s.remove(uri);
        sp.edit().putStringSet(K_SAF_DIRS, s).apply();
    }

    // ---------------------------------------------------------------- 网络共享（SMB）

    public static class ShareAlreadyExists extends Exception {}

    public List<SmbShare> smbShares() {
        List<SmbShare> out = new ArrayList<>();
        String raw = sp.getString(K_SMB_SHARES, "[]");
        try {
            org.json.JSONArray a = new org.json.JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                SmbShare s = new SmbShare();
                s.id = o.optInt("id");
                s.name = o.optString("name");
                s.host = o.optString("host");
                s.port = o.optInt("port", 445);
                s.share = o.optString("share");
                s.subPath = o.optString("sub");
                s.user = o.optString("user");
                s.pass = o.optString("pass");
                if (s.host.isEmpty() || s.share.isEmpty()) continue;
                out.add(s);
            }
        } catch (Exception e) {
            android.util.Log.w("Settings", "bad shares json", e);
        }
        return out;
    }

    private void saveSmbShares(List<SmbShare> list) {
        org.json.JSONArray a = new org.json.JSONArray();
        for (SmbShare s : list) {
            org.json.JSONObject o = new org.json.JSONObject();
            try {
                o.put("id", s.id).put("name", s.name).put("host", s.host).put("port", s.port).put("share", s.share)
                 .put("sub", s.subPath).put("user", s.user).put("pass", s.pass);
            } catch (Exception ignored) {}
            a.put(o);
        }
        sp.edit().putString(K_SMB_SHARES, a.toString()).apply();
    }

    /** 新增共享；同一 主机:端口/共享 已存在时抛异常。返回分配的 id。 */
    public int addSmbShare(SmbShare s) throws ShareAlreadyExists {
        List<SmbShare> list = smbShares();
        for (SmbShare x : list) if (x.host.equalsIgnoreCase(s.host) && x.port == s.port && x.share.equals(s.share)) throw new ShareAlreadyExists();
        int id = 1;
        for (SmbShare x : list) if (x.id >= id) id = x.id + 1;
        s.id = id;
        list.add(s);
        saveSmbShares(list);
        return id;
    }

    public void updateSmbShare(SmbShare s) {
        List<SmbShare> list = smbShares();
        for (int i = 0; i < list.size(); i++) if (list.get(i).id == s.id) { list.set(i, s); Smb.evict(s.id); break; }
        saveSmbShares(list);
    }

    public void removeSmbShare(int id) {
        List<SmbShare> list = smbShares();
        for (int i = 0; i < list.size(); i++) if (list.get(i).id == id) list.remove(i--);
        saveSmbShares(list);
        Smb.evict(id);
    }

    public SmbShare smbShare(int id) {
        for (SmbShare s : smbShares()) if (s.id == id) return s;
        return null;
    }

    // 播放进度记忆（key = 视频 uri）
    public long getPosition(String key) { return sp.getLong("pos:" + key, -1); }
    public void setPosition(String key, long pos, long dur) {
        if (pos <= 0 || dur <= 0) { sp.edit().remove("pos:" + key).remove("dur:" + key).apply(); return; }
        sp.edit().putLong("pos:" + key, pos).putLong("dur:" + key, dur).apply();
    }
    public void clearPositions() {
        SharedPreferences.Editor e = sp.edit();
        for (String k : sp.getAll().keySet()) if (k.startsWith("pos:") || k.startsWith("dur:")) e.remove(k);
        e.apply();
    }
}
