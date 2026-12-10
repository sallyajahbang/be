package com.contoh.tgclient;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

public class MainActivity extends AppCompatActivity {

    private TdViewModel vm;
    private TextView statusText;
    private TextView errorText;
    private TextView connectionText;
    private EditText inputField;
    private Button submitButton;
    private Button resendButton;
    private TdViewModel.AuthStep currentStep = TdViewModel.AuthStep.INIT;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        errorText = findViewById(R.id.errorText);
        connectionText = findViewById(R.id.connectionText);
        inputField = findViewById(R.id.inputField);
        submitButton = findViewById(R.id.submitButton);
        resendButton = findViewById(R.id.resendButton);

        if (BuildConfig.TG_API_ID == 0) {
            errorText.setText(R.string.api_missing);
            submitButton.setEnabled(false);
        }

        // TDLib sudah dijalankan di TgApp
        vm = new ViewModelProvider((TgApp) getApplication()).get(TdViewModel.class);

        vm.getAuthStep().observe(this, this::onStepChanged);
        vm.getErrorMessage().observe(this, msg -> {
            // Error dikonsumsi di sini; nilai null dari consumeError tidak menghapus pesan
            if (msg != null) {
                errorText.setText(msg);
                vm.consumeError();
            }
        });
        vm.getConnection().observe(this, t -> connectionText.setText(t == null ? "" : t));

        submitButton.setOnClickListener(v -> onSubmit());
        resendButton.setOnClickListener(v -> vm.resendCode());
    }

    private void onStepChanged(TdViewModel.AuthStep step) {
        currentStep = step;
        if (step != TdViewModel.AuthStep.READY) errorText.setText("");
        switch (step) {
            case PHONE:
                statusText.setText(R.string.enter_phone);
                setInput(android.text.InputType.TYPE_CLASS_PHONE, "+62...");
                showInput(true, false);
                break;
            case CODE:
                statusText.setText(R.string.enter_code);
                setInput(InputType.TYPE_CLASS_NUMBER, "12345");
                showInput(true, true);
                break;
            case PASSWORD:
                statusText.setText(R.string.enter_password);
                setInput(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, "");
                showInput(true, false);
                break;
            case REGISTER:
                statusText.setText(R.string.enter_register);
                setInput(InputType.TYPE_CLASS_TEXT, "Nama depan Nama belakang");
                showInput(true, false);
                break;
            case EMAIL:
                statusText.setText(R.string.enter_email);
                setInput(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, "nama@email.com");
                showInput(true, false);
                break;
            case EMAIL_CODE:
                statusText.setText(R.string.enter_email_code);
                setInput(InputType.TYPE_CLASS_NUMBER, "12345");
                showInput(true, false);
                break;
            case OTHER_DEVICE:
                statusText.setText(R.string.other_device);
                showInput(false, false);
                break;
            case READY:
                // Sudah login: langsung ke daftar chat
                startActivity(new Intent(this, ChatListActivity.class));
                finish();
                break;
            case CLOSED:
                statusText.setText(R.string.closed);
                showInput(false, false);
                break;
            default:
                statusText.setText(R.string.connecting);
                showInput(false, false);
                break;
        }
    }

    private void setInput(int type, String hint) {
        inputField.setInputType(type);
        inputField.setHint(hint);
    }

    private void showInput(boolean show, boolean allowResend) {
        int v = show ? View.VISIBLE : View.GONE;
        inputField.setVisibility(v);
        submitButton.setVisibility(v);
        resendButton.setVisibility(allowResend ? View.VISIBLE : View.GONE);
    }

    private void onSubmit() {
        String text = inputField.getText().toString().trim();
        if (text.isEmpty()) return;

        errorText.setText("");
        switch (currentStep) {
            case PHONE:
                vm.sendPhone(text);
                break;
            case CODE:
                vm.sendCode(text);
                break;
            case PASSWORD:
                vm.sendPassword(text);
                break;
            case REGISTER: {
                int sp = text.indexOf(' ');
                String first = sp < 0 ? text : text.substring(0, sp);
                String last = sp < 0 ? "" : text.substring(sp + 1).trim();
                vm.sendRegistration(first, last);
                break;
            }
            case EMAIL:
                vm.sendEmail(text);
                break;
            case EMAIL_CODE:
                vm.sendEmailCode(text);
                break;
            default:
                return;
        }
        inputField.setText("");
    }
}
