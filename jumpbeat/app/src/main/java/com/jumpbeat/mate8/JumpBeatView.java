package com.jumpbeat.mate8;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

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

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler();
    private final Control control;

    private int count = 0;
    private int sensitivity = 3;
    private boolean listening = false;
    private long accumulatedMs = 0L;
    private long activeStartMs = 0L;
    private float jumpT = 1f;
    private ValueAnimator animator;
    private String encouragement = "准备好，开始你的节奏";
    private long encouragementUntilMs = 0L;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (listening) {
                invalidate();
                handler.postDelayed(this, 250L);
            }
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
    }

    public boolean isListening() {
        return listening;
    }

    public int getCountForTest() {
        return count;
    }

    public void setSensitivity(int level) {
        sensitivity = Math.max(1, Math.min(5, level));
        invalidate();
    }

    public void setListening(boolean value) {
        if (listening == value) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (value) {
            activeStartMs = now;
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
            handler.removeCallbacks(ticker);
            invalidate();
        }
        updateAccessibilityDescription();
    }

    public void registerJump() {
        count += 1;
        updateEncouragement();
        updateAccessibilityDescription();
        animateJump();
        invalidate();
    }

    public void resetSession() {
        if (listening) {
            return;
        }
        count = 0;
        accumulatedMs = 0L;
        activeStartMs = 0L;
        jumpT = 1f;
        encouragement = "准备好，开始你的节奏";
        encouragementUntilMs = 0L;
        updateAccessibilityDescription();
        invalidate();
    }

    private void updateAccessibilityDescription() {
        setContentDescription("跃动跳绳计数器，计数 " + count + " 次，"
                + (listening ? "正在计数" : "已停止"));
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

    private void animateJump() {
        if (animator != null) {
            animator.cancel();
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(280L);
        animator.setInterpolator(new AccelerateDecelerateInterpolator());
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                jumpT = (Float) animation.getAnimatedValue();
                invalidate();
            }
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(ticker);
        if (animator != null) {
            animator.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final float w = getWidth();
        final float h = getHeight();
        canvas.drawColor(BG);

        float pulse = (float) Math.sin(Math.PI * Math.min(1f, jumpT));
        float countScale = 1f + (0.12f * pulse);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MUTED);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(h * 0.021f);
        canvas.drawText(listening ? "正在听绳声 · 离线计数" : "跃动跳绳 · 麦克风计数", w * 0.5f, h * 0.062f, paint);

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

        drawMessage(canvas, w, h);
        drawPerson(canvas, w, h, pulse);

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

    private void drawMessage(Canvas canvas, float w, float h) {
        long now = SystemClock.elapsedRealtime();
        if (listening && now <= encouragementUntilMs) {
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

    private void drawPerson(Canvas canvas, float w, float h, float pulse) {
        float centerX = w * 0.5f;
        float groundY = h * 0.615f;
        float lift = h * 0.060f * pulse;
        float hipY = groundY - h * 0.105f - lift;
        float shoulderY = hipY - h * 0.105f;
        float headY = shoulderY - h * 0.055f;
        float headR = Math.min(w, h) * 0.025f;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(25, 31, 39));
        float shadowW = w * (0.16f - 0.05f * pulse);
        canvas.drawOval(new RectF(centerX - shadowW, groundY + h * 0.012f,
                centerX + shadowW, groundY + h * 0.025f), paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(3f, w * 0.008f));
        paint.setColor(ACCENT);
        RectF rope = new RectF(centerX - w * 0.22f, shoulderY - h * 0.035f,
                centerX + w * 0.22f, groundY + h * 0.035f);
        float ropeStart = -160f + (250f * jumpT);
        canvas.drawArc(rope, ropeStart, 205f, false, paint);

        paint.setColor(FG);
        paint.setStrokeWidth(Math.max(5f, w * 0.011f));
        canvas.drawCircle(centerX, headY, headR, paint);
        canvas.drawLine(centerX, shoulderY, centerX, hipY, paint);

        float handY = shoulderY + h * 0.060f;
        float handDx = w * 0.115f;
        float elbowDx = w * 0.060f;
        canvas.drawLine(centerX, shoulderY + h * 0.012f, centerX - elbowDx, shoulderY + h * 0.045f, paint);
        canvas.drawLine(centerX - elbowDx, shoulderY + h * 0.045f, centerX - handDx, handY, paint);
        canvas.drawLine(centerX, shoulderY + h * 0.012f, centerX + elbowDx, shoulderY + h * 0.045f, paint);
        canvas.drawLine(centerX + elbowDx, shoulderY + h * 0.045f, centerX + handDx, handY, paint);

        float footY = groundY - lift;
        float kneeY = hipY + h * 0.072f;
        float kneeDx = w * (0.038f + 0.020f * pulse);
        float footDx = w * 0.070f;
        canvas.drawLine(centerX, hipY, centerX - kneeDx, kneeY, paint);
        canvas.drawLine(centerX - kneeDx, kneeY, centerX - footDx, footY, paint);
        canvas.drawLine(centerX, hipY, centerX + kneeDx, kneeY, paint);
        canvas.drawLine(centerX + kneeDx, kneeY, centerX + footDx, footY, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ACCENT);
        canvas.drawCircle(centerX - handDx, handY, w * 0.010f, paint);
        canvas.drawCircle(centerX + handDx, handY, w * 0.010f, paint);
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
        paint.setColor(listening ? Color.rgb(47, 55, 65) : ACCENT);
        canvas.drawRoundRect(button, h * 0.045f, h * 0.045f, paint);

        paint.setTextSize(h * 0.026f);
        paint.setFakeBoldText(true);
        paint.setColor(listening ? FG : BG);
        canvas.drawText(listening ? "结束本组" : (count > 0 ? "继续跳" : "开始跳绳"), w * 0.5f, h * 0.902f, paint);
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

        if (!listening && count > 0 && y < h * 0.29f) {
            resetSession();
            return true;
        }

        if (y >= h * 0.73f && y <= h * 0.82f) {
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
            if (listening) {
                control.onStopRequested();
            } else {
                control.onStartRequested();
            }
            return true;
        }
        return true;
    }
}
