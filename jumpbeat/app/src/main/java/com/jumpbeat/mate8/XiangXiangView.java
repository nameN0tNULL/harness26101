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

/**
 * 香香跳绳 v0.4 主界面。
 *
 * 人物、手腕与绳子共用一个跳绳周期：
 * phase=0   绳子从脚下通过，人物在空中；
 * phase=.5  绳子越过头顶，人物落地并轻微屈膝；
 * phase=1   下一次脚下通过。
 *
 * 绳子最高点和最低点都由当前头/脚坐标动态计算，避免穿头或绊脚。
 */
public final class XiangXiangView extends View {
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
    private long lastJumpMs = 0L;
    private float ropeCycleMs = 500f;

    private String encouragement = "准备好，开始你的节奏";
    private long encouragementUntilMs = 0L;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (listening) {
                invalidate();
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

    public XiangXiangView(Context context, Control control) {
        super(context);
        this.control = control;
        setBackgroundColor(BG);
        setKeepScreenOn(true);
        setFocusable(true);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        updateAccessibilityDescription();
    }

    public boolean isListening() {
        return listening;
    }

    public boolean isCountingDown() {
        return countingDown;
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
        encouragement = "正在校准环境声音";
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
            showEncouragement("校准完成，开跳！", 2400L);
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
            if (interval >= 220L && interval <= 1250L) {
                ropeCycleMs = ropeCycleMs * 0.64f + interval * 0.36f;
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
            state = "正在倒计时并校准环境声音";
        } else if (listening) {
            state = "正在计数";
        } else {
            state = "已停止";
        }
        setContentDescription("香香跳绳计数器，计数 " + count + " 次，" + state);
    }

    private void updateEncouragement() {
        if (count == 1) {
            showEncouragement("很好，第一下稳稳的！", 1800L);
        } else if (count == 10) {
            showEncouragement("节奏起来了，继续！", 2100L);
        } else if (count % 100 == 0) {
            showEncouragement("漂亮！已经 " + count + " 个", 2500L);
        } else if (count % 50 == 0) {
            showEncouragement("很稳，再接 50 个！", 2200L);
        } else if (count % 20 == 0) {
            String[] messages = {
                    "稳住呼吸，继续保持",
                    "动作轻一点，更省力",
                    "这个节奏很好",
                    "很顺！保持脚下轻快"
            };
            showEncouragement(messages[(count / 20) % messages.length], 2000L);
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
        float w = getWidth();
        float h = getHeight();
        canvas.drawColor(BG);

        float numberPulse = 0f;
        if (lastJumpMs > 0L) {
            long age = SystemClock.elapsedRealtime() - lastJumpMs;
            if (age >= 0L && age < 240L) {
                numberPulse = (float) Math.sin(Math.PI * age / 240f);
            }
        }

        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MUTED);
        paint.setTextSize(h * 0.021f);
        canvas.drawText(countingDown
                        ? "环境校准中 · 请先保持安静"
                        : (listening ? "正在识别绳声 · 智能抗杂音" : "香香跳绳 · 离线麦克风计数"),
                w * 0.5f, h * 0.062f, paint);

        if (countingDown) {
            drawCountdown(canvas, w, h);
        } else {
            canvas.save();
            float scale = 1f + 0.11f * numberPulse;
            canvas.scale(scale, scale, w * 0.5f, h * 0.18f);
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
        drawHumanAndRope(canvas, w, h);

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
        float cx = w * 0.5f;
        float cy = h * 0.172f;
        float r = Math.min(w * 0.145f, h * 0.078f);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(6f, w * 0.012f));
        paint.setColor(ACCENT_SOFT);
        canvas.drawCircle(cx, cy, r, paint);
        paint.setColor(ACCENT);
        canvas.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r),
                -90f, 360f * progress, false, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(FG);
        paint.setFakeBoldText(true);
        paint.setTextSize(h * 0.078f);
        canvas.drawText(String.valueOf(remaining), cx, cy + h * 0.027f, paint);
        paint.setFakeBoldText(false);
    }

    private void drawMessage(Canvas canvas, float w, float h) {
        long now = SystemClock.elapsedRealtime();
        if (countingDown) {
            paint.setColor(MUTED);
            paint.setTextSize(h * 0.017f);
            canvas.drawText("正在学习房间底噪 · 3 秒后自动开始", w * 0.5f, h * 0.294f, paint);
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
            canvas.drawText("手机放身前约 1 米 · 倒数时先保持安静", w * 0.5f, h * 0.294f, paint);
        } else if (!listening) {
            paint.setColor(MUTED);
            paint.setTextSize(h * 0.017f);
            canvas.drawText("点上方数字可清零，再来一组", w * 0.5f, h * 0.294f, paint);
        }
    }

