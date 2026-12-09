package com.contoh.tgclient;

import java.util.Locale;

// Helper tampilan untuk kartu dokumen, audio, dan video
public final class MediaUi {

    private MediaUi() { }

    public static String extOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        String ext = name.substring(dot + 1);
        return ext.length() > 5 ? "" : ext.toUpperCase(Locale.ROOT);
    }

    // Teks badge di atas ikon, maksimal 4 huruf
    public static String labelFor(String name, String kind) {
        String ext = extOf(name);
        if (ext.isEmpty()) {
            switch (kind) {
                case "AUDIO": ext = "AUDIO"; break;
                case "VOICE": ext = "VOICE"; break;
                case "VIDEO":
                case "VIDEO_NOTE": ext = "VIDEO"; break;
                case "ANIMATION": ext = "GIF"; break;
                default: ext = "FILE"; break;
            }
        }
        return ext.length() > 4 ? ext.substring(0, 4) : ext;
    }

    // Warna ikon sesuai jenis dokumen
    public static int colorFor(String name, String kind) {
        switch (kind) {
            case "AUDIO":
            case "VOICE":
                return 0xFF8E24AA;
            case "VIDEO":
            case "ANIMATION":
            case "VIDEO_NOTE":
                return 0xFFD81B60;
            default:
                break;
        }
        switch (extOf(name).toLowerCase(Locale.ROOT)) {
            case "pdf":
                return 0xFFE53935;
            case "doc":
            case "docx":
            case "odt":
            case "rtf":
                return 0xFF1E88E5;
            case "xls":
            case "xlsx":
            case "csv":
            case "ods":
                return 0xFF43A047;
            case "ppt":
            case "pptx":
            case "odp":
                return 0xFFFB8C00;
            case "zip":
            case "rar":
            case "7z":
            case "tar":
            case "gz":
                return 0xFFF9A825;
            case "apk":
                return 0xFF3DDC84;
            default:
                return 0xFF757575;
        }
    }
}
