package com.contoh.tgclient;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/*
 * Catatan topik forum (API TDLib baru):
 *  - pesan membawa field "topic_id" berisi messageTopicForum { forum_topic_id }
 *  - sendMessage memakai "topic_id" yang sama
 *  - riwayat satu topik lewat getForumTopicHistory
 *  - daftar topik lewat getForumTopics; setiap topik punya info.forum_topic_id
 * Field lama "message_thread_id" tetap dibaca sebagai cadangan.
 * Jika getForumTopicHistory gagal (TDLib lama), aplikasi memindai riwayat chat.
 *
 * ID int64 dikirim sebagai string; forum_topic_id (int32) dikirim sebagai angka.
 * Semua perubahan LiveData dilakukan di main thread, dan hasil dari chat yang
 * sudah ditutup dibuang lewat nomor generasi (openGen).
 */
public class TdViewModel extends ViewModel {

    private static final String TAG = "TdViewModel";

    public enum AuthStep {
        INIT, PHONE, CODE, PASSWORD, REGISTER, EMAIL, EMAIL_CODE, OTHER_DEVICE, READY, CLOSED
    }

    public static final long GENERAL_TOPIC_ID = 1;
    // Prioritas unduhan foto profil: rendah agar tidak menyalip unduhan media yang diminta pengguna
    private static final int AVATAR_PRIORITY = 1;

    public static final int SEND_OK = 0;
    public static final int SEND_PENDING = 1;
    public static final int SEND_FAILED = 2;

    private static final Set<String> VISUAL_KINDS =
            new HashSet<>(Arrays.asList("PHOTO", "VIDEO", "ANIMATION", "VIDEO_NOTE"));
    private static final Set<String> PLAYABLE_KINDS =
            new HashSet<>(Arrays.asList("VIDEO", "ANIMATION", "VIDEO_NOTE", "AUDIO", "VOICE"));

    // Batas cache media: 1 GB, dan file yang tidak dibuka 30 hari akan dihapus
    private static final long STORAGE_LIMIT_BYTES = 1024L * 1024L * 1024L;
    private static final int STORAGE_TTL_SECONDS = 30 * 24 * 60 * 60;
    private static final long CLEANUP_INTERVAL_SECONDS = 6L * 60 * 60;

    // Gambar/stiker yang lebih kecil dari ini diunduh otomatis saat terlihat
    private static final long AUTO_DOWNLOAD_MAX = 1024L * 1024L;
    private static final long DEBOUNCE_MS = 120;
    private static final int TOPIC_PAGE_LIMIT = 100;
    private static final int TOPIC_MAX_PAGES = 10;

    // ===== Model untuk UI (immutable) =====

    public static final class ChatItem {
        public final long id;
        public final String title;
        public final String preview;
        public final int date;
        public final int unread;
        public final long order;
        public final String avatarPath; // foto profil kecil, kosong jika belum ada / belum diunduh
        public final boolean pinned;    // disematkan di daftar yang sedang dilihat
        public final boolean muted;     // notifikasi dibisukan

