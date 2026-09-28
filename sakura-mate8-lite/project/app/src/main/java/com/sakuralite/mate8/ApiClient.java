package com.sakuralite.mate8;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

final class ApiClient {
    private ApiClient() {}

    static String translateImage(String endpoint, String secret, byte[] jpeg) throws Exception {
        String url = normalize(endpoint);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(60000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setUseCaches(false);
        conn.setRequestProperty("Content-Type", "image/jpeg");
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "SakuraMate8Lite/0.2");
        if (secret != null && !secret.isEmpty()) {
            conn.setRequestProperty("X-Bridge-Key", secret);
        }
        conn.setFixedLengthStreamingMode(jpeg.length);

        OutputStream out = conn.getOutputStream();
        out.write(jpeg);
        out.flush();
        out.close();

        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        String body = readUtf8(in);
        conn.disconnect();

        if (code < 200 || code >= 300) {
            throw new Exception("HTTP " + code + ": " + body);
        }

        JSONObject json = new JSONObject(body);
        if (!json.optBoolean("ok", true)) {
            throw new Exception(json.optString("error", "Bridge 返回失败"));
        }

        String translation = json.optString("translation", json.optString("text", "")).trim();
        if (translation.isEmpty()) {
            throw new Exception("没有识别到可翻译文本");
        }
        return translation;
    }

    static String testConnection(String endpoint, String secret) throws Exception {
        String url = healthUrl(endpoint);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(5000);
        conn.setRequestMethod("GET");
        conn.setUseCaches(false);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "SakuraMate8Lite/0.2");
        if (secret != null && !secret.isEmpty()) {
            conn.setRequestProperty("X-Bridge-Key", secret);
        }

        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        String body = readUtf8(in);
        conn.disconnect();

        if (code < 200 || code >= 300) {
            throw new Exception("HTTP " + code + ": " + body);
        }

        String summary = body == null ? "" : body.trim();
        if (summary.length() > 180) summary = summary.substring(0, 180) + "…";
        if (summary.isEmpty()) summary = "HTTP " + code;
        return url + "\n" + summary;
    }

    private static String healthUrl(String endpoint) throws Exception {
        String value = normalize(endpoint);
        URL u = new URL(value);
        int port = u.getPort();
        String authority = u.getHost() + (port >= 0 ? ":" + port : "");
        return u.getProtocol() + "://" + authority + "/health";
    }

    private static String normalize(String endpoint) {
        String value = endpoint == null ? "" : endpoint.trim();
        if (value.isEmpty()) value = "http://192.168.1.50:8090/translate-image";
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            value = "http://" + value;
        }
        try {
            URL u = new URL(value);
            String path = u.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) {
                value += value.endsWith("/") ? "translate-image" : "/translate-image";
            }
        } catch (Exception ignored) {}
        return value;
    }

    private static String readUtf8(InputStream input) throws Exception {
        if (input == null) return "";
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = input.read(chunk)) >= 0) buffer.write(chunk, 0, n);
            return new String(buffer.toByteArray(), "UTF-8");
        } finally {
            input.close();
        }
    }
}
