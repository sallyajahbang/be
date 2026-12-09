package com.contoh.tgclient;

import android.os.Bundle;
import android.widget.ImageView;

import androidx.appcompat.app.AppCompatActivity;

public class ImageViewerActivity extends AppCompatActivity {

    public static final String EXTRA_PATH = "path";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_image_viewer);
        if (getSupportActionBar() != null) getSupportActionBar().hide();

        ImageView iv = findViewById(R.id.fullImage);
        String path = getIntent().getStringExtra(EXTRA_PATH);
        if (path != null) {
            ImageLoader.load(iv, path, 2048);
        }
        iv.setOnClickListener(v -> finish());
    }
}
