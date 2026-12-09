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
        String safeMime = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, safeMime);
            v.put(MediaStore.Downloads.IS_PENDING, 1);

            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("gagal membuat berkas");

            try (InputStream in = new FileInputStream(src);
                 OutputStream out = ctx.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("gagal membuka tujuan");
                copy(in, out);
            }

            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, done, null, null);
            return "Downloads/" + name;
        }

        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) throw new IOException("penyimpanan tidak tersedia");
        File dst = new File(dir, name);
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            copy(in, out);
        }
        return dst.getAbsolutePath();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
    }
}
