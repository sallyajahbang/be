package com.contoh.tgclient;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class TdViewModel extends ViewModel {

    public enum AuthStep { INIT, PHONE, CODE, PASSWORD, READY, CLOSED }

    // Snapshot immutable untuk UI
    public static final class ChatItem {
        public final long id;
        public final String title;
        public final String preview;
        public final int date;
        public final int unread;

        ChatItem(long id, String title, String preview, int date, int unread) {
            this.id = id;
            this.title = title;
            this.preview = preview;
            this.date = date;
            this.unread = unread;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ChatItem)) return false;
            ChatItem c = (ChatItem) o;
            return id == c.id && date == c.date && unread == c.unread
                    && Objects.equals(title, c.title)
                    && Objects.equals(preview, c.preview);
        }

        @Override
        public int hashCode() { return Long.hashCode(id); }
    }

    public static final class MessageItem {
        public final long id;
        public final long chatId;
        public final boolean outgoing;
        public final String text;
        public final int date;

        MessageItem(long id, long chatId, boolean outgoing, String text, int date) {
            this.id = id;
            this.chatId = chatId;
            this.outgoing = outgoing;
            this.text = text;
            this.date = date;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MessageItem)) return false;
            MessageItem m = (MessageItem) o;
            return id == m.id && outgoing == m.outgoing && Objects.equals(text, m.text);
        }

        @Override
        public int hashCode() { return Long.hashCode(id); }
    }

    // State mutable, hanya diakses di dalam lock
    private static final class ChatState {
        final long id;
        String title = "";
        String preview = "";
        int date;
        int unread;

        ChatState(long id) { this.id = id; }
    }

    private final MutableLiveData<AuthStep> authStep = new MutableLiveData<>(AuthStep.INIT);
    private final MutableLiveData<String> errorMessage = new MutableLiveData<>();
    private final MutableLiveData<List<ChatItem>> chatList = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<List<MessageItem>> messageList = new MutableLiveData<>(new ArrayList<>());

    private final Object lock = new Object();
    private final Map<Long, ChatState> chats = new HashMap<>();
    private final TreeMap<Long, MessageItem> currentMessages = new TreeMap<>();
    private long currentChatId = 0;

    private final Map<String, Consumer<JSONObject>> callbacks = new ConcurrentHashMap<>();
    private final AtomicLong extraCounter = new AtomicLong();

    private int clientId = 0;
    private String dbDir;
    private volatile boolean running = false;

    public LiveData<AuthStep> getAuthStep() { return authStep; }
    public LiveData<String> getErrorMessage() { return errorMessage; }
    public LiveData<List<ChatItem>> getChatList() { return chatList; }
    public LiveData<List<MessageItem>> getMessageList() { return messageList; }

    public void consumeError() { errorMessage.setValue(null); }

    // ===== Inisialisasi =====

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

            case "updateNewChat": {
                JSONObject c = obj.optJSONObject("chat");
                if (c == null) break;
                synchronized (lock) {
                    ChatState s = new ChatState(c.optLong("id"));
                    s.title = c.optString("title");
                    s.unread = c.optInt("unread_count");
                    applyLast(s, c.optJSONObject("last_message"));
                    chats.put(s.id, s);
                }
                publishChats();
                break;
            }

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
                long chatId = m.optLong("chat_id");
                boolean isCurrent;
                synchronized (lock) {
                    ChatState s = chats.get(chatId);
                    if (s != null) applyLast(s, m);
                    isCurrent = chatId == currentChatId;
                    if (isCurrent) currentMessages.put(m.optLong("id"), messageFrom(m));
                }
                publishChats();
                if (isCurrent) publishMessages();
                break;
            }

            case "updateMessageSendSucceeded": {
                // Pesan sementara diganti id resmi dari server
                JSONObject m = obj.optJSONObject("message");
                if (m == null) break;
                boolean isCurrent;
                synchronized (lock) {
                    isCurrent = m.optLong("chat_id") == currentChatId;
                    if (isCurrent) {
                        currentMessages.remove(obj.optLong("old_message_id"));
                        currentMessages.put(m.optLong("id"), messageFrom(m));
                    }
                }
                if (isCurrent) publishMessages();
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
                loadChats();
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

    // ===== Daftar chat =====

    private void loadChats() {
        request(obj(
                "@type", "loadChats",
                "chat_list", obj("@type", "chatListMain"),
                "limit", 100), resp -> {
            // 404 berarti semua chat sudah dimuat, bukan error sungguhan
            if ("error".equals(resp.optString("@type")) && resp.optInt("code") != 404) {
                postError(resp);
            }
        });
    }

    private void publishChats() {
        List<ChatItem> list = new ArrayList<>();
        synchronized (lock) {
            for (ChatState s : chats.values()) {
                list.add(new ChatItem(s.id, s.title, s.preview, s.date, s.unread));
            }
        }
        list.sort((a, b) -> Integer.compare(b.date, a.date));
        chatList.postValue(list);
    }

    // ===== Ruang chat =====

    public void openChat(long chatId) {
        synchronized (lock) {
            currentChatId = chatId;
            currentMessages.clear();
        }
        publishMessages();

        request(obj(
                "@type", "getChatHistory",
                "chat_id", chatId,
                "from_message_id", 0,
                "offset", 0,
                "limit", 50,
                "only_local", false), resp -> {
            if ("error".equals(resp.optString("@type"))) {
                postError(resp);
                return;
            }
            JSONArray arr = resp.optJSONArray("messages");
            if (arr == null) return;
            synchronized (lock) {
                if (chatId != currentChatId) return; // chat sudah ditutup
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject m = arr.optJSONObject(i);
                    if (m != null) {
                        MessageItem item = messageFrom(m);
                        currentMessages.putIfAbsent(item.id, item);
                    }
                }
            }
            publishMessages();
        });
    }

    public void closeChat() {
        synchronized (lock) {
            currentChatId = 0;
            currentMessages.clear();
        }
    }

    public void sendText(String text) {
        long chatId;
        synchronized (lock) {
            chatId = currentChatId;
        }
        String trimmed = text.trim();
        if (chatId == 0 || trimmed.isEmpty()) return;

        request(obj(
                "@type", "sendMessage",
                "chat_id", chatId,
                "input_message_content", obj(
                        "@type", "inputMessageText",
                        "text", obj("@type", "formattedText", "text", trimmed))),
                this::reportIfError);
    }

    private void publishMessages() {
        List<MessageItem> list;
        synchronized (lock) {
            list = new ArrayList<>(currentMessages.values());
        }
        messageList.postValue(list);
    }

    // ===== Helper =====

    private void applyLast(ChatState s, JSONObject msg) {
        if (msg == null) {
            s.preview = "";
            s.date = 0;
            return;
        }
        s.preview = textOf(msg.optJSONObject("content"));
        s.date = msg.optInt("date");
    }

    private static MessageItem messageFrom(JSONObject m) {
        return new MessageItem(
                m.optLong("id"),
                m.optLong("chat_id"),
                m.optBoolean("is_outgoing"),
                textOf(m.optJSONObject("content")),
                m.optInt("date"));
    }

    private static String textOf(JSONObject content) {
        if (content == null) return "";
        String type = content.optString("@type");
        if ("messageText".equals(type)) {
            JSONObject t = content.optJSONObject("text");
            return t == null ? "" : t.optString("text");
        }
        switch (type) {
            case "messagePhoto":     return "[Foto]";
            case "messageVideo":     return "[Video]";
            case "messageVoiceNote": return "[Pesan suara]";
            case "messageSticker":   return "[Stiker]";
            case "messageDocument":  return "[Dokumen]";
            case "messageAnimation": return "[GIF]";
            case "messageAudio":     return "[Audio]";
            default:                 return "[Pesan]";
        }
    }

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
