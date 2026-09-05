package com.jumpbeat.mate8.audio;

public final class JumpDetector {
    private static final long COOLDOWN_MS = 160L;

    private int sensitivity = 3;
    private double noiseFloor = 450.0;
    private long lastJumpMs = -10000L;
    private double lastScore = 0.0;

    public void setSensitivity(int value) {
        sensitivity = Math.max(1, Math.min(5, value));
    }

    public int getSensitivity() {
        return sensitivity;
    }

    public double getLastScore() {
        return lastScore;
    }

    public void reset() {
        noiseFloor = 450.0;
        lastJumpMs = -10000L;
        lastScore = 0.0;
    }

    public boolean process(short[] samples, int length, long nowMs) {
        if (samples == null || length < 8) {
            return false;
        }

        long diffSum = 0L;
        long amplitudeSum = 0L;
        int peakDiff = 0;
        int previous = samples[0];

        for (int i = 1; i < length; i++) {
            int current = samples[i];
            int diff = Math.abs(current - previous);
            if (diff > peakDiff) {
                peakDiff = diff;
            }
            diffSum += diff;
            amplitudeSum += Math.abs(current);
            previous = current;
        }

        double meanDiff = diffSum / (double) (length - 1);
        double meanAmplitude = amplitudeSum / (double) (length - 1);

        // Rope impact is usually a short, sharp transient. Peak first-difference
        // emphasizes that edge while meanDiff keeps us from reacting to one corrupt sample.
        double score = (peakDiff * 0.82) + (meanDiff * 0.18);
        lastScore = score;

        double factor = 5.15 - (0.55 * sensitivity); // level 1 = strict, level 5 = sensitive
        double threshold = Math.max(1800.0, noiseFloor * factor);
        boolean enoughAmplitude = meanAmplitude > 180.0;
        boolean candidate = enoughAmplitude && score > threshold;

        if (!candidate || score < threshold * 0.75) {
            noiseFloor = (noiseFloor * 0.965) + (score * 0.035);
            noiseFloor = Math.max(220.0, Math.min(12000.0, noiseFloor));
        }

        if (candidate && nowMs - lastJumpMs >= COOLDOWN_MS) {
            lastJumpMs = nowMs;
            return true;
        }
        return false;
    }
}
