package com.contoh.tgclient;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class ChatActivity extends AppCompatActivity {

    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_THREAD_ID = "thread_id";
    public static final String EXTRA_THREAD_TITLE = "thread_title";
    public static final String EXTRA_FROM_TOPICS = "from_topics";

    private TdViewModel vm;
    private MessageAdapter adapter;
    private LinearLayoutManager layoutManager;
    private RecyclerView messageRecycler;
    private EditText inputField;
    private TextView topicHint;
    private long chatId;
    private long threadId;
    private boolean fromTopics;
    private boolean initialScrolled = false;
    private boolean redirected = false;
    private long jumpTarget = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);

        chatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0);
        threadId = getIntent().getLongExtra(EXTRA_THREAD_ID, 0);
        fromTopics = getIntent().getBooleanExtra(EXTRA_FROM_TOPICS, false);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        String threadTitle = getIntent().getStringExtra(EXTRA_THREAD_TITLE);

        setTitle(title == null ? "" : title);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            if (threadTitle != null) getSupportActionBar().setSubtitle(threadTitle);
        }

        vm = new ViewModelProvider((TgApp) getApplication()).get(TdViewModel.class);

        topicHint = findViewById(R.id.topicHint);
        messageRecycler = findViewById(R.id.messageRecycler);
        layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true);
        messageRecycler.setLayoutManager(layoutManager);
        adapter = new MessageAdapter(
                (media, save) -> vm.requestFile(media, save),
                this::onReplyClick);
        messageRecycler.setAdapter(adapter);

        messageRecycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy < 0 && layoutManager.findFirstVisibleItemPosition() <= 3) {
                    vm.loadOlder();
                }
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) markVisibleRead();
            }
        });

        inputField = findViewById(R.id.inputField);
        Button sendButton = findViewById(R.id.sendButton);
        sendButton.setOnClickListener(v -> onSend());

        vm.getMessageList().observe(this, this::onMessages);
        vm.getForumInfo().observe(this, this::onForumInfo);
        vm.getFileEvent().observe(this, this::onFileEvent);
        vm.getHint().observe(this, h -> {
            topicHint.setText(h == null ? "" : h);
            topicHint.setVisibility(h == null || h.isEmpty() ? View.GONE : View.VISIBLE);
        });
        vm.getErrorMessage().observe(this, msg -> {
            if (msg != null) {
                jumpTarget = 0;
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                vm.consumeError();
            }
        });

        // Dibuka setelah semua observer terpasang, supaya tidak ada hasil yang terlewat
        vm.openChat(chatId, threadId);
    }

    private void onMessages(List<TdViewModel.MessageItem> list) {
        if (!list.isEmpty()) topicHint.setVisibility(View.GONE);
        boolean nearBottom = adapter.getItemCount() == 0
                || layoutManager.findLastVisibleItemPosition() >= adapter.getItemCount() - 2;

        adapter.submitList(list, () -> {
            if (list.isEmpty()) return;

            // Setelah klik quote, scroll ke pesan asal begitu sudah termuat
            if (jumpTarget != 0) {
                int idx = MessageAdapter.indexIn(list, jumpTarget);
                if (idx >= 0) {
                    messageRecycler.scrollToPosition(idx);
                    jumpTarget = 0;
                }
                return;
            }

            if (!initialScrolled || nearBottom) {
                messageRecycler.scrollToPosition(list.size() - 1);
                initialScrolled = true;
            }
            if (layoutManager.findFirstVisibleItemPosition() <= 3) {
                vm.loadOlder();
            }
            markVisibleRead();
        });
    }

    private void markVisibleRead() {
        int first = layoutManager.findFirstVisibleItemPosition();
        int last = layoutManager.findLastVisibleItemPosition();
        List<TdViewModel.MessageItem> list = adapter.getCurrentList();
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION || list.isEmpty()) return;
        List<Long> ids = new ArrayList<>();
        for (int i = Math.max(0, first); i <= Math.min(last, list.size() - 1); i++) {
            ids.add(list.get(i).id);
        }
        vm.markRead(ids);
    }

    private void onReplyClick(long targetId) {
        if (targetId == 0) return;
        int pos = adapter.positionOf(targetId);
        if (pos >= 0) {
            messageRecycler.smoothScrollToPosition(pos);
            return;
        }
        jumpTarget = targetId;
        vm.jumpTo(targetId);
    }

    private void onForumInfo(TdViewModel.ForumInfo info) {
        if (fromTopics || redirected || info == null || info.chatId != chatId
                || !info.isForum || threadId != 0) {
            return;
        }
        // Grup forum: tampilkan daftar topik dulu
        redirected = true;
        Intent i = new Intent(this, TopicsActivity.class);
        i.putExtra(TopicsActivity.EXTRA_CHAT_ID, chatId);
        i.putExtra(TopicsActivity.EXTRA_TITLE, getIntent().getStringExtra(EXTRA_TITLE));
        startActivity(i);
        finish();
    }

    private void onFileEvent(TdViewModel.FileEvent ev) {
        if (ev == null) return;
        vm.consumeFileEvent();

        if (ev.save) {
            new Thread(() -> {
                try {
                    String where = FileSaver.save(this, ev.path, ev.media.name, ev.media.mime);
                    runOnUiThread(() -> Toast.makeText(this,
                            "Tersimpan: " + where, Toast.LENGTH_LONG).show());
                } catch (IOException e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            "Gagal menyimpan: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                }
            }).start();
            return;
        }

        if (ev.media.mime.startsWith("image/")) {
            Intent i = new Intent(this, ImageViewerActivity.class);
            i.putExtra(ImageViewerActivity.EXTRA_PATH, ev.path);
            startActivity(i);
            return;
        }
        if (ev.media.playable) {
            Intent i = new Intent(this, PlayerActivity.class);
            i.putExtra(PlayerActivity.EXTRA_PATH, ev.path);
            i.putExtra(PlayerActivity.EXTRA_TITLE, ev.media.name);
            startActivity(i);
            return;
        }
        openExternal(ev.path, ev.media.mime);
    }

    private void openExternal(String path, String mime) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", new File(path));
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, mime == null || mime.isEmpty() ? "*/*" : mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membuka berkas ini", Toast.LENGTH_SHORT).show();
        } catch (IllegalArgumentException e) {
            Toast.makeText(this, "Berkas tidak bisa dibuka", Toast.LENGTH_SHORT).show();
        }
    }

    private void onSend() {
        String text = inputField.getText().toString();
        if (text.trim().isEmpty()) return;
        vm.sendText(text);
        inputField.setText("");
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    @Override
    protected void onDestroy() {
        if (vm != null) vm.closeChat(chatId, threadId);
        super.onDestroy();
    }
}
