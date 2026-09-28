package com.sakuralite.mate8;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SakuraOverlayService extends Service {
    private static final int NOTIFY_ID = 808;
    private static final String CHANNEL_ID = "sakura_mate8_lite";

    private WindowManager wm;
    private TextView translateButton;
    private TextView selectButton;
    private TextView resultView;
    private WindowManager.LayoutParams translateParams;
    private WindowManager.LayoutParams selectParams;
    private WindowManager.LayoutParams resultParams;

    private SelectionOverlayView selectionView;
    private WindowManager.LayoutParams selectionParams;

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private int captureWidth;
    private int captureHeight;
    private int captureDensity;

    private HandlerThread captureThread;
    private Handler capture;
    private Handler main;
    private ExecutorService network;

    private String endpoint;
    private String secret;
    private float fallbackCropRatio = 0.55f;
    private volatile boolean busy;

    private SharedPreferences prefs;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("sakura_lite", MODE_PRIVATE);
        main = new Handler(Looper.getMainLooper());
        captureThread = new HandlerThread("SakuraCapture");
        captureThread.start();
        capture = new Handler(captureThread.getLooper());
        network = Executors.newSingleThreadExecutor();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFY_ID, notification());

        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        endpoint = intent.getStringExtra("endpoint");
        secret = intent.getStringExtra("secret");
        fallbackCropRatio = intent.getFloatExtra("crop", 0.55f);
        int resultCode = intent.getIntExtra("result_code", 0);
        Intent resultData = intent.getParcelableExtra("result_data");

        MediaProjectionManager m = (MediaProjectionManager)
                getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (m == null || resultData == null) {
            toast("无法初始化屏幕捕获");
            stopSelf();
            return START_NOT_STICKY;
        }

        projection = m.getMediaProjection(resultCode, resultData);
        if (projection == null) {
            toast("屏幕捕获授权无效");
            stopSelf();
            return START_NOT_STICKY;
        }

        createOverlays();
        ensureCaptureSurface(true);
        return START_STICKY;
    }

    private Notification notification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Sakura Mate8 Lite", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
            }
            return new Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("Sakura Mate8 Lite")
                    .setContentText("悬浮翻译运行中")
                    .setSmallIcon(android.R.drawable.ic_menu_camera)
                    .setOngoing(true)
                    .build();
        }

        return new Notification.Builder(this)
                .setContentTitle("Sakura Mate8 Lite")
                .setContentText("悬浮翻译运行中")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true)
                .build();
    }

    private int overlayType() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        }
        return WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void createOverlays() {
        if (wm == null || translateButton != null) return;

        translateButton = smallButton("译");
        selectButton = smallButton("框");

        translateParams = buttonParams(dp(12), dp(220));
        selectParams = buttonParams(dp(12), dp(282));

        resultView = new TextView(this);
        resultView.setPadding(dp(14), dp(10), dp(14), dp(10));
        resultView.setVisibility(View.GONE);
        applyTranslationStyle();

        resultParams = new WindowManager.LayoutParams(
                dp(360),
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        resultParams.gravity = Gravity.TOP | Gravity.START;

        translateButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestCapture();
            }
        });

        selectButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showSelectionOverlay();
            }
        });

        resultView.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private int startX;
            private int startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (resultParams == null || wm == null) return false;

                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = resultParams.x;
                        startY = resultParams.y;
                        moved = false;
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - downRawX);
                        int dy = Math.round(event.getRawY() - downRawY);
                        if (Math.abs(dx) > dp(3) || Math.abs(dy) > dp(3)) moved = true;
                        moveTranslationBox(startX + dx, startY + dy, false);
                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (moved) saveTranslationPosition();
                        return true;
                }
                return false;
            }
        });

        try {
            wm.addView(translateButton, translateParams);
            wm.addView(selectButton, selectParams);
            wm.addView(resultView, resultParams);
            applyTranslationPosition();
        } catch (Exception e) {
            toast("无法创建悬浮窗：" + safe(e));
            stopSelf();
        }
    }

    private TextView smallButton(String label) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setTextSize(18f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setBackground(roundRect(0xDD222222, dp(20)));
        return button;
    }

    private WindowManager.LayoutParams buttonParams(int x, int y) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                dp(54), dp(54),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.END;
        p.x = x;
        p.y = y;
        return p;
    }

    private DisplayMetrics currentMetrics() {
        DisplayMetrics dm = new DisplayMetrics();
        if (wm != null) wm.getDefaultDisplay().getRealMetrics(dm);
        return dm;
    }

    private boolean isLandscape(DisplayMetrics dm) {
        return dm.widthPixels >= dm.heightPixels;
    }

    private String orientationPrefix(DisplayMetrics dm) {
        return isLandscape(dm) ? "land_" : "port_";
    }

    private void showSelectionOverlay() {
        if (wm == null || selectionView != null || busy) return;

        ensureCaptureSurface(false);
        final DisplayMetrics dm = currentMetrics();
        final String key = orientationPrefix(dm);

        float left = prefs.getFloat(key + "crop_left", 0f) * dm.widthPixels;
        float top = prefs.getFloat(key + "crop_top", 1f - fallbackCropRatio) * dm.heightPixels;
        float right = prefs.getFloat(key + "crop_right", 1f) * dm.widthPixels;
        float bottom = prefs.getFloat(key + "crop_bottom", 1f) * dm.heightPixels;

        selectionView = new SelectionOverlayView(
                this,
                left, top, right, bottom,
                new SelectionOverlayView.Listener() {
                    @Override
                    public void onSelected(float l, float t, float r, float b) {
                        prefs.edit()
                                .putFloat(key + "crop_left", l)
                                .putFloat(key + "crop_top", t)
                                .putFloat(key + "crop_right", r)
                                .putFloat(key + "crop_bottom", b)
                                .apply();
                        hideSelectionOverlay();
                        toast((isLandscape(dm) ? "横屏" : "竖屏") + "识别区域已保存");
                    }

                    @Override
                    public void onCancelled() {
                        hideSelectionOverlay();
                    }
                });

        selectionParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        selectionParams.gravity = Gravity.TOP | Gravity.START;

        try {
            hideCaptureOverlays();
            wm.addView(selectionView, selectionParams);
        } catch (Exception e) {
            selectionView = null;
            restoreButtons();
            toast("无法进入框选模式：" + safe(e));
        }
    }

    private void hideSelectionOverlay() {
        if (selectionView != null && wm != null) {
            try { wm.removeView(selectionView); } catch (Exception ignored) {}
            selectionView = null;
        }
        restoreButtons();
    }

    private void restoreButtons() {
        if (translateButton != null) translateButton.setVisibility(View.VISIBLE);
        if (selectButton != null) selectButton.setVisibility(View.VISIBLE);
    }

    private void hideCaptureOverlays() {
        if (translateButton != null) translateButton.setVisibility(View.INVISIBLE);
        if (selectButton != null) selectButton.setVisibility(View.INVISIBLE);
        if (resultView != null) resultView.setVisibility(View.GONE);
    }

    private GradientDrawable roundRect(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private synchronized void ensureCaptureSurface(boolean force) {
        if (projection == null || wm == null) return;

        DisplayMetrics dm = currentMetrics();
        int width = dm.widthPixels;
        int height = dm.heightPixels;
        int density = dm.densityDpi;

        if (!force && reader != null && display != null
                && width == captureWidth && height == captureHeight
                && density == captureDensity) {
            applyTranslationPosition();
            return;
        }

        if (display != null) {
            try { display.release(); } catch (Exception ignored) {}
            display = null;
        }
        if (reader != null) {
            try { reader.close(); } catch (Exception ignored) {}
            reader = null;
        }

        captureWidth = width;
        captureHeight = height;
        captureDensity = density;

        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        display = projection.createVirtualDisplay(
                "SakuraMate8Lite",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(),
                null,
                capture);

        applyTranslationPosition();
    }

    private void requestCapture() {
        if (busy || selectionView != null) return;

        ensureCaptureSurface(false);
        if (reader == null) {
            showResult("截图失败：屏幕捕获未就绪");
            return;
        }

        busy = true;
        hideCaptureOverlays();

        capture.postDelayed(new Runnable() {
            @Override public void run() {
                discardFrame();
            }
        }, 120);

        capture.postDelayed(new Runnable() {
            @Override public void run() {
                captureFrame(0);
            }
        }, 300);
    }

    private void discardFrame() {
        Image image = null;
        try {
            if (reader != null) image = reader.acquireLatestImage();
        } catch (Exception ignored) {
        } finally {
            if (image != null) image.close();
        }
    }

    private void captureFrame(final int attempt) {
        Image image = null;
        try {
            if (reader == null) throw new Exception("截图设备未就绪");
            image = reader.acquireLatestImage();
            if (image == null) {
                if (attempt < 18) {
                    capture.postDelayed(new Runnable() {
                        @Override public void run() {
                            captureFrame(attempt + 1);
                        }
                    }, 70);
                    return;
                }
                throw new Exception("没有取得新画面");
            }

            final byte[] jpeg = toJpeg(image);
            main.post(new Runnable() {
                @Override public void run() {
                    restoreButtons();
                    translateButton.setText("…");
                }
            });

            network.execute(new Runnable() {
                @Override public void run() {
                    send(jpeg);
                }
            });
        } catch (final Exception e) {
            main.post(new Runnable() {
                @Override public void run() {
                    finishBusy();
                    showResult("截图失败：" + safe(e));
                }
            });
        } finally {
            if (image != null) image.close();
        }
    }

    private byte[] toJpeg(Image image) throws Exception {
        int width = image.getWidth();
        int height = image.getHeight();
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int rowPadding = rowStride - pixelStride * width;
        int paddedWidth = width + rowPadding / pixelStride;

        Bitmap padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888);
        padded.copyPixelsFromBuffer(buffer);

        DisplayMetrics dm = currentMetrics();
        String key = orientationPrefix(dm);

        float lf = prefs.getFloat(key + "crop_left", 0f);
        float tf = prefs.getFloat(key + "crop_top", 1f - fallbackCropRatio);
        float rf = prefs.getFloat(key + "crop_right", 1f);
        float bf = prefs.getFloat(key + "crop_bottom", 1f);

        int left = clamp(Math.round(lf * width), 0, width - 1);
        int top = clamp(Math.round(tf * height), 0, height - 1);
        int right = clamp(Math.round(rf * width), left + 1, width);
        int bottom = clamp(Math.round(bf * height), top + 1, height);

        Bitmap cropped = Bitmap.createBitmap(padded, left, top, right - left, bottom - top);
        padded.recycle();

        Bitmap output = cropped;
        if (cropped.getWidth() > 1600) {
            int h = Math.max(1, Math.round(cropped.getHeight() * (1600f / cropped.getWidth())));
            output = Bitmap.createScaledBitmap(cropped, 1600, h, true);
            if (output != cropped) cropped.recycle();
        }

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (!output.compress(Bitmap.CompressFormat.JPEG, 78, bytes)) {
            output.recycle();
            throw new Exception("JPEG 编码失败");
        }
        output.recycle();
        return bytes.toByteArray();
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void send(byte[] jpeg) {
        try {
            final String translated = ApiClient.translateImage(endpoint, secret, jpeg);
            main.post(new Runnable() {
                @Override public void run() {
                    finishBusy();
                    showResult(translated);
                }
            });
        } catch (final Exception e) {
            main.post(new Runnable() {
                @Override public void run() {
                    finishBusy();
                    showResult("翻译失败：" + safe(e));
                }
            });
        }
    }

    private void finishBusy() {
        busy = false;
        if (translateButton != null) {
            translateButton.setVisibility(View.VISIBLE);
            translateButton.setText("译");
        }
        if (selectButton != null) selectButton.setVisibility(View.VISIBLE);
    }

    private void showResult(String text) {
        if (resultView == null) return;
        applyTranslationStyle();
        applyTranslationPosition();
        resultView.setText(processTranslationText(text));
        resultView.setVisibility(View.VISIBLE);
    }

    private void applyTranslationStyle() {
        if (resultView == null) return;

        float size = prefFloat("font_size", 16f, 10f, 40f);
        int foreground = prefColor("text_color", "#FFFFFF", Color.WHITE);
        int background = prefColor("bg_color", "#222222", 0xFF222222);
        int alphaPercent = prefInt("bg_alpha", 90, 0, 100);
        boolean singleLine = prefs.getBoolean("no_wrap", false);

        resultView.setTextSize(size);
        resultView.setTextColor(foreground);
        resultView.setBackground(roundRect(withAlpha(background, alphaPercent), dp(10)));
        resultView.setSingleLine(singleLine);
        resultView.setHorizontallyScrolling(singleLine);
        if (!singleLine) resultView.setMaxLines(8);
    }

    private String processTranslationText(String text) {
        String value = text == null ? "" : text;

        if (prefs.getBoolean("chinese_only", false)) {
            value = keepChineseText(value);
        }

        if (prefs.getBoolean("no_wrap", false)) {
            value = value.replace('\r', ' ').replace('\n', ' ');
            value = value.replaceAll("\\s+", " ").trim();
        } else {
            value = value.trim();
        }

        if (value.isEmpty()) return "（过滤后无中文内容）";
        return value;
    }

    private String keepChineseText(String text) {
        StringBuilder out = new StringBuilder();
        boolean lastSpace = false;

        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);

            if (isHan(cp) || Character.isDigit(cp) || isCommonPunctuation(cp)) {
                out.appendCodePoint(cp);
                lastSpace = false;
            } else if (Character.isWhitespace(cp) && !lastSpace && out.length() > 0) {
                out.append(' ');
                lastSpace = true;
            }
        }
        return out.toString().trim();
    }

    private boolean isHan(int cp) {
        return (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0x4E00 && cp <= 0x9FFF)
                || (cp >= 0xF900 && cp <= 0xFAFF)
                || (cp >= 0x20000 && cp <= 0x2FA1F);
    }

    private boolean isCommonPunctuation(int cp) {
        final String marks = "，。！？；：、“”‘’（）《》〈〉【】〔〕…—～·,.!?;:()[]{}+-×÷%=％￥¥#@&/|~^_*";
        return marks.indexOf(cp) >= 0;
    }

    private float prefFloat(String key, float fallback, float min, float max) {
        try {
            float v = Float.parseFloat(prefs.getString(key, String.valueOf(fallback)));
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) {
            return fallback;
        }
    }

    private int prefInt(String key, int fallback, int min, int max) {
        try {
            int v = Integer.parseInt(prefs.getString(key, String.valueOf(fallback)));
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) {
            return fallback;
        }
    }

    private int prefColor(String key, String fallbackText, int fallbackColor) {
        try {
            return Color.parseColor(prefs.getString(key, fallbackText));
        } catch (Exception e) {
            return fallbackColor;
        }
    }

    private int withAlpha(int rgb, int percent) {
        int alpha = Math.round(255f * Math.max(0, Math.min(100, percent)) / 100f);
        return Color.argb(alpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb));
    }

    private void applyTranslationPosition() {
        if (wm == null || resultView == null || resultParams == null) return;

        DisplayMetrics dm = currentMetrics();
        String key = orientationPrefix(dm);

        int maxWidth = Math.max(dp(180), dm.widthPixels - dp(24));
        boolean singleLine = prefs.getBoolean("no_wrap", false);
        int desiredWidth = singleLine
                ? maxWidth
                : (isLandscape(dm) ? Math.min(dp(520), maxWidth) : Math.min(dp(360), maxWidth));
        resultParams.width = desiredWidth;

        float defaultX = 0.04f;
        float defaultY = isLandscape(dm) ? 0.08f : 0.62f;
        float fx = prefs.getFloat(key + "trans_x", defaultX);
        float fy = prefs.getFloat(key + "trans_y", defaultY);

        int x = Math.round(fx * dm.widthPixels);
        int y = Math.round(fy * dm.heightPixels);
        moveTranslationBox(x, y, false);
    }

    private void moveTranslationBox(int x, int y, boolean save) {
        if (wm == null || resultView == null || resultParams == null) return;

        DisplayMetrics dm = currentMetrics();
        int width = resultParams.width > 0 ? resultParams.width : dp(360);
        int estimatedHeight = resultView.getHeight() > 0 ? resultView.getHeight() : dp(90);

        int maxX = Math.max(0, dm.widthPixels - width);
        int maxY = Math.max(0, dm.heightPixels - Math.min(estimatedHeight, dm.heightPixels / 2));

        resultParams.x = clamp(x, 0, maxX);
        resultParams.y = clamp(y, 0, maxY);

        try {
            wm.updateViewLayout(resultView, resultParams);
        } catch (Exception ignored) {}

        if (save) saveTranslationPosition();
    }

    private void saveTranslationPosition() {
        if (resultParams == null) return;
        DisplayMetrics dm = currentMetrics();
        if (dm.widthPixels <= 0 || dm.heightPixels <= 0) return;

        String key = orientationPrefix(dm);
        float fx = Math.max(0f, Math.min(1f, resultParams.x / (float) dm.widthPixels));
        float fy = Math.max(0f, Math.min(1f, resultParams.y / (float) dm.heightPixels));

        prefs.edit()
                .putFloat(key + "trans_x", fx)
                .putFloat(key + "trans_y", fy)
                .apply();
    }

    private void toast(final String text) {
        main.post(new Runnable() {
            @Override public void run() {
                Toast.makeText(SakuraOverlayService.this, text, Toast.LENGTH_LONG).show();
            }
        });
    }

    private String safe(Exception e) {
        String s = e.getMessage();
        return s == null ? e.getClass().getSimpleName() : s;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        busy = false;

        hideSelectionOverlay();

        if (wm != null) {
            try { if (translateButton != null) wm.removeView(translateButton); } catch (Exception ignored) {}
            try { if (selectButton != null) wm.removeView(selectButton); } catch (Exception ignored) {}
            try { if (resultView != null) wm.removeView(resultView); } catch (Exception ignored) {}
        }

        if (display != null) {
            try { display.release(); } catch (Exception ignored) {}
            display = null;
        }
        if (reader != null) {
            try { reader.close(); } catch (Exception ignored) {}
            reader = null;
        }
        if (projection != null) {
            try { projection.stop(); } catch (Exception ignored) {}
            projection = null;
        }
        if (network != null) {
            network.shutdownNow();
            network = null;
        }
        if (captureThread != null) {
            captureThread.quitSafely();
            captureThread = null;
        }

        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
