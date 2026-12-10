package com.contoh.tgclient;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public final class FileSaver {

    private FileSaver() { }

    // Mengembalikan keterangan lokasi hasil simpan untuk ditampilkan ke user.
    // Android 10+: masuk ke folder Downloads lewat MediaStore (tanpa izin tambahan).
    // Android 7-9: masuk ke folder Downloads di penyimpanan khusus aplikasi.
    public static String save(Context ctx, String srcPath, String name, String mime) throws IOException {
        File src = new File(srcPath);
        if (!src.isFile()) throw new IOException("berkas belum tersedia");
        String safe = safeName(name);
        String safeMime = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, safe);
            v.put(MediaStore.Downloads.MIME_TYPE, safeMime);
            v.put(MediaStore.Downloads.IS_PENDING, 1);

            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("gagal membuat berkas");

            boolean ok = false;
            try {
                try (InputStream in = new FileInputStream(src);
                     OutputStream out = ctx.getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new IOException("gagal membuka tujuan");
                    copy(in, out);
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Downloads.IS_PENDING, 0);
                ctx.getContentResolver().update(uri, done, null, null);
                ok = true;
            } finally {
                // Jika gagal di tengah jalan, hapus entri setengah jadi agar tidak menumpuk
                if (!ok) ctx.getContentResolver().delete(uri, null, null);
            }
            return "Downloads/" + safe;
        }

        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) throw new IOException("penyimpanan tidak tersedia");
        File dst = new File(dir, safe);
        if (dst.exists()) dst = new File(dir, System.currentTimeMillis() + "_" + safe);
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            copy(in, out);
        }
        return dst.getAbsolutePath();
    }

    // Nama dari pengirim tidak dipercaya: hapus pemisah path dan karakter berbahaya
    static String safeName(String name) {
        String s = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (s.startsWith(".")) s = s.substring(1);
        if (s.isEmpty()) s = "berkas";
        if (s.length() > 120) {
            int dot = s.lastIndexOf('.');
            String ext = dot > 0 && s.length() - dot <= 10 ? s.substring(dot) : "";
            s = s.substring(0, 120 - ext.length()) + ext;
        }
        return s;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
    }
}
