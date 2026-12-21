package com.jpustudent.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Camera photo ke liye apna file provider (androidx FileProvider ke bina,
 * kyunki APK bina Gradle ke banta hai).
 *
 * Pehle photo MediaStore ke IS_PENDING wale item me likhwai jati thi —
 * Xiaomi/Redmi camera (khaaskar Document mode) us pending item me photo
 * likh hi nahi pata tha, isliye photo document me aata hi nahi tha:
 * na crop, na save, na pehchan. Ab camera seedha app ke apne cache
 * folder ki file me photo likhta hai, grant ki gayi permission ke saath.
 */
public class PhotoProvider extends ContentProvider {
    public static final String AUTHORITY = "com.jpustudent.app.photos";

    public static File cameraDir(android.content.Context ctx) {
        File dir = new File(ctx.getCacheDir(), "camera");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static Uri uriFor(File f) {
        return Uri.parse("content://" + AUTHORITY + "/camera/" + f.getName());
    }

    private File fileFor(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains("..")) return null;
        return new File(cameraDir(getContext()), name);
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        File f = fileFor(uri);
        if (f == null) throw new FileNotFoundException("bad uri");
        int m = ParcelFileDescriptor.MODE_READ_ONLY;
        if (mode != null && mode.contains("w"))
            m = ParcelFileDescriptor.MODE_READ_WRITE
                    | ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_TRUNCATE;
        return ParcelFileDescriptor.open(f, m);
    }

    @Override public String getType(Uri uri) { return "image/jpeg"; }
    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) {
        File f = fileFor(uri);
        return f != null && f.exists() && f.delete() ? 1 : 0;
    }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
