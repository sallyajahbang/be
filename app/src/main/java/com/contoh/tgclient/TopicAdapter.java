package com.contoh.tgclient;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

public class TopicAdapter extends ListAdapter<TdViewModel.TopicItem, TopicAdapter.VH> {

    public interface OnTopicClick {
        void onClick(TdViewModel.TopicItem topic);
    }

    private static final DiffUtil.ItemCallback<TdViewModel.TopicItem> DIFF =
            new DiffUtil.ItemCallback<TdViewModel.TopicItem>() {
                @Override
                public boolean areItemsTheSame(@NonNull TdViewModel.TopicItem a,
                                               @NonNull TdViewModel.TopicItem b) {
                    return a.threadId == b.threadId;
                }

                @Override
                public boolean areContentsTheSame(@NonNull TdViewModel.TopicItem a,
                                                  @NonNull TdViewModel.TopicItem b) {
                    return a.equals(b);
                }
            };

    private final OnTopicClick listener;

    public TopicAdapter(OnTopicClick listener) {
        super(DIFF);
        this.listener = listener;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_topic, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        TdViewModel.TopicItem t = getItem(position);
        h.name.setText(t.name);
        if (t.unread > 0) {
            h.unread.setVisibility(View.VISIBLE);
            h.unread.setText(String.valueOf(t.unread));
        } else {
            h.unread.setVisibility(View.GONE);
        }
        h.itemView.setOnClickListener(v -> listener.onClick(t));
    }

    static final class VH extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView unread;

        VH(View v) {
            super(v);
            name = v.findViewById(R.id.topicName);
            unread = v.findViewById(R.id.topicUnread);
        }
    }
}
