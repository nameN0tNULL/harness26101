package com.jumpbeat.mate8.audio;

/**
 * Lightweight offline rope-impact detector for old Android devices.
 *
 * v0.4 strategy:
 * 1) three-second environmental calibration handled by AudioCounter;
 * 2) short-window acoustic features instead of a single amplitude threshold;
 * 3) 85 ms candidate clustering so rope + foot impact becomes one event;
 * 4) rhythm prediction once a stable cadence is established;
 * 5) very slow background adaptation while counting.
 */
public final class JumpDetector {
    private static final long CLUSTER_GAP_MS = 85L;
    private static final long MIN_EVENT_GAP_MS = 175L;
    private static final long MAX_CLUSTER_MS = 125L;

    private int sensitivity = 3;
    private boolean calibrating = false;

    private double noiseRms = 120.0;
    private double noiseDiffRms = 110.0;
    private double noiseHighRatio = 0.18;
    private double calibrationMinRms = Double.MAX_VALUE;
    private double calibrationMinDiff = Double.MAX_VALUE;
    private int calibrationFrames = 0;

    private long lastJumpMs = -10000L;
    private double periodMs = 0.0;
    private int rhythmSamples = 0;
    private double lastScore = 0.0;

    private long candidateStartMs = -1L;
    private long candidateLastMs = -1L;
    private long candidateBestMs = -1L;
    private double candidateBestScore = 0.0;
    private double candidateBestCrest = 0.0;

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
        calibrating = false;
        noiseRms = 120.0;
        noiseDiffRms = 110.0;
        noiseHighRatio = 0.18;
        calibrationMinRms = Double.MAX_VALUE;
        calibrationMinDiff = Double.MAX_VALUE;
        calibrationFrames = 0;
        lastJumpMs = -10000L;
        periodMs = 0.0;
        rhythmSamples = 0;
        lastScore = 0.0;
        clearCandidate();
    }

    public void beginCalibration() {
        reset();
        calibrating = true;
    }

    public void finishCalibration() {
        calibrating = false;
        noiseRms = clamp(noiseRms, 24.0, 9000.0);
        noiseDiffRms = clamp(noiseDiffRms, 20.0, 12000.0);
        noiseHighRatio = clamp(noiseHighRatio, 0.04, 0.75);
        clearCandidate();
    }

    public boolean isCalibrating() {
        return calibrating;
    }

    public boolean process(short[] samples, int length, long nowMs) {
        if (samples == null || length < 32) {
            return false;
        }

        Features f = analyze(samples, length);
        if (calibrating) {
            updateCalibration(f);
            lastScore = 0.0;
            clearCandidate();
            return false;
        }

        double quality = acousticQuality(f);
        lastScore = quality;
        boolean frameCandidate = isFrameCandidate(f, quality);

        if (frameCandidate) {
            if (candidateStartMs < 0L || nowMs - candidateLastMs > CLUSTER_GAP_MS) {
                boolean acceptedPrevious = finalizeCandidate();
                startCandidate(nowMs, quality, f.crest);
                return acceptedPrevious;
            }
            candidateLastMs = nowMs;
            if (quality > candidateBestScore) {
                candidateBestScore = quality;
                candidateBestMs = nowMs;
                candidateBestCrest = f.crest;
            }
            return false;
        }

        adaptNoise(f);
        if (candidateStartMs >= 0L && nowMs - candidateLastMs >= CLUSTER_GAP_MS) {
            return finalizeCandidate();
        }
        return false;
    }

    private Features analyze(short[] samples, int length) {
        double mean = 0.0;
        for (int i = 0; i < length; i++) {
            mean += samples[i];
        }
        mean /= length;

        double energy = 0.0;
        double diffEnergy = 0.0;
        double highEnergy = 0.0;
        double low = 0.0;
        int peak = 0;
        int zeroCross = 0;
        double previous = samples[0] - mean;

        // One-pole low-pass; residual is a cheap high-frequency energy proxy.
        // alpha~0.64 at 22.05 kHz keeps the detector light enough for Mate 8.
        final double alpha = 0.64;

        for (int i = 0; i < length; i++) {
            double x = samples[i] - mean;
            double ax = Math.abs(x);
            if (ax > peak) {
                peak = (int) ax;
            }
            energy += x * x;

            low = alpha * low + (1.0 - alpha) * x;
            double high = x - low;
            highEnergy += high * high;

            if (i > 0) {
                double d = x - previous;
                diffEnergy += d * d;
                if ((x >= 0.0 && previous < 0.0) || (x < 0.0 && previous >= 0.0)) {
                    zeroCross++;
                }
            }
            previous = x;
        }

        double rms = Math.sqrt(energy / Math.max(1, length));
        double diffRms = Math.sqrt(diffEnergy / Math.max(1, length - 1));
        double crest = peak / (rms + 1.0);
        double highRatio = highEnergy / (energy + 1.0);
        double zcr = zeroCross / (double) Math.max(1, length - 1);
        return new Features(rms, diffRms, peak, crest, highRatio, zcr);
    }

    private void updateCalibration(Features f) {
        calibrationFrames++;
        calibrationMinRms = Math.min(calibrationMinRms, f.rms);
        calibrationMinDiff = Math.min(calibrationMinDiff, f.diffRms);

        // Occasional cough, footstep or chair noise during calibration must not define the baseline.
        double rmsCap = Math.max(calibrationMinRms * 2.35, calibrationMinRms + 90.0);
        double diffCap = Math.max(calibrationMinDiff * 2.35, calibrationMinDiff + 100.0);
        double clippedRms = Math.min(f.rms, rmsCap);
        double clippedDiff = Math.min(f.diffRms, diffCap);

        if (calibrationFrames == 1) {
            noiseRms = Math.max(24.0, clippedRms);
            noiseDiffRms = Math.max(20.0, clippedDiff);
            noiseHighRatio = f.highRatio;
        } else {
            noiseRms = noiseRms * 0.93 + clippedRms * 0.07;
            noiseDiffRms = noiseDiffRms * 0.93 + clippedDiff * 0.07;
            noiseHighRatio = noiseHighRatio * 0.95 + f.highRatio * 0.05;
        }
    }

    private void adaptNoise(Features f) {
        // Only learn from frames reasonably close to the established room floor.
        if (f.rms < noiseRms * 2.1 + 80.0 && f.diffRms < noiseDiffRms * 2.2 + 100.0) {
            noiseRms = noiseRms * 0.996 + f.rms * 0.004;
            noiseDiffRms = noiseDiffRms * 0.996 + f.diffRms * 0.004;
            noiseHighRatio = noiseHighRatio * 0.998 + f.highRatio * 0.002;
        }
    }

    private double acousticQuality(Features f) {
        double ampRatio = f.rms / (noiseRms + 18.0);
        double diffRatio = f.diffRms / (noiseDiffRms + 18.0);

        double amp = scale01(ampRatio, 1.25, 4.3);
        double transientScore = scale01(diffRatio, 1.30, 5.0);
        double crestScore = scale01(f.crest, 1.55, 4.2);
        double highScore = scale01(f.highRatio, 0.10, 0.66);
        double zcrScore = scale01(f.zcr, 0.035, 0.42);

        return 0.17 * amp
                + 0.30 * transientScore
                + 0.23 * crestScore
                + 0.24 * highScore
                + 0.06 * zcrScore;
    }

    private boolean isFrameCandidate(Features f, double quality) {
        double level = sensitivity - 3.0;
        double ampGate = 2.12 - 0.16 * level;
        double diffGate = 2.18 - 0.18 * level;
        double highGate = 0.18 - 0.018 * level;
        double qualityGate = 0.57 - 0.045 * level;
        double peakGate = Math.max(800.0, noiseRms * (4.6 - 0.25 * level));

        double ampRatio = f.rms / (noiseRms + 18.0);
        double diffRatio = f.diffRms / (noiseDiffRms + 18.0);

        return f.peak >= peakGate
                && ampRatio >= ampGate
                && diffRatio >= diffGate
                && f.crest >= (1.78 - 0.05 * level)
                && f.highRatio >= highGate
                && quality >= qualityGate;
    }

    private void startCandidate(long nowMs, double quality, double crest) {
        candidateStartMs = nowMs;
        candidateLastMs = nowMs;
        candidateBestMs = nowMs;
        candidateBestScore = quality;
        candidateBestCrest = crest;
    }

    private boolean finalizeCandidate() {
        if (candidateStartMs < 0L) {
            return false;
        }
        long eventTime = candidateBestMs;
        long duration = Math.max(12L, candidateLastMs - candidateStartMs + 12L);
        double quality = candidateBestScore;
        double crest = candidateBestCrest;
        clearCandidate();

        double level = sensitivity - 3.0;
        double baseRequired = 0.57 - 0.045 * level;

        // Long sustained noises are more likely speech/music/appliance noise than rope taps.
        if (duration > MAX_CLUSTER_MS && quality < 0.92) {
            return false;
        }
        if (quality < baseRequired || crest < 1.65) {
            return false;
        }

        long interval = eventTime - lastJumpMs;
        if (lastJumpMs > 0L && interval < MIN_EVENT_GAP_MS) {
            return false;
        }

        if (lastJumpMs > 0L && periodMs > 0.0 && rhythmSamples >= 2) {
            int multiple = (int) Math.round(interval / periodMs);
            multiple = Math.max(1, Math.min(3, multiple));
            double expected = periodMs * multiple;
            double error = Math.abs(interval - expected) / Math.max(1.0, expected);

            // A loud extra knock halfway between two real jumps is the common false-positive case.
            if (interval < periodMs * 0.58 && quality < 0.94) {
                return false;
            }

            double rhythmBonus = 0.0;
            if (error <= 0.34) {
                rhythmBonus = 0.11 * (1.0 - error / 0.34);
            } else if (rhythmSamples >= 3 && quality < baseRequired + 0.19) {
                return false;
            }

            if (quality < baseRequired - rhythmBonus) {
                return false;
            }
        }

        // Accepted: update cadence. If one or two impacts were missed, divide the long gap.
        if (lastJumpMs > 0L) {
            interval = eventTime - lastJumpMs;
            if (interval >= 220L && interval <= 2600L) {
                double candidatePeriod = interval;
                if (periodMs > 0.0) {
                    int multiple = (int) Math.round(interval / periodMs);
                    multiple = Math.max(1, Math.min(3, multiple));
                    candidatePeriod = interval / (double) multiple;
                }
                if (candidatePeriod >= 220.0 && candidatePeriod <= 1250.0) {
                    if (periodMs <= 0.0) {
                        periodMs = candidatePeriod;
                    } else {
                        periodMs = periodMs * 0.72 + candidatePeriod * 0.28;
                    }
                    rhythmSamples = Math.min(20, rhythmSamples + 1);
                }
            } else if (interval > 2600L) {
                periodMs = 0.0;
                rhythmSamples = 0;
            }
        }

        lastJumpMs = eventTime;
        return true;
    }

    private void clearCandidate() {
        candidateStartMs = -1L;
        candidateLastMs = -1L;
        candidateBestMs = -1L;
        candidateBestScore = 0.0;
        candidateBestCrest = 0.0;
    }

    private double scale01(double value, double low, double high) {
        if (value <= low) {
            return 0.0;
        }
        if (value >= high) {
            return 1.0;
        }
        return (value - low) / (high - low);
    }

    private double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }

    private static final class Features {
        final double rms;
        final double diffRms;
        final int peak;
        final double crest;
        final double highRatio;
        final double zcr;

        Features(double rms, double diffRms, int peak,
                 double crest, double highRatio, double zcr) {
            this.rms = rms;
            this.diffRms = diffRms;
            this.peak = peak;
            this.crest = crest;
            this.highRatio = highRatio;
            this.zcr = zcr;
        }
    }
}
