package com.jpustudent.app;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Phone backup: Render free disk temporary hai, server reset par documents
 * mit sakte hain. Har document phone par bhi save hota hai; app khulne par
 * server par gayab document phone se khud wapas upload ho jata hai.
 */
public class Store {
    private final Context ctx;
    public Store(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    public File backupDir() {
        File d = new File(ctx.getFilesDir(), "doc-backup");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private File metaFile() { return new File(backupDir(), "meta.json"); }

    public synchronized JSONArray backupMeta() {
        try {
            File f = metaFile();
            if (!f.exists()) return new JSONArray();
            byte[] b = readFile(f);
            return new JSONArray(new String(b, StandardCharsets.UTF_8));
        } catch (Exception e) { return new JSONArray(); }
    }

    private synchronized void saveMeta(JSONArray arr) {
        try (FileOutputStream os = new FileOutputStream(metaFile())) {
            os.write(arr.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    public static byte[] readFile(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
        }
        return b;
    }

    public File backupFile(String clientId, String mime) {
        String ext = "application/pdf".equals(mime) ? ".pdf" : ".jpg";
        return new File(backupDir(), clientId + ext);
    }

    /** Document ka backup phone par rakhen + ek copy Downloads me bhi (uninstall ke baad bhi rahe). */
    public void backupDoc(JSONObject doc, byte[] bytes) {
        try {
            String clientId = doc.optString("clientId", doc.optString("id"));
            if (clientId.isEmpty() || bytes == null) return;
            String mime = doc.optString("mime", "image/jpeg");
            File f = backupFile(clientId, mime);
            try (FileOutputStream os = new FileOutputStream(f)) { os.write(bytes); }
            JSONArray arr = backupMeta();
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject d = arr.getJSONObject(i);
                if (!clientId.equals(d.optString("clientId"))) out.put(d);
            }
            JSONObject meta = new JSONObject(doc.toString());
            meta.put("clientId", clientId);
            out.put(meta);
            saveMeta(out);
            exportToDownloads(doc, bytes);
        } catch (Exception ignored) {}
    }

    public void removeBackup(String clientId) {
        try {
            JSONArray arr = backupMeta();
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject d = arr.getJSONObject(i);
                if (!clientId.equals(d.optString("clientId"))) out.put(d);
                else {
                    File f = backupFile(clientId, d.optString("mime", "image/jpeg"));
                    if (f.exists()) f.delete();
                }
            }
            saveMeta(out);
        } catch (Exception ignored) {}
    }

    public byte[] backupBytes(JSONObject meta) {
        try {
            File f = backupFile(meta.optString("clientId"), meta.optString("mime", "image/jpeg"));
            return f.exists() ? readFile(f) : null;
        } catch (Exception e) { return null; }
    }

    private void exportToDownloads(JSONObject doc, byte[] bytes) {
        if (Build.VERSION.SDK_INT < 29) return; // purane phone par app-folder backup hi rahega
        try {
            String title = doc.optString("title", "document").replaceAll("[^A-Za-z0-9 _-]", "_");
            String ext = "application/pdf".equals(doc.optString("mime")) ? ".pdf" : ".jpg";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, title + ext);
            cv.put(MediaStore.Downloads.MIME_TYPE, doc.optString("mime", "image/jpeg"));
            cv.put(MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/JPU Student Backup");
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri != null) {
                try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                    if (os != null) os.write(bytes);
                }
            }
        } catch (Exception ignored) {}
    }

    /** File ko Downloads me save karen (user ke Download button ke liye). */
    public boolean saveToDownloads(String name, String mime, byte[] bytes) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return false;
                try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                    if (os == null) return false;
                    os.write(bytes);
                }
                return true;
            }
            File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) return false;
            try (FileOutputStream os = new FileOutputStream(new File(dir, name))) { os.write(bytes); }
            return true;
        } catch (Exception e) { return false; }
    }

    public static String dataUrl(String mime, byte[] bytes) {
        return "data:" + mime + ";base64," + Base64.encodeToString(bytes, Base64.NO_WRAP);
    }
}
