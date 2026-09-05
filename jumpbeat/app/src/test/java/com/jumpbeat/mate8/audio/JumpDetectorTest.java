package com.jumpbeat.mate8.audio;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JumpDetectorTest {
    private short[] quietNoise() {
        short[] data = new short[512];
        for (int i = 0; i < data.length; i++) {
            data[i] = (short) ((i % 2 == 0) ? 80 : -80);
        }
        return data;
    }

    private short[] ropeSnap() {
        short[] data = quietNoise();
        for (int i = 200; i < 232; i++) {
            data[i] = (short) ((i % 2 == 0) ? 9000 : -9000);
        }
        return data;
    }

    private short[] smoothThump() {
        short[] data = new short[512];
        for (int i = 0; i < data.length; i++) {
            data[i] = (short) (3500.0 * Math.sin(i * 0.025));
        }
        return data;
    }

    @Test
    public void ignoresQuietBackground() {
        JumpDetector detector = new JumpDetector();
        assertFalse(detector.process(quietNoise(), 512, 1000L));
    }

    @Test
    public void detectsSharpRopeLikeTransient() {
        JumpDetector detector = new JumpDetector();
        assertTrue(detector.process(ropeSnap(), 512, 1000L));
    }

    @Test
    public void cooldownPreventsDoubleCount() {
        JumpDetector detector = new JumpDetector();
        assertTrue(detector.process(ropeSnap(), 512, 1000L));
        assertFalse(detector.process(ropeSnap(), 512, 1100L));
        assertTrue(detector.process(ropeSnap(), 512, 1250L));
    }

    @Test
    public void rejectsSmoothLowFrequencyThump() {
        JumpDetector detector = new JumpDetector();
        assertFalse(detector.process(smoothThump(), 512, 1000L));
    }
}
