package com.sakuralite.mate8;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQ_OVERLAY = 1001;
    private static final int REQ_CAPTURE = 1002;

    private EditText endpoint;
    private EditText secret;
    private EditText crop;
    private TextView status;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("sakura_lite", MODE_PRIVATE);
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(18));
        scroll.addView(root);

        TextView title = text("Sakura Mate8 Lite", 24, Color.BLACK);
        root.addView(title);

        TextView intro = text(
                "Android 7 / 无 Google 服务。支持横竖屏独立选区、翻译框自由拖动；OCR 与翻译在 Mac mini 后端完成。",
                15, Color.DKGRAY);
        intro.setPadding(0, dp(8), 0, dp(12));
        root.addView(intro);

        root.addView(label("Mac Bridge 地址"));
        endpoint = new EditText(this);
        endpoint.setSingleLine(true);
        endpoint.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        endpoint.setHint("http://192.168.1.50:8090/translate-image");
        endpoint.setText(prefs.getString("endpoint", "http://192.168.1.50:8090/translate-image"));
        root.addView(endpoint, full());

        root.addView(label("Bridge Key"));
        secret = new EditText(this);
        secret.setSingleLine(true);
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setText(prefs.getString("secret", ""));
        root.addView(secret, full());

        root.addView(label("屏幕底部识别比例（0.35 - 1.0）"));
        crop = new EditText(this);
        crop.setSingleLine(true);
        crop.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        crop.setText(prefs.getString("crop", "0.55"));
        root.addView(crop, full());

        Button save = new Button(this);
        save.setText("保存配置");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                savePrefs();
                Toast.makeText(MainActivity.this, "已保存", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(save, full());

        Button start = new Button(this);
        start.setText("启动悬浮翻译");
        start.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                savePrefs();
                startFlow();
            }
        });
        root.addView(start, full());

        Button stop = new Button(this);
        stop.setText("停止悬浮翻译");
        stop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                stopService(new Intent(MainActivity.this, SakuraOverlayService.class));
                setStatus("已停止");
            }
        });
        root.addView(stop, full());

        status = text("状态：未启动", 14, Color.DKGRAY);
        status.setPadding(0, dp(14), 0, dp(8));
        root.addView(status);

        TextView privacy = text(
                "隐私：截图只发送到你填写的局域网地址。不要把 Bridge 端口映射到公网。",
                13, Color.GRAY);
        root.addView(privacy);

        setContentView(scroll);
    }

    private void savePrefs() {
        String e = endpoint.getText().toString().trim();
        if (e.isEmpty()) e = "http://192.168.1.50:8090/translate-image";
        float c = parseCrop(crop.getText().toString());
        endpoint.setText(e);
        crop.setText(String.valueOf(c));
        prefs.edit()
                .putString("endpoint", e)
                .putString("secret", secret.getText().toString())
                .putString("crop", String.valueOf(c))
                .apply();
    }

    private void startFlow() {
        if (!Settings.canDrawOverlays(this)) {
            setStatus("请允许悬浮窗权限");
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(i, REQ_OVERLAY);
            return;
        }
        requestCapture();
    }

    private void requestCapture() {
        MediaProjectionManager m = (MediaProjectionManager)
                getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (m == null) {
            setStatus("系统不支持屏幕捕获");
            return;
        }
        setStatus("请允许屏幕捕获");
        startActivityForResult(m.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_OVERLAY) {
            if (Settings.canDrawOverlays(this)) requestCapture();
            else setStatus("未获得悬浮窗权限");
            return;
        }

        if (requestCode == REQ_CAPTURE) {
            if (resultCode != RESULT_OK || data == null) {
                setStatus("屏幕捕获授权取消");
                return;
            }

            Intent service = new Intent(this, SakuraOverlayService.class);
            service.putExtra("endpoint", endpoint.getText().toString().trim());
            service.putExtra("secret", secret.getText().toString());
            service.putExtra("crop", parseCrop(crop.getText().toString()));
            service.putExtra("result_code", resultCode);
            service.putExtra("result_data", data);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
            else startService(service);

            setStatus("已启动；“框”选择OCR区域，“译”翻译；中文框可直接拖动");
        }
    }

    private float parseCrop(String s) {
        try {
            float v = Float.parseFloat(s.trim());
            if (v < 0.35f) return 0.35f;
            if (v > 1.0f) return 1.0f;
            return v;
        } catch (Exception e) {
            return 0.55f;
        }
    }

    private TextView label(String s) {
        TextView v = text(s, 14, Color.BLACK);
        v.setPadding(0, dp(10), 0, dp(2));
        return v;
    }

    private TextView text(String s, int sp, int color) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(sp);
        v.setTextColor(color);
        return v;
    }

    private LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private void setStatus(String s) {
        if (status != null) status.setText("状态：" + s);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
