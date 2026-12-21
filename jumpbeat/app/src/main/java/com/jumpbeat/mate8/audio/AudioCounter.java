package com.jumpbeat.mate8.audio;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;

public final class AudioCounter {
    public interface Callback {
        void onJump();
        void onError(String message);
    }

    private static final int SAMPLE_RATE = 22050;
    private static final int FRAME_SAMPLES = 256; // ~11.6 ms @ 22.05 kHz

    private final Callback callback;
    private final JumpDetector detector = new JumpDetector();
    private volatile boolean running = false;
    private Thread worker;
    private AudioRecord recorder;

    public AudioCounter(Callback callback) {
        this.callback = callback;
    }

    public void setSensitivity(int level) {
        detector.setSensitivity(level);
    }

    /** Start microphone capture immediately and learn the room floor until finishCalibration(). */
    public synchronized boolean startCalibrating() {
        return startInternal(true);
    }

    /** Compatibility/direct-counting path. */
    public synchronized boolean start() {
        return startInternal(false);
    }

    public synchronized void finishCalibration() {
        detector.finishCalibration();
    }

    private boolean startInternal(boolean calibrate) {
        if (running) {
            if (calibrate) {
                detector.beginCalibration();
            }
            return true;
        }

        int minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            minBuffer = 4096;
        }
        final int bufferBytes = Math.max(4096, minBuffer * 2);

        recorder = createRecorderWithFallback(bufferBytes);
        if (recorder == null) {
            callback.onError("麦克风初始化失败");
            return false;
        }

        if (calibrate) {
            detector.beginCalibration();
        } else {
            detector.reset();
        }

        running = true;
        try {
            recorder.startRecording();
        } catch (RuntimeException e) {
            running = false;
            recorder.release();
            recorder = null;
            callback.onError("无法开始录音");
            return false;
        }

        final AudioRecord activeRecorder = recorder;
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
                short[] samples = new short[FRAME_SAMPLES];
                while (running) {
                    int read;
                    try {
                        read = activeRecorder.read(samples, 0, samples.length);
                    } catch (RuntimeException e) {
                        if (running) {
                            callback.onError("读取麦克风失败");
                        }
                        break;
                    }
                    if (read > 0 && detector.process(samples, read, SystemClock.elapsedRealtime())) {
                        callback.onJump();
                    }
                }
            }
        }, "XiangXiang-Audio");
        worker.start();
        return true;
    }

    private AudioRecord createRecorderWithFallback(int bufferBytes) {
        // Prefer minimally processed input. Some old Huawei firmware does not expose
        // UNPROCESSED even on Android 7, so every source is validated and falls back.
        int[] sources;
        if (Build.VERSION.SDK_INT >= 24) {
            sources = new int[]{
                    MediaRecorder.AudioSource.UNPROCESSED,
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.MIC
            };
        } else {
            sources = new int[]{
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.MIC
            };
        }

        for (int source : sources) {
            AudioRecord candidate = null;
            try {
                candidate = new AudioRecord(
                        source,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferBytes);
                if (candidate.getState() == AudioRecord.STATE_INITIALIZED) {
                    return candidate;
                }
            } catch (RuntimeException ignored) {
                // Try the next source.
            }
            if (candidate != null) {
                try {
                    candidate.release();
                } catch (RuntimeException ignored) {
                }
            }
        }
        return null;
    }

    public synchronized void stop() {
        running = false;
        if (recorder != null) {
            try {
                recorder.stop();
            } catch (RuntimeException ignored) {
            }
        }
        if (worker != null) {
            try {
                worker.join(400L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            worker = null;
        }
        if (recorder != null) {
            try {
                recorder.release();
            } catch (RuntimeException ignored) {
            }
            recorder = null;
        }
    }

    public boolean isRunning() {
        return running;
    }
}
