package com.contoh.tgclient;

import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;

// Avatar lingkaran untuk daftar chat dan topik.
// Jika ada foto profil, ditampilkan; jika tidak, lingkaran berwarna dengan huruf pertama judul.
final class Avatars {

    static final int PX = 96; // ukuran decode foto, cukup untuk avatar 48dp di layar padat

    // Warna cadangan yang tetap untuk satu chat (berdasarkan id), agar tidak berubah saat digulir
    private static final int[] PALETTE = {
            0xFFE57373, 0xFFF06292, 0xFFBA68C8, 0xFF7986CB, 0xFF4FC3F7,
            0xFF4DB6AC, 0xFF81C784, 0xFFFFB74D, 0xFFA1887F, 0xFF90A4AE
    };

    private Avatars() { }

    // Dipanggil sekali saat view dibuat: membuat bingkai terpotong berbentuk lingkaran
    static void setupFrame(View frame) {
        frame.setClipToOutline(true);
        frame.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
    }

    static int colorFor(long id) {
        return PALETTE[(int) Math.abs(id % PALETTE.length)];
    }

    // color: warna latar ARGB untuk placeholder
    static void bind(View frame, ImageView image, TextView initial, String title,
                     String path, int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        frame.setBackground(bg);

        if (path == null || path.isEmpty()) {
            // Tanpa foto: hapus gambar lama dari view yang dipakai ulang
            image.setTag(null);
            image.setImageDrawable(null);
            image.setVisibility(View.GONE);
            initial.setVisibility(View.VISIBLE);
            initial.setText(letterOf(title));
        } else {
            initial.setVisibility(View.GONE);
            image.setVisibility(View.VISIBLE);
            ImageLoader.load(image, path, PX);
        }
    }

    static String letterOf(String title) {
        if (title == null) return "?";
        String t = title.trim();
        if (t.isEmpty()) return "?";
        int cp = t.codePointAt(0);
        return new String(Character.toChars(Character.toUpperCase(cp)));
    }
}
