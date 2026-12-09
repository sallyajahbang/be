package com.contoh.tgclient;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

public class ChatActivity extends AppCompatActivity {

    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_THREAD_ID = "thread_id";
    public static final String EXTRA_THREAD_TITLE = "thread_title";

    private TdViewModel vm;
    private MessageAdapter adapter;
    private LinearLayoutManager layoutManager;
    private RecyclerView messageRecycler;
    private EditText inputField;
    private long chatId;
    private long threadId;
    private boolean initialScrolled = false;
    private boolean redirected = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);

        chatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0);
        threadId = getIntent().getLongExtra(EXTRA_THREAD_ID, 0);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        String threadTitle = getIntent().getStringExtra(EXTRA_THREAD_TITLE);

        setTitle(title == null ? "" : title);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            if (threadTitle != null) getSupportActionBar().setSubtitle(threadTitle);
        }

        messageRecycler = findViewById(R.id.messageRecycler);
        layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true); // pesan terbaru di bawah
        messageRecycler.setLayoutManager(layoutManager);
        adapter = new MessageAdapter();
        messageRecycler.setAdapter(adapter);

        // Muat history lama saat user scroll ke atas
        messageRecycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy < 0 && layoutManager.findFirstVisibleItemPosition() <= 3) {
                    vm.loadOlder();
                }
            }
        });

        inputField = findViewById(R.id.inputField);
        Button sendButton = findViewById(R.id.sendButton);
        sendButton.setOnClickListener(v -> onSend());

        vm = new ViewModelProvider((TgApp) getApplication()).get(TdViewModel.class);
        vm.getMessageList().observe(this, this::onMessages);
        vm.getForumInfo().observe(this, this::onForumInfo);
        vm.getErrorMessage().observe(this, msg -> {
            if (msg != null) {
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                vm.consumeError();
            }
        });

        vm.openChat(chatId, threadId);
    }

    private void onMessages(List<TdViewModel.MessageItem> list) {
        boolean nearBottom = adapter.getItemCount() == 0
                || layoutManager.findLastVisibleItemPosition() >= adapter.getItemCount() - 2;

        adapter.submitList(list, () -> {
            if (list.isEmpty()) return;
            if (!initialScrolled || nearBottom) {
                messageRecycler.scrollToPosition(list.size() - 1);
                initialScrolled = true;
            }
            // Kalau layar belum penuh atau user masih di atas, lanjutkan memuat history
            if (layoutManager.findFirstVisibleItemPosition() <= 3) {
                vm.loadOlder();
            }
        });
    }

    private void onForumInfo(TdViewModel.ForumInfo info) {
        // Hanya untuk chat ini, dan hanya saat belum memilih topik
        if (info == null || info.chatId != chatId || !info.isForum || threadId != 0 || redirected) {
            return;
        }
        redirected = true;
        Intent i = new Intent(this, TopicsActivity.class);
        i.putExtra(TopicsActivity.EXTRA_CHAT_ID, chatId);
        i.putExtra(TopicsActivity.EXTRA_TITLE, getIntent().getStringExtra(EXTRA_TITLE));
        startActivity(i);
        finish();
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
        if (vm != null) vm.closeChat();
        super.onDestroy();
    }
}
