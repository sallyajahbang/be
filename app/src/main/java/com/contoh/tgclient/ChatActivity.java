package com.contoh.tgclient;

import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

public class ChatActivity extends AppCompatActivity {

    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_TITLE = "title";

    private TdViewModel vm;
    private MessageAdapter adapter;
    private RecyclerView messageRecycler;
    private EditText inputField;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);

        long chatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        setTitle(title == null ? "" : title);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        messageRecycler = findViewById(R.id.messageRecycler);
        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(true); // pesan terbaru di bawah
        messageRecycler.setLayoutManager(lm);
        adapter = new MessageAdapter();
        messageRecycler.setAdapter(adapter);

        inputField = findViewById(R.id.inputField);
        Button sendButton = findViewById(R.id.sendButton);
        sendButton.setOnClickListener(v -> onSend());

        vm = new ViewModelProvider((TgApp) getApplication()).get(TdViewModel.class);
        vm.getMessageList().observe(this, list ->
                adapter.submitList(list, () -> {
                    if (!list.isEmpty()) {
                        messageRecycler.scrollToPosition(list.size() - 1);
                    }
                }));
        vm.getErrorMessage().observe(this, msg -> {
            if (msg != null) {
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                vm.consumeError();
            }
        });

        vm.openChat(chatId);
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
