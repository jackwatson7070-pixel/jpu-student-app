package com.jpustudent.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Server API — wahi purana backend, kuch nahi toota. */
public class Api {
    // Render server URL — workflow APP_URL env se build time par badal sakta hai
    public static final String BASE = "https://jpu-student-app.onrender.com";

    public static class HttpError extends Exception {
        public final int code;
        public HttpError(int code, String msg) { super(msg); this.code = code; }
    }

    private final Context ctx;
    public Api(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    public SharedPreferences prefs() {
        return ctx.getSharedPreferences("jpu_student", Context.MODE_PRIVATE);
    }
    public String accessKey() { return prefs().getString("accessKey", ""); }
    public void setAccessKey(String k) { prefs().edit().putString("accessKey", k == null ? "" : k.trim()).apply(); }

    private HttpURLConnection open(String path, String method) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(20000);
        c.setReadTimeout(90000);
        String k = accessKey();
        if (!k.isEmpty()) c.setRequestProperty("x-access-key", k);
        c.setRequestProperty("Accept", "application/json");
        return c;
    }

    private byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    public JSONObject request(String method, String path, JSONObject body) throws Exception {
        HttpURLConnection c = open(path, method);
        if (body != null) {
            byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setFixedLengthStreamingMode(b.length);
            try (OutputStream os = c.getOutputStream()) { os.write(b); }
        }
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        String text = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        if (code < 200 || code >= 300) {
            String msg = text;
            try {
                JSONObject j = new JSONObject(text);
                msg = j.optString("detail", j.optString("error", text));
            } catch (Exception ignored) {}
            throw new HttpError(code, msg == null || msg.isEmpty() ? ("Server error " + code) : msg);
        }
        return text.isEmpty() ? new JSONObject() : new JSONObject(text);
    }

    public JSONObject get(String path) throws Exception { return request("GET", path, null); }
    public JSONObject post(String path, JSONObject body) throws Exception {
        return request("POST", path, body == null ? new JSONObject() : body);
    }
    public JSONObject put(String path, JSONObject body) throws Exception { return request("PUT", path, body); }
    public JSONObject delete(String path) throws Exception { return request("DELETE", path, null); }

    public byte[] getBytes(String path) throws Exception {
        HttpURLConnection c = open(path, "GET");
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) throw new HttpError(code, "File nahi mili (" + code + ")");
        try (InputStream in = c.getInputStream()) { return readAll(in); }
    }

    /** Server jaag raha hai ya nahi — bina PIN ke health check. */
    public boolean healthOk() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(BASE + "/api/health").openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            return c.getResponseCode() == 200;
        } catch (Exception e) { return false; }
    }
}