    private void drawHumanAndRope(Canvas canvas, float w, float h) {
        final float centerX = w * 0.5f;
        final float groundY = h * 0.642f;
        final long now = SystemClock.elapsedRealtime();

        float phase = 0.5f;
        boolean active = false;
        if (listening && lastJumpMs > 0L) {
            float age = (now - lastJumpMs) / Math.max(280f, ropeCycleMs);
            if (age <= 1.0f) {
                phase = Math.max(0f, age);
                active = true;
            } else if (age < 1.22f) {
                phase = 0.5f + 0.5f * (1f - ((age - 1f) / 0.22f));
                active = true;
            }
        }

        float theta = (float) (Math.PI * 2.0 * phase);
        float c = (float) Math.cos(theta);
        float s = (float) Math.sin(theta);

        // 绳子在脚下时 c=1；在头顶时 c=-1。
        float airRaw = active ? clamp01((c + 0.12f) / 1.12f) : 0f;
        float air = smoothStep(airRaw);
        float overhead = active ? clamp01((-c + 0.18f) / 1.18f) : 0f;
        float crouch = smoothStep(overhead) * h * 0.010f;
        float lift = air * h * 0.047f;
        float bodyShiftY = -lift + crouch;

        // 地面影子随腾空收缩。
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(25, 31, 39));
        float shadowW = w * (0.145f - 0.060f * air);
        canvas.drawOval(new RectF(centerX - shadowW, groundY + h * 0.008f,
                centerX + shadowW, groundY + h * 0.019f), paint);

        final float headR = h * 0.0255f;
        final float headCenterYLocal = groundY - h * 0.247f;
        final float torsoTopLocal = groundY - h * 0.218f;
        final float hipYLocal = groundY - h * 0.112f;
        final float shoulderYLocal = torsoTopLocal + h * 0.025f;

        // 手腕小圆周：手真的在“甩”绳，而不是固定在两侧。
        final float wristSwingY = h * 0.011f * c;
        final float wristSwingX = w * 0.010f * s;
        final float handYLocal = shoulderYLocal + h * 0.078f + wristSwingY;
        final float handDx = w * 0.142f + wristSwingX;
        final float leftHandX = centerX - handDx;
        final float rightHandX = centerX + handDx;
        final float handWorldY = handYLocal + bodyShiftY;

        final float headTopWorld = headCenterYLocal + bodyShiftY - headR;
        final float footWorldY = groundY + bodyShiftY;

        // 几何安全线：最高点永远高于头顶，最低点永远低于当前脚底。
        final float ropeTopY = headTopWorld - h * 0.038f;
        final float ropeBottomY = footWorldY + h * 0.020f;
        final float ropeVertical = (c + 1f) * 0.5f;
        final float ropeMidY = ropeTopY + (ropeBottomY - ropeTopY) * ropeVertical;
        final float edgeOn = Math.abs(s);
        final boolean behind = s < 0f;

        if (behind) {
            drawRope(canvas, leftHandX, handWorldY, rightHandX, handWorldY,
                    centerX, ropeMidY, edgeOn, w, h, 145);
        }

        canvas.save();
        canvas.translate(0f, bodyShiftY);

        // 头和颈连接，仍保持中性抽象风格，但比例更接近人体。
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(FG);
        canvas.drawCircle(centerX, headCenterYLocal, headR, paint);
        canvas.drawRoundRect(new RectF(centerX - w * 0.018f,
                        headCenterYLocal + headR * 0.70f,
                        centerX + w * 0.018f,
                        torsoTopLocal + h * 0.018f),
                w * 0.010f, w * 0.010f, paint);

        // 略收腰的躯干，比矩形块更像人体，但没有性别化特征。
        Path torso = new Path();
        torso.moveTo(centerX - w * 0.052f, torsoTopLocal);
        torso.quadTo(centerX - w * 0.045f, groundY - h * 0.164f,
                centerX - w * 0.038f, hipYLocal);
        torso.lineTo(centerX + w * 0.038f, hipYLocal);
        torso.quadTo(centerX + w * 0.045f, groundY - h * 0.164f,
                centerX + w * 0.052f, torsoTopLocal);
        torso.close();
        canvas.drawPath(torso, paint);

