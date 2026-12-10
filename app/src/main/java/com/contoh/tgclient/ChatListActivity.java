package com.contoh.tgclient;

import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.ActionBar;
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
        vm.getConnection().observe(this, t -> {
            ActionBar bar = getSupportActionBar();
            if (bar != null) bar.setSubtitle(t == null || t.isEmpty() ? null : t);
        });
        // Sesi hilang (misalnya setelah logout): kembali ke layar login
        vm.getAuthStep().observe(this, this::onAuthStep);

        updateTitle();
    }

    private void onAuthStep(TdViewModel.AuthStep step) {
        if (step == TdViewModel.AuthStep.READY || step == TdViewModel.AuthStep.INIT) return;
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
        finish();
    }

    private void updateTitle() {
        setTitle(vm.isArchiveMode() ? R.string.archive_title : R.string.chats);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_chat_list, menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem item = menu.findItem(R.id.menu_archive);
        if (item != null) {
            item.setTitle(vm.isArchiveMode() ? R.string.show_chats : R.string.show_archive);
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.menu_archive) {
            vm.setArchiveMode(!vm.isArchiveMode());
            updateTitle();
            invalidateOptionsMenu();
            return true;
        }
        if (id == R.id.menu_logout) {
            new AlertDialog.Builder(this)
                    .setMessage(R.string.logout_confirm)
                    .setPositiveButton(R.string.logout, (d, w) -> vm.logOut())
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
