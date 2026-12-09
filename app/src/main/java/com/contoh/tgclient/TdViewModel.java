package com.contoh.tgclient;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/*
 * Catatan: TDLib JSON mengirim int64 sebagai string, jadi semua ID
 * dikirim lewat str(...) dan dibaca lewat optLong(...).
 * Semua method yang menyentuh activity (openChat, loadTopics) dipanggil dari main thread.
 */
public class TdViewModel extends ViewModel {

    public enum AuthStep { INIT, PHONE, CODE, PASSWORD, READY, CLOSED }

    // ===== Model untuk UI (immutable) =====

    public static final class ChatItem {
        public final long id;
        public final String title;
        public final String preview;
        public final int date;
        public final int unread;
        public final long order;

        ChatItem(long id, String title, String preview, int date, int unread, long order) {
            this.id = id;
            this.title = title;
            this.preview = preview;
            this.date = date;
            this.unread = unread;
            this.order = order;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ChatItem)) return false;
            ChatItem c = (ChatItem) o;
            return id == c.id && date == c.date && unread == c.unread && order == c.order
                    && Objects.equals(title, c.title) && Objects.equals(preview, c.preview);
        }

        @Override
        public int hashCode() { return Long.hashCode(id); }
    }

    public static final class MessageItem {
        public final long id;
        public final boolean outgoing;
        public final String senderName;
        public final String text;
        public final boolean service;
        public final int date;

        MessageItem(long id, boolean outgoing, String senderName, String text, boolean service, int date) {
            this.id = id;
            this.outgoing = outgoing;
            this.senderName = senderName;
            this.text = text;
            this.service = service;
            this.date = date;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MessageItem)) return false;
            MessageItem m = (MessageItem) o;
            return id == m.id && outgoing == m.outgoing && service == m.service
                    && Objects.equals(senderName, m.senderName) && Objects.equals(text, m.text);
        }

        @Override
        public int hashCode() { return Long.hashCode(id); }
    }

    public static final class TopicItem {
        public final long threadId;
        public final String name;
        public final int unread;

        TopicItem(long threadId, String name, int unread) {
            this.threadId = threadId;
            this.name = name;
            this.unread = unread;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof TopicItem)) return false;
            TopicItem t = (TopicItem) o;
            return threadId == t.threadId && unread == t.unread && Objects.equals(name, t.name);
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

    // ===== State mutable (hanya diakses di dalam lock) =====

    private static final class ChatState {
        final long id;
        String title = "";
        String preview = "";
        int date;
        int unread;
        long mainOrder;
        long archiveOrder;

        ChatState(long id) { this.id = id; }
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

        ChatMsg(long id, long chatId, long threadId, long senderUserId, long senderChatId,
                boolean outgoing, boolean service, String text, int date) {
            this.id = id;
            this.chatId = chatId;
            this.threadId = threadId;
            this.senderUserId = senderUserId;
            this.senderChatId = senderChatId;
            this.outgoing = outgoing;
            this.service = service;
            this.text = text;
            this.date = date;
        }
    }

    // ===== LiveData =====

    private final MutableLiveData<AuthStep> authStep = new MutableLiveData<>(AuthStep.INIT);
    private final MutableLiveData<String> errorMessage = new MutableLiveData<>();
    private final MutableLiveData<List<ChatItem>> chatList = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<MessageItem>> messageList = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<TopicItem>> topicList = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<ForumInfo> forumInfo = new MutableLiveData<>();

    public LiveData<AuthStep> getAuthStep() { return authStep; }
    public LiveData<String> getErrorMessage() { return errorMessage; }
    public LiveData<List<ChatItem>> getChatList() { return chatList; }
    public LiveData<List<MessageItem>> getMessageList() { return messageList; }
    public LiveData<List<TopicItem>> getTopicList() { return topicList; }
    public LiveData<ForumInfo> getForumInfo() { return forumInfo; }

    public void consumeError() { errorMessage.setValue(null); }

    // ===== State internal =====

    private final Object lock = new Object();
    private final Map<Long, ChatState> chats = new HashMap<>();
    private final Map<Long, String> users = new HashMap<>();
    private final Set<Long> pendingUsers = new HashSet<>();
    private final TreeMap<Long, ChatMsg> currentMessages = new TreeMap<>();
    private long currentChatId = 0;
    private long currentThreadId = 0;
    private boolean loadingOlder = false;
    private boolean hasMoreOlder = true;
    private boolean archiveMode = false;

    private final Map<String, Consumer<JSONObject>> callbacks = new ConcurrentHashMap<>();
    private final AtomicLong extraCounter = new AtomicLong();

    private int clientId = 0;
    private String dbDir;
    private volatile boolean running = false;

    public boolean isArchiveMode() {
        synchronized (lock) { return archiveMode; }
    }

    public void setArchiveMode(boolean on) {
        synchronized (lock) { archiveMode = on; }
        publishChats();
    }

    // ===== Inisialisasi & loop penerima =====

    public synchronized void start(String databaseDir) {
        if (clientId != 0) return;
        dbDir = databaseDir;

        TdNative.execute("{\"@type\":\"setLogVerbosityLevel\",\"new_verbosity_level\":1}");
        clientId = TdNative.nativeCreateClient();

        // TDLib baru mulai mengirim update setelah menerima request pertama.
        send("{\"@type\":\"getOption\",\"name\":\"version\"}");

        running = true;
        new Thread(this::receiveLoop, "tdlib-receiver").start();
    }

    private void receiveLoop() {
        while (running) {
            String raw = TdNative.receive(10.0);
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
                errorMessage.postValue("Gagal membaca respons: " + e.getMessage());
            }
        }
    }

    private void handleUpdate(JSONObject obj) {
        switch (obj.optString("@type")) {
            case "updateAuthorizationState":
                handleAuthState(obj.optJSONObject("authorization_state"));
                break;

            case "updateUser": {
                JSONObject u = obj.optJSONObject("user");
                if (u == null) break;
                synchronized (lock) { users.put(u.optLong("id"), nameOf(u)); }
                publishMessages();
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
                    applyLast(s, c.optJSONObject("last_message"));
                    JSONArray positions = c.optJSONArray("positions");
                    if (positions != null) {
                        for (int i = 0; i < positions.length(); i++) {
                            applyPosition(s, positions.optJSONObject(i));
                        }
                    }
                }
                publishChats();
                break;
            }

            case "updateChatPosition":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) applyPosition(s, obj.optJSONObject("position"));
                }
                publishChats();
                break;

            case "updateChatLastMessage":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) applyLast(s, obj.optJSONObject("last_message"));
                }
                publishChats();
                break;

            case "updateChatTitle":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) s.title = obj.optString("title");
                }
                publishChats();
                break;

            case "updateChatReadInbox":
                synchronized (lock) {
                    ChatState s = chats.get(obj.optLong("chat_id"));
                    if (s != null) s.unread = obj.optInt("unread_count");
                }
                publishChats();
                break;

            case "updateNewMessage": {
                JSONObject m = obj.optJSONObject("message");
                if (m == null) break;
                ChatMsg msg = parseMsg(m);
                boolean show;
                synchronized (lock) {
                    ChatState s = chats.get(msg.chatId);
                    if (s != null) applyLast(s, m);
                    show = msg.chatId == currentChatId
                            && (currentThreadId == 0 || msg.threadId == currentThreadId);
                    if (show) currentMessages.put(msg.id, msg);
                }
                publishChats();
                if (show) publishMessages();
                break;
            }

            case "updateMessageSendSucceeded": {
                // Pesan sementara diganti id resmi dari server
                JSONObject m = obj.optJSONObject("message");
                if (m == null) break;
                ChatMsg msg = parseMsg(m);
                boolean show;
                synchronized (lock) {
                    show = msg.chatId == currentChatId
                            && (currentThreadId == 0 || msg.threadId == currentThreadId);
                    if (show) {
                        currentMessages.remove(obj.optLong("old_message_id"));
                        currentMessages.put(msg.id, msg);
                    }
                }
                if (show) publishMessages();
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
                if (changed) publishMessages();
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
                if (changed) publishMessages();
                break;
            }

            case "error":
                errorMessage.postValue(obj.optString("message"));
                break;

            default:
                break;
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
                authStep.postValue(AuthStep.PHONE);
                break;
            case "authorizationStateWaitCode":
                authStep.postValue(AuthStep.CODE);
                break;
            case "authorizationStateWaitPassword":
                authStep.postValue(AuthStep.PASSWORD);
                break;
            case "authorizationStateReady":
                authStep.postValue(AuthStep.READY);
                loadChats("chatListMain");
                loadChats("chatListArchive");
                break;
            case "authorizationStateClosed":
                authStep.postValue(AuthStep.CLOSED);
                break;
            default:
                break;
        }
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

    // ===== Daftar chat (main & archive) =====

    // loadChats dipanggil berulang sampai TDLib mengembalikan 404 (semua chat sudah dimuat)
    private void loadChats(String listType) {
        request(obj(
                "@type", "loadChats",
                "chat_list", obj("@type", listType),
                "limit", 100), resp -> {
            if ("ok".equals(resp.optString("@type"))) {
                loadChats(listType);
            } else if (resp.optInt("code") != 404) {
                postError(resp);
            }
        });
    }

    private void applyPosition(ChatState s, JSONObject pos) {
        if (pos == null) return;
        JSONObject list = pos.optJSONObject("list");
        String type = list == null ? "" : list.optString("@type");
        long order = pos.optLong("order");
        if ("chatListMain".equals(type)) {
            s.mainOrder = order;
        } else if ("chatListArchive".equals(type)) {
            s.archiveOrder = order;
        }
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

    private void publishChats() {
        List<ChatItem> list = new ArrayList<>();
        synchronized (lock) {
            for (ChatState s : chats.values()) {
                long order = archiveMode ? s.archiveOrder : s.mainOrder;
                if (order == 0) continue;
                list.add(new ChatItem(s.id, s.title, s.preview, s.date, s.unread, order));
            }
        }
        list.sort((a, b) -> Long.compare(b.order, a.order));
        chatList.postValue(list);
    }

    // ===== Ruang chat (chat biasa atau topik forum) =====

    public void openChat(long chatId, long threadId) {
        synchronized (lock) {
            currentChatId = chatId;
            currentThreadId = threadId;
            currentMessages.clear();
            loadingOlder = false;
            hasMoreOlder = true;
        }
        messageList.setValue(new ArrayList<>());
        forumInfo.setValue(null);

        request(obj("@type", "getChat", "chat_id", str(chatId)), chatResp -> {
            if ("error".equals(chatResp.optString("@type"))) {
                postError(chatResp);
                requestHistory(chatId, threadId, 0);
                return;
            }
            JSONObject type = chatResp.optJSONObject("type");
            boolean isSupergroup = type != null
                    && "chatTypeSupergroup".equals(type.optString("@type"));
            if (!isSupergroup) {
                forumInfo.postValue(new ForumInfo(chatId, false));
                requestHistory(chatId, threadId, 0);
                return;
            }
            request(obj("@type", "getSupergroup",
                    "supergroup_id", str(type.optLong("supergroup_id"))), sg -> {
                boolean forum = "supergroup".equals(sg.optString("@type"))
                        && sg.optBoolean("is_forum");
                forumInfo.postValue(new ForumInfo(chatId, forum));
                // Grup forum tanpa topik terpilih: UI pindah ke daftar topik dulu
                if (!(forum && threadId == 0)) {
                    requestHistory(chatId, threadId, 0);
                }
            });
        });
    }

    public void closeChat() {
        synchronized (lock) {
            currentChatId = 0;
            currentThreadId = 0;
            currentMessages.clear();
        }
    }

    // Memuat 50 pesan sebelum fromId. fromId 0 berarti dari pesan terbaru.
    private void requestHistory(long chatId, long threadId, long fromId) {
        JSONObject req = threadId == 0
                ? obj("@type", "getChatHistory",
                        "chat_id", str(chatId),
                        "from_message_id", str(fromId),
                        "offset", 0,
                        "limit", 50,
                        "only_local", false)
                : obj("@type", "getMessageThreadHistory",
                        "chat_id", str(chatId),
                        "message_id", str(threadId),
                        "from_message_id", str(fromId),
                        "offset", 0,
                        "limit", 50);

        request(req, resp -> {
            boolean stillOpen;
            synchronized (lock) {
                loadingOlder = false;
                stillOpen = chatId == currentChatId && threadId == currentThreadId;
            }
            if (!stillOpen) return;
            if ("error".equals(resp.optString("@type"))) {
                postError(resp);
                return;
            }
            JSONArray arr = resp.optJSONArray("messages");
            int n = arr == null ? 0 : arr.length();
            synchronized (lock) {
                if (n == 0) hasMoreOlder = false;
                for (int i = 0; i < n; i++) {
                    JSONObject m = arr.optJSONObject(i);
                    if (m != null) {
                        ChatMsg cm = parseMsg(m);
                        currentMessages.putIfAbsent(cm.id, cm);
                    }
                }
            }
            publishMessages();
        });
    }

    // Dipanggil UI saat user scroll ke atas
    public void loadOlder() {
        long chatId;
        long threadId;
        long oldest;
        synchronized (lock) {
            if (loadingOlder || !hasMoreOlder || currentChatId == 0 || currentMessages.isEmpty()) return;
            loadingOlder = true;
            chatId = currentChatId;
            threadId = currentThreadId;
            oldest = currentMessages.firstKey();
        }
        requestHistory(chatId, threadId, oldest);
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

        request(obj(
                "@type", "sendMessage",
                "chat_id", str(chatId),
                "message_thread_id", str(threadId),
                "input_message_content", obj(
                        "@type", "inputMessageText",
                        "text", obj("@type", "formattedText", "text", trimmed))),
                this::reportIfError);
    }

    private void publishMessages() {
        List<MessageItem> out = new ArrayList<>();
        Set<Long> unknownUsers = new HashSet<>();
        synchronized (lock) {
            for (ChatMsg m : currentMessages.values()) {
                String name = "";
                if (!m.outgoing && !m.service) {
                    if (m.senderUserId != 0) {
                        String known = users.get(m.senderUserId);
                        if (known == null) {
                            unknownUsers.add(m.senderUserId);
                        } else {
                            name = known;
                        }
                    } else if (m.senderChatId != 0) {
                        ChatState s = chats.get(m.senderChatId);
                        if (s != null) name = s.title;
                    }
                }
                out.add(new MessageItem(m.id, m.outgoing, name, m.text, m.service, m.date));
            }
        }
        messageList.postValue(out);
        for (long uid : unknownUsers) fetchUser(uid);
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
            // Hanya publish saat berhasil, supaya tidak terjadi loop saat getUser gagal
            if (ok) publishMessages();
        });
    }

    // ===== Topik forum =====

    public void loadTopics(long chatId) {
        topicList.setValue(new ArrayList<>());
        request(obj(
                "@type", "getForumTopics",
                "chat_id", str(chatId),
                "query", "",
                "offset_date", 0,
                "offset_message_id", str(0),
                "offset_message_thread_id", str(0),
                "limit", 100), resp -> {
            if ("error".equals(resp.optString("@type"))) {
                postError(resp);
                return;
            }
            JSONArray arr = resp.optJSONArray("topics");
            List<TopicItem> list = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject t = arr.optJSONObject(i);
                    if (t == null) continue;
                    JSONObject info = t.optJSONObject("info");
                    if (info == null) continue;
                    list.add(new TopicItem(
                            info.optLong("message_thread_id"),
                            info.optString("name"),
                            t.optInt("unread_count")));
                }
            }
            topicList.postValue(list);
        });
    }

    // ===== Parsing pesan =====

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
        return new ChatMsg(
                m.optLong("id"),
                m.optLong("chat_id"),
                m.optLong("message_thread_id"),
                userId,
                senderChat,
                m.optBoolean("is_outgoing"),
                isServiceType(type),
                describe(content),
                m.optInt("date"));
    }

    private static ChatMsg withContent(ChatMsg old, JSONObject content) {
        String type = content.optString("@type");
        return new ChatMsg(old.id, old.chatId, old.threadId, old.senderUserId, old.senderChatId,
                old.outgoing, isServiceType(type), describe(content), old.date);
    }

    // Tipe pesan yang ditampilkan sebagai pesan sistem (di tengah)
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
                return "[Video singkat]";
            case "messageSticker": {
                JSONObject s = c.optJSONObject("sticker");
                return "[Stiker] " + (s == null ? "" : s.optString("emoji"));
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

            // ---- Pesan sistem ----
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
            try {
                req.put("@extra", extra);
            } catch (JSONException e) {
                errorMessage.postValue(e.getMessage());
                return;
            }
        }
        send(req.toString());
    }

    private void reportIfError(JSONObject resp) {
        if ("error".equals(resp.optString("@type"))) postError(resp);
    }

    private void postError(JSONObject resp) {
        errorMessage.postValue(resp.optString("message"));
    }

    private static String str(long v) {
        return String.valueOf(v);
    }

    private static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i < kv.length; i += 2) {
                o.put((String) kv[i], kv[i + 1]);
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return o;
    }

    private void send(String json) {
        TdNative.send(clientId, json);
    }

    @Override
    protected void onCleared() {
        running = false;
        if (clientId != 0) send("{\"@type\":\"close\"}");
        super.onCleared();
    }
}