        // 肘部随手腕轻微摆动，形成真实的甩绳链条。
        float elbowY = shoulderYLocal + h * 0.043f + wristSwingY * 0.28f;
        float elbowDx = w * 0.083f + wristSwingX * 0.35f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(8f, w * 0.026f));
        paint.setColor(FG);
        canvas.drawLine(centerX - w * 0.044f, shoulderYLocal,
                centerX - elbowDx, elbowY, paint);
        canvas.drawLine(centerX - elbowDx, elbowY,
                leftHandX, handYLocal, paint);
        canvas.drawLine(centerX + w * 0.044f, shoulderYLocal,
                centerX + elbowDx, elbowY, paint);
        canvas.drawLine(centerX + elbowDx, elbowY,
                rightHandX, handYLocal, paint);

        // 落地时屈膝，腾空时膝盖仍保留小幅弯曲，避免“木棍腿”。
        float bend = clamp01(0.18f + 0.68f * overhead + 0.20f * air);
        float kneeY = groundY - h * (0.057f + 0.012f * bend);
        float kneeDx = w * (0.031f + 0.023f * bend);
        float footDx = w * (0.041f - 0.008f * air);
        paint.setStrokeWidth(Math.max(9f, w * 0.031f));
        canvas.drawLine(centerX - w * 0.025f, hipYLocal,
                centerX - kneeDx, kneeY, paint);
        canvas.drawLine(centerX - kneeDx, kneeY,
                centerX - footDx, groundY, paint);
        canvas.drawLine(centerX + w * 0.025f, hipYLocal,
                centerX + kneeDx, kneeY, paint);
        canvas.drawLine(centerX + kneeDx, kneeY,
                centerX + footDx, groundY, paint);

        // 脚尖小短线，让起跳与落地更像真实脚部姿态。
        paint.setStrokeWidth(Math.max(5f, w * 0.016f));
        float toeY = groundY + h * 0.002f;
        canvas.drawLine(centerX - footDx, groundY,
                centerX - footDx - w * 0.018f, toeY, paint);
        canvas.drawLine(centerX + footDx, groundY,
                centerX + footDx + w * 0.018f, toeY, paint);

        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(leftHandX, handYLocal, w * 0.013f, paint);
        canvas.drawCircle(rightHandX, handYLocal, w * 0.013f, paint);
        canvas.restore();

        if (!behind) {
            drawRope(canvas, leftHandX, handWorldY, rightHandX, handWorldY,
                    centerX, ropeMidY, edgeOn, w, h, 220);
        }
    }

    private void drawRope(Canvas canvas,
                          float leftX, float leftY,
                          float rightX, float rightY,
                          float centerX, float middleY,
                          float edgeOn, float w, float h, int baseAlpha) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(3f, w * 0.007f));
        paint.setColor(ACCENT);
        paint.setAlpha((int) (baseAlpha * (1f - 0.34f * edgeOn)));

        float bulge = w * (0.205f - 0.052f * edgeOn);

        // 绳子接近侧面时，真实投影会变得很窄。此时画成左右两段侧弧，
        // 不让一条直线横穿人物头部/躯干。
        if (edgeOn > 0.84f) {
            Path left = new Path();
            left.moveTo(leftX, leftY);
            left.quadTo(leftX - bulge, (leftY + middleY) * 0.5f,
                    leftX - bulge * 0.60f, middleY);
            canvas.drawPath(left, paint);

            Path right = new Path();
            right.moveTo(rightX, rightY);
            right.quadTo(rightX + bulge, (rightY + middleY) * 0.5f,
                    rightX + bulge * 0.60f, middleY);
            canvas.drawPath(right, paint);
        } else {
            Path rope = new Path();
            rope.moveTo(leftX, leftY);
            rope.quadTo(leftX - bulge, (leftY + middleY) * 0.50f,
                    centerX, middleY);
            rope.quadTo(rightX + bulge, (rightY + middleY) * 0.50f,
                    rightX, rightY);
            canvas.drawPath(rope, paint);
        }

        paint.setAlpha(255);
    }

    private float smoothStep(float x) {
        x = clamp01(x);
        return x * x * (3f - 2f * x);
    }

    private float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private void drawSensitivity(Canvas canvas, float w, float h) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MUTED);
        paint.setTextSize(h * 0.017f);
        canvas.drawText("识别灵敏度", w * 0.5f, h * 0.778f, paint);

        paint.setColor(ACCENT_SOFT);
        canvas.drawRoundRect(new RectF(w * 0.23f, h * 0.745f, w * 0.31f, h * 0.795f),
                h * 0.02f, h * 0.02f, paint);
        canvas.drawRoundRect(new RectF(w * 0.69f, h * 0.745f, w * 0.77f, h * 0.795f),
                h * 0.02f, h * 0.02f, paint);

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
        String label = countingDown ? "校准中…" : (listening ? "结束本组" : (count > 0 ? "继续跳" : "开始跳绳"));
        canvas.drawText(label, w * 0.5f, h * 0.902f, paint);
        paint.setFakeBoldText(false);
    }

    private String formatElapsed(long ms) {
        long totalSeconds = Math.max(0L, ms / 1000L);
        return String.format(Locale.US, "%02d:%02d", totalSeconds / 60L, totalSeconds % 60L);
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
            if (countingDown || listening) {
                control.onStopRequested();
            } else {
                control.onStartRequested();
            }
            return true;
        }
        return true;
    }
}
