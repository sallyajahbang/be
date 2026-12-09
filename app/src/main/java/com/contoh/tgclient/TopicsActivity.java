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

public class TopicsActivity extends AppCompatActivity {

    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_TITLE = "title";

    private TdViewModel vm;
    private TopicAdapter adapter;
    private TextView emptyText;
    private long chatId;
    private String chatTitle;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_topics);

        chatId = getIntent().getLongExtra(EXTRA_CHAT_ID, 0);
        chatTitle = getIntent().getStringExtra(EXTRA_TITLE);
        setTitle(chatTitle == null ? "" : chatTitle);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setSubtitle(getString(R.string.topics));
        }

        emptyText = findViewById(R.id.emptyText);

        RecyclerView rv = findViewById(R.id.topicRecycler);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new TopicAdapter(topic -> {
            Intent i = new Intent(this, ChatActivity.class);
            i.putExtra(ChatActivity.EXTRA_CHAT_ID, chatId);
            i.putExtra(ChatActivity.EXTRA_TITLE, chatTitle);
            i.putExtra(ChatActivity.EXTRA_THREAD_ID, topic.threadId);
            i.putExtra(ChatActivity.EXTRA_THREAD_TITLE, topic.name);
            i.putExtra(ChatActivity.EXTRA_FROM_TOPICS, true);
            startActivity(i);
        });
        rv.setAdapter(adapter);

        vm = new ViewModelProvider((TgApp) getApplication()).get(TdViewModel.class);
        vm.getTopicList().observe(this, list -> {
            adapter.submitList(list);
            emptyText.setVisibility(list == null || list.isEmpty() ? View.VISIBLE : View.GONE);
        });
        vm.getErrorMessage().observe(this, msg -> {
            if (msg != null) {
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                vm.consumeError();
            }
        });

        vm.loadTopics(chatId);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
