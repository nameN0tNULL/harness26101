package com.sakuralite.mate8;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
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
    private TextView button;
    private TextView resultView;
    private WindowManager.LayoutParams buttonParams;
    private WindowManager.LayoutParams resultParams;

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;

    private HandlerThread captureThread;
    private Handler capture;
    private Handler main;
    private ExecutorService network;

    private String endpoint;
    private String secret;
    private float cropRatio = 0.55f;
    private volatile boolean busy;

    @Override
    public void onCreate() {
        super.onCreate();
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
        cropRatio = intent.getFloatExtra("crop", 0.55f);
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
        createCaptureSurface();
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
        if (wm == null || button != null) return;

        button = new TextView(this);
        button.setText("译");
        button.setTextColor(Color.WHITE);
        button.setTextSize(18f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setBackground(roundRect(0xDD222222, dp(20)));

        buttonParams = new WindowManager.LayoutParams(
                dp(54), dp(54),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        buttonParams.gravity = Gravity.TOP | Gravity.END;
        buttonParams.x = dp(12);
        buttonParams.y = dp(220);

        resultView = new TextView(this);
        resultView.setTextColor(Color.WHITE);
        resultView.setTextSize(16f);
        resultView.setPadding(dp(14), dp(10), dp(14), dp(10));
        resultView.setBackground(roundRect(0xE6222222, dp(10)));
        resultView.setVisibility(View.GONE);

        resultParams = new WindowManager.LayoutParams(
                Math.min(dp(380), getResources().getDisplayMetrics().widthPixels - dp(24)),
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        resultParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        resultParams.y = dp(70);

        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestCapture();
            }
        });

        try {
            wm.addView(button, buttonParams);
            wm.addView(resultView, resultParams);
        } catch (Exception e) {
            toast("无法创建悬浮窗：" + safe(e));
            stopSelf();
        }
    }

    private GradientDrawable roundRect(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private void createCaptureSurface() {
        if (projection == null || wm == null) return;

        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        int width = dm.widthPixels;
        int height = dm.heightPixels;

        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3);
        display = projection.createVirtualDisplay(
                "SakuraMate8Lite",
                width,
                height,
                dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(),
                null,
                capture);
    }

    private void requestCapture() {
        if (busy || reader == null) return;
        busy = true;
        button.setVisibility(View.INVISIBLE);
        resultView.setVisibility(View.GONE);

        capture.postDelayed(new Runnable() {
            @Override public void run() {
                discardFrame();
            }
        }, 100);

        capture.postDelayed(new Runnable() {
            @Override public void run() {
                captureFrame(0);
            }
        }, 250);
    }

    private void discardFrame() {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
        } catch (Exception ignored) {
        } finally {
            if (image != null) image.close();
        }
    }

    private void captureFrame(final int attempt) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) {
                if (attempt < 15) {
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
                    button.setVisibility(View.VISIBLE);
                    button.setText("…");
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

        int y = Math.max(0, Math.min(height - 1,
                Math.round(height * (1.0f - cropRatio))));
        Bitmap cropped = Bitmap.createBitmap(padded, 0, y, width, height - y);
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
        if (button != null) {
            button.setVisibility(View.VISIBLE);
            button.setText("译");
        }
    }

    private void showResult(String text) {
        if (resultView == null) return;
        resultView.setText(text);
        resultView.setVisibility(View.VISIBLE);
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

        if (wm != null) {
            try { if (button != null) wm.removeView(button); } catch (Exception ignored) {}
            try { if (resultView != null) wm.removeView(resultView); } catch (Exception ignored) {}
        }

        if (display != null) {
            display.release();
            display = null;
        }
        if (reader != null) {
            reader.close();
            reader = null;
        }
        if (projection != null) {
            projection.stop();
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
