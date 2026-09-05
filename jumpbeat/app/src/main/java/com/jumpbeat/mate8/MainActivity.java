package com.jumpbeat.mate8;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import com.jumpbeat.mate8.audio.AudioCounter;

public final class MainActivity extends Activity implements JumpBeatView.Control, AudioCounter.Callback {
    private static final int REQUEST_AUDIO = 1407;
    private static final String PREFS = "jumpbeat";
    private static final String KEY_SENSITIVITY = "sensitivity";

    private JumpBeatView jumpView;
    private AudioCounter audioCounter;
    private int sensitivity = 3;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        hideSystemUi();

        sensitivity = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_SENSITIVITY, 3);

        jumpView = new JumpBeatView(this, this);
        jumpView.setSensitivity(sensitivity);
        setContentView(jumpView);

        audioCounter = new AudioCounter(this);
        audioCounter.setSensitivity(sensitivity);

        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("e2e_jump", false)) {
            jumpView.registerJump();
        }
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
    }

    @Override
    protected void onStop() {
        stopCounter();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        stopCounter();
        super.onDestroy();
    }

    @Override
    public void onStartRequested() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_AUDIO);
            return;
        }
        startCounter();
    }

    private void startCounter() {
        if (audioCounter.start()) {
            jumpView.setListening(true);
        }
    }

    @Override
    public void onStopRequested() {
        stopCounter();
    }

    private void stopCounter() {
        if (audioCounter != null) {
            audioCounter.stop();
        }
        if (jumpView != null) {
            jumpView.setListening(false);
        }
    }

    @Override
    public void onSensitivityChanged(int level) {
        sensitivity = level;
        audioCounter.setSensitivity(level);
        getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_SENSITIVITY, level)
                .apply();
    }

    @Override
    public void onJump() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (jumpView != null && jumpView.isListening()) {
                    jumpView.registerJump();
                }
            }
        });
    }

    @Override
    public void onError(final String message) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (jumpView != null) {
                    jumpView.setListening(false);
                }
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCounter();
            } else {
                Toast.makeText(this, "需要麦克风权限才能听到绳子击地声", Toast.LENGTH_LONG).show();
            }
        }
    }
}
