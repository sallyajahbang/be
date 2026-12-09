package com.contoh.tgclient;

import android.graphics.Color;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

public class MessageAdapter extends ListAdapter<TdViewModel.MessageItem, MessageAdapter.VH> {

    private static final DiffUtil.ItemCallback<TdViewModel.MessageItem> DIFF =
            new DiffUtil.ItemCallback<TdViewModel.MessageItem>() {
                @Override
                public boolean areItemsTheSame(@NonNull TdViewModel.MessageItem a,
                                               @NonNull TdViewModel.MessageItem b) {
                    return a.id == b.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull TdViewModel.MessageItem a,
                                                  @NonNull TdViewModel.MessageItem b) {
                    return a.equals(b);
                }
            };

    public MessageAdapter() {
        super(DIFF);
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_message, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        TdViewModel.MessageItem m = getItem(position);
        // Pesan keluar di kanan, pesan masuk di kiri
        h.root.setGravity(m.outgoing ? Gravity.END : Gravity.START);
        h.text.setText(m.text);
        h.text.setBackgroundColor(m.outgoing
                ? Color.parseColor("#2B5278")
                : Color.parseColor("#3A3A3A"));
    }

    static final class VH extends RecyclerView.ViewHolder {
        final LinearLayout root;
        final TextView text;

        VH(View v) {
            super(v);
            root = v.findViewById(R.id.messageRoot);
            text = v.findViewById(R.id.messageText);
        }
    }
}
