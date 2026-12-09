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

    private static final int TYPE_MESSAGE = 0;
    private static final int TYPE_SERVICE = 1;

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

    @Override
    public int getItemViewType(int position) {
        return getItem(position).service ? TYPE_SERVICE : TYPE_MESSAGE;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_SERVICE) {
            return new VH(inflater.inflate(R.layout.item_service, parent, false), true);
        }
        return new VH(inflater.inflate(R.layout.item_message, parent, false), false);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        TdViewModel.MessageItem m = getItem(position);

        if (m.service) {
            h.serviceText.setText(m.text);
            return;
        }

        // Pesan keluar di kanan, pesan masuk di kiri
        h.root.setGravity(m.outgoing ? Gravity.END : Gravity.START);
        h.bubble.setBackgroundColor(m.outgoing
                ? Color.parseColor("#2B5278")
                : Color.parseColor("#3A3A3A"));

        if (m.senderName.isEmpty()) {
            h.name.setVisibility(View.GONE);
        } else {
            h.name.setVisibility(View.VISIBLE);
            h.name.setText(m.senderName);
        }
        h.text.setText(m.text);
    }

    static final class VH extends RecyclerView.ViewHolder {
        LinearLayout root;
        LinearLayout bubble;
        TextView name;
        TextView text;
        TextView serviceText;

        VH(View v, boolean service) {
            super(v);
            if (service) {
                serviceText = v.findViewById(R.id.serviceText);
            } else {
                root = v.findViewById(R.id.messageRoot);
                bubble = v.findViewById(R.id.messageBubble);
                name = v.findViewById(R.id.messageName);
                text = v.findViewById(R.id.messageText);
            }
        }
    }
}
