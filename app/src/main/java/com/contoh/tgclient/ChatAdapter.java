package com.contoh.tgclient;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class ChatAdapter extends ListAdapter<TdViewModel.ChatItem, ChatAdapter.VH> {

    public interface OnChatClick {
        void onClick(TdViewModel.ChatItem chat);
    }

    private static final DiffUtil.ItemCallback<TdViewModel.ChatItem> DIFF =
            new DiffUtil.ItemCallback<TdViewModel.ChatItem>() {
                @Override
                public boolean areItemsTheSame(@NonNull TdViewModel.ChatItem a,
                                               @NonNull TdViewModel.ChatItem b) {
                    return a.id == b.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull TdViewModel.ChatItem a,
                                                  @NonNull TdViewModel.ChatItem b) {
                    return a.equals(b);
                }
            };

    // SimpleDateFormat tidak thread-safe; satu instance per thread
    private static final ThreadLocal<SimpleDateFormat> HHMM = new ThreadLocal<SimpleDateFormat>() {
        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("HH:mm", Locale.getDefault());
        }
    };

    private final OnChatClick listener;

    public ChatAdapter(OnChatClick listener) {
        super(DIFF);
        this.listener = listener;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chat, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        TdViewModel.ChatItem c = getItem(position);
        Avatars.bind(h.avatarFrame, h.avatar, h.avatarInitial, c.title, c.avatarPath,
                Avatars.colorFor(c.id));
        h.title.setText(c.title);
        h.preview.setText(c.preview);
        h.time.setText(c.date > 0 ? formatTime(c.date) : "");

        if (c.unread > 0) {
            h.unread.setVisibility(View.VISIBLE);
            h.unread.setText(String.valueOf(c.unread));
        } else {
            h.unread.setVisibility(View.GONE);
        }

        h.itemView.setOnClickListener(v -> listener.onClick(c));
    }

    static String formatTime(int unixSeconds) {
        return HHMM.get().format(new Date(unixSeconds * 1000L));
    }

    static final class VH extends RecyclerView.ViewHolder {
        final View avatarFrame;
        final ImageView avatar;
        final TextView avatarInitial;
        final TextView title;
        final TextView preview;
        final TextView time;
        final TextView unread;

        VH(View v) {
            super(v);
            avatarFrame = v.findViewById(R.id.avatarFrame);
            avatar = v.findViewById(R.id.chatAvatar);
            avatarInitial = v.findViewById(R.id.avatarInitial);
            Avatars.setupFrame(avatarFrame);
            title = v.findViewById(R.id.chatTitle);
            preview = v.findViewById(R.id.chatPreview);
            time = v.findViewById(R.id.chatTime);
            unread = v.findViewById(R.id.chatUnread);
        }
    }
}
