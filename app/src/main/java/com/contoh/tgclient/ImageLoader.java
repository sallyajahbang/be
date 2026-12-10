package com.contoh.tgclient;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Decode gambar di background dengan sampling dan cache memori, supaya RecyclerView tetap halus
public final class ImageLoader {

    private static final ExecutorService EXEC = Executors.newFixedThreadPool(3);

    // Maksimal 1/8 memori aplikasi, dihitung dalam KB
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(
            (int) Math.min(Integer.MAX_VALUE, Runtime.getRuntime().maxMemory() / 8 / 1024)) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount() / 1024;
        }
    };

    private ImageLoader() { }

    public static void load(ImageView view, String path, int maxPx) {
        final String key = path + "@" + maxPx;
        view.setTag(key);

        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        // Hapus gambar lama dari view yang dipakai ulang oleh RecyclerView
        view.setImageDrawable(null);

        EXEC.execute(() -> {
            Bitmap bmp = decodeSampled(path, maxPx);
            if (bmp != null) CACHE.put(key, bmp);
            view.post(() -> {
                // Pastikan view masih menampilkan gambar yang diminta
                if (key.equals(view.getTag())) {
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
