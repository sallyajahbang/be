package com.contoh.tgclient;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

public class ChatListActivity extends AppCompatActivity {

    private TdViewModel vm;
    private ChatAdapter adapter;
    private TextView emptyText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat_list);
        setTitle(R.string.chats);

        emptyText = findViewById(R.id.emptyText);

        RecyclerView rv = findViewById(R.id.chatRecycler);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ChatAdapter(chat -> {
            Intent i = new Intent(this, ChatActivity.class);
            i.putExtra(ChatActivity.EXTRA_CHAT_ID, chat.id);
            i.putExtra(ChatActivity.EXTRA_TITLE, chat.title);
            startActivity(i);
        });
        rv.setAdapter(adapter);

        vm = new ViewModelProvider((TgApp) getApplication()).get(TdViewModel.class);
        vm.getChatList().observe(this, list -> {
            adapter.submitList(list);
            emptyText.setVisibility(list == null || list.isEmpty() ? View.VISIBLE : View.GONE);
        });
        vm.getErrorMessage().observe(this, msg -> {
            if (msg != null) {
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                vm.consumeError();
            }
        });
    }
}
