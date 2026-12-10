package com.contoh.tgclient;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModelStore;
import androidx.lifecycle.ViewModelStoreOwner;

// ViewModel disimpan di level Application supaya koneksi TDLib
// tetap sama saat berpindah antar layar.
//
// TDLib dijalankan di sini, bukan di MainActivity. Jika Android mematikan process
// lalu memulihkan ChatListActivity atau ChatActivity langsung, client tetap aktif.
public class TgApp extends Application implements ViewModelStoreOwner {

    private final ViewModelStore viewModelStore = new ViewModelStore();

    @Override
    public void onCreate() {
        super.onCreate();
        new ViewModelProvider(this)
                .get(TdViewModel.class)
                .start(getFilesDir().getAbsolutePath() + "/tdlib");
    }

    @NonNull
    @Override
    public ViewModelStore getViewModelStore() {
        return viewModelStore;
    }
}