        ChatItem(long id, String title, String preview, int date, int unread, long order,
                 String avatarPath, boolean pinned, boolean muted) {
            this.id = id;
            this.title = title;
            this.preview = preview;
            this.date = date;
            this.unread = unread;
            this.order = order;
            this.avatarPath = avatarPath;
            this.pinned = pinned;
            this.muted = muted;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ChatItem)) return false;
            ChatItem c = (ChatItem) o;
            return id == c.id && date == c.date && unread == c.unread && order == c.order
                    && Objects.equals(title, c.title) && Objects.equals(preview, c.preview)
                    && Objects.equals(avatarPath, c.avatarPath)
                    && pinned == c.pinned && muted == c.muted;
        }

        @Override
        public int hashCode() { return Long.hashCode(id); }
    }

    public static final class MediaView {
        public final int fileId;
        public final String kind;
        public final String name;
        public final String mime;
        public final String status;     // teks di bawah media, kosong jika tidak perlu
        public final String path;       // file penuh, kosong jika belum diunduh
        public final boolean completed; // file penuh sudah ada
        public final String thumbPath;  // thumbnail, kosong jika belum diunduh
        public final int width;         // dimensi untuk ukuran placeholder
        public final int height;
        public final boolean visual;    // tampil sebagai thumbnail, selain itu sebagai kartu
        public final boolean playable;  // bisa diputar di pemutar bawaan

        MediaView(int fileId, String kind, String name, String mime, String status, String path,
                  boolean completed, String thumbPath, int width, int height,
                  boolean visual, boolean playable) {
            this.fileId = fileId;
            this.kind = kind;
            this.name = name;
            this.mime = mime;
            this.status = status;
            this.path = path;
            this.completed = completed;
            this.thumbPath = thumbPath;
            this.width = width;
            this.height = height;
            this.visual = visual;
            this.playable = playable;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MediaView)) return false;
            MediaView m = (MediaView) o;
            return fileId == m.fileId && completed == m.completed && width == m.width
                    && height == m.height && visual == m.visual && playable == m.playable
                    && Objects.equals(name, m.name) && Objects.equals(mime, m.mime)
                    && Objects.equals(status, m.status) && Objects.equals(path, m.path)
                    && Objects.equals(thumbPath, m.thumbPath);
        }

        @Override
        public int hashCode() { return fileId; }
    }

    public static final class ReplyView {
        public final long targetId; // 0 jika pesan asal ada di chat lain atau belum diketahui
        public final String name;
        public final String text;

        ReplyView(long targetId, String name, String text) {
            this.targetId = targetId;
            this.name = name;
            this.text = text;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ReplyView)) return false;
            ReplyView r = (ReplyView) o;
            return targetId == r.targetId && Objects.equals(name, r.name) && Objects.equals(text, r.text);
        }

        @Override
        public int hashCode() { return Long.hashCode(targetId); }
    }

    public static final class MessageItem {
        public final long id;
        public final boolean outgoing;
        public final String senderName;
        public final String text;
        public final boolean service;
        public final int date;
        public final MediaView media;
        public final ReplyView reply;
        public final int sendState; // 0 terkirim, 1 sedang dikirim, 2 gagal

        MessageItem(long id, boolean outgoing, String senderName, String text, boolean service,
                    int date, MediaView media, ReplyView reply, int sendState) {
            this.id = id;
            this.outgoing = outgoing;
            this.senderName = senderName;
            this.text = text;
            this.service = service;
            this.date = date;
            this.media = media;
            this.reply = reply;
            this.sendState = sendState;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MessageItem)) return false;
            MessageItem m = (MessageItem) o;
            return id == m.id && outgoing == m.outgoing && service == m.service
                    && date == m.date && sendState == m.sendState
                    && Objects.equals(senderName, m.senderName) && Objects.equals(text, m.text)
                    && Objects.equals(media, m.media) && Objects.equals(reply, m.reply);
        }

        @Override
        public int hashCode() { return Long.hashCode(id); }
    }

    public static final class TopicItem {
        public final long threadId;
        public final String name;
        public final int unread;
        public final int color; // warna ikon topik dari TDLib (RGB), 0 jika tidak ada

        TopicItem(long threadId, String name, int unread, int color) {
            this.threadId = threadId;
            this.name = name;
            this.unread = unread;
            this.color = color;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof TopicItem)) return false;
            TopicItem t = (TopicItem) o;
            return threadId == t.threadId && unread == t.unread && color == t.color
                    && Objects.equals(name, t.name);
        }

        @Override
        public int hashCode() { return Long.hashCode(threadId); }
    }

    public static final class ForumInfo {
        public final long chatId;
        public final boolean isForum;

        ForumInfo(long chatId, boolean isForum) {
            this.chatId = chatId;
            this.isForum = isForum;
        }
    }

    // Kejadian satu kali: file penuh selesai diunduh dan siap dibuka atau disimpan
    public static final class FileEvent {
        public final int fileId;
        public final String path;
        public final MediaView media;
        public final boolean save;

        FileEvent(int fileId, String path, MediaView media, boolean save) {
            this.fileId = fileId;
            this.path = path;
            this.media = media;
            this.save = save;
        }
    }

    // ===== State internal =====

    private static final class ChatState {
        final long id;
        String title = "";
        String preview = "";
        int date;
        int unread;
        long mainOrder;
        long archiveOrder;
        int avatarFileId; // id file foto profil kecil, 0 jika tidak ada
        boolean pinnedMain;
        boolean pinnedArchive;
        boolean muted;

        ChatState(long id) { this.id = id; }
    }

    private static final class FileState {
        final String path;
        final boolean completed;
        final boolean active;
        final long downloaded;
        final long size;

        FileState(String path, boolean completed, boolean active, long downloaded, long size) {
            this.path = path;
            this.completed = completed;
            this.active = active;
            this.downloaded = downloaded;
            this.size = size;
        }
    }

    private static final class MediaRef {
        final int fileId;
        final String kind;
        final String name;
        final String mime;
        final FileState initial;
        final int thumbFileId;     // 0 jika tidak ada thumbnail
        final FileState thumbInitial;
        final int width;
        final int height;
        final int duration;

        MediaRef(int fileId, String kind, String name, String mime, FileState initial,
                 int thumbFileId, FileState thumbInitial, int width, int height, int duration) {
            this.fileId = fileId;
            this.kind = kind;
            this.name = name;
            this.mime = mime;
            this.initial = initial;
            this.thumbFileId = thumbFileId;
            this.thumbInitial = thumbInitial;
            this.width = width;
            this.height = height;
            this.duration = duration;
        }
    }

    private static final class ChatMsg {
        final long id;
        final long chatId;
        final long threadId;
        final long senderUserId;
        final long senderChatId;
        final boolean outgoing;
        final boolean service;
        final String text;
        final int date;
        final MediaRef media;
        final long replyToId;
        final long replyChatId;
        final int sendState;

        ChatMsg(long id, long chatId, long threadId, long senderUserId, long senderChatId,
                boolean outgoing, boolean service, String text, int date, MediaRef media,
                long replyToId, long replyChatId, int sendState) {
            this.id = id;
            this.chatId = chatId;
            this.threadId = threadId;
            this.senderUserId = senderUserId;
            this.senderChatId = senderChatId;
            this.outgoing = outgoing;
            this.service = service;
            this.text = text;
            this.date = date;
            this.media = media;
            this.replyToId = replyToId;
            this.replyChatId = replyChatId;
            this.sendState = sendState;
        }
    }

    private static final class PendingFile {
        final MediaView media;
        final boolean save;

        PendingFile(MediaView media, boolean save) {
            this.media = media;
            this.save = save;
        }
    }

    // ===== LiveData (hanya diubah di main thread) =====

    private final MutableLiveData<AuthStep> authStep = new MutableLiveData<>(AuthStep.INIT);
    private final MutableLiveData<String> errorMessage = new MutableLiveData<>();
    private final MutableLiveData<List<ChatItem>> chatList = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<MessageItem>> messageList = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<TopicItem>> topicList = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<ForumInfo> forumInfo = new MutableLiveData<>();
    private final MutableLiveData<FileEvent> fileEvent = new MutableLiveData<>();
    private final MutableLiveData<String> hint = new MutableLiveData<>();
    // Alasan tidak bisa mengirim pesan di chat yang sedang dibuka; null jika bisa
    private final MutableLiveData<String> sendBlock = new MutableLiveData<>();
    private final MutableLiveData<String> connection = new MutableLiveData<>("");

    public LiveData<AuthStep> getAuthStep() { return authStep; }
    public LiveData<String> getErrorMessage() { return errorMessage; }
    public LiveData<List<ChatItem>> getChatList() { return chatList; }
    public LiveData<List<MessageItem>> getMessageList() { return messageList; }
    public LiveData<List<TopicItem>> getTopicList() { return topicList; }
    public LiveData<ForumInfo> getForumInfo() { return forumInfo; }
    public LiveData<FileEvent> getFileEvent() { return fileEvent; }
    public LiveData<String> getHint() { return hint; }
    public LiveData<String> getSendBlock() { return sendBlock; }
    public LiveData<String> getConnection() { return connection; }

    public void consumeError() { errorMessage.setValue(null); }
    public void consumeFileEvent() { fileEvent.setValue(null); }

    // ===== Threading =====

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "td-publisher");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean chatsPending = new AtomicBoolean();
    private final AtomicBoolean messagesPending = new AtomicBoolean();

    // ===== State bersama (dijaga oleh lock) =====

    private final Object lock = new Object();
    private final Map<Long, ChatState> chats = new HashMap<>();
    private final Map<Long, String> users = new HashMap<>();
    private final Set<Long> pendingUsers = new HashSet<>();
    private final TreeMap<Long, ChatMsg> currentMessages = new TreeMap<>();
    private final Map<String, ChatMsg> replyCache = new HashMap<>();
    private final Set<String> replyPending = new HashSet<>();
    private final Set<String> replyFailed = new HashSet<>();
    private final Set<Long> viewedIds = new HashSet<>();
    private final TreeSet<Long> seenThreads = new TreeSet<>();
    private final Map<Integer, FileState> fileStates = new HashMap<>();
    private final Set<Integer> requestedFiles = new HashSet<>();
    private final Map<Integer, PendingFile> pendingFiles = new HashMap<>();
    private long currentChatId = 0;
    private long currentThreadId = 0;
    private long scanOldest = 0;   // id terlama yang sudah dimuat dari server
    private long scannedCount = 0;
    private long matchedCount = 0;
    private boolean loadingOlder = false;
    private boolean hasMoreOlder = true;
    private boolean archiveMode = false;
    private long topicsChatId = 0;

    // Naik setiap chat dibuka atau ditutup. Hasil lama yang gen-nya tidak cocok dibuang.
    private volatile long openGen = 0;

    // true = pakai getForumTopicHistory dan topic_id. false = cadangan untuk TDLib lama.
    private volatile boolean useTopicHistoryApi = true;

    private final Map<String, Consumer<JSONObject>> callbacks = new ConcurrentHashMap<>();
    private final AtomicLong extraCounter = new AtomicLong();
    private ScheduledExecutorService cleaner;

    private volatile int clientId = 0;
    private String dbDir;
    private volatile boolean running = false;
    private volatile boolean shuttingDown = false;

    public boolean isArchiveMode() {
        synchronized (lock) { return archiveMode; }
    }

    public void setArchiveMode(boolean on) {
        synchronized (lock) { archiveMode = on; }
        scheduleChats();
    }

    // ===== Inisialisasi & loop penerima =====

    public synchronized void start(String databaseDir) {
        if (clientId != 0) return;
        dbDir = databaseDir;
        startClient();
        if (!running) {
            running = true;
            Thread t = new Thread(this::receiveLoop, "tdlib-receiver");
            t.setDaemon(true);
            t.start();
        }
    }

    private synchronized void startClient() {
        TdNative.execute("{\"@type\":\"setLogVerbosityLevel\",\"new_verbosity_level\":1}");
        clientId = TdNative.nativeCreateClient();
        // TDLib baru mulai mengirim update setelah menerima request pertama.
        send("{\"@type\":\"getOption\",\"name\":\"version\"}");
    }

    // Dipanggil setelah TDLib menutup client (misalnya setelah logOut): bersihkan state lalu buat client baru
    private void resetAndRestart() {
        synchronized (lock) {
            openGen++;
            chats.clear();
            users.clear();
            pendingUsers.clear();
            currentChatId = 0;
            currentThreadId = 0;
            currentMessages.clear();
            replyCache.clear();
            replyPending.clear();
            replyFailed.clear();
            viewedIds.clear();
            fileStates.clear();
            requestedFiles.clear();
            pendingFiles.clear();
            topicsChatId = 0;
        }
        callbacks.clear();
        if (cleaner != null) {
            cleaner.shutdownNow();
            cleaner = null;
        }
        main.post(() -> {
            chatList.setValue(new ArrayList<>());
            messageList.setValue(new ArrayList<>());
            topicList.setValue(new ArrayList<>());
            authStep.setValue(AuthStep.INIT);
        });
        if (!shuttingDown) startClient();
    }

    private void receiveLoop() {
        while (running) {
            String raw;
            try {
                raw = TdNative.receive(10.0);
            } catch (Throwable t) {
                Log.e(TAG, "receive gagal", t);
                break;
            }
            if (raw == null) continue;
            try {
                JSONObject obj = new JSONObject(raw);
                String extra = obj.optString("@extra", null);
                if (extra != null) {
                    Consumer<JSONObject> cb = callbacks.remove(extra);
                    if (cb != null) {
                        cb.accept(obj);
                        continue;
                    }
                }
                handleUpdate(obj);
            } catch (Exception e) {
                Log.e(TAG, "gagal memproses update", e);
                emitError("Gagal membaca respons: " + e.getMessage());
            }
        }
    }

    private void handleUpdate(JSONObject obj) {
        switch (obj.optString("@type")) {
            case "updateAuthorizationState":
                handleAuthState(obj.optJSONObject("authorization_state"));
                break;

            case "updateConnectionState": {
                JSONObject st = obj.optJSONObject("state");
                final String text = connectionText(st == null ? "" : st.optString("@type"));
                main.post(() -> connection.setValue(text));
                break;
            }

            case "updateUser": {
                JSONObject u = obj.optJSONObject("user");
                if (u == null) break;
                synchronized (lock) { users.put(u.optLong("id"), nameOf(u)); }
                scheduleMessages();
                break;
            }

            case "updateNewChat": {
                JSONObject c = obj.optJSONObject("chat");
                if (c == null) break;
                synchronized (lock) {
                    long id = c.optLong("id");
                    ChatState s = chats.get(id);
                    if (s == null) {
                        s = new ChatState(id);
                        chats.put(id, s);
                    }
                    s.title = c.optString("title");
                    s.unread = c.optInt("unread_count");
                    applyMute(s, c.optJSONObject("notification_settings"));
                    applyPhoto(s, c.optJSONObject("photo"));
                    applyLast(s, c.optJSONObject("last_message"));
                    JSONArray positions = c.optJSONArray("positions");
                    if (positions != null) {
                        for (int i = 0; i < positions.length(); i++) {
                            applyPosition(s, positions.optJSONObject(i));
                        }
                    }
                }
                scheduleChats();
                break;
            }

            case "updateChatPosition":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) applyPosition(s, obj.optJSONObject("position"));
                }
                scheduleChats();
                break;

            case "updateChatLastMessage":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) applyLast(s, obj.optJSONObject("last_message"));
                }
                scheduleChats();
                break;

            case "updateChatPhoto":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) applyPhoto(s, obj.optJSONObject("photo"));
                }
                scheduleChats();
                break;

            case "updateChatTitle":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) s.title = obj.optString("title");
                }
                scheduleChats();
                break;

            case "updateChatNotificationSettings":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) applyMute(s, obj.optJSONObject("notification_settings"));
                }
                scheduleChats();
                break;

            case "updateChatReadInbox":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) s.unread = obj.optInt("unread_count");
                }
                scheduleChats();
                break;

            case "updateNewMessage": {
                JSONObject m = obj.optJSONObject("message");
                if (m == null) break;
                ChatMsg msg = parseMsg(m);
                boolean changed = false;
                synchronized (lock) {
                    ChatState s = chats.get(msg.chatId);
                    if (s != null) applyLast(s, m);
                    if (msg.chatId == currentChatId && matchesThread(msg.threadId)) {
                        currentMessages.put(msg.id, msg);
                        changed = true;
                    }
                }
                scheduleChats();
                if (changed) scheduleMessages();
                break;
            }

            case "updateMessageSendSucceeded": {
                JSONObject m = obj.optJSONObject("message");
                if (m == null) break;
                ChatMsg msg = parseMsg(m);
                long oldId = obj.optLong("old_message_id");
                boolean changed = false;
                synchronized (lock) {
                    if (msg.chatId == currentChatId && matchesThread(msg.threadId)) {
                        currentMessages.remove(oldId);
                        currentMessages.put(msg.id, msg);
                        changed = true;
                    }
                }
                if (changed) scheduleMessages();
                break;
            }

            case "updateMessageSendFailed": {
                JSONObject m = obj.optJSONObject("message");
                if (m == null) break;
                ChatMsg msg = parseMsg(m);
                long oldId = obj.optLong("old_message_id");
                boolean changed = false;
                synchronized (lock) {
                    if (msg.chatId == currentChatId && matchesThread(msg.threadId)) {
                        currentMessages.remove(oldId);
                        currentMessages.put(msg.id, msg);
                        changed = true;
                    }
                }
                if (changed) scheduleMessages();
                break;
            }

            case "updateMessageContent": {
                long chatId = obj.optLong("chat_id");
                long messageId = obj.optLong("message_id");
                JSONObject content = obj.optJSONObject("new_content");
                boolean changed = false;
                synchronized (lock) {
                    ChatMsg old = currentMessages.get(messageId);
                    if (chatId == currentChatId && old != null && content != null) {
                        currentMessages.put(messageId, withContent(old, content));
                        changed = true;
                    }
                }
                if (changed) scheduleMessages();
                break;
            }

            case "updateDeleteMessages": {
                long chatId = obj.optLong("chat_id");
                JSONArray ids = obj.optJSONArray("message_ids");
                boolean changed = false;
                synchronized (lock) {
                    if (chatId == currentChatId && ids != null) {
                        for (int i = 0; i < ids.length(); i++) {
                            changed |= (currentMessages.remove(ids.optLong(i)) != null);
                        }
                    }
                }
                if (changed) scheduleMessages();
                break;
            }

            case "updateFile": {
                JSONObject f = obj.optJSONObject("file");
                if (f == null) break;
                int id = f.optInt("id");
                FileState st = fileFrom(f);
                PendingFile pend = null;
                synchronized (lock) {
                    fileStates.put(id, st);
                    if (st.completed) {
                        requestedFiles.remove(id);
                        pend = pendingFiles.remove(id);
                    } else if (!st.active) {
                        // Unduhan berhenti atau file dihapus oleh pembersihan cache: boleh diminta lagi
                        requestedFiles.remove(id);
                    }
                }
                if (pend != null && !st.path.isEmpty()) {
                    emitFile(new FileEvent(id, st.path, pend.media, pend.save));
                }
                scheduleMessages();
                // Foto profil yang baru selesai diunduh perlu tampil di daftar chat
                if (st.completed) scheduleChats();
                break;
            }

            case "error":
                emitError(obj.optString("message"));
                break;

            default:
                break;
        }
    }

    private static String connectionText(String type) {
        switch (type) {
            case "connectionStateWaitingForNetwork": return "Menunggu jaringan...";
            case "connectionStateConnectingToProxy":
            case "connectionStateConnecting": return "Menghubungkan...";
            case "connectionStateUpdating": return "Memperbarui...";
            default: return "";
        }
    }

    private void handleAuthState(JSONObject state) {
        if (state == null) return;
        switch (state.optString("@type")) {
            case "authorizationStateWaitTdlibParameters":
                send(obj(
                        "@type", "setTdlibParameters",
                        "database_directory", dbDir,
                        "files_directory", dbDir + "/files",
                        "use_message_database", true,
                        "use_secret_chats", false,
                        "api_id", BuildConfig.TG_API_ID,
                        "api_hash", BuildConfig.TG_API_HASH,
                        "system_language_code", "id",
                        "device_model", android.os.Build.MODEL,
                        "system_version", android.os.Build.VERSION.RELEASE,
                        "application_version", "1.0").toString());
                break;
            case "authorizationStateWaitPhoneNumber":
                setAuth(AuthStep.PHONE);
                break;
            case "authorizationStateWaitCode":
                setAuth(AuthStep.CODE);
                break;
            case "authorizationStateWaitPassword":
                setAuth(AuthStep.PASSWORD);
                break;
            case "authorizationStateWaitRegistration":
                setAuth(AuthStep.REGISTER);
                break;
            case "authorizationStateWaitEmailAddress":
                setAuth(AuthStep.EMAIL);
                break;
            case "authorizationStateWaitEmailCode":
                setAuth(AuthStep.EMAIL_CODE);
                break;
            case "authorizationStateWaitOtherDeviceConfirmation":
                setAuth(AuthStep.OTHER_DEVICE);
                break;
            case "authorizationStateReady":
                setAuth(AuthStep.READY);
                loadChats("chatListMain");
                loadChats("chatListArchive");
                scheduleStorageCleanup();
                break;
            case "authorizationStateClosed":
                if (shuttingDown) {
                    setAuth(AuthStep.CLOSED);
                } else {
                    // Logout atau TDLib menutup client: mulai client baru dari awal
                    resetAndRestart();
                }
                break;
            default:
                break;
        }
    }

    private void setAuth(AuthStep step) {
        main.post(() -> authStep.setValue(step));
    }

    // ===== Pembersihan cache berkala =====

    private synchronized void scheduleStorageCleanup() {
        if (cleaner != null) return;
        cleaner = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "storage-cleaner");
            t.setDaemon(true);
            return t;
        });
        cleaner.scheduleAtFixedRate(this::cleanStorage, 60, CLEANUP_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private void cleanStorage() {
        send(obj(
                "@type", "optimizeStorage",
                "size", STORAGE_LIMIT_BYTES,
                "ttl", STORAGE_TTL_SECONDS,
                "count", -1,
                "immunity_delay", 0,
                "file_types", new JSONArray(),
                "chat_ids", new JSONArray(),
                "exclude_chat_ids", new JSONArray(),
                "return_deleted_file_statistics", false,
                "chat_limit", 10).toString());
    }

    // ===== Login =====

    public void sendPhone(String phone) {
        send(obj("@type", "setAuthenticationPhoneNumber", "phone_number", phone).toString());
    }

    public void sendCode(String code) {
        send(obj("@type", "checkAuthenticationCode", "code", code).toString());
    }

    public void sendPassword(String password) {
        send(obj("@type", "checkAuthenticationPassword", "password", password).toString());
    }

    public void resendCode() {
        send(obj("@type", "resendAuthenticationCode").toString());
    }

    public void sendRegistration(String firstName, String lastName) {
        send(obj("@type", "registerUser", "first_name", firstName, "last_name", lastName).toString());
    }

    public void sendEmail(String email) {
        send(obj("@type", "setAuthenticationEmailAddress", "email_address", email).toString());
    }

    public void sendEmailCode(String code) {
        send(obj("@type", "checkAuthenticationEmailCode",
                "code", obj("@type", "emailAddressAuthenticationCode", "code", code)).toString());
    }

    public void logOut() {
        send(obj("@type", "logOut").toString());
    }

    // ===== Daftar chat (main & archive) =====

    private void loadChats(String listType) {
        request(obj(
                "@type", "loadChats",
                "chat_list", obj("@type", listType),
                "limit", 100), resp -> {
            if ("ok".equals(resp.optString("@type"))) {
                loadChats(listType);
            } else if (resp.optInt("code") != 404) {
                emitError(resp.optString("message"));
            }
        });
    }

    private void applyPosition(ChatState s, JSONObject pos) {
        if (pos == null) return;
        JSONObject list = pos.optJSONObject("list");
        String type = list == null ? "" : list.optString("@type");
        long order = pos.optLong("order");
        boolean pinned = pos.optBoolean("is_pinned");
        if ("chatListMain".equals(type)) {
            s.mainOrder = order;
            s.pinnedMain = pinned;
        } else if ("chatListArchive".equals(type)) {
            s.archiveOrder = order;
            s.pinnedArchive = pinned;
        }
    }

    private void applyMute(ChatState s, JSONObject n) {
        s.muted = n != null && n.optInt("mute_for") > 0;
    }

    private void applyLast(ChatState s, JSONObject msg) {
        if (msg == null) {
            s.preview = "";
            s.date = 0;
            return;
        }
        s.preview = describe(msg.optJSONObject("content"));
        s.date = msg.optInt("date");
    }

    // Debounce: banyak update dikumpulkan lalu dikirim sekali
    private void scheduleChats() {
        if (chatsPending.compareAndSet(false, true)) {
            ticker.schedule(this::buildAndPostChats, DEBOUNCE_MS, TimeUnit.MILLISECONDS);
        }
    }

    private void buildAndPostChats() {
        chatsPending.set(false);
        List<ChatItem> list = new ArrayList<>();
        synchronized (lock) {
            for (ChatState s : chats.values()) {
                long order = archiveMode ? s.archiveOrder : s.mainOrder;
                if (order == 0) continue;
                list.add(new ChatItem(s.id, s.title, s.preview, s.date, s.unread, order,
                        avatarPathOf(s), archiveMode ? s.pinnedArchive : s.pinnedMain, s.muted));
            }
        }
        list.sort((a, b) -> Long.compare(b.order, a.order));
        main.post(() -> chatList.setValue(list));
    }

    // ===== Ruang chat (chat biasa atau topik forum) =====

    public void openChat(long chatId, long threadId) {
        long gen;
        synchronized (lock) {
            gen = ++openGen;
            currentChatId = chatId;
            currentThreadId = threadId;
            currentMessages.clear();
            replyCache.clear();
            replyPending.clear();
            replyFailed.clear();
            viewedIds.clear();
            loadingOlder = false;
            hasMoreOlder = true;
            scanOldest = 0;
            scannedCount = 0;
            matchedCount = 0;
            seenThreads.clear();
        }
        // Dijalankan di main thread, sebelum hasil dari request baru bisa masuk
        messageList.setValue(new ArrayList<>());
        forumInfo.setValue(null);
        hint.setValue(null);
        sendBlock.setValue(null);

        request(obj("@type", "getChat", "chat_id", str(chatId)), chatResp -> {
            if (gen != openGen) return;
            if ("error".equals(chatResp.optString("@type"))) {
                emitErrorIfCurrent(gen, chatResp.optString("message"));
                loadHistory(gen, chatId, threadId, 0, 1);
                return;
            }
            JSONObject type = chatResp.optJSONObject("type");
            String typeName = type == null ? "" : type.optString("@type");
            boolean isSupergroup = "chatTypeSupergroup".equals(typeName);
            if (!isSupergroup) {
                postForumInfo(gen, chatId, false);
                loadHistory(gen, chatId, threadId, 0, threadId != 0 ? TOPIC_MAX_PAGES : 1);
                if ("chatTypeBasicGroup".equals(typeName)) {
                    request(obj("@type", "getBasicGroup",
                            "basic_group_id", str(type.optLong("basic_group_id"))),
                            bg -> postSendBlock(gen, blockReason(chatResp, bg, false)));
                } else {
                    postSendBlock(gen, blockReason(chatResp, null, false));
                }
                return;
            }
            request(obj("@type", "getSupergroup",
                    "supergroup_id", str(type.optLong("supergroup_id"))), sg -> {
                if (gen != openGen) return;
                boolean forum = "supergroup".equals(sg.optString("@type"))
                        && sg.optBoolean("is_forum");
                postForumInfo(gen, chatId, forum);
                postSendBlock(gen, blockReason(chatResp, sg, sg.optBoolean("is_channel")));
                // Grup forum tanpa topik dipilih: UI menampilkan daftar topik, bukan riwayat
                if (!(forum && threadId == 0)) {
                    loadHistory(gen, chatId, threadId, 0, threadId != 0 ? TOPIC_MAX_PAGES : 1);
                }
            });
        });
    }

    public void closeChat(long chatId, long threadId) {
        synchronized (lock) {
            // Hanya tutup jika chat ini yang sedang aktif. Activity lama bisa terlambat selesai.
            if (currentChatId != chatId || currentThreadId != threadId) return;
            openGen++;
            currentChatId = 0;
            currentThreadId = 0;
            currentMessages.clear();
        }
    }

    private void postSendBlock(long gen, String reason) {
        main.post(() -> {
            if (gen == openGen) sendBlock.setValue(reason);
        });
    }

    private static boolean canSendBasic(JSONObject p) {
        if (p.has("can_send_basic_messages")) return p.optBoolean("can_send_basic_messages");
        return p.optBoolean("can_send_messages", true);
    }

    // Alasan pengguna tidak bisa mengirim pesan di chat ini, atau null jika bisa.
    // group = respons getBasicGroup / getSupergroup (null untuk chat pribadi).
    private String blockReason(JSONObject chat, JSONObject group, boolean channel) {
        JSONObject type = chat.optJSONObject("type");
        String t = type == null ? "" : type.optString("@type");
        if ("chatTypePrivate".equals(t) || "chatTypeSecret".equals(t)) {
            if (chat.optJSONObject("block_list") != null || chat.optBoolean("is_blocked")) {
                return "Kamu memblokir pengguna ini";
            }
            return null;
        }
        if (group == null || "error".equals(group.optString("@type"))) return null;
        if ("chatTypeBasicGroup".equals(t) && !group.optBoolean("is_active", true)) {
            return "Grup ini sudah tidak aktif";
        }
        JSONObject status = group.optJSONObject("status");
        if (status == null) return null;
        String left = channel ? "Kamu belum bergabung di channel ini" : "Kamu bukan anggota grup ini";
        switch (status.optString("@type")) {
            case "chatMemberStatusCreator":
                return status.optBoolean("is_member", true) ? null : left;
            case "chatMemberStatusAdministrator": {
                if (!channel) return null;
                JSONObject rights = status.optJSONObject("rights");
                boolean canPost = rights != null
                        ? rights.optBoolean("can_post_messages")
                        : status.optBoolean("can_post_messages");
                return canPost ? null : "Kamu tidak punya izin memposting di channel ini";
            }
            case "chatMemberStatusLeft":
                return left;
            case "chatMemberStatusBanned":
                return channel ? "Kamu diblokir dari channel ini" : "Kamu diblokir dari grup ini";
            case "chatMemberStatusRestricted": {
                JSONObject p = status.optJSONObject("permissions");
                if (p != null && !canSendBasic(p)) return "Kamu dibatasi untuk mengirim pesan di sini";
                return status.optBoolean("is_member", true) ? null : left;
            }
            default: {
                if (channel) return "Hanya admin yang bisa mengirim pesan di channel ini";
                JSONObject def = chat.optJSONObject("permissions");
                if (def != null && !canSendBasic(def)) return "Pengiriman pesan dinonaktifkan untuk anggota";
                return null;
            }
        }
    }

    private void postForumInfo(long gen, long chatId, boolean forum) {
        main.post(() -> {
            if (gen == openGen) forumInfo.setValue(new ForumInfo(chatId, forum));
        });
    }

    // Memuat satu halaman riwayat. Untuk topik memakai getForumTopicHistory;
    // jika gagal, dipindai dari riwayat chat (cadangan untuk TDLib lama).
    private void loadHistory(long gen, long chatId, long threadId, long fromId, int pagesLeft) {
        boolean topicApi = threadId != 0 && useTopicHistoryApi;
        JSONObject req = topicApi
                ? obj("@type", "getForumTopicHistory",
                        "chat_id", str(chatId),
                        "forum_topic_id", (int) threadId,
                        "from_message_id", str(fromId),
                        "offset", 0,
                        "limit", 50)
                : historyRequest(chatId, fromId, 0, 50);

        request(req, resp -> {
            if (gen != openGen) return;
            synchronized (lock) { loadingOlder = false; }

            if ("error".equals(resp.optString("@type"))) {
                if (topicApi) {
                    useTopicHistoryApi = false;
                    loadHistory(gen, chatId, threadId, fromId, pagesLeft);
                    return;
                }
                emitErrorIfCurrent(gen, resp.optString("message"));
                return;
            }

            JSONArray arr = resp.optJSONArray("messages");
            int n = arr == null ? 0 : arr.length();
            boolean needMore;
            long nextFrom;
            String hintText = null;
            synchronized (lock) {
                if (n == 0) {
                    hasMoreOlder = false;
                } else {
                    scanOldest = oldestIdOf(arr);
                }
                scannedCount += n;
                collectThreads(arr);
                matchedCount += mergeMessages(arr);
                nextFrom = scanOldest;
                // Mode pindai: lanjut scan sampai pesan topik ketemu atau halaman habis
                needMore = !topicApi && threadId != 0 && hasMoreOlder && n > 0
                        && currentMessages.size() < 15 && pagesLeft > 1;
                if (!topicApi && threadId != 0 && !needMore && currentMessages.isEmpty()) {
                    hintText = "Pesan topik ini belum terlihat. Dipindai " + scannedCount
                            + " pesan riwayat chat, " + matchedCount + " cocok dengan topik ini (id "
                            + threadId + "). Thread id yang ditemukan: " + seenThreads + ".";
                }
            }
            scheduleMessages();
            if (hintText != null) {
                final String h = hintText;
                main.post(() -> { if (gen == openGen) hint.setValue(h); });
            }
            if (needMore) loadHistory(gen, chatId, threadId, nextFrom, pagesLeft - 1);
        });
    }

    // Lompat ke pesan tertentu: ambil pesan di sekitar target, lalu gabung ke daftar
    public void jumpTo(long messageId) {
        long gen;
        long chatId;
        synchronized (lock) {
            chatId = currentChatId;
            gen = openGen;
        }
        if (chatId == 0) return;

        request(historyRequest(chatId, messageId, -25, 50), resp -> {
            if (gen != openGen) return;
            if ("error".equals(resp.optString("@type"))) {
                emitErrorIfCurrent(gen, resp.optString("message"));
                return;
            }
            boolean found;
            synchronized (lock) {
                mergeMessages(resp.optJSONArray("messages"));
                found = currentMessages.containsKey(messageId);
            }
            scheduleMessages();
            if (!found) emitErrorIfCurrent(gen, "Pesan asal tidak ditemukan");
        });
    }

    private static JSONObject historyRequest(long chatId, long fromId, int offset, int limit) {
        return obj("@type", "getChatHistory",
                "chat_id", str(chatId),
                "from_message_id", str(fromId),
                "offset", offset,
                "limit", limit,
                "only_local", false);
    }

    private static long oldestIdOf(JSONArray arr) {
        long min = Long.MAX_VALUE;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject m = arr.optJSONObject(i);
            if (m != null) min = Math.min(min, m.optLong("id"));
        }
        return min == Long.MAX_VALUE ? 0 : min;
    }

    // Dipanggil di dalam lock
    private boolean matchesThread(long msgThread) {
        if (currentThreadId == 0) return true;
        // Topik Umum: pesannya bisa tanpa topik (0) atau memakai id 1
        if (currentThreadId == GENERAL_TOPIC_ID) return msgThread == 0 || msgThread == GENERAL_TOPIC_ID;
        return msgThread == currentThreadId;
    }

    // Dipanggil di dalam lock. Mengembalikan jumlah pesan baru yang masuk daftar.
    private int mergeMessages(JSONArray arr) {
        if (arr == null) return 0;
        int added = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject m = arr.optJSONObject(i);
            if (m == null) continue;
            ChatMsg cm = parseMsg(m);
            if (cm.chatId == currentChatId && matchesThread(cm.threadId)
                    && currentMessages.putIfAbsent(cm.id, cm) == null) {
                added++;
            }
        }
        return added;
    }

    // Dipanggil di dalam lock. Mengumpulkan thread id yang terlihat untuk diagnostik.
    private void collectThreads(JSONArray arr) {
        for (int i = 0; i < arr.length() && seenThreads.size() < 10; i++) {
            JSONObject m = arr.optJSONObject(i);
            if (m != null) seenThreads.add(threadIdOf(m));
        }
    }

    // Dipanggil UI saat user scroll ke atas
    public void loadOlder() {
        long gen;
        long chatId;
        long threadId;
        long from;
        synchronized (lock) {
            if (loadingOlder || !hasMoreOlder || currentChatId == 0) return;
            long firstKey = currentMessages.isEmpty() ? 0 : currentMessages.firstKey();
            if (scanOldest == 0) {
                from = firstKey;
            } else if (firstKey == 0) {
                from = scanOldest;
            } else {
                from = Math.min(scanOldest, firstKey);
            }
            if (from == 0) return;
            loadingOlder = true;
            gen = openGen;
            chatId = currentChatId;
            threadId = currentThreadId;
        }
        loadHistory(gen, chatId, threadId, from, threadId != 0 ? TOPIC_MAX_PAGES : 1);
    }

    // Menandai pesan yang terlihat sebagai sudah dibaca (hanya pesan masuk, sekali per pesan)
    public void markRead(List<Long> ids) {
        long chatId;
        JSONArray toSend = new JSONArray();
        synchronized (lock) {
            chatId = currentChatId;
            if (chatId == 0) return;
            for (long id : ids) {
                ChatMsg m = currentMessages.get(id);
                if (m != null && !m.outgoing && !m.service && viewedIds.add(id)) {
                    toSend.put(id);
                }
            }
        }
        if (toSend.length() == 0) return;
        sendSilently(obj(
                "@type", "viewMessages",
                "chat_id", str(chatId),
                "message_ids", toSend,
                "source", obj("@type", "messageSourceChatHistory"),
                "force_read", true));
    }

    public void sendText(String text) {
        long chatId;
        long threadId;
        synchronized (lock) {
            chatId = currentChatId;
            threadId = currentThreadId;
        }
        String trimmed = text.trim();
        if (chatId == 0 || trimmed.isEmpty()) return;

        JSONObject req = obj(
                "@type", "sendMessage",
                "chat_id", str(chatId),
                "input_message_content", obj(
                        "@type", "inputMessageText",
                        "text", obj("@type", "formattedText", "text", trimmed)));
        if (threadId != 0) {
            if (useTopicHistoryApi) {
                put(req, "topic_id", obj("@type", "messageTopicForum", "forum_topic_id", (int) threadId));
            } else {
                put(req, "message_thread_id", str(threadId));
            }
        }
        request(req, this::reportIfError);
    }

    private void buildAndPostMessages() {
        messagesPending.set(false);
        List<MessageItem> out = new ArrayList<>();
        Set<Long> unknownUsers = new HashSet<>();
        List<long[]> missingReplies = new ArrayList<>();
        List<Integer> autoDownload = new ArrayList<>();
        long gen;

        synchronized (lock) {
            gen = openGen;
            long chatId = currentChatId;
            for (ChatMsg m : currentMessages.values()) {
                String name = (!m.outgoing && !m.service) ? nameOfMsg(m, unknownUsers) : "";

                MediaView mv = null;
                if (m.media != null) {
                    MediaRef r = m.media;
                    FileState st = fileStates.containsKey(r.fileId) ? fileStates.get(r.fileId) : r.initial;
                    FileState tst = null;
                    if (r.thumbFileId != 0) {
                        tst = fileStates.containsKey(r.thumbFileId) ? fileStates.get(r.thumbFileId) : r.thumbInitial;
                    }
                    mv = buildMediaView(r, st, requestedFiles.contains(r.fileId), tst);
                    // Thumbnail diunduh otomatis. Jika tidak ada thumbnail, file kecil ikut diunduh.
                    if (mv.visual) {
                        if (r.thumbFileId != 0) {
                            if (tst == null || !tst.completed) autoDownload.add(r.thumbFileId);
                        } else if (!mv.completed) {
                            autoDownload.add(r.fileId);
                        }
                    }
                }

                ReplyView rv = null;
                if (m.replyToId != 0) {
                    long rc = m.replyChatId != 0 ? m.replyChatId : m.chatId;
                    boolean sameChat = rc == chatId;
                    long tid = sameChat ? m.replyToId : 0;
                    String key = replyKey(rc, m.replyToId);
                    ChatMsg target = sameChat ? currentMessages.get(m.replyToId) : null;
                    if (target == null) target = replyCache.get(key);
                    if (target != null) {
                        String tname = target.outgoing ? "Saya" : nameOfMsg(target, unknownUsers);
                        rv = new ReplyView(tid, tname, previewOf(target.text));
                    } else if (replyFailed.contains(key)) {
                        rv = new ReplyView(tid, "", "Pesan asal tidak tersedia");
                    } else {
                        missingReplies.add(new long[]{rc, m.replyToId});
                        rv = new ReplyView(tid, "", "Memuat pesan...");
                    }
                }

                out.add(new MessageItem(m.id, m.outgoing, name, m.text, m.service, m.date,
                        mv, rv, m.sendState));
            }
        }

        final long g = gen;
        final List<MessageItem> list = out;
        main.post(() -> { if (g == openGen) messageList.setValue(list); });

        for (long uid : unknownUsers) fetchUser(uid);
        for (long[] r : missingReplies) fetchReply(r[0], r[1]);
        for (int fid : autoDownload) ensureDownload(fid);
    }

    private void scheduleMessages() {
        if (messagesPending.compareAndSet(false, true)) {
            ticker.schedule(this::buildAndPostMessages, DEBOUNCE_MS, TimeUnit.MILLISECONDS);
        }
    }

    // Harus dipanggil saat memegang lock. Mengembalikan "" jika nama belum diketahui.
    private String nameOfMsg(ChatMsg m, Set<Long> unknownUsers) {
        if (m.senderUserId != 0) {
            String known = users.get(m.senderUserId);
            if (known == null) {
                unknownUsers.add(m.senderUserId);
                return "";
            }
            return known;
        }
        if (m.senderChatId != 0) {
            ChatState s = chats.get(m.senderChatId);
            return s == null ? "" : s.title;
        }
        return "";
    }

    private static String replyKey(long chatId, long messageId) {
        return chatId + ":" + messageId;
    }

    private static String previewOf(String text) {
        String flat = text.replace('\n', ' ').trim();
        return flat.length() > 140 ? flat.substring(0, 140) + "..." : flat;
    }

    private void fetchUser(long userId) {
        synchronized (lock) {
            if (!pendingUsers.add(userId)) return;
        }
        request(obj("@type", "getUser", "user_id", str(userId)), resp -> {
            boolean ok = "user".equals(resp.optString("@type"));
            synchronized (lock) {
                pendingUsers.remove(userId);
                if (ok) users.put(userId, nameOf(resp));
            }
            if (ok) scheduleMessages();
        });
    }

    // Ambil pesan asal untuk quote reply yang belum ada di cache
    private void fetchReply(long chatId, long messageId) {
        String key = replyKey(chatId, messageId);
        synchronized (lock) {
            if (!replyPending.add(key)) return;
        }
        request(obj("@type", "getMessage", "chat_id", str(chatId), "message_id", str(messageId)), resp -> {
            boolean ok = "message".equals(resp.optString("@type"));
            synchronized (lock) {
                replyPending.remove(key);
                if (ok) {
                    replyCache.put(key, parseMsg(resp));
                } else {
                    replyFailed.add(key);
                }
            }
            scheduleMessages();
        });
    }

    // ===== Media: unduh, buka, simpan =====

    // Ketuk: unduh lalu buka/putar. Tekan lama: unduh lalu simpan ke Downloads.
    // Ketuk saat sedang diunduh oleh pengguna = batalkan. Unduhan otomatis tidak dibatalkan.
    public void requestFile(MediaView mv, boolean save) {
        boolean downloading;
        boolean userRequested;
        FileState st;
        synchronized (lock) {
            downloading = requestedFiles.contains(mv.fileId);
            userRequested = pendingFiles.containsKey(mv.fileId);
            st = fileStates.get(mv.fileId);
        }
        if (downloading && userRequested) {
            cancelDownload(mv.fileId);
            return;
        }
        boolean done = st != null ? st.completed : mv.completed;
        String path = st != null ? st.path : mv.path;
        if (done && !path.isEmpty()) {
            emitFile(new FileEvent(mv.fileId, path, mv, save));
            return;
        }
        synchronized (lock) {
            pendingFiles.put(mv.fileId, new PendingFile(mv, save));
        }
        ensureDownload(mv.fileId);
        scheduleMessages();
    }

    private void cancelDownload(int fileId) {
        synchronized (lock) {
            requestedFiles.remove(fileId);
            pendingFiles.remove(fileId);
        }
        sendSilently(obj(
                "@type", "cancelDownloadFile",
                "file_id", fileId,
                "only_if_pending", false));
        emitError("Unduhan dibatalkan");
        scheduleMessages();
    }

    // Foto profil kecil dipilih dari objek chat.photo. Bentuk pasti tergantung versi TDLib:
    // "small" (chatPhotoInfo lama) atau "sizes" (chatPhoto baru, ambil yang paling kecil).
    private static JSONObject smallPhotoOf(JSONObject photo) {
        if (photo == null) return null;
        JSONObject small = photo.optJSONObject("small");
        if (small != null) return small;
        JSONArray sizes = photo.optJSONArray("sizes");
        JSONObject best = null;
        int bestWidth = Integer.MAX_VALUE;
        if (sizes != null) {
            for (int i = 0; i < sizes.length(); i++) {
                JSONObject s = sizes.optJSONObject(i);
                if (s == null) continue;
                int w = s.optInt("width", Integer.MAX_VALUE);
                if (best == null || w < bestWidth) {
                    best = s;
                    bestWidth = w;
                }
            }
        }
        return best == null ? null : best.optJSONObject("photo");
    }

    // Dipanggil di dalam lock. Menyimpan id file foto dan memulai unduhan bila belum ada.
    private void applyPhoto(ChatState s, JSONObject photo) {
        JSONObject small = smallPhotoOf(photo);
        if (small == null) {
            s.avatarFileId = 0;
            return;
        }
        int id = small.optInt("id");
        s.avatarFileId = id;
        FileState known = fileStates.get(id);
        if (known == null) {
            // Foto yang sudah ada di cache tidak selalu memicu updateFile, jadi dibaca dari objek ini
            known = fileFrom(small);
            fileStates.put(id, known);
        }
        if (!known.completed) ensureDownload(id, AVATAR_PRIORITY);
    }

    // Path foto profil jika sudah lengkap, kosong jika belum. Dipanggil di dalam lock.
    private String avatarPathOf(ChatState s) {
        if (s.avatarFileId == 0) return "";
        FileState st = fileStates.get(s.avatarFileId);
        return st != null && st.completed ? st.path : "";
    }

    private void ensureDownload(int fileId) {
        ensureDownload(fileId, 16);
    }

    private void ensureDownload(int fileId, int priority) {
        synchronized (lock) {
            FileState st = fileStates.get(fileId);
            if (st != null && st.completed) return;
            if (!requestedFiles.add(fileId)) return;
        }
        send(obj(
                "@type", "downloadFile",
                "file_id", fileId,
                "priority", priority,
                "offset", str(0),
                "limit", str(0),
                "synchronous", false).toString());
    }

    private static MediaView buildMediaView(MediaRef r, FileState st, boolean downloading, FileState tst) {
        boolean completed = st != null && st.completed && !st.path.isEmpty();
        String path = completed ? st.path : "";
        boolean thumbDone = tst != null && tst.completed && !tst.path.isEmpty();
        String thumbPath = thumbDone ? tst.path : "";
        long size = st != null && st.size > 0 ? st.size : r.initial.size;

        // Stiker dan dokumen hanya dianggap gambar jika mime-nya gambar
        boolean visualKind = (r.kind.equals("STICKER") || r.kind.equals("DOCUMENT"))
                ? r.mime.startsWith("image/")
                : VISUAL_KINDS.contains(r.kind);
        boolean visual = visualKind
                && (r.thumbFileId != 0 || completed || size <= AUTO_DOWNLOAD_MAX);
        boolean playable = PLAYABLE_KINDS.contains(r.kind)
                || (r.kind.equals("DOCUMENT") && (r.mime.startsWith("video/") || r.mime.startsWith("audio/")));

        String status;
        if (downloading) {
            long dl = st == null ? 0 : st.downloaded;
            int pct = size > 0 ? (int) (dl * 100 / size) : 0;
            status = "Mengunduh " + pct + "%";
        } else if (visual && completed && (r.kind.equals("PHOTO") || r.kind.equals("STICKER"))) {
            status = "";
        } else {
            String info = joinParts(durationText(r.duration), humanSize(size));
            String action = completed
                    ? (playable ? "ketuk untuk putar" : "ketuk untuk buka")
                    : (playable ? "ketuk untuk putar" : "ketuk untuk unduh");
            status = joinParts(info, action);
        }

        return new MediaView(r.fileId, r.kind, r.name, r.mime, status, path, completed,
                thumbPath, r.width, r.height, visual, playable);
    }

    private static String joinParts(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(p);
        }
        return sb.toString();
    }

    private static String durationText(int seconds) {
        if (seconds <= 0) return "";
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static String humanSize(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static FileState fileFrom(JSONObject f) {
        JSONObject local = f.optJSONObject("local");
        String path = local == null ? "" : local.optString("path");
        boolean completed = local != null && local.optBoolean("is_downloading_completed");
        boolean active = local != null && local.optBoolean("is_downloading_active");
        long downloaded = local == null ? 0 : local.optLong("downloaded_size");
        long size = f.optLong("size");
        if (size == 0) size = f.optLong("expected_size");
        return new FileState(path, completed, active, downloaded, size);
    }

    // ===== Topik forum =====

    public void loadTopics(long chatId) {
        topicsChatId = chatId;
        topicList.setValue(new ArrayList<>());
        fetchTopicsPage(chatId, new LinkedHashMap<>(), 0, 0, 0, 0);
    }

    private void fetchTopicsPage(long chatId, Map<Long, TopicItem> acc,
                                 int offsetDate, long offsetMsgId, long offsetTopicId, int page) {
        request(obj(
                "@type", "getForumTopics",
                "chat_id", str(chatId),
                "query", "",
                "offset_date", offsetDate,
                "offset_message_id", str(offsetMsgId),
                "offset_forum_topic_id", (int) offsetTopicId,
                "limit", TOPIC_PAGE_LIMIT), resp -> {
            if ("error".equals(resp.optString("@type"))) {
                emitError(resp.optString("message"));
                publishTopics(chatId, acc);
                return;
            }
            JSONArray arr = resp.optJSONArray("topics");
            int count = arr == null ? 0 : arr.length();
            for (int i = 0; i < count; i++) {
                JSONObject t = arr.optJSONObject(i);
                if (t == null) continue;
                JSONObject info = t.optJSONObject("info");
                if (info == null) continue;
                long id = topicIdOf(info);
                if (id == 0) continue;
                String name = info.optString("name");
                if (name.isEmpty() && info.optBoolean("is_general")) name = "Umum";
                JSONObject icon = info.optJSONObject("icon");
                int color = icon == null ? 0 : icon.optInt("color");
                acc.put(id, new TopicItem(id, name, t.optInt("unread_count"), color));
            }

            // Halaman berikutnya (nama field offset berbeda antar versi TDLib)
            long nextMsg = resp.optLong("next_offset_message_id");
            long nextTopic = resp.has("next_offset_message_thread_id")
                    ? resp.optLong("next_offset_message_thread_id")
                    : resp.optLong("next_offset_forum_topic_id");
            int nextDate = resp.optInt("next_offset_date");
            boolean more = count > 0 && page + 1 < TOPIC_MAX_PAGES && (nextTopic != 0 || nextMsg != 0);
            if (more) {
                fetchTopicsPage(chatId, acc, nextDate, nextMsg, nextTopic, page + 1);
            } else {
                publishTopics(chatId, acc);
            }
        });
    }

    private void publishTopics(long chatId, Map<Long, TopicItem> acc) {
        List<TopicItem> list = new ArrayList<>();
        // Topik Umum selalu ada, walaupun tidak muncul di daftar dari server
        list.add(acc.containsKey(GENERAL_TOPIC_ID)
                ? acc.get(GENERAL_TOPIC_ID)
                : new TopicItem(GENERAL_TOPIC_ID, "Umum", 0, 0));
        for (Map.Entry<Long, TopicItem> e : acc.entrySet()) {
            if (e.getKey() != GENERAL_TOPIC_ID) list.add(e.getValue());
        }
        main.post(() -> { if (chatId == topicsChatId) topicList.setValue(list); });
    }

    private static long topicIdOf(JSONObject info) {
        return info.has("forum_topic_id") ? info.optLong("forum_topic_id") : info.optLong("message_thread_id");
    }

    // ===== Parsing pesan =====

    // ID topik sebuah pesan. Mengutamakan topic_id, lalu message_thread_id untuk TDLib lama.
    private static long threadIdOf(JSONObject m) {
        JSONObject t = m.optJSONObject("topic_id");
        if (t != null) {
            String type = t.optString("@type");
            if ("messageTopicForum".equals(type)) return t.optLong("forum_topic_id");
            if ("messageTopicThread".equals(type)) return t.optLong("message_thread_id");
            return 0;
        }
        return m.optLong("message_thread_id");
    }

    private static int sendStateOf(JSONObject m) {
        JSONObject st = m.optJSONObject("sending_state");
        if (st == null) return SEND_OK;
        String t = st.optString("@type");
        if ("messageSendingStatePending".equals(t)) return SEND_PENDING;
        if ("messageSendingStateFailed".equals(t)) return SEND_FAILED;
        return SEND_OK;
    }

    private static ChatMsg parseMsg(JSONObject m) {
        JSONObject content = m.optJSONObject("content");
        String type = content == null ? "" : content.optString("@type");
        long userId = 0;
        long senderChat = 0;
        JSONObject sender = m.optJSONObject("sender_id");
        if (sender != null) {
            if ("messageSenderUser".equals(sender.optString("@type"))) {
                userId = sender.optLong("user_id");
            } else {
                senderChat = sender.optLong("chat_id");
            }
        }
        long replyTo = 0;
        long replyChat = 0;
        JSONObject rt = m.optJSONObject("reply_to");
        if (rt != null && "messageReplyToMessage".equals(rt.optString("@type"))) {
            replyTo = rt.optLong("message_id");
            replyChat = rt.optLong("chat_id");
        }
        return new ChatMsg(
                m.optLong("id"),
                m.optLong("chat_id"),
                threadIdOf(m),
                userId,
                senderChat,
                m.optBoolean("is_outgoing"),
                isServiceType(type),
                describe(content),
                m.optInt("date"),
                extractMedia(content),
                replyTo,
                replyChat,
                sendStateOf(m));
    }

    private static ChatMsg withContent(ChatMsg old, JSONObject content) {
        String type = content.optString("@type");
        return new ChatMsg(old.id, old.chatId, old.threadId, old.senderUserId, old.senderChatId,
                old.outgoing, isServiceType(type), describe(content), old.date,
                extractMedia(content), old.replyToId, old.replyChatId, old.sendState);
    }

    private static boolean isServiceType(String t) {
        return t.startsWith("messageChat")
                || t.startsWith("messagePin")
                || t.startsWith("messageForumTopic")
                || t.startsWith("messageVideoChat")
                || t.startsWith("messageInviteVideoChat")
                || t.equals("messageBasicGroupChatCreate")
                || t.equals("messageSupergroupChatCreate")
                || t.equals("messageScreenshotTaken")
                || t.equals("messageCustomServiceAction")
                || t.equals("messageGameScoreSet");
    }

    // Ambil referensi file dari pesan media. Null jika bukan media yang bisa ditampilkan.
    private static MediaRef extractMedia(JSONObject c) {
        if (c == null) return null;
        switch (c.optString("@type")) {
            case "messagePhoto": {
                JSONObject photo = c.optJSONObject("photo");
                JSONArray sizes = photo == null ? null : photo.optJSONArray("sizes");
                if (sizes == null || sizes.length() == 0) return null;
                int last = sizes.length() - 1;
                JSONObject largest = sizes.optJSONObject(last);
                if (largest == null) return null;
                // Thumbnail: ukuran pertama yang lebarnya minimal 160px, selain ukuran terbesar.
                // Jika tidak ada, pakai ukuran terbesar kedua.
                int chosen = -1;
                for (int i = 0; i < last; i++) {
                    JSONObject s = sizes.optJSONObject(i);
                    if (s != null && s.optInt("width") >= 160) {
                        chosen = i;
                        break;
                    }
                }
                if (chosen < 0 && last >= 1) chosen = last - 1;
                JSONObject thumbSize = chosen >= 0 ? sizes.optJSONObject(chosen) : null;
                JSONObject thumbFile = thumbSize == null ? null : thumbSize.optJSONObject("photo");
                int w = largest.optInt("width");
                int h = largest.optInt("height");
                return mediaRef(largest.optJSONObject("photo"), "PHOTO", "", "image/jpeg",
                        thumbFile, w, h, 0);
            }
            case "messageVideo":
                return fromMedia(c.optJSONObject("video"), "video", "VIDEO", null);
            case "messageAnimation":
                return fromMedia(c.optJSONObject("animation"), "animation", "ANIMATION", null);
            case "messageAudio":
                return fromMedia(c.optJSONObject("audio"), "audio", "AUDIO", null);
            case "messageVoiceNote":
                return fromMedia(c.optJSONObject("voice_note"), "voice", "VOICE", null);
            case "messageVideoNote":
                return fromMedia(c.optJSONObject("video_note"), "video", "VIDEO_NOTE", "video/mp4");
            case "messageDocument":
                return fromMedia(c.optJSONObject("document"), "document", "DOCUMENT", null);
            case "messageSticker": {
                JSONObject s = c.optJSONObject("sticker");
                if (s == null) return null;
                JSONObject fmt = s.optJSONObject("format");
                // Stiker .tgs dan .webm tidak bisa ditampilkan di sini, jadi dilewati
                if (fmt == null || !"stickerFormatWebp".equals(fmt.optString("@type"))) return null;
                JSONObject file = s.optJSONObject("sticker");
                return mediaRef(file, "STICKER", "", "image/webp", null,
                        s.optInt("width"), s.optInt("height"), 0);
            }
            default:
                return null;
        }
    }

    private static MediaRef fromMedia(JSONObject parent, String fileKey, String kind, String mime) {
        if (parent == null) return null;
        JSONObject thumb = parent.optJSONObject("thumbnail");
        JSONObject thumbFile = thumb == null ? null : thumb.optJSONObject("file");
        int w = parent.optInt("width");
        int h = parent.optInt("height");
        if (w == 0) {
            w = parent.optInt("length"); // video note berbentuk persegi
            h = w;
        }
        if (thumbFile != null) {
            w = thumb.optInt("width", w);
            h = thumb.optInt("height", h);
        }
        String m = mime != null ? mime : parent.optString("mime_type");
        return mediaRef(parent.optJSONObject(fileKey), kind, parent.optString("file_name"), m,
                thumbFile, w, h, parent.optInt("duration"));
    }

    private static MediaRef mediaRef(JSONObject file, String kind, String name, String mime,
                                     JSONObject thumbFile, int w, int h, int duration) {
        if (file == null) return null;
        int id = file.optInt("id");
        String m = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;
        String n = name == null || name.isEmpty()
                ? kind.toLowerCase(Locale.ROOT) + "_" + id + "." + extFor(m)
                : name;
        int tId = thumbFile == null ? 0 : thumbFile.optInt("id");
        FileState tSt = thumbFile == null ? null : fileFrom(thumbFile);
        return new MediaRef(id, kind, n, m, fileFrom(file), tId, tSt, w, h, duration);
    }

    private static String extFor(String mime) {
        switch (mime) {
            case "image/jpeg": return "jpg";
            case "image/png": return "png";
            case "image/webp": return "webp";
            case "image/gif": return "gif";
            case "video/mp4": return "mp4";
            case "video/webm": return "webm";
            case "audio/mpeg": return "mp3";
            case "audio/ogg": return "ogg";
            case "application/pdf": return "pdf";
            default: return "bin";
        }
    }

    // Teks yang bisa dibaca untuk semua tipe pesan
    static String describe(JSONObject c) {
        if (c == null) return "[Pesan kosong]";
        String type = c.optString("@type");
        String caption = captionOf(c);

        switch (type) {
            case "messageText":
                return textOf(c.optJSONObject("text"));
            case "messagePhoto":
                return withCaption("[Foto]", caption);
            case "messageVideo":
                return withCaption("[Video]" + durationSuffix(c.optJSONObject("video")), caption);
            case "messageAnimation":
                return withCaption("[GIF]", caption);
            case "messageAudio": {
                JSONObject a = c.optJSONObject("audio");
                String t = a == null ? "" : join(a.optString("performer"), a.optString("title"));
                return withCaption("[Audio] " + t + durationSuffix(a), caption);
            }
            case "messageVoiceNote":
                return withCaption("[Pesan suara]" + durationSuffix(c.optJSONObject("voice_note")), caption);
            case "messageVideoNote":
                return "[Video singkat]" + durationSuffix(c.optJSONObject("video_note"));
            case "messageSticker": {
                JSONObject s = c.optJSONObject("sticker");
                String emoji = s == null ? "" : s.optString("emoji");
                JSONObject fmt = s == null ? null : s.optJSONObject("format");
                boolean webp = fmt != null && "stickerFormatWebp".equals(fmt.optString("@type"));
                return (webp ? "[Stiker] " : "[Stiker animasi] ") + emoji;
            }
            case "messageAnimatedEmoji":
                return c.optString("emoji");
            case "messageDocument": {
                JSONObject d = c.optJSONObject("document");
                return withCaption("[Dokumen] " + (d == null ? "" : d.optString("file_name")), caption);
            }
            case "messageLocation": {
                JSONObject l = c.optJSONObject("location");
                return "[Lokasi] " + (l == null ? "" : l.optDouble("latitude") + ", " + l.optDouble("longitude"));
            }
            case "messageVenue": {
                JSONObject v = c.optJSONObject("venue");
                return "[Tempat] " + (v == null ? "" : join(v.optString("title"), v.optString("address")));
            }
            case "messageContact": {
                JSONObject k = c.optJSONObject("contact");
                if (k == null) return "[Kontak]";
                return "[Kontak] " + join(k.optString("first_name"), k.optString("last_name"))
                        + " " + k.optString("phone_number");
            }
            case "messagePoll":
                return "[Polling] " + pollText(c.optJSONObject("poll"));
            case "messageDice":
                return "[Dadu] " + c.optString("emoji") + " " + c.optInt("value");
            case "messageGame": {
                JSONObject g = c.optJSONObject("game");
                return "[Game] " + (g == null ? "" : g.optString("title"));
            }
            case "messageInvoice":
                return "[Tagihan] " + c.optString("title");
            case "messageCall":
                return "[Panggilan]";
            case "messageStory":
                return "[Story]";
            case "messageUnsupported":
                return "[Pesan tidak didukung di aplikasi ini]";

            case "messageChatChangeTitle":
                return "Judul grup diubah menjadi \"" + c.optString("title") + "\"";
            case "messageChatChangePhoto":
                return "Foto grup diubah";
            case "messageChatDeletePhoto":
                return "Foto grup dihapus";
            case "messageChatAddMembers":
                return "Anggota ditambahkan";
            case "messageChatJoinByLink":
                return "Bergabung lewat tautan";
            case "messageChatJoinByRequest":
                return "Bergabung setelah disetujui admin";
            case "messageChatDeleteMember":
                return "Anggota dikeluarkan";
            case "messageChatUpgradeTo":
            case "messageChatUpgradeFrom":
                return "Grup ditingkatkan";
            case "messageBasicGroupChatCreate":
            case "messageSupergroupChatCreate":
                return "Grup dibuat";
            case "messagePinMessage":
                return "Pesan disematkan";
            case "messageScreenshotTaken":
                return "Tangkapan layar diambil";
            case "messageVideoChatStarted":
                return "Panggilan grup dimulai";
            case "messageVideoChatEnded":
                return "Panggilan grup selesai";
            case "messageForumTopicCreated":
                return "Topik dibuat: " + c.optString("name");
            case "messageForumTopicEdited":
                return "Topik diubah";
            case "messageForumTopicIsClosedToggled":
                return "Status topik diubah";

            default:
                return "[" + type.replace("message", "") + "]";
        }
    }

    private static String textOf(JSONObject t) {
        return t == null ? "" : t.optString("text");
    }

    private static String captionOf(JSONObject c) {
        JSONObject cap = c.optJSONObject("caption");
        return cap == null ? "" : cap.optString("text");
    }

    private static String withCaption(String label, String caption) {
        return caption.isEmpty() ? label : label + "\n" + caption;
    }

    private static String durationSuffix(JSONObject o) {
        if (o == null) return "";
        int d = o.optInt("duration");
        return d > 0 ? " (" + d + " dtk)" : "";
    }

    private static String pollText(JSONObject poll) {
        if (poll == null) return "";
        StringBuilder sb = new StringBuilder(poll.optString("question"));
        JSONArray options = poll.optJSONArray("options");
        if (options != null) {
            for (int i = 0; i < options.length(); i++) {
                JSONObject o = options.optJSONObject(i);
                if (o != null) sb.append("\n- ").append(o.optString("text"));
            }
        }
        return sb.toString();
    }

    private static String join(String a, String b) {
        return (a + " " + b).trim();
    }

    private static String nameOf(JSONObject user) {
        return join(user.optString("first_name"), user.optString("last_name"));
    }

    // ===== Helper request & error =====

    private void request(JSONObject req, Consumer<JSONObject> cb) {
        if (cb != null) {
            String extra = "q" + extraCounter.incrementAndGet();
            callbacks.put(extra, cb);
            put(req, "@extra", extra);
        }
        send(req.toString());
    }

    // Request yang hasilnya tidak perlu ditampilkan. Error tetap dibuang tanpa notifikasi.
    private void sendSilently(JSONObject req) {
        request(req, r -> { });
    }

    private void reportIfError(JSONObject resp) {
        if ("error".equals(resp.optString("@type"))) emitError(resp.optString("message"));
    }

    private void emitError(String msg) {
        if (msg == null || msg.isEmpty()) return;
        main.post(() -> errorMessage.setValue(msg));
    }

    private void emitErrorIfCurrent(long gen, String msg) {
        if (msg == null || msg.isEmpty()) return;
        main.post(() -> { if (gen == openGen) errorMessage.setValue(msg); });
    }

    private void emitFile(FileEvent ev) {
        main.post(() -> fileEvent.setValue(ev));
    }

    private static String str(long v) {
        return String.valueOf(v);
    }

    private static void put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        for (int i = 0; i < kv.length; i += 2) {
            put(o, (String) kv[i], kv[i + 1]);
        }
        return o;
    }

    private void send(String json) {
        TdNative.send(clientId, json);
    }

    @Override
    protected void onCleared() {
        shuttingDown = true;
        running = false;
        ticker.shutdownNow();
        if (cleaner != null) cleaner.shutdownNow();
        if (clientId != 0) send("{\"@type\":\"close\"}");
        super.onCleared();
    }
}
