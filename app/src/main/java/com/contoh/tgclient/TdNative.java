package com.contoh.tgclient;

import java.nio.charset.StandardCharsets;

public final class TdNative {
    static { System.loadLibrary("telegram_bridge"); }

    private TdNative() { }

    // Fungsi native (implementasi di telegram_bridge.cpp)
    public static native int nativeCreateClient();
    public static native void nativeSend(int clientId, byte[] json);
    public static native byte[] nativeReceive(double timeoutSeconds);
    public static native byte[] nativeExecute(byte[] json);

    // Wrapper bertipe String, dengan encoding UTF-8 eksplisit
    public static void send(int clientId, String json) {
        nativeSend(clientId, json.getBytes(StandardCharsets.UTF_8));
    }

    public static String receive(double timeoutSeconds) {
        byte[] b = nativeReceive(timeoutSeconds);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    public static String execute(String json) {
        byte[] b = nativeExecute(json.getBytes(StandardCharsets.UTF_8));
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }
}
