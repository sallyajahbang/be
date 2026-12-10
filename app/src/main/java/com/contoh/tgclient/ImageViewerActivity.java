package com.contoh.tgclient;

import android.os.Bundle;
import android.widget.ImageView;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;

public class ImageViewerActivity extends AppCompatActivity {

    public static final String EXTRA_PATH = "path";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_image_viewer);
        if (getSupportActionBar() != null) getSupportActionBar().hide();

        String path = getIntent().getStringExtra(EXTRA_PATH);
        if (path == null || !new File(path).isFile()) {
            finish();
            return;
        }

        ImageView iv = findViewById(R.id.fullImage);
        ImageLoader.load(iv, path, 2048);
        iv.setOnClickListener(v -> finish());
    }
}
