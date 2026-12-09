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
    private EditText inputField;
    private Button submitButton;
    private TdViewModel.AuthStep currentStep = TdViewModel.AuthStep.INIT;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        errorText = findViewById(R.id.errorText);
        inputField = findViewById(R.id.inputField);
        submitButton = findViewById(R.id.submitButton);

        vm = new ViewModelProvider((TgApp) getApplication()).get(TdViewModel.class);
        vm.start(getFilesDir().getAbsolutePath() + "/tdlib");

        vm.getAuthStep().observe(this, this::onStepChanged);
        vm.getErrorMessage().observe(this, msg ->
                errorText.setText(msg == null ? "" : msg));

        submitButton.setOnClickListener(v -> onSubmit());
    }

    private void onStepChanged(TdViewModel.AuthStep step) {
        currentStep = step;
        switch (step) {
            case PHONE:
                statusText.setText(R.string.enter_phone);
                inputField.setInputType(InputType.TYPE_CLASS_PHONE);
                inputField.setHint("+62...");
                showInput(true);
                break;
            case CODE:
                statusText.setText(R.string.enter_code);
                inputField.setInputType(InputType.TYPE_CLASS_NUMBER);
                inputField.setHint("12345");
                showInput(true);
                break;
            case PASSWORD:
                statusText.setText(R.string.enter_password);
                inputField.setInputType(InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                inputField.setHint("");
                showInput(true);
                break;
            case READY:
                // Sudah login: langsung ke daftar chat
                startActivity(new Intent(this, ChatListActivity.class));
                finish();
                break;
            case CLOSED:
                statusText.setText(R.string.closed);
                showInput(false);
                break;
            default:
                statusText.setText(R.string.connecting);
                showInput(false);
                break;
        }
    }

    private void showInput(boolean show) {
        int v = show ? View.VISIBLE : View.GONE;
        inputField.setVisibility(v);
        submitButton.setVisibility(v);
    }

    private void onSubmit() {
        String text = inputField.getText().toString().trim();
        if (text.isEmpty()) return;

        errorText.setText("");
        switch (currentStep) {
            case PHONE:    vm.sendPhone(text);    break;
            case CODE:     vm.sendCode(text);     break;
            case PASSWORD: vm.sendPassword(text); break;
            default:       break;
        }
        inputField.setText("");
    }
}
