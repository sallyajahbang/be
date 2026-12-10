package com.contoh.tgclient;

import android.graphics.Color;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

public class MessageAdapter extends ListAdapter<TdViewModel.MessageItem, MessageAdapter.VH> {

    public interface OnMediaClick {
        // save = false: buka/putar. save = true: simpan ke Downloads (tekan lama).
        void onClick(TdViewModel.MediaView media, boolean save);
    }

    public interface OnReplyClick {
        void onReply(long messageId);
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
    private final OnReplyClick replyListener;

    public MessageAdapter(OnMediaClick mediaListener, OnReplyClick replyListener) {
        super(DIFF);
        this.mediaListener = mediaListener;
        this.replyListener = replyListener;
    }

    public int positionOf(long messageId) {
        return indexIn(getCurrentList(), messageId);
    }

    public static int indexIn(List<TdViewModel.MessageItem> list, long messageId) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == messageId) return i;
        }
        return -1;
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

        bindReply(h, m);

        if (m.text.isEmpty()) {
            h.text.setVisibility(View.GONE);
        } else {
            h.text.setVisibility(View.VISIBLE);
            h.text.setText(m.text);
        }
        bindMedia(h, m);
        bindMeta(h, m);
    }

    // Jam dan status kirim di pojok bawah bubble
    private void bindMeta(VH h, TdViewModel.MessageItem m) {
        if (m.outgoing && m.sendState == TdViewModel.SEND_FAILED) {
            h.meta.setText(R.string.send_failed);
            h.meta.setTextColor(Color.parseColor("#FF8A80"));
        } else if (m.outgoing && m.sendState == TdViewModel.SEND_PENDING) {
            h.meta.setText(R.string.sending);
            h.meta.setTextColor(Color.parseColor("#C8D6E5"));
        } else {
            h.meta.setText(m.date > 0 ? ChatAdapter.formatTime(m.date) : "");
            h.meta.setTextColor(Color.parseColor("#C8D6E5"));
        }
    }

    private void bindReply(VH h, TdViewModel.MessageItem m) {
        if (m.reply == null) {
            h.reply.setVisibility(View.GONE);
            h.reply.setOnClickListener(null);
            return;
        }
        h.reply.setVisibility(View.VISIBLE);
        h.replyName.setText(m.reply.name.isEmpty() ? "Pesan" : m.reply.name);
        h.replyText.setText(m.reply.text);
        long target = m.reply.targetId;
        if (target == 0) {
            // Pesan asal di chat lain: tidak bisa dilompati
            h.reply.setOnClickListener(null);
        } else {
            h.reply.setOnClickListener(v -> replyListener.onReply(target));
        }
    }

    private void bindMedia(VH h, TdViewModel.MessageItem m) {
        TdViewModel.MediaView media = m.media;
        if (media == null) {
            h.visual.setVisibility(View.GONE);
            h.card.setVisibility(View.GONE);
            h.mediaStatus.setVisibility(View.GONE);
            return;
        }

        View.OnClickListener open = v -> mediaListener.onClick(media, false);
        View.OnLongClickListener save = v -> {
            mediaListener.onClick(media, true);
            return true;
        };

        if (media.visual) {
            bindVisual(h, media, open, save);
        } else {
            bindCard(h, media, open, save);
        }
    }

    // Thumbnail gambar, video, GIF, stiker, dan video singkat
    private void bindVisual(VH h, TdViewModel.MediaView media,
                            View.OnClickListener open, View.OnLongClickListener save) {
        h.card.setVisibility(View.GONE);
        h.visual.setVisibility(View.VISIBLE);

        float density = h.itemView.getResources().getDisplayMetrics().density;
        int boxW = Math.round((media.kind.equals("STICKER") ? 140 : 240) * density);
        int ratioH = media.width > 0
                ? Math.round(boxW * (float) media.height / media.width)
                : Math.round(boxW * 0.75f);
        int minH = Math.round(100 * density);
        int maxH = Math.round(360 * density);
        int boxH = Math.max(minH, Math.min(maxH, ratioH));

        // Ukuran sudah tetap sejak awal (dari dimensi TDLib), jadi bubble tidak melompat saat thumbnail muncul
        ViewGroup.LayoutParams lp = h.visual.getLayoutParams();
        if (lp.width != boxW || lp.height != boxH) {
            lp.width = boxW;
            lp.height = boxH;
            h.visual.setLayoutParams(lp);
        }

        // Thumbnail dulu. Kalau belum ada, pakai file penuh jika gambar sudah ada di perangkat.
        String shown = media.thumbPath;
        if (shown.isEmpty() && media.completed && media.mime.startsWith("image/")) {
            shown = media.path;
        }
        if (shown.isEmpty()) {
            h.visualImage.setImageDrawable(null);
            h.visualImage.setTag(null);
        } else {
            ImageLoader.load(h.visualImage, shown, 480);
        }

        h.playOverlay.setVisibility(media.playable ? View.VISIBLE : View.GONE);
        h.visual.setOnClickListener(open);
        h.visual.setOnLongClickListener(save);
        setStatus(h.mediaStatus, media.status, open, save);
    }

    // Kartu dokumen, audio, dan voice note: ikon berwarna + nama + status
    private void bindCard(VH h, TdViewModel.MediaView media,
                          View.OnClickListener open, View.OnLongClickListener save) {
        h.visual.setVisibility(View.GONE);
        h.mediaStatus.setVisibility(View.GONE);
        h.card.setVisibility(View.VISIBLE);

        h.cardIcon.setColorFilter(MediaUi.colorFor(media.name, media.kind));
        h.cardBadge.setText(MediaUi.labelFor(media.name, media.kind));
        h.cardName.setText(media.name);
        h.cardStatus.setText(media.status);
        h.card.setOnClickListener(open);
        h.card.setOnLongClickListener(save);
    }

    private static void setStatus(TextView tv, String status,
                                  View.OnClickListener open, View.OnLongClickListener save) {
        if (status == null || status.isEmpty()) {
            tv.setVisibility(View.GONE);
        } else {
            tv.setVisibility(View.VISIBLE);
            tv.setText(status);
        }
        tv.setOnClickListener(open);
        tv.setOnLongClickListener(save);
    }

    static final class VH extends RecyclerView.ViewHolder {
        LinearLayout root;
        LinearLayout bubble;
        TextView name;
        LinearLayout reply;
        TextView replyName;
        TextView replyText;
        FrameLayout visual;
        ImageView visualImage;
        ImageView playOverlay;
        LinearLayout card;
        ImageView cardIcon;
        TextView cardBadge;
        TextView cardName;
        TextView cardStatus;
        TextView mediaStatus;
        TextView text;
        TextView meta;
        TextView serviceText;

        VH(View v, boolean service) {
            super(v);
            if (service) {
                serviceText = v.findViewById(R.id.serviceText);
            } else {
                root = v.findViewById(R.id.messageRoot);
                bubble = v.findViewById(R.id.messageBubble);
                name = v.findViewById(R.id.messageName);
                reply = v.findViewById(R.id.messageReply);
                replyName = v.findViewById(R.id.replyName);
                replyText = v.findViewById(R.id.replyText);
                visual = v.findViewById(R.id.messageVisual);
                visualImage = v.findViewById(R.id.visualImage);
                playOverlay = v.findViewById(R.id.playOverlay);
                card = v.findViewById(R.id.messageCard);
                cardIcon = v.findViewById(R.id.cardIcon);
                cardBadge = v.findViewById(R.id.cardBadge);
                cardName = v.findViewById(R.id.cardName);
                cardStatus = v.findViewById(R.id.cardStatus);
                mediaStatus = v.findViewById(R.id.messageMedia);
                text = v.findViewById(R.id.messageText);
                meta = v.findViewById(R.id.messageMeta);
            }
        }
    }
}
