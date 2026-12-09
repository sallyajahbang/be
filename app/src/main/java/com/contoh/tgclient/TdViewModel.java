package com.contoh.tgclient;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONObject;

public class TdViewModel extends ViewModel {

    public enum AuthStep { INIT, PHONE, CODE, PASSWORD, READY, CLOSED }

    private final MutableLiveData<AuthStep> authStep = new MutableLiveData<>(AuthStep.INIT);
    private final MutableLiveData<String> errorMessage = new MutableLiveData<>();
    private final MutableLiveData<JSONObject> updates = new MutableLiveData<>();

    private int clientId = 0;
    private String dbDir;
    private volatile boolean running = false;
    private Thread receiver;

    public LiveData<AuthStep> getAuthStep() { return authStep; }
    public LiveData<String> getErrorMessage() { return errorMessage; }
    public LiveData<JSONObject> getUpdates() { return updates; }

    // Dipanggil dari Activity. ViewModel bertahan saat rotasi,
    // jadi guard ini mencegah client dibuat dua kali.
    public synchronized void start(String databaseDir) {
        if (clientId != 0) return;
        dbDir = databaseDir;

        TdNative.execute("{\"@type\":\"setLogVerbosityLevel\",\"new_verbosity_level\":1}");
        clientId = TdNative.nativeCreateClient();

        // TDLib baru mulai mengirim updateAuthorizationState setelah menerima
        // request pertama. Tanpa ini, layar akan macet di "Menghubungkan...".
        send("{\"@type\":\"getOption\",\"name\":\"version\"}");

        running = true;
        receiver = new Thread(this::receiveLoop, "tdlib-receiver");
        receiver.start();
    }

    private void receiveLoop() {
        while (running) {
            String raw = TdNative.receive(10.0);
            if (raw == null) continue;
            try {
                JSONObject obj = new JSONObject(raw);
                String type = obj.optString("@type");

                if ("updateAuthorizationState".equals(type)) {
                    handleAuthState(obj.getJSONObject("authorization_state"));
                } else if ("error".equals(type)) {
                    errorMessage.postValue(obj.optString("message"));
                }

                updates.postValue(obj);
            } catch (Exception e) {
                errorMessage.postValue("Gagal membaca respons: " + e.getMessage());
            }
        }
    }

    private void handleAuthState(JSONObject state) throws Exception {
        switch (state.getString("@type")) {
            case "authorizationStateWaitTdlibParameters": {
                JSONObject p = new JSONObject();
                p.put("@type", "setTdlibParameters");
                p.put("database_directory", dbDir);
                p.put("files_directory", dbDir + "/files");
                p.put("use_message_database", true);
                p.put("use_secret_chats", false);
                p.put("api_id", BuildConfig.TG_API_ID);
                p.put("api_hash", BuildConfig.TG_API_HASH);
                p.put("system_language_code", "id");
                p.put("device_model", android.os.Build.MODEL);
                p.put("system_version", android.os.Build.VERSION.RELEASE);
                p.put("application_version", "1.0");
                send(p.toString());
                break;
            }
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
                break;
            case "authorizationStateClosed":
                authStep.postValue(AuthStep.CLOSED);
                break;
            default:
                break;
        }
    }

    // Aksi login dari UI
    public void sendPhone(String phone) {
        request("setAuthenticationPhoneNumber", "phone_number", phone);
    }

    public void sendCode(String code) {
        request("checkAuthenticationCode", "code", code);
    }

    public void sendPassword(String password) {
        request("checkAuthenticationPassword", "password", password);
    }

    private void request(String type, String key, String value) {
        try {
            JSONObject o = new JSONObject().put("@type", type).put(key, value);
            send(o.toString());
        } catch (Exception e) {
            errorMessage.postValue(e.getMessage());
        }
    }

    private void send(String json) {
        TdNative.send(clientId, json);
    }

    @Override
    protected void onCleared() {
        running = false;
        if (clientId != 0) {
            send("{\"@type\":\"close\"}");
        }
        super.onCleared();
    }
}
