package com.contoh.tgclient;

import android.graphics.Color;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

public class MessageAdapter extends ListAdapter<TdViewModel.MessageItem, MessageAdapter.VH> {

    public interface OnMediaClick {
        // save = false: buka. save = true: simpan ke Downloads (tekan lama).
        void onClick(TdViewModel.MediaView media, boolean save);
    }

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

    private final OnMediaClick mediaListener;

    public MessageAdapter(OnMediaClick mediaListener) {
        super(DIFF);
        this.mediaListener = mediaListener;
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

        final TdViewModel.MediaView media = m.media;
        if (media == null) {
            h.image.setVisibility(View.GONE);
            h.image.setImageDrawable(null);
            h.image.setTag(null);
            h.mediaStatus.setVisibility(View.GONE);
            return;
        }

        View.OnClickListener open = v -> mediaListener.onClick(media, false);
        View.OnLongClickListener save = v -> {
            mediaListener.onClick(media, true);
            return true;
        };

        boolean showImage = media.image && !media.path.isEmpty();
        if (showImage) {
            h.image.setVisibility(View.VISIBLE);
            ImageLoader.load(h.image, media.path, 800);
            h.mediaStatus.setVisibility(View.GONE);
        } else {
            h.image.setVisibility(View.GONE);
            h.image.setImageDrawable(null);
            h.image.setTag(null);
            if (media.status.isEmpty()) {
                h.mediaStatus.setVisibility(View.GONE);
            } else {
                h.mediaStatus.setVisibility(View.VISIBLE);
                h.mediaStatus.setText(media.status);
            }
        }

        h.image.setOnClickListener(open);
        h.image.setOnLongClickListener(save);
        h.mediaStatus.setOnClickListener(open);
        h.mediaStatus.setOnLongClickListener(save);
        h.text.setOnClickListener(media.completed ? open : null);
        h.text.setOnLongClickListener(media.completed ? save : null);
    }

    static final class VH extends RecyclerView.ViewHolder {
        LinearLayout root;
        LinearLayout bubble;
        TextView name;
        ImageView image;
        TextView mediaStatus;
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
                image = v.findViewById(R.id.messageImage);
                mediaStatus = v.findViewById(R.id.messageMedia);
                text = v.findViewById(R.id.messageText);
            }
        }
    }
}
