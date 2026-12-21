package com.jumpbeat.mate8;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

public final class JumpBeatView extends View {
    public interface Control {
        void onStartRequested();
        void onStopRequested();
        void onSensitivityChanged(int level);
    }

    private static final int BG = Color.rgb(10, 14, 20);
    private static final int FG = Color.rgb(243, 247, 250);
    private static final int MUTED = Color.rgb(142, 154, 168);
    private static final int ACCENT = Color.rgb(83, 221, 185);
    private static final int ACCENT_SOFT = Color.rgb(37, 72, 69);
    private static final int CHEER_BG = Color.rgb(24, 49, 46);
    private static final long COUNTDOWN_MS = 3000L;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler();
    private final Control control;

    private int count = 0;
    private int sensitivity = 3;
    private boolean listening = false;
    private boolean countingDown = false;
    private long countdownStartedMs = 0L;
    private Runnable countdownComplete;
    private long accumulatedMs = 0L;
    private long activeStartMs = 0L;

    // 每次绳子击地事件都作为一个完整甩绳周期的同步点。
    // 周期长度会根据最近两次检测间隔自适应，使人物与真实跳绳节奏更接近。
    private long lastJumpMs = 0L;
    private float ropeCycleMs = 500f;

    private String encouragement = "准备好，开始你的节奏";
    private long encouragementUntilMs = 0L;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (listening) {
                invalidate();
                // Mate 8 上约 30fps，足够流畅，也比 60fps 更省电。
                handler.postDelayed(this, 32L);
            }
        }
    };

    private final Runnable countdownTicker = new Runnable() {
        @Override
        public void run() {
            if (!countingDown) {
                return;
            }
            long elapsed = SystemClock.elapsedRealtime() - countdownStartedMs;
            if (elapsed >= COUNTDOWN_MS) {
                countingDown = false;
                countdownStartedMs = 0L;
                Runnable complete = countdownComplete;
                countdownComplete = null;
                updateAccessibilityDescription();
                invalidate();
                if (complete != null) {
                    complete.run();
                }
                return;
            }
            updateAccessibilityDescription();
            invalidate();
            handler.postDelayed(this, 32L);
        }
    };

    public JumpBeatView(Context context, Control control) {
        super(context);
        this.control = control;
        setBackgroundColor(BG);
        setKeepScreenOn(true);
        setFocusable(true);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        updateAccessibilityDescription();
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    public boolean isListening() {
        return listening;
    }

    public boolean isCountingDown() {
        return countingDown;
    }

    public int getCountForTest() {
        return count;
    }

    public void setSensitivity(int level) {
        sensitivity = Math.max(1, Math.min(5, level));
        invalidate();
    }

    public void startCountdown(Runnable onComplete) {
        if (listening || countingDown) {
            return;
        }
        countingDown = true;
        countdownStartedMs = SystemClock.elapsedRealtime();
        countdownComplete = onComplete;
        encouragement = "准备开跳";
        encouragementUntilMs = 0L;
        handler.removeCallbacks(countdownTicker);
        handler.post(countdownTicker);
        updateAccessibilityDescription();
        invalidate();
    }

    public void cancelCountdown() {
        if (!countingDown) {
            return;
        }
        countingDown = false;
        countdownStartedMs = 0L;
        countdownComplete = null;
        handler.removeCallbacks(countdownTicker);
        updateAccessibilityDescription();
        invalidate();
    }

    public void setListening(boolean value) {
        if (listening == value) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (value) {
            cancelCountdown();
            activeStartMs = now;
            lastJumpMs = 0L;
            listening = true;
            showEncouragement("开跳！先找到自己的节奏", 2600L);
            handler.removeCallbacks(ticker);
            handler.post(ticker);
        } else {
            if (activeStartMs > 0L) {
                accumulatedMs += Math.max(0L, now - activeStartMs);
            }
            activeStartMs = 0L;
            listening = false;
            lastJumpMs = 0L;
            handler.removeCallbacks(ticker);
            invalidate();
        }
        updateAccessibilityDescription();
    }

    public void registerJump() {
        long now = SystemClock.elapsedRealtime();
        if (lastJumpMs > 0L) {
            long interval = now - lastJumpMs;
            // 50~250 次/分钟的大部分跳绳节奏都覆盖在这个范围内。
            if (interval >= 240L && interval <= 1200L) {
                ropeCycleMs = ropeCycleMs * 0.62f + interval * 0.38f;
            }
        }
        lastJumpMs = now;
        count += 1;
        updateEncouragement();
        updateAccessibilityDescription();
        invalidate();
    }

    public void resetSession() {
        if (listening || countingDown) {
            return;
        }
        count = 0;
        accumulatedMs = 0L;
        activeStartMs = 0L;
        lastJumpMs = 0L;
        ropeCycleMs = 500f;
        encouragement = "准备好，开始你的节奏";
        encouragementUntilMs = 0L;
        updateAccessibilityDescription();
        invalidate();
    }

    private void updateAccessibilityDescription() {
        String state;
        if (countingDown) {
            state = "正在倒计时";
        } else if (listening) {
            state = "正在计数";
        } else {
            state = "已停止";
        }
        setContentDescription("香香跳绳计数器，计数 " + count + " 次，" + state);
    }

    private void updateEncouragement() {
        if (count == 1) {
            showEncouragement("很好，开起来了！", 1800L);
            return;
        }
        if (count == 10) {
            showEncouragement("不错，身体热起来了", 2200L);
            return;
        }
        if (count % 100 == 0) {
            showEncouragement("漂亮！已经 " + count + " 个，继续保持", 2600L);
            return;
        }
        if (count % 50 == 0) {
            showEncouragement("很稳！再接 50 个", 2300L);
            return;
        }
        if (count % 20 == 0) {
            String[] messages = {
                    "节奏不错，继续！",
                    "稳住呼吸，你可以的",
                    "动作轻一点，更省力",
                    "很好，就按这个节奏"
            };
            int index = (count / 20) % messages.length;
            showEncouragement(messages[index], 2100L);
        }
    }

    private void showEncouragement(String text, long durationMs) {
        encouragement = text;
        encouragementUntilMs = SystemClock.elapsedRealtime() + durationMs;
    }

    private long elapsedMs() {
        if (listening && activeStartMs > 0L) {
            return accumulatedMs + (SystemClock.elapsedRealtime() - activeStartMs);
        }
        return accumulatedMs;
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(ticker);
        handler.removeCallbacks(countdownTicker);
        countdownComplete = null;
        countingDown = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final float w = getWidth();
        final float h = getHeight();
        canvas.drawColor(BG);

        float numberPulse = 0f;
        if (lastJumpMs > 0L) {
            long age = SystemClock.elapsedRealtime() - lastJumpMs;
            if (age >= 0L && age < 260L) {
                numberPulse = (float) Math.sin(Math.PI * age / 260f);
            }
        }
        float countScale = 1f + 0.12f * numberPulse;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MUTED);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(h * 0.021f);
        if (countingDown) {
            canvas.drawText("准备开跳 · 倒数结束自动计数", w * 0.5f, h * 0.062f, paint);
        } else {
            canvas.drawText(listening ? "正在听绳声 · 离线计数" : "香香跳绳 · 麦克风计数", w * 0.5f, h * 0.062f, paint);
        }

        if (countingDown) {
            drawCountdown(canvas, w, h);
        } else {
            canvas.save();
            canvas.scale(countScale, countScale, w * 0.5f, h * 0.18f);
            paint.setColor(FG);
            paint.setTextSize(h * 0.125f);
            paint.setFakeBoldText(true);
            canvas.drawText(String.valueOf(count), w * 0.5f, h * 0.205f, paint);
            paint.setFakeBoldText(false);
            canvas.restore();

            paint.setColor(MUTED);
            paint.setTextSize(h * 0.020f);
            canvas.drawText("次", w * 0.5f, h * 0.245f, paint);
        }

        drawMessage(canvas, w, h);
        drawPersonAndRope(canvas, w, h);

        long elapsed = elapsedMs();
        double seconds = elapsed / 1000.0;
        int rpm = seconds > 1.0 ? (int) Math.round((count * 60.0) / seconds) : 0;

        paint.setColor(FG);
        paint.setTextSize(h * 0.030f);
        canvas.drawText(formatElapsed(elapsed), w * 0.34f, h * 0.700f, paint);
        canvas.drawText(String.format(Locale.US, "%d / 分钟", rpm), w * 0.66f, h * 0.700f, paint);
        paint.setColor(MUTED);
        paint.setTextSize(h * 0.014f);
        canvas.drawText("时间", w * 0.34f, h * 0.728f, paint);
        canvas.drawText("平均频率", w * 0.66f, h * 0.728f, paint);

        drawSensitivity(canvas, w, h);
        drawButton(canvas, w, h);
    }

    private void drawCountdown(Canvas canvas, float w, float h) {
        long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - countdownStartedMs);
        float progress = Math.min(1f, elapsed / (float) COUNTDOWN_MS);
        int remaining = Math.max(1, 3 - (int) (elapsed / 1000L));
        float centerX = w * 0.5f;
        float centerY = h * 0.172f;
        float radius = Math.min(w * 0.145f, h * 0.078f);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(6f, w * 0.012f));
        paint.setColor(ACCENT_SOFT);
        canvas.drawCircle(centerX, centerY, radius, paint);

        paint.setColor(ACCENT);
        RectF ring = new RectF(centerX - radius, centerY - radius,
                centerX + radius, centerY + radius);
        canvas.drawArc(ring, -90f, 360f * progress, false, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(FG);
        paint.setFakeBoldText(true);
        paint.setTextSize(h * 0.078f);
        canvas.drawText(String.valueOf(remaining), centerX, centerY + h * 0.027f, paint);
        paint.setFakeBoldText(false);
    }

    private void drawMessage(Canvas canvas, float w, float h) {
        long now = SystemClock.elapsedRealtime();
        if (countingDown) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(MUTED);
            paint.setTextSize(h * 0.017f);
            canvas.drawText("站稳位置，倒数结束后开始", w * 0.5f, h * 0.294f, paint);
        } else if (listening && now <= encouragementUntilMs) {
            RectF bubble = new RectF(w * 0.17f, h * 0.262f, w * 0.83f, h * 0.315f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(CHEER_BG);
            canvas.drawRoundRect(bubble, h * 0.026f, h * 0.026f, paint);
            paint.setColor(ACCENT);
            paint.setTextSize(h * 0.018f);
            canvas.drawText(encouragement, w * 0.5f, h * 0.296f, paint);
        } else if (!listening && count == 0) {
            paint.setColor(MUTED);
            paint.setTextSize(h * 0.018f);
            canvas.drawText("手机放身前约 1 米，屏幕朝向自己", w * 0.5f, h * 0.294f, paint);
        } else if (!listening && count > 0) {
            paint.setColor(MUTED);
            paint.setTextSize(h * 0.017f);
            canvas.drawText("点上方数字可清零，再来一组", w * 0.5f, h * 0.294f, paint);
        }
    }

    private void drawPersonAndRope(Canvas canvas, float w, float h) {
        final float centerX = w * 0.5f;
        final float groundY = h * 0.642f;
        final long now = SystemClock.elapsedRealtime();

        float phase = 0.5f; // 静止时绳子在上方，人物站稳。
        float flight = 0f;
        boolean activeMotion = false;

        if (listening && lastJumpMs > 0L) {
            float normalized = (now - lastJumpMs) / Math.max(280f, ropeCycleMs);
            if (normalized <= 1f) {
                phase = Math.max(0f, normalized);
                // 击地瞬间（phase=0/1）人在空中；绳到头顶（phase=0.5）时落地蓄力。
                flight = 0.5f + 0.5f * (float) Math.cos(Math.PI * 2.0 * phase);
                activeMotion = true;
            } else if (normalized < 1.28f) {
                // 停跳时不会把小人冻在空中，而是短暂自然落地。
                phase = 1f;
                flight = 1f - (normalized - 1f) / 0.28f;
                activeMotion = true;
            }
        }

        flight = clamp01(flight);
        final float theta = (float) (Math.PI * 2.0 * phase);
        final float ropeCos = (float) Math.cos(theta);
        final float ropeSin = (float) Math.sin(theta);
        final float kneeFlex = activeMotion ? (1f - flight) : 0.12f;
        final float lift = activeMotion ? h * 0.038f * flight : 0f;
        final float crouch = activeMotion ? h * 0.010f * kneeFlex : 0f;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(25, 31, 39));
        float shadowW = w * (0.15f - 0.045f * flight);
        canvas.drawOval(new RectF(centerX - shadowW, groundY + h * 0.008f,
                centerX + shadowW, groundY + h * 0.020f), paint);

        canvas.save();
        canvas.translate(0f, -lift + crouch);

        final float headR = h * 0.027f;
        final float headCenterY = groundY - h * 0.252f;
        final float torsoTop = groundY - h * 0.226f;
        final float torsoBottom = groundY - h * 0.112f;
        final float torsoHalfW = w * 0.060f;
        final float shoulderY = torsoTop + h * 0.022f;

        // 手腕做小圆周，甩绳不再像两只手钉死在一个点上。
        final float baseHandY = shoulderY + h * 0.071f;
        final float handY = baseHandY + h * 0.010f * ropeCos;
        final float handDx = w * 0.145f + w * 0.009f * ropeSin;
        final float leftHandX = centerX - handDx;
        final float rightHandX = centerX + handDx;
        final float elbowDx = w * 0.086f + w * 0.006f * ropeSin;
        final float elbowY = shoulderY + h * 0.041f + (handY - baseHandY) * 0.28f;

        final float ropeTop = headCenterY - headR - h * 0.036f;
        final float ropeBottom = groundY + h * 0.025f;
        final float ropeAmount = (ropeCos + 1f) * 0.5f;
        final float ropeMidY = ropeTop + (ropeBottom - ropeTop) * ropeAmount;
        final float edgeOn = Math.abs(ropeSin);
        final int ropeAlpha = (int) (150f + 105f * (1f - edgeOn));
        final boolean ropeBehindBody = ropeCos < 0f || ropeSin < -0.18f;

        if (ropeBehindBody) {
            drawRope(canvas, leftHandX, handY, rightHandX, handY,
                    centerX, ropeMidY, edgeOn, ropeAlpha, w);
        }

        // 中性抽象小人：无发型、无服饰、无男女特征。
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(FG);
        paint.setAlpha(255);
        canvas.drawCircle(centerX, headCenterY, headR, paint);
        canvas.drawRoundRect(new RectF(centerX - w * 0.022f,
                headCenterY + headR * 0.72f,
                centerX + w * 0.022f,
                torsoTop + h * 0.018f),
                w * 0.012f, w * 0.012f, paint);
        canvas.drawRoundRect(new RectF(centerX - torsoHalfW, torsoTop,
                centerX + torsoHalfW, torsoBottom),
                w * 0.038f, w * 0.038f, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(FG);
        paint.setStrokeWidth(Math.max(9f, w * 0.030f));
        canvas.drawLine(centerX - torsoHalfW * 0.72f, shoulderY,
                centerX - elbowDx, elbowY, paint);
        canvas.drawLine(centerX - elbowDx, elbowY,
                leftHandX, handY, paint);
        canvas.drawLine(centerX + torsoHalfW * 0.72f, shoulderY,
                centerX + elbowDx, elbowY, paint);
        canvas.drawLine(centerX + elbowDx, elbowY,
                rightHandX, handY, paint);

        // 膝盖在绳子经过头顶、身体落地时稍微屈曲；过脚时伸展起跳。
        float legStartY = torsoBottom - h * 0.006f;
        float kneeY = groundY - h * (0.058f + 0.014f * kneeFlex);
        float kneeDx = w * (0.032f + 0.026f * kneeFlex);
        float footDx = w * (0.043f - 0.006f * flight);
        paint.setStrokeWidth(Math.max(10f, w * 0.034f));
        canvas.drawLine(centerX - w * 0.026f, legStartY,
                centerX - kneeDx, kneeY, paint);
        canvas.drawLine(centerX - kneeDx, kneeY,
                centerX - footDx, groundY, paint);
        canvas.drawLine(centerX + w * 0.026f, legStartY,
                centerX + kneeDx, kneeY, paint);
        canvas.drawLine(centerX + kneeDx, kneeY,
                centerX + footDx, groundY, paint);

        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(leftHandX, handY, w * 0.017f, paint);
        canvas.drawCircle(rightHandX, handY, w * 0.017f, paint);

        if (!ropeBehindBody) {
            drawRope(canvas, leftHandX, handY, rightHandX, handY,
                    centerX, ropeMidY, edgeOn, ropeAlpha, w);
        }

        canvas.restore();
    }

    private void drawRope(Canvas canvas,
                          float leftX, float leftY,
                          float rightX, float rightY,
                          float centerX, float middleY,
                          float edgeOn, int alpha, float w) {
        float bulge = w * (0.225f - 0.075f * edgeOn);
        Path ropePath = new Path();
        ropePath.moveTo(leftX, leftY);
        ropePath.cubicTo(centerX - bulge, middleY,
                centerX + bulge, middleY,
                rightX, rightY);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(3f, w * 0.008f));
        paint.setColor(ACCENT);
        paint.setAlpha(alpha);
        canvas.drawPath(ropePath, paint);
        paint.setAlpha(255);
    }

    private float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private void drawSensitivity(Canvas canvas, float w, float h) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MUTED);
        paint.setTextSize(h * 0.017f);
        canvas.drawText("灵敏度", w * 0.5f, h * 0.778f, paint);

        paint.setColor(ACCENT_SOFT);
        canvas.drawRoundRect(new RectF(w * 0.23f, h * 0.745f, w * 0.31f, h * 0.795f), h * 0.02f, h * 0.02f, paint);
        canvas.drawRoundRect(new RectF(w * 0.69f, h * 0.745f, w * 0.77f, h * 0.795f), h * 0.02f, h * 0.02f, paint);

        paint.setColor(FG);
        paint.setTextSize(h * 0.027f);
        canvas.drawText("−", w * 0.27f, h * 0.780f, paint);
        canvas.drawText("+", w * 0.73f, h * 0.780f, paint);
        paint.setColor(ACCENT);
        paint.setTextSize(h * 0.024f);
        canvas.drawText(String.valueOf(sensitivity), w * 0.5f, h * 0.815f, paint);
    }

    private void drawButton(Canvas canvas, float w, float h) {
        RectF button = new RectF(w * 0.17f, h * 0.845f, w * 0.83f, h * 0.935f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((listening || countingDown) ? Color.rgb(47, 55, 65) : ACCENT);
        canvas.drawRoundRect(button, h * 0.045f, h * 0.045f, paint);

        paint.setTextSize(h * 0.026f);
        paint.setFakeBoldText(true);
        paint.setColor((listening || countingDown) ? FG : BG);
        String label;
        if (countingDown) {
            label = "准备中…";
        } else if (listening) {
            label = "结束本组";
        } else {
            label = count > 0 ? "继续跳" : "开始跳绳";
        }
        canvas.drawText(label, w * 0.5f, h * 0.902f, paint);
        paint.setFakeBoldText(false);
    }

    private String formatElapsed(long ms) {
        long totalSeconds = Math.max(0L, ms / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_UP) {
            return true;
        }
        float x = event.getX();
        float y = event.getY();
        float w = getWidth();
        float h = getHeight();

        if (!listening && !countingDown && count > 0 && y < h * 0.29f) {
            resetSession();
            return true;
        }

        if (!countingDown && y >= h * 0.73f && y <= h * 0.82f) {
            if (x < w * 0.38f && sensitivity > 1) {
                setSensitivity(sensitivity - 1);
                control.onSensitivityChanged(sensitivity);
                return true;
            }
            if (x > w * 0.62f && sensitivity < 5) {
                setSensitivity(sensitivity + 1);
                control.onSensitivityChanged(sensitivity);
                return true;
            }
        }

        if (y >= h * 0.82f) {
            if (countingDown) {
                cancelCountdown();
            } else if (listening) {
                control.onStopRequested();
            } else {
                control.onStartRequested();
            }
            return true;
        }
        return true;
    }
}
