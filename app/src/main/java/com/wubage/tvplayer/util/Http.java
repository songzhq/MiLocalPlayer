package com.wubage.tvplayer.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** 极简 HTTP 工具，基于 HttpURLConnection，不引入第三方库。 */
public final class Http {
    public static final String UA = "MiLocalPlayer/1.0 (Android TV)";
    public static int TIMEOUT_MS = 15000;

    private Http() {}

    public static String urlEncode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); }
        catch (Exception e) { return s; }
    }

    public static byte[] get(String url, Map<String, String> headers) throws IOException {
        return request("GET", url, null, null, headers);
    }

    public static byte[] postForm(String url, Map<String, String> form, Map<String, String> headers) throws IOException {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (!first) sb.append('&');
            sb.append(urlEncode(e.getKey())).append('=').append(urlEncode(e.getValue()));
            first = false;
        }
        return request("POST", url, sb.toString().getBytes(StandardCharsets.UTF_8),
                "application/x-www-form-urlencoded", headers);
    }

    public static byte[] postJson(String url, String json, Map<String, String> headers) throws IOException {
        return request("POST", url, json.getBytes(StandardCharsets.UTF_8), "application/json", headers);
    }

    private static byte[] request(String method, String url, byte[] body, String contentType,
                                  Map<String, String> headers) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod(method);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "*/*");
            if (headers != null) {
                for (Map.Entry<String, String> h : headers.entrySet()) conn.setRequestProperty(h.getKey(), h.getValue());
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", contentType);
                try (OutputStream os = conn.getOutputStream()) { os.write(body); }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) throw new IOException("HTTP " + code);
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                if (code >= 400) throw new IOException("HTTP " + code);
                return bos.toByteArray();
            } finally { in.close(); }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static String getString(String url, Map<String, String> headers) throws IOException {
        return decode(get(url, headers));
    }

    /** 智能解码：BOM → UTF-8 严格校验 → GB18030。 */
    public static String decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF)
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE)
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF)
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        if (isValid(bytes, StandardCharsets.UTF_8)) return new String(bytes, StandardCharsets.UTF_8);
        return new String(bytes, Charset.forName("GB18030"));
    }

    public static boolean isValid(byte[] b, Charset cs) {
        try {
            CharsetDecoder d = cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
            d.decode(java.nio.ByteBuffer.wrap(b));
            return true;
        } catch (Exception e) { return false; }
    }

    public static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) { if (i > 0) sb.append(sep); sb.append(parts.get(i)); }
        return sb.toString();
    }
}
