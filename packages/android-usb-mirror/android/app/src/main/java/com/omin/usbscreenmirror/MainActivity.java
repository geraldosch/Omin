package com.omin.usbscreenmirror;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.activity.ComponentActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public final class MainActivity extends ComponentActivity {
    private static final int NOTIFICATION_PERMISSION_REQUEST = 100;

    private MediaProjectionManager projectionManager;
    private ActivityResultLauncher<Intent> captureLauncher;
    private TextView statusText;
    private Button startButton;
    private Spinner profileSpinner;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        projectionManager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        statusText = findViewById(R.id.statusText);
        startButton = findViewById(R.id.startButton);
        profileSpinner = findViewById(R.id.profileSpinner);
        Button devOptionsButton = findViewById(R.id.devOptionsButton);

        captureLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
                        setStatus("Captura não autorizada. Toque em Iniciar captura para tentar novamente.");
                        return;
                    }
                    startMirrorService(result.getResultCode(), result.getData());
                });

        devOptionsButton.setOnClickListener(view -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (Exception ignored) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        });

        startButton.setOnClickListener(view -> {
            if (MirrorService.isRunning()) {
                stopMirrorService();
            } else if (!requestNotificationPermissionIfNeeded()) {
                launchCaptureConsent();
            }
        });

        setStatus("Conecte o cabo USB e inicie o receptor no Windows.");
    }

    private boolean requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_PERMISSION_REQUEST);
            return true;
        }
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NOTIFICATION_PERMISSION_REQUEST) {
            launchCaptureConsent();
        }
    }

    private void launchCaptureConsent() {
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 34+: solicitar a tela física inteira em vez de uma única janela.
            MediaProjectionConfig config = MediaProjectionConfig.createConfigForDefaultDisplay();
            intent = projectionManager.createScreenCaptureIntent(config);
        } else {
            intent = projectionManager.createScreenCaptureIntent();
        }
        captureLauncher.launch(intent);
    }

    private void startMirrorService(int resultCode, Intent projectionData) {
        int selectedProfile = profileSpinner.getSelectedItemPosition();
        Intent serviceIntent = new Intent(this, MirrorService.class)
                .setAction(MirrorService.ACTION_START)
                .putExtra(MirrorService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(MirrorService.EXTRA_PROJECTION_DATA, projectionData)
                .putExtra(MirrorService.EXTRA_PROFILE, selectedProfile);

        ContextCompat.startForegroundService(this, serviceIntent);
        startButton.setText("Parar captura");
        setStatus("Captura ativa. O receptor Windows deve estar mostrando a tela.");
    }

    private void stopMirrorService() {
        Intent serviceIntent = new Intent(this, MirrorService.class)
                .setAction(MirrorService.ACTION_STOP);
        startService(serviceIntent);
        startButton.setText("Iniciar captura");
        setStatus("Captura parada.");
    }

    private void setStatus(String status) {
        if (statusText != null) {
            statusText.setText(status);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (startButton != null && MirrorService.isRunning()) {
            startButton.setText("Parar captura");
        }
    }
}
