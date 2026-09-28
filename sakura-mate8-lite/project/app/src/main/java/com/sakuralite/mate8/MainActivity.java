package com.sakuralite.mate8;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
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
    private EditText fontSize;
    private EditText textColor;
    private EditText bgColor;
    private EditText bgAlpha;
    private CheckBox noWrap;
    private CheckBox chineseOnly;
    private TextView preview;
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

        Button test = new Button(this);
        test.setText("测试后端服务");
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                savePrefs();
                testBackend();
            }
        });
        root.addView(test, full());

        root.addView(label("屏幕底部识别比例（0.35 - 1.0；未框选时使用）"));
        crop = new EditText(this);
        crop.setSingleLine(true);
        crop.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        crop.setText(prefs.getString("crop", "0.55"));
        root.addView(crop, full());

        TextView styleTitle = text("译文显示设置", 18, Color.BLACK);
        styleTitle.setPadding(0, dp(18), 0, dp(4));
        root.addView(styleTitle);

        root.addView(label("字体大小（sp，10 - 40）"));
        fontSize = new EditText(this);
        fontSize.setSingleLine(true);
        fontSize.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        fontSize.setText(prefs.getString("font_size", "16"));
        root.addView(fontSize, full());

        root.addView(label("字体颜色（#RRGGBB）"));
        textColor = new EditText(this);
        textColor.setSingleLine(true);
        textColor.setText(prefs.getString("text_color", "#FFFFFF"));
        root.addView(textColor, full());

        root.addView(label("背景颜色（#RRGGBB）"));
        bgColor = new EditText(this);
        bgColor.setSingleLine(true);
        bgColor.setText(prefs.getString("bg_color", "#222222"));
        root.addView(bgColor, full());

        root.addView(label("背景不透明度（0 - 100）"));
        bgAlpha = new EditText(this);
        bgAlpha.setSingleLine(true);
        bgAlpha.setInputType(InputType.TYPE_CLASS_NUMBER);
        bgAlpha.setText(prefs.getString("bg_alpha", "90"));
        root.addView(bgAlpha, full());

        noWrap = new CheckBox(this);
        noWrap.setText("内容单行显示，不换行");
        noWrap.setChecked(prefs.getBoolean("no_wrap", false));
        root.addView(noWrap, full());

        chineseOnly = new CheckBox(this);
        chineseOnly.setText("仅保留中文、数字和常用标点（移除英文/日文等）");
        chineseOnly.setChecked(prefs.getBoolean("chinese_only", false));
        root.addView(chineseOnly, full());

        preview = new TextView(this);
        preview.setText("译文样式预览：今天只有我们两个人呢……");
        preview.setPadding(dp(14), dp(10), dp(14), dp(10));
        preview.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams previewParams = full();
        previewParams.setMargins(0, dp(8), 0, dp(8));
        root.addView(preview, previewParams);

        Button previewButton = new Button(this);
        previewButton.setText("预览显示样式");
        previewButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                savePrefs();
                applyPreview();
            }
        });
        root.addView(previewButton, full());

        Button save = new Button(this);
        save.setText("保存配置");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                savePrefs();
                applyPreview();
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
        applyPreview();
    }

    private void testBackend() {
        final String e = endpoint.getText().toString().trim();
        final String s = secret.getText().toString();
        setStatus("正在测试后端 /health…");

        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String response = ApiClient.testConnection(e, s);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            setStatus("后端连接正常");
                            Toast.makeText(MainActivity.this,
                                    "后端连接正常\n" + response,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (final Exception ex) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            setStatus("后端测试失败：" + safe(ex));
                            Toast.makeText(MainActivity.this,
                                    "测试失败：" + safe(ex),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "BridgeHealthTest").start();
    }

    private void savePrefs() {
        String e = endpoint.getText().toString().trim();
        if (e.isEmpty()) e = "http://192.168.1.50:8090/translate-image";
        float c = parseCrop(crop.getText().toString());
        float fs = parseFontSize(fontSize.getText().toString());
        String tc = normalizeColor(textColor.getText().toString(), "#FFFFFF");
        String bc = normalizeColor(bgColor.getText().toString(), "#222222");
        int alpha = parseAlpha(bgAlpha.getText().toString());

        endpoint.setText(e);
        crop.setText(String.valueOf(c));
        fontSize.setText(trimFloat(fs));
        textColor.setText(tc);
        bgColor.setText(bc);
        bgAlpha.setText(String.valueOf(alpha));

        prefs.edit()
                .putString("endpoint", e)
                .putString("secret", secret.getText().toString())
                .putString("crop", String.valueOf(c))
                .putString("font_size", trimFloat(fs))
                .putString("text_color", tc)
                .putString("bg_color", bc)
                .putString("bg_alpha", String.valueOf(alpha))
                .putBoolean("no_wrap", noWrap.isChecked())
                .putBoolean("chinese_only", chineseOnly.isChecked())
                .apply();
    }

    private void applyPreview() {
        if (preview == null) return;
        float fs = parseFontSize(fontSize.getText().toString());
        int fg = parseAndroidColor(normalizeColor(textColor.getText().toString(), "#FFFFFF"), Color.WHITE);
        int bg = parseAndroidColor(normalizeColor(bgColor.getText().toString(), "#222222"), 0xFF222222);
        int alpha = parseAlpha(bgAlpha.getText().toString());

        preview.setTextSize(fs);
        preview.setTextColor(fg);
        GradientDrawable d = new GradientDrawable();
        d.setColor(withAlpha(bg, alpha));
        d.setCornerRadius(dp(10));
        preview.setBackground(d);
        preview.setSingleLine(noWrap != null && noWrap.isChecked());
        preview.setHorizontallyScrolling(noWrap != null && noWrap.isChecked());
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

            setStatus("已启动；“框”选择OCR区域，“译”翻译；中文框可拖动");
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

    private float parseFontSize(String s) {
        try {
            float v = Float.parseFloat(s.trim());
            if (v < 10f) return 10f;
            if (v > 40f) return 40f;
            return v;
        } catch (Exception e) {
            return 16f;
        }
    }

    private int parseAlpha(String s) {
        try {
            int v = Integer.parseInt(s.trim());
            return Math.max(0, Math.min(100, v));
        } catch (Exception e) {
            return 90;
        }
    }

    private String normalizeColor(String value, String fallback) {
        String v = value == null ? "" : value.trim();
        if (!v.startsWith("#")) v = "#" + v;
        if (!v.matches("#[0-9a-fA-F]{6}")) return fallback;
        return v.toUpperCase();
    }

    private int parseAndroidColor(String value, int fallback) {
        try {
            return Color.parseColor(value);
        } catch (Exception e) {
            return fallback;
        }
    }

    private int withAlpha(int rgb, int percent) {
        int a = Math.round(255f * Math.max(0, Math.min(100, percent)) / 100f);
        return Color.argb(a, Color.red(rgb), Color.green(rgb), Color.blue(rgb));
    }

    private String trimFloat(float v) {
        if (Math.abs(v - Math.round(v)) < 0.001f) return String.valueOf(Math.round(v));
        return String.valueOf(v);
    }

    private String safe(Exception e) {
        String s = e.getMessage();
        return s == null ? e.getClass().getSimpleName() : s;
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
