package com.contoh.tgclient;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.widget.ImageView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Decode gambar di background dengan sampling, supaya RecyclerView tetap halus
public final class ImageLoader {

    private static final ExecutorService EXEC = Executors.newFixedThreadPool(2);

    private ImageLoader() { }

    public static void load(ImageView view, String path, int maxPx) {
        view.setTag(path);
        EXEC.execute(() -> {
            Bitmap bmp = decodeSampled(path, maxPx);
            view.post(() -> {
                // Pastikan view masih menampilkan path yang sama (karena RecyclerView memakai ulang view)
                if (path.equals(view.getTag())) {
                    view.setImageBitmap(bmp);
                }
            });
        });
    }

    public static Bitmap decodeSampled(String path, int maxPx) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int sample = 1;
        while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        return BitmapFactory.decodeFile(path, opts);
    }
}
