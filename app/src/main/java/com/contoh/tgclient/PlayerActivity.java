package com.contoh.tgclient;

import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import java.io.File;

// Pemutar video dan audio bawaan (Media3 / ExoPlayer)
public class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_PATH = "path";
    public static final String EXTRA_TITLE = "title";

    private ExoPlayer player;
    private PlayerView playerView;
    private TextView hint;
    private String path;
    private long position = 0;
    private boolean playWhenReady = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);

        path = getIntent().getStringExtra(EXTRA_PATH);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(title == null ? "" : title);
        }

        playerView = findViewById(R.id.playerView);
        hint = findViewById(R.id.playerHint);
        if (path == null || !new File(path).isFile()) {
            hint.setText("Berkas tidak ditemukan");
            hint.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (player == null && path != null && new File(path).isFile()) {
            player = new ExoPlayer.Builder(this).build();
            playerView.setPlayer(player);
            player.addListener(new Player.Listener() {
                @Override
                public void onPlayerError(PlaybackException error) {
                    hint.setText("Gagal memutar berkas: " + error.getMessage());
                    hint.setVisibility(View.VISIBLE);
                }
            });
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(new File(path))));
            player.seekTo(position);
            player.prepare();
            player.setPlayWhenReady(playWhenReady);
        }
    }

    @Override
    protected void onStop() {
        if (player != null) {
            // Simpan posisi supaya tidak mulai dari awal saat kembali
            position = player.getCurrentPosition();
            playWhenReady = player.getPlayWhenReady();
            player.release();
            player = null;
            playerView.setPlayer(null);
        }
        super.onStop();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
