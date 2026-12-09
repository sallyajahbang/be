package com.contoh.tgclient;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModelStore;
import androidx.lifecycle.ViewModelStoreOwner;

// ViewModel disimpan di level Application supaya koneksi TDLib
// tetap sama saat berpindah antar layar.
public class TgApp extends Application implements ViewModelStoreOwner {

    private final ViewModelStore viewModelStore = new ViewModelStore();

    @NonNull
    @Override
    public ViewModelStore getViewModelStore() {
        return viewModelStore;
    }
}
