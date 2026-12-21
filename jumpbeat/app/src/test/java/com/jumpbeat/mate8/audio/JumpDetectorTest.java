package com.jumpbeat.mate8.audio;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JumpDetectorTest {
    private short[] quietNoise() {
        short[] data = new short[256];
        for (int i = 0; i < data.length; i++) {
            data[i] = (short) ((i % 2 == 0) ? 70 : -70);
        }
        return data;
    }

    private short[] ropeSnap() {
        short[] data = quietNoise();
        for (int i = 104; i < 124; i++) {
            data[i] = (short) ((i % 2 == 0) ? 9500 : -9500);
        }
        return data;
    }

    private short[] smoothThump() {
        short[] data = new short[256];
        for (int i = 0; i < data.length; i++) {
            data[i] = (short) (4200.0 * Math.sin(i * 0.020));
        }
        return data;
    }

    private short[] sustainedBuzz() {
        short[] data = new short[256];
        for (int i = 0; i < data.length; i++) {
            data[i] = (short) ((i % 2 == 0) ? 7200 : -7200);
        }
        return data;
    }

    private void calibrate(JumpDetector detector) {
        detector.beginCalibration();
        long t = 0L;
        for (int i = 0; i < 220; i++) {
            detector.process(quietNoise(), 256, t);
            t += 12L;
        }
        detector.finishCalibration();
    }

    private boolean emitRope(JumpDetector detector, long t) {
        assertFalse(detector.process(ropeSnap(), 256, t));
        return detector.process(quietNoise(), 256, t + 100L);
    }

    @Test
    public void calibrationNeverCountsBackground() {
        JumpDetector detector = new JumpDetector();
        detector.beginCalibration();
        for (int i = 0; i < 100; i++) {
            assertFalse(detector.process(quietNoise(), 256, i * 12L));
        }
        detector.finishCalibration();
        assertFalse(detector.process(quietNoise(), 256, 2000L));
    }

    @Test
    public void detectsSharpRopeLikeTransientAfterCalibration() {
        JumpDetector detector = new JumpDetector();
        calibrate(detector);
        assertTrue(emitRope(detector, 3000L));
    }

    @Test
    public void mergesCloseImpactsIntoOneCandidate() {
        JumpDetector detector = new JumpDetector();
        calibrate(detector);
        assertFalse(detector.process(ropeSnap(), 256, 3000L));
        assertFalse(detector.process(ropeSnap(), 256, 3050L));
        assertTrue(detector.process(quietNoise(), 256, 3150L));
        assertFalse(detector.process(quietNoise(), 256, 3250L));
    }

    @Test
    public void rejectsSmoothLowFrequencyThump() {
        JumpDetector detector = new JumpDetector();
        calibrate(detector);
        assertFalse(detector.process(smoothThump(), 256, 3000L));
        assertFalse(detector.process(quietNoise(), 256, 3120L));
    }

    @Test
    public void rhythmRejectsVeryEarlyExtraImpact() {
        JumpDetector detector = new JumpDetector();
        calibrate(detector);
        assertTrue(emitRope(detector, 3000L));
        assertTrue(emitRope(detector, 3400L));
        assertTrue(emitRope(detector, 3800L));

        // Strong impact only 200 ms after a stable ~400 ms cadence should be ignored.
        assertFalse(detector.process(ropeSnap(), 256, 4000L));
        assertFalse(detector.process(quietNoise(), 256, 4100L));
        assertTrue(emitRope(detector, 4200L));
    }

    @Test
    public void sustainedHighFrequencyNoiseDoesNotImmediatelyCount() {
        JumpDetector detector = new JumpDetector();
        calibrate(detector);
        for (int i = 0; i < 14; i++) {
            assertFalse(detector.process(sustainedBuzz(), 256, 3000L + i * 12L));
        }
        assertFalse(detector.process(quietNoise(), 256, 3300L));
    }
}
